package functional;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dareka.internal.CacheFilenameParser;
import dareka.internal.CacheIndexStore;
import dareka.internal.StartupProgress;
import dareka.processor.impl.Cache;
import dareka.processor.impl.CacheManager;
import dareka.processor.impl.VideoDescriptor;

final class CacheReaderOptimizationUnitTest {

    private static final Pattern LEGACY_CLASSIC =
            Pattern.compile("^(([a-z]{2}\\d{1,9})(low|))(?:_(.*))?(\\.(?:flv|swf|mp4))$");
    private static final Pattern LEGACY_DMC =
            Pattern.compile("^(([a-z]{2}\\d{1,9})(low|kulow|)\\[([\\w-]+)(?:,(\\d+))?,(\\d+)\\](\\w*?))(?:_(.*))?(\\.(?:flv|mp4|hls))$");
    private static final Pattern LEGACY_VIDEO_MODE =
            Pattern.compile("(\\d++)p?(_low|-lowest|-mid)?");

    private CacheReaderOptimizationUnitTest() {
    }

    static void run() throws Exception {
        testParserEquivalenceWithLegacyRegex();
        testVideoModeEquivalence();
        testIncrementalIndexAndCorruptionRecovery();
        testParserThroughput();
    }

    private static void testParserEquivalenceWithLegacyRegex() {
        String[] samples = new String[] {
                "sm1.mp4",
                "sm123456789.flv",
                "sm1234567890.mp4", // 10 digits -> invalid
                "sm123low.swf",
                "sm123low_タイトル_テスト.mp4",
                "sm123_title.hls", // classic cannot be .hls
                "sm123kulow_title.mp4", // classic cannot be kulow
                "nm98765[1080p,192]_テスト動画.hls",
                "so42000[720p-mid,1500,128]src123_タイトル.mp4",
                "sm555low[360p-lowest,600,64]_low_video.hls",
                "sm555kulow[540p,1000,128]abc_def_ghi.mp4",
                "sm555[360p_low,128]abc.hls",
                "sm555[360p_low,128]abc-def_title.hls", // '-' in srcId -> invalid
                "sm555[1080p,192].swf", // DMC cannot be .swf
                "sm555[1080p,999999999999,192].mp4", // overflow bitrate -> invalid
                "sm555[1080p,192]_line1\nline2.mp4", // newline in title -> invalid
                "SM123.mp4", // uppercase prefix -> invalid
                "readme.txt",
                "",
                "a.mp4"
        };

        for (String name : samples) {
            VideoDescriptor expected = legacyParse(name);
            CacheFilenameParser.ParsedCacheFilename parsed = CacheFilenameParser.parse(name);
            VideoDescriptor actual = parsed == null ? null
                    : (parsed.dmc
                            ? VideoDescriptor.newDmc(parsed.id, parsed.postfix, parsed.low,
                                    parsed.videoMode, parsed.videoBitrate, parsed.audioBitrate,
                                    parsed.srcId)
                            : VideoDescriptor.newClassic(parsed.id, parsed.postfix, parsed.low));
            if (expected == null && actual != null) {
                throw new AssertionError("Expected null for " + name + " but got " + actual);
            }
            if (expected != null && actual == null) {
                throw new AssertionError("Expected " + expected + " for " + name + " but got null");
            }
            if (expected != null && !expected.equals(actual)) {
                throw new AssertionError("Mismatch for " + name + ": expected=" + expected + " actual=" + actual);
            }
            if (expected != null && expected.isLow() != actual.isLow()) {
                throw new AssertionError("isLow mismatch for " + name);
            }
        }

        if (CacheFilenameParser.mightBeKuLow("sm12345[1080p,192]_normal.hls")) {
            throw new AssertionError("mightBeKuLow returned true for normal filename");
        }
        if (!CacheFilenameParser.mightBeKuLow("sm12345kulow[540p,1000,128]_test.mp4")) {
            throw new AssertionError("mightBeKuLow returned false for kulow filename");
        }
    }

    private static void testVideoModeEquivalence() {
        String[] modes = new String[] {
                "1080p", "720p-mid", "360p_low", "360p-lowest", "480", "144p",
                "1080p-high", "abc", "", null
        };
        for (String mode : modes) {
            CacheFilenameParser.ParsedVideoMode actual = CacheFilenameParser.parseVideoMode(mode);
            int expectedHeight = 0;
            boolean expectedLow = false;
            if (mode != null) {
                Matcher m = LEGACY_VIDEO_MODE.matcher(mode);
                if (m.matches()) {
                    expectedHeight = Integer.parseInt(m.group(1));
                    expectedLow = "_low".equals(m.group(2)) || "-lowest".equals(m.group(2));
                }
            }
            if (actual.height != expectedHeight || actual.dmcLow != expectedLow) {
                throw new AssertionError("parseVideoMode mismatch for " + mode
                        + ": expected=(" + expectedHeight + "," + expectedLow + ")"
                        + " actual=(" + actual.height + "," + actual.dmcLow + ")");
            }
        }
    }

    private static void testIncrementalIndexAndCorruptionRecovery() throws IOException {
        Path tempRoot = Files.createTempDirectory("nicocache-fast-reader-test");
        String prevDataRoot = System.getProperty("nicocache.userDataRoot");
        String prevCacheFolder = System.getProperty("cacheFolder");
        String prevDisable = System.getProperty("nicocache.disableCacheIndex");
        try {
            Path cacheDir = tempRoot.resolve("cache");
            Path subDir = cacheDir.resolve("anime");
            Path ignoredDir = cacheDir.resolve("#ignored");
            Path externalDir = tempRoot.resolve("external-nas");
            Files.createDirectories(subDir);
            Files.createDirectories(ignoredDir);
            Files.createDirectories(externalDir);

            // Create diverse cache entries
            writeBytes(cacheDir.resolve("sm1001_classic.mp4"), 1024);
            writeBytes(cacheDir.resolve("nltmp_sm1002_partial.mp4"), 256);
            writeBytes(subDir.resolve("sm2002[1080p,192]_domand.mp4"), 2048);
            Path hlsDir = subDir.resolve("sm2003[720p-mid,128]_hls.hls");
            Files.createDirectories(hlsDir);
            writeBytes(hlsDir.resolve("master.m3u8"), 128);
            writeBytes(externalDir.resolve("so3003[1080p,192]_ext.mp4"), 3072);
            Files.writeString(cacheDir.resolve("nas.folder"),
                    externalDir.toAbsolutePath().toString() + System.lineSeparator(),
                    StandardCharsets.UTF_8);

            System.setProperty("nicocache.userDataRoot", tempRoot.toAbsolutePath().toString());
            System.setProperty("cacheFolder", cacheDir.toAbsolutePath().toString());
            System.clearProperty("nicocache.disableCacheIndex");

            // 1. Cold scan -> builds index
            StartupProgress.reset();
            Cache.init();
            Map<VideoDescriptor, File> coldMap = CacheManager.getVideo2File();
            if (coldMap.size() != 4) {
                throw new AssertionError("Expected 4 completed caches on cold scan, got " + coldMap.size());
            }
            long expectedColdSize = 1024L + 2048L + 3072L; // HLS dir counts as 0 for file size
            if (CacheManager.size() != expectedColdSize) {
                throw new AssertionError("Expected cold totalSize=" + expectedColdSize
                        + " got " + CacheManager.size());
            }
            Path indexFile = tempRoot.resolve("data").resolve("cache-index-v1.bin");
            if (!Files.isRegularFile(indexFile)) {
                throw new AssertionError("Expected persistent index file at " + indexFile);
            }

            // Verify loaded index contains all scanned directories
            CacheIndexStore.LoadedIndex loaded = CacheIndexStore.load(indexFile.toFile(), cacheDir.toFile());
            if (loaded.snapshots.size() < 3) {
                throw new AssertionError("Expected >= 3 directory snapshots, got " + loaded.snapshots.size());
            }

            // 2. Warm scan -> replays snapshots identically
            StartupProgress.reset();
            Cache.init();
            if (CacheManager.getVideo2File().size() != 4 || CacheManager.size() != expectedColdSize) {
                throw new AssertionError("Warm scan mismatch: count=" + CacheManager.getVideo2File().size()
                        + " size=" + CacheManager.size());
            }
            if (StartupProgress.getScannedEntries() == 0L) {
                throw new AssertionError("StartupProgress did not advance on warm scan");
            }

            // 3. Mutate one subdirectory and advance its mtime -> incremental rescan picks it up
            Path addedFile = subDir.resolve("sm2004[1080p,192]_added.mp4");
            writeBytes(addedFile, 512);
            Files.setLastModifiedTime(subDir, FileTime.fromMillis(System.currentTimeMillis() + 5000L));
            Cache.init();
            if (CacheManager.getVideo2File().size() != 5
                    || CacheManager.size() != expectedColdSize + 512L) {
                throw new AssertionError("Incremental scan missed added file: count="
                        + CacheManager.getVideo2File().size() + " size=" + CacheManager.size());
            }

            // 4. Corrupt index CRC32 -> automatic recovery via full scan
            byte[] raw = Files.readAllBytes(indexFile);
            raw[raw.length - 12] ^= 0x55;
            Files.write(indexFile, raw);
            if (!CacheIndexStore.load(indexFile.toFile(), cacheDir.toFile()).snapshots.isEmpty()) {
                throw new AssertionError("Corrupt index was not rejected");
            }
            Cache.init();
            if (CacheManager.getVideo2File().size() != 5
                    || CacheManager.size() != expectedColdSize + 512L) {
                throw new AssertionError("Fallback after corrupt index failed");
            }
        } finally {
            restoreProp("nicocache.userDataRoot", prevDataRoot);
            restoreProp("cacheFolder", prevCacheFolder);
            restoreProp("nicocache.disableCacheIndex", prevDisable);
            deleteRecursively(tempRoot);
        }
    }

    private static void testParserThroughput() {
        final int count = 100_000;
        String[] names = new String[count];
        for (int i = 0; i < count; i++) {
            names[i] = "sm" + (10000000 + i) + "[1080p,192]_動画タイトル" + i + ".hls";
        }

        // Warmup
        for (int i = 0; i < 5_000; i++) {
            CacheFilenameParser.parse(names[i]);
            LEGACY_DMC.matcher(names[i]).find();
        }

        long t0 = System.nanoTime();
        int fastHits = 0;
        for (int i = 0; i < count; i++) {
            if (CacheFilenameParser.parse(names[i]) != null) {
                fastHits++;
            }
        }
        long fastNanos = System.nanoTime() - t0;

        long t1 = System.nanoTime();
        int regexHits = 0;
        for (int i = 0; i < count; i++) {
            if (LEGACY_CLASSIC.matcher(names[i]).find() || LEGACY_DMC.matcher(names[i]).find()) {
                regexHits++;
            }
        }
        long regexNanos = System.nanoTime() - t1;

        if (fastHits != count || regexHits != count) {
            throw new AssertionError("Benchmark hit mismatch: fast=" + fastHits + " regex=" + regexHits);
        }
        double speedup = (double) regexNanos / Math.max(1L, fastNanos);
        System.out.printf("INFO CacheFilenameParser benchmark (%d filenames): fast=%.1fms regex=%.1fms speedup=%.2fx%n",
                count, fastNanos / 1e6, regexNanos / 1e6, speedup);
    }

    private static VideoDescriptor legacyParse(String filename) {
        Matcher m = LEGACY_CLASSIC.matcher(filename);
        if (m.find()) {
            return VideoDescriptor.newClassic(m.group(2), m.group(5), m.group(3).equals("low"));
        }
        m = LEGACY_DMC.matcher(filename);
        if (m.find()) {
            try {
                int vb = m.group(5) != null ? Integer.parseInt(m.group(5)) : 0;
                int ab = Integer.parseInt(m.group(6));
                return VideoDescriptor.newDmc(m.group(2), m.group(9), m.group(3).equals("low"),
                        m.group(4), vb, ab, m.group(7));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static void writeBytes(Path path, int size) throws IOException {
        Files.write(path, new byte[size]);
    }

    private static void restoreProp(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walk(root)
                .sorted((a, b) -> b.compareTo(a))
                .forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
    }
}
