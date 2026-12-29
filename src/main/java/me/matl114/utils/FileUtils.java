package me.matl114.utils;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;

public class FileUtils {
    public static void renameFile(File tempFile, File targetFile) throws IOException {
        try {
            Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(tempFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void saveTempFile(File tempFile, File targetFile) throws IOException {
        boolean saved = false;
        try {
            renameFile(tempFile, targetFile);
            saved = true;
        } finally {
            if (!saved && tempFile.exists() && !tempFile.delete()) {
                tempFile.deleteOnExit();
            }
        }
    }

    /**
     * Permanently deletes a file or a folder with its contents. Links are deleted without their target. A failure stops
     * the deletion, what was deleted before it stays deleted.
     */
    public static void deleteRecursively(Path target) throws IOException {
        Files.walkFileTree(target, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                // A Windows junction counts as a directory: delete the link, not what it points to.
                if (!attributes.isOther()) return FileVisitResult.CONTINUE;
                Files.delete(directory);
                return FileVisitResult.SKIP_SUBTREE;
            }

            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                Files.delete(path);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException exception) throws IOException {
                if (exception != null) throw exception;
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** True for a folder with contents, or one that cannot be read. Links are deleted without their target. */
    public static boolean hasContents(Path path) {
        try {
            BasicFileAttributes attributes =
                    Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.isOther()) return false;
            try (var entries = Files.newDirectoryStream(path)) {
                return entries.iterator().hasNext();
            }
        } catch (IOException | DirectoryIteratorException | SecurityException exception) {
            return true;
        }
    }
}
