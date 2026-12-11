package dareka.internal;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import dareka.common.FileUtil;
import dareka.common.Logger;

/**
 * Streaming directory entry scanner with O(1) intermediate memory.
 *
 * <p>Unlike {@link FileUtil#getEntriesStream(File)}, which materializes every
 * directory entry into a {@code List} before returning, this scanner streams
 * entries directly to a callback so directories containing millions of cache
 * entries do not cause multi-gigabyte temporary allocations.</p>
 */
public final class FastDirectoryScanner {

    private FastDirectoryScanner() {
    }

    public static void forEachEntry(File dir, BiConsumer<File, BasicFileAttributes> consumer) {
        if (dir == null || consumer == null) {
            return;
        }
        Path dirPath = dir.toPath();
        try {
            if (FileUtil.DIR_HAS_FILE_ATTRIBUTES) {
                // On Windows, Files.find reuses BasicFileAttributes cached by WindowsDirectoryStream.
                // Consuming inside the BiPredicate avoids materializing an ArrayList of all entries.
                try (Stream<Path> stream = Files.find(dirPath, 1, (path, attrs) -> {
                    if (!path.equals(dirPath)) {
                        consumer.accept(path.toFile(), attrs);
                    }
                    return false;
                }, FileVisitOption.FOLLOW_LINKS)) {
                    stream.count();
                }
            } else {
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dirPath)) {
                    for (Path path : stream) {
                        BasicFileAttributes attrs;
                        try {
                            attrs = Files.readAttributes(path, BasicFileAttributes.class);
                        } catch (IOException e) {
                            attrs = null;
                        }
                        consumer.accept(path.toFile(), attrs);
                    }
                }
            }
        } catch (IOException e) {
            Logger.debugWithThread(e);
        }
    }
}
