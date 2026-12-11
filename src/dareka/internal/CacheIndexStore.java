package dareka.internal;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

import dareka.common.Logger;

/**
 * Streaming per-directory binary cache snapshot index ({@code cache-index-v1.bin}, format v2).
 *
 * <p>Derived from {@code formal/cache-reader/CacheReader/CostModel.lean} and verified
 * in {@code IncrementalIndex.lean}:
 * <ul>
 *   <li>O(1) trailer peek ({@link #readEstimatedEntryCount}) enables pre-sizing
 *       {@code ConcurrentHashMap}s before loading (0 rehashes).</li>
 *   <li>Single-pass streaming replay ({@link #streamReplay}) validates and replays
 *       unchanged directories directly into live tables with O(1) entry memory.</li>
 *   <li>Streaming writer ({@link StreamingIndexWriter}) flushes each live-scanned
 *       directory directly to disk with zero O(N) heap retention and zero extra
 *       {@code file.length()} syscalls.</li>
 *   <li>Any missing, v1/legacy-version, truncated, or CRC32-corrupt file cleanly falls
 *       back to a full live scan and auto-migrates to format v2.</li>
 * </ul></p>
 */
public final class CacheIndexStore {

    private static final byte[] MAGIC = "NCIDX001".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] TRAILER_MAGIC = "NCEND001".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT_VERSION = 2;
    private static final byte RECORD_DIR = 1;
    private static final byte RECORD_END = 0;
    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final int TRAILER_BYTES = 4 + 8 + 8; // totalEntries(int) + crc32(long) + trailerMagic(8)

    public static final class DotFolderRef {
        public final String filename;
        public final long mtimeMillis;
        public final long size;
        public final String targetPath;

        public DotFolderRef(String filename, long mtimeMillis, long size, String targetPath) {
            this.filename = filename;
            this.mtimeMillis = mtimeMillis;
            this.size = size;
            this.targetPath = targetPath;
        }
    }

    public static final class DirMeta {
        public final String dirPath;
        public final String nlPath;
        public final int depth;
        public final boolean inDotFolder;
        public final long dirMtimeMillis;
        public final boolean hasTmpOrKulow;
        public final List<String> subDirNames;
        public final List<DotFolderRef> dotFolders;

        public DirMeta(String dirPath, String nlPath, int depth, boolean inDotFolder,
                long dirMtimeMillis, boolean hasTmpOrKulow,
                List<String> subDirNames, List<DotFolderRef> dotFolders) {
            this.dirPath = dirPath;
            this.nlPath = nlPath;
            this.depth = depth;
            this.inDotFolder = inDotFolder;
            this.dirMtimeMillis = dirMtimeMillis;
            this.hasTmpOrKulow = hasTmpOrKulow;
            this.subDirNames = subDirNames;
            this.dotFolders = dotFolders;
        }

        public boolean isValid(File liveDir, long liveMtimeMillis) {
            if (hasTmpOrKulow) {
                return false;
            }
            if (liveMtimeMillis <= 0L || dirMtimeMillis != liveMtimeMillis) {
                return false;
            }
            for (DotFolderRef ref : dotFolders) {
                File f = new File(liveDir, ref.filename);
                if (!f.isFile() || f.lastModified() != ref.mtimeMillis || f.length() != ref.size) {
                    return false;
                }
            }
            return true;
        }
    }

    public static final class EntryRecord {
        public final String filename;
        public final long size;
        public final boolean dmc;
        public final String id;
        public final String postfix;
        public final boolean low;
        public final String videoMode;
        public final int videoBitrate;
        public final int audioBitrate;
        public final String srcId;

        public EntryRecord(String filename, long size, boolean dmc, String id,
                String postfix, boolean low, String videoMode, int videoBitrate,
                int audioBitrate, String srcId) {
            this.filename = filename;
            this.size = size;
            this.dmc = dmc;
            this.id = id;
            this.postfix = postfix;
            this.low = low;
            this.videoMode = videoMode;
            this.videoBitrate = videoBitrate;
            this.audioBitrate = audioBitrate;
            this.srcId = srcId;
        }
    }

    public interface ReplayVisitor {
        void onValidDirectory(DirMeta meta, File liveDir);

        void onCachedEntry(DirMeta meta, File liveDir, String filename, long size,
                boolean dmc, String id, String postfix, boolean low,
                String videoMode, int videoBitrate, int audioBitrate, String srcId);
    }

    public static final class StreamReplayResult {
        public final boolean verified;
        public final int totalDirsInIndex;
        public final int validDirCount;

        public StreamReplayResult(boolean verified, int totalDirsInIndex, int validDirCount) {
            this.verified = verified;
            this.totalDirsInIndex = totalDirsInIndex;
            this.validDirCount = validDirCount;
        }
    }

    private CacheIndexStore() {
    }

    public static String normalizeDirKey(File dir) {
        return dir.toPath().toAbsolutePath().normalize().toString();
    }

    /**
     * O(1) header + trailer peek to read {@code totalEntries} for pre-sizing maps.
     */
    public static int readEstimatedEntryCount(File indexFile, File cacheRoot) {
        if (indexFile == null || cacheRoot == null || !indexFile.isFile()) {
            return 0;
        }
        String expectedRoot = normalizeDirKey(cacheRoot);
        try (RandomAccessFile raf = new RandomAccessFile(indexFile, "r")) {
            long fileLen = raf.length();
            if (fileLen < MAGIC.length + 4 + 2 + TRAILER_BYTES) {
                return 0;
            }
            byte[] magic = new byte[MAGIC.length];
            raf.readFully(magic);
            if (!Arrays.equals(MAGIC, magic)) {
                return 0;
            }
            int version = raf.readInt();
            if (version != FORMAT_VERSION) {
                return 0;
            }
            String storedRoot = raf.readUTF();
            if (!expectedRoot.equals(storedRoot)) {
                return 0;
            }
            raf.seek(fileLen - TRAILER_BYTES);
            int totalEntries = raf.readInt();
            raf.readLong(); // crc32
            byte[] trailer = new byte[TRAILER_MAGIC.length];
            raf.readFully(trailer);
            if (!Arrays.equals(TRAILER_MAGIC, trailer)) {
                return 0;
            }
            return Math.max(0, totalEntries);
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /**
     * Single-pass streaming replay with O(1) entry buffer memory.
     */
    public static StreamReplayResult streamReplay(File indexFile, File cacheRoot, ReplayVisitor visitor) {
        if (indexFile == null || cacheRoot == null || visitor == null || !indexFile.isFile()) {
            return new StreamReplayResult(false, 0, 0);
        }
        String expectedRoot = normalizeDirKey(cacheRoot);
        CRC32 crc = new CRC32();
        try (FileInputStream fis = new FileInputStream(indexFile);
             BufferedInputStream bis = new BufferedInputStream(fis, IO_BUFFER_BYTES);
             CheckedInputStream cis = new CheckedInputStream(bis, crc);
             DataInputStream in = new DataInputStream(cis)) {

            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            if (!Arrays.equals(MAGIC, magic)) {
                return new StreamReplayResult(false, 0, 0);
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                Logger.info("cache index format v" + version + " detected; migrating to v" + FORMAT_VERSION);
                return new StreamReplayResult(false, 0, 0);
            }
            String storedRoot = in.readUTF();
            if (!expectedRoot.equals(storedRoot)) {
                return new StreamReplayResult(false, 0, 0);
            }

            int totalDirs = 0;
            int validDirs = 0;
            while (true) {
                byte marker = in.readByte();
                if (marker == RECORD_END) {
                    break;
                }
                if (marker != RECORD_DIR) {
                    return new StreamReplayResult(false, 0, 0);
                }
                totalDirs++;
                DirMeta meta = readDirMeta(in);
                int entryCount = in.readInt();
                if (entryCount < 0) {
                    return new StreamReplayResult(false, 0, 0);
                }

                File liveDir = new File(meta.dirPath);
                long liveMtime = liveDir.lastModified();
                boolean valid = liveDir.isDirectory() && meta.isValid(liveDir, liveMtime);
                if (valid) {
                    validDirs++;
                    visitor.onValidDirectory(meta, liveDir);
                }

                for (int e = 0; e < entryCount; e++) {
                    String filename = in.readUTF();
                    long size = in.readLong();
                    boolean dmc = in.readBoolean();
                    String id = in.readUTF();
                    String postfix = in.readUTF();
                    boolean low = in.readBoolean();
                    String videoMode = null;
                    int videoBitrate = 0;
                    int audioBitrate = 0;
                    String srcId = null;
                    if (dmc) {
                        videoMode = in.readUTF();
                        videoBitrate = in.readInt();
                        audioBitrate = in.readInt();
                        srcId = in.readUTF();
                    }
                    if (valid) {
                        visitor.onCachedEntry(meta, liveDir, filename, size, dmc, id,
                                CacheFilenameParser.canonicalPostfix(postfix), low,
                                CacheFilenameParser.canonicalVideoMode(videoMode),
                                videoBitrate, audioBitrate,
                                (srcId == null || srcId.isEmpty()) ? "" : srcId);
                    }
                }
            }

            long computedCrc = crc.getValue();
            DataInputStream rawTail = new DataInputStream(bis);
            rawTail.readInt(); // totalEntries
            long storedCrc = rawTail.readLong();
            byte[] trailer = new byte[TRAILER_MAGIC.length];
            rawTail.readFully(trailer);
            if (computedCrc != storedCrc || !Arrays.equals(TRAILER_MAGIC, trailer)) {
                Logger.info("cache index checksum mismatch; falling back to full scan");
                return new StreamReplayResult(false, 0, 0);
            }
            return new StreamReplayResult(true, totalDirs, validDirs);
        } catch (IOException | RuntimeException e) {
            Logger.debug("cache index stream replay fallback: " + e);
            return new StreamReplayResult(false, 0, 0);
        }
    }

    /**
     * Thread-safe streaming index writer that flushes each directory record directly
     * to a temporary file without keeping O(N) entry lists in heap.
     */
    public static final class StreamingIndexWriter implements Closeable {
        private final File targetFile;
        private final File tmpFile;
        private final BufferedOutputStream bos;
        private final CRC32 crc;
        private final DataOutputStream out;
        private boolean failed;
        private boolean finished;

        public StreamingIndexWriter(File targetFile, File cacheRoot) throws IOException {
            this.targetFile = targetFile;
            File parent = targetFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                throw new IOException("Cannot create index directory: " + parent);
            }
            this.tmpFile = new File(parent, targetFile.getName() + ".tmp");
            this.bos = new BufferedOutputStream(new FileOutputStream(tmpFile), IO_BUFFER_BYTES);
            this.crc = new CRC32();
            this.out = new DataOutputStream(new CheckedOutputStream(bos, crc));

            out.write(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeUTF(normalizeDirKey(cacheRoot));
        }

        /**
         * Serializes a single directory record off-lock, then flushes its bytes atomically
         * to the sequential output stream.
         */
        public void writeDirectory(DirMeta meta, List<EntryRecord> entries) {
            if (failed || finished) {
                return;
            }
            try {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(
                        Math.min(1024 * 1024, 128 + entries.size() * 64));
                DataOutputStream dout = new DataOutputStream(buf);
                dout.writeByte(RECORD_DIR);
                writeDirMeta(dout, meta);
                dout.writeInt(entries.size());
                for (EntryRecord e : entries) {
                    dout.writeUTF(e.filename);
                    dout.writeLong(e.size);
                    dout.writeBoolean(e.dmc);
                    dout.writeUTF(e.id);
                    dout.writeUTF(e.postfix);
                    dout.writeBoolean(e.low);
                    if (e.dmc) {
                        dout.writeUTF(e.videoMode == null ? "" : e.videoMode);
                        dout.writeInt(e.videoBitrate);
                        dout.writeInt(e.audioBitrate);
                        dout.writeUTF(e.srcId == null ? "" : e.srcId);
                    }
                }
                dout.flush();
                byte[] bytes = buf.toByteArray();
                synchronized (this) {
                    if (!failed && !finished) {
                        out.write(bytes);
                    }
                }
            } catch (IOException e) {
                markFailed(e);
            }
        }

        /**
         * Copies unchanged valid directory records directly from an existing verified v2
         * index file into this writer (zero {@code file.length()} syscalls, O(1) memory).
         */
        public void copyValidDirectoriesFrom(File oldIndexFile, File cacheRoot, Set<String> validDirKeys) {
            if (failed || finished || oldIndexFile == null || !oldIndexFile.isFile()
                    || validDirKeys == null || validDirKeys.isEmpty()) {
                return;
            }
            String expectedRoot = normalizeDirKey(cacheRoot);
            try (FileInputStream fis = new FileInputStream(oldIndexFile);
                 BufferedInputStream bis = new BufferedInputStream(fis, IO_BUFFER_BYTES);
                 DataInputStream in = new DataInputStream(bis)) {
                byte[] magic = new byte[MAGIC.length];
                in.readFully(magic);
                if (!Arrays.equals(MAGIC, magic) || in.readInt() != FORMAT_VERSION) {
                    return;
                }
                if (!expectedRoot.equals(in.readUTF())) {
                    return;
                }
                while (true) {
                    byte marker = in.readByte();
                    if (marker == RECORD_END) {
                        break;
                    }
                    if (marker != RECORD_DIR) {
                        return;
                    }
                    DirMeta meta = readDirMeta(in);
                    int entryCount = in.readInt();
                    if (entryCount < 0) {
                        return;
                    }
                    boolean keep = validDirKeys.contains(meta.dirPath);
                    if (keep) {
                        synchronized (this) {
                            if (failed || finished) {
                                return;
                            }
                            out.writeByte(RECORD_DIR);
                            writeDirMeta(out, meta);
                            out.writeInt(entryCount);
                            for (int e = 0; e < entryCount; e++) {
                                copySingleEntry(in, out);
                            }
                        }
                    } else {
                        for (int e = 0; e < entryCount; e++) {
                            skipSingleEntry(in);
                        }
                    }
                }
            } catch (IOException e) {
                markFailed(e);
            }
        }

        public synchronized void commit(int totalEntries) {
            if (finished) {
                return;
            }
            finished = true;
            if (failed) {
                closeQuietly();
                tmpFile.delete();
                return;
            }
            try {
                out.writeByte(RECORD_END);
                out.flush();

                DataOutputStream tail = new DataOutputStream(bos);
                tail.writeInt(Math.max(0, totalEntries));
                tail.writeLong(crc.getValue());
                tail.write(TRAILER_MAGIC);
                tail.flush();
                bos.close();

                Path src = tmpFile.toPath();
                Path dst = targetFile.toPath();
                try {
                    Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                markFailed(e);
                closeQuietly();
                tmpFile.delete();
            }
        }

        public synchronized void abort() {
            failed = true;
            finished = true;
            closeQuietly();
            tmpFile.delete();
        }

        @Override
        public void close() {
            if (!finished) {
                abort();
            }
        }

        private synchronized void markFailed(IOException e) {
            failed = true;
            Logger.debug("cache index streaming write skipped: " + e);
        }

        private void closeQuietly() {
            try {
                bos.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static DirMeta readDirMeta(DataInputStream in) throws IOException {
        String dirPath = in.readUTF();
        String nlPath = in.readUTF();
        int depth = in.readInt();
        boolean inDotFolder = in.readBoolean();
        long mtime = in.readLong();
        boolean hasTmpOrKulow = in.readBoolean();

        int subCount = in.readInt();
        if (subCount < 0) {
            throw new IOException("negative subCount");
        }
        List<String> subDirs = subCount == 0 ? Collections.emptyList() : new ArrayList<>(subCount);
        for (int s = 0; s < subCount; s++) {
            subDirs.add(in.readUTF());
        }

        int dfCount = in.readInt();
        if (dfCount < 0) {
            throw new IOException("negative dfCount");
        }
        List<DotFolderRef> dotFolders = dfCount == 0 ? Collections.emptyList() : new ArrayList<>(dfCount);
        for (int f = 0; f < dfCount; f++) {
            String dfName = in.readUTF();
            long dfMtime = in.readLong();
            long dfSize = in.readLong();
            String targetPath = in.readUTF();
            dotFolders.add(new DotFolderRef(dfName, dfMtime, dfSize, targetPath));
        }

        return new DirMeta(dirPath, nlPath, depth, inDotFolder, mtime, hasTmpOrKulow, subDirs, dotFolders);
    }

    private static void writeDirMeta(DataOutputStream out, DirMeta meta) throws IOException {
        out.writeUTF(meta.dirPath);
        out.writeUTF(meta.nlPath);
        out.writeInt(meta.depth);
        out.writeBoolean(meta.inDotFolder);
        out.writeLong(meta.dirMtimeMillis);
        out.writeBoolean(meta.hasTmpOrKulow);

        out.writeInt(meta.subDirNames.size());
        for (String sub : meta.subDirNames) {
            out.writeUTF(sub);
        }

        out.writeInt(meta.dotFolders.size());
        for (DotFolderRef df : meta.dotFolders) {
            out.writeUTF(df.filename);
            out.writeLong(df.mtimeMillis);
            out.writeLong(df.size);
            out.writeUTF(df.targetPath);
        }
    }

    private static void copySingleEntry(DataInputStream in, DataOutputStream out) throws IOException {
        out.writeUTF(in.readUTF()); // filename
        out.writeLong(in.readLong()); // size
        boolean dmc = in.readBoolean();
        out.writeBoolean(dmc);
        out.writeUTF(in.readUTF()); // id
        out.writeUTF(in.readUTF()); // postfix
        out.writeBoolean(in.readBoolean()); // low
        if (dmc) {
            out.writeUTF(in.readUTF()); // videoMode
            out.writeInt(in.readInt()); // videoBitrate
            out.writeInt(in.readInt()); // audioBitrate
            out.writeUTF(in.readUTF()); // srcId
        }
    }

    private static void skipSingleEntry(DataInputStream in) throws IOException {
        in.readUTF(); // filename
        in.readLong(); // size
        boolean dmc = in.readBoolean();
        in.readUTF(); // id
        in.readUTF(); // postfix
        in.readBoolean(); // low
        if (dmc) {
            in.readUTF(); // videoMode
            in.readInt(); // videoBitrate
            in.readInt(); // audioBitrate
            in.readUTF(); // srcId
        }
    }
}
