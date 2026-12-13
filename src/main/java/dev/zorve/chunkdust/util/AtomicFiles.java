package dev.zorve.chunkdust.util;

import java.io.IOException;
import java.io.Writer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Writes small text files so readers only ever see the old or the new content, never half a file. */
public final class AtomicFiles {

    private AtomicFiles() {
    }

    /** Writes text to a file. */
    @FunctionalInterface
    public interface WriterAction {
        void write(Writer out) throws IOException;
    }

    /**
     * Writes a UTF-8 file through a temp file in the same folder, then moves it over the target
     * (atomically where the file system allows it). The temp file is flushed to disk before the move,
     * so a power cut can't leave the target pointing at an empty or half written file, and the folder
     * is synced afterwards where the platform allows it. The temp file is removed if anything fails.
     */
    public static void write(Path target, WriterAction action) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, "." + target.getFileName() + ".", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                // Not closed on its own: closing it would close the channel before force().
                Writer out = Channels.newWriter(channel, StandardCharsets.UTF_8);
                action.write(out);
                out.flush();
                channel.force(true);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(temp);
            }
        }
        syncDirectory(dir);
    }

    /**
     * Makes the rename itself durable. Works on Linux and macOS; Windows can't open a folder as a
     * channel, and NTFS journals the rename anyway, so a failure here is ignored.
     */
    public static void syncDirectory(Path dir) {
        try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | RuntimeException e) {
            // Not supported on this platform.
        }
    }
}
