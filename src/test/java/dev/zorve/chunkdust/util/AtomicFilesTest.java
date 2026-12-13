package dev.zorve.chunkdust.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicFilesTest {

    @TempDir
    Path temp;

    private List<String> filesIn(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void writesAndReplaces() throws IOException {
        Path target = temp.resolve("sub/zones.yml");
        AtomicFiles.write(target, out -> out.write("first \u00e9\n"));
        assertEquals("first \u00e9\n", Files.readString(target, StandardCharsets.UTF_8));
        AtomicFiles.write(target, out -> out.write("second"));
        assertEquals("second", Files.readString(target, StandardCharsets.UTF_8));
        assertEquals(List.of("zones.yml"), filesIn(target.getParent()), "no temp files left");
    }

    @Test
    void largeContentIsWrittenCompletely() throws IOException {
        Path target = temp.resolve("big.json");
        String line = "x".repeat(1000) + "\n";
        AtomicFiles.write(target, out -> {
            for (int i = 0; i < 500; i++) {
                out.write(line);
            }
        });
        assertEquals(line.length() * 500L, Files.size(target), "everything was flushed before the move");
    }

    @Test
    void failedWriteKeepsTheOldFile() throws IOException {
        Path target = temp.resolve("report.json");
        Files.writeString(target, "old", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> AtomicFiles.write(target, out -> {
            out.write("half");
            throw new IOException("disk full");
        }));
        assertEquals("old", Files.readString(target, StandardCharsets.UTF_8));
        assertEquals(List.of("report.json"), filesIn(temp), "the temp file was removed");
    }

    @Test
    void syncingAFolderNeverThrows() {
        AtomicFiles.syncDirectory(temp);
        AtomicFiles.syncDirectory(temp.resolve("does-not-exist"));
    }
}
