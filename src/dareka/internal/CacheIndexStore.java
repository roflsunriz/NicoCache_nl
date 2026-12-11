package dareka.internal;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

import dareka.common.Logger;

/**
 * Persistent per-directory binary cache snapshot index ({@code cache-index-v1.bin}).
 *
 * <p>Formally verified in {@code formal/cache-reader/CacheReader/IncrementalIndex.lean}:
 * unchanged directories (matching directory mtime, no {@code nltmp_}/{@code kulow},
 * and matching {@code .folder} signatures) are replayed directly from sequential
 * binary I/O without {@code readdir}, per-file {@code stat}, or filename parsing.
 * Any missing, truncated, version-mismatched, or CRC32-corrupt index safely falls
 * back to an empty snapshot map (full live scan).</p>
 */
public final class CacheIndexStore {

    private static final byte[] MAGIC = "NCIDX001".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] TRAILER_MAGIC = "NCEND001".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT_VERSION = 1;
    private static final int IO_BUFFER_BYTES = 64 * 1024;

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

    public static final class CachedFileEntry {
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

        public CachedFileEntry(String filename, long size, boolean dmc, String id,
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

    public static final class DirSnapshot {
        public final String dirPath;
        public final long dirMtimeMillis;
        public final boolean hasTmpOrKulow;
        public final List<String> subDirNames;
        public final List<DotFolderRef> dotFolders;
        public final List<CachedFileEntry> entries;

        public DirSnapshot(String dirPath, long dirMtimeMillis, boolean hasTmpOrKulow,
                List<String> subDirNames, List<DotFolderRef> dotFolders,
                List<CachedFileEntry> entries) {
            this.dirPath = dirPath;
            this.dirMtimeMillis = dirMtimeMillis;
            this.hasTmpOrKulow = hasTmpOrKulow;
            this.subDirNames = subDirNames;
            this.dotFolders = dotFolders;
            this.entries = entries;
        }

        /**
         * Checks snapshot validity matching Lean {@code snapshotValid}.
         */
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

    public static final class LoadedIndex {
        public static final LoadedIndex EMPTY = new LoadedIndex(Collections.emptyMap(), 0);

        public final Map<String, DirSnapshot> snapshots;
        public final int estimatedEntryCount;

        public LoadedIndex(Map<String, DirSnapshot> snapshots, int estimatedEntryCount) {
            this.snapshots = snapshots;
            this.estimatedEntryCount = estimatedEntryCount;
        }
    }

    private CacheIndexStore() {
    }

    public static String normalizeDirKey(File dir) {
        return dir.toPath().toAbsolutePath().normalize().toString();
    }

    public static LoadedIndex load(File indexFile, File cacheRoot) {
        if (indexFile == null || cacheRoot == null || !indexFile.isFile()) {
            return LoadedIndex.EMPTY;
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
                return LoadedIndex.EMPTY;
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                return LoadedIndex.EMPTY;
            }
            String storedRoot = in.readUTF();
            if (!expectedRoot.equals(storedRoot)) {
                return LoadedIndex.EMPTY;
            }
            int estimatedEntries = in.readInt();
            int dirCount = in.readInt();
            if (dirCount < 0 || estimatedEntries < 0) {
                return LoadedIndex.EMPTY;
            }

            Map<String, DirSnapshot> map = new HashMap<>(Math.max(16, (int) (dirCount / 0.75f) + 1));
            for (int d = 0; d < dirCount; d++) {
                String dirPath = in.readUTF();
                long mtime = in.readLong();
                boolean hasTmpOrKulow = in.readBoolean();

                int subCount = in.readInt();
                if (subCount < 0) {
                    return LoadedIndex.EMPTY;
                }
                List<String> subDirs = subCount == 0 ? Collections.emptyList() : new ArrayList<>(subCount);
                for (int s = 0; s < subCount; s++) {
                    subDirs.add(in.readUTF());
                }

                int dfCount = in.readInt();
                if (dfCount < 0) {
                    return LoadedIndex.EMPTY;
                }
                List<DotFolderRef> dotFolders = dfCount == 0 ? Collections.emptyList() : new ArrayList<>(dfCount);
                for (int f = 0; f < dfCount; f++) {
                    String dfName = in.readUTF();
                    long dfMtime = in.readLong();
                    long dfSize = in.readLong();
                    String targetPath = in.readUTF();
                    dotFolders.add(new DotFolderRef(dfName, dfMtime, dfSize, targetPath));
                }

                int entryCount = in.readInt();
                if (entryCount < 0) {
                    return LoadedIndex.EMPTY;
                }
                List<CachedFileEntry> entries = entryCount == 0 ? Collections.emptyList() : new ArrayList<>(entryCount);
                for (int e = 0; e < entryCount; e++) {
                    String filename = in.readUTF();
                    long size = in.readLong();
                    boolean dmc = in.readBoolean();
                    String id = in.readUTF();
                    String postfix = CacheFilenameParser.canonicalPostfix(in.readUTF());
                    boolean low = in.readBoolean();
                    String videoMode = null;
                    int videoBitrate = 0;
                    int audioBitrate = 0;
                    String srcId = null;
                    if (dmc) {
                        videoMode = CacheFilenameParser.canonicalVideoMode(in.readUTF());
                        videoBitrate = in.readInt();
                        audioBitrate = in.readInt();
                        String rawSrc = in.readUTF();
                        srcId = rawSrc.isEmpty() ? "" : rawSrc;
                    }
                    entries.add(new CachedFileEntry(filename, size, dmc, id, postfix, low,
                            videoMode, videoBitrate, audioBitrate, srcId));
                }

                map.put(dirPath, new DirSnapshot(dirPath, mtime, hasTmpOrKulow, subDirs, dotFolders, entries));
            }

            // Verify CRC32 computed over everything up to this point, then verify trailer magic.
            long computedCrc = crc.getValue();
            DataInputStream rawTail = new DataInputStream(bis);
            long storedCrc = rawTail.readLong();
            byte[] trailer = new byte[TRAILER_MAGIC.length];
            rawTail.readFully(trailer);
            if (computedCrc != storedCrc || !Arrays.equals(TRAILER_MAGIC, trailer)) {
                Logger.info("cache index checksum mismatch; falling back to full scan");
                return LoadedIndex.EMPTY;
            }
            return new LoadedIndex(map, estimatedEntries);
        } catch (IOException | RuntimeException e) {
            Logger.debug("cache index load fallback: " + e);
            return LoadedIndex.EMPTY;
        }
    }

    public static void save(File indexFile, File cacheRoot,
            Map<String, DirSnapshot> snapshots, int totalEntries) {
        if (indexFile == null || cacheRoot == null || snapshots == null) {
            return;
        }
        File parent = indexFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            return;
        }
        File tmpFile = new File(parent, indexFile.getName() + ".tmp");
        CRC32 crc = new CRC32();
        try {
            try (FileOutputStream fos = new FileOutputStream(tmpFile);
                 BufferedOutputStream bos = new BufferedOutputStream(fos, IO_BUFFER_BYTES)) {
                CheckedOutputStream cos = new CheckedOutputStream(bos, crc);
                DataOutputStream out = new DataOutputStream(cos);

                out.write(MAGIC);
                out.writeInt(FORMAT_VERSION);
                out.writeUTF(normalizeDirKey(cacheRoot));
                out.writeInt(Math.max(0, totalEntries));
                out.writeInt(snapshots.size());

                for (DirSnapshot snap : snapshots.values()) {
                    out.writeUTF(snap.dirPath);
                    out.writeLong(snap.dirMtimeMillis);
                    out.writeBoolean(snap.hasTmpOrKulow);

                    out.writeInt(snap.subDirNames.size());
                    for (String sub : snap.subDirNames) {
                        out.writeUTF(sub);
                    }

                    out.writeInt(snap.dotFolders.size());
                    for (DotFolderRef df : snap.dotFolders) {
                        out.writeUTF(df.filename);
                        out.writeLong(df.mtimeMillis);
                        out.writeLong(df.size);
                        out.writeUTF(df.targetPath);
                    }

                    out.writeInt(snap.entries.size());
                    for (CachedFileEntry e : snap.entries) {
                        out.writeUTF(e.filename);
                        out.writeLong(e.size);
                        out.writeBoolean(e.dmc);
                        out.writeUTF(e.id);
                        out.writeUTF(e.postfix);
                        out.writeBoolean(e.low);
                        if (e.dmc) {
                            out.writeUTF(e.videoMode == null ? "" : e.videoMode);
                            out.writeInt(e.videoBitrate);
                            out.writeInt(e.audioBitrate);
                            out.writeUTF(e.srcId == null ? "" : e.srcId);
                        }
                    }
                }
                out.flush();

                DataOutputStream tail = new DataOutputStream(bos);
                tail.writeLong(crc.getValue());
                tail.write(TRAILER_MAGIC);
                tail.flush();
            }

            Path src = tmpFile.toPath();
            Path dst = indexFile.toPath();
            try {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Logger.debug("cache index save skipped: " + e);
            tmpFile.delete();
        }
    }
}
