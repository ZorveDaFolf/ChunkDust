package dev.zorve.chunkdust.region;

import static dev.zorve.chunkdust.testutil.RegionFileBuilder.GZIP;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.LZ4;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.NONE;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.SECTOR_BYTES;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.ZLIB;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_21_1;
import static dev.zorve.chunkdust.testutil.TestChunks.FULL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.testutil.RegionFileBuilder;
import dev.zorve.chunkdust.testutil.TestChunks;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionRewriterTest {

    /** Every chunk counts as old enough to remove. */
    private static final long ALL = Long.MAX_VALUE;

    @TempDir
    Path dir;

    /** Raw sector bytes and timestamp of one chunk, as stored in the file. */
    private record Stored(byte[] sectors, int timestamp) {
    }

    private static BitSet set(int... indexes) {
        BitSet set = new BitSet(RegionFile.CHUNKS);
        for (int i : indexes) {
            set.set(i);
        }
        return set;
    }

    /** A chunk with some realistic filler, so it uses a sector or more. */
    private static byte[] chunk(RegionPos pos, int index, long inhabitedTime) {
        return TestChunks.modernSpec(pos.chunkX(index), pos.chunkZ(index), inhabitedTime, FULL, DATA_VERSION_1_21_1)
                .toBytes();
    }

    /** Every present chunk's sector bytes and timestamp. */
    private static Map<Integer, Stored> stored(Path file) throws IOException {
        Map<Integer, Stored> map = new HashMap<>();
        byte[] all = Files.readAllBytes(file);
        try (RegionFile region = RegionFile.open(file)) {
            for (int i = 0; i < RegionFile.CHUNKS; i++) {
                if (!region.hasChunk(i)) {
                    continue;
                }
                int start = region.sectorOffset(i) * SECTOR_BYTES;
                int length = region.sectorCount(i) * SECTOR_BYTES;
                byte[] bytes = new byte[length];
                // Bytes past the end of the file count as zeros, like Minecraft reads them.
                System.arraycopy(all, start, bytes, 0, Math.max(0, Math.min(length, all.length - start)));
                map.put(i, new Stored(bytes, region.timestamp(i)));
            }
        }
        return map;
    }

    private static void assertReadable(Path file, int index, long inhabitedTime) throws IOException {
        try (RegionFile region = RegionFile.open(file)) {
            ChunkReadResult read = region.readChunk(index, false);
            assertTrue(read.readable(), () -> "chunk " + index + ": " + read.problem());
            assertEquals(inhabitedTime, read.data().inhabitedTime());
        }
    }

    private static void truncate(Path file, long size) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(size);
        }
    }

    private Path tempFileOf(Path file) {
        return file.resolveSibling("." + file.getFileName() + RegionRewriter.TEMP_SUFFIX);
    }

    private List<String> leftoverTempFiles() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(RegionRewriter.TEMP_SUFFIX)).toList();
        }
    }

    @Test
    void removingSomeChunksKeepsTheOthersByteForByte() throws IOException {
        RegionPos pos = new RegionPos(-1, 2);
        int[] compressions = {GZIP, ZLIB, NONE, LZ4};
        RegionFileBuilder builder = new RegionFileBuilder();
        int[] indexes = {0, 1, 2, 3, 40, 41, 500, 1023};
        for (int n = 0; n < indexes.length; n++) {
            int index = indexes[n];
            builder.put(index & 31, index >> 5, chunk(pos, index, 100L * index), compressions[n % compressions.length]);
            builder.setTimestamp(index, 1_600_000_000 + n * 7);
        }
        Path file = builder.write(dir, pos.x(), pos.z());
        Map<Integer, Stored> before = stored(file);
        long sizeBefore = Files.size(file);

        BitSet delete = set(1, 3, 41, 500, 777); // 777 isn't in the file
        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, delete, ALL);

        assertEquals(4, outcome.removed());
        assertEquals(4, outcome.kept());
        assertFalse(outcome.fileDeleted());
        long sizeAfter = Files.size(file);
        assertTrue(sizeAfter < sizeBefore, "the file should be compacted");
        assertEquals(sizeBefore - sizeAfter, outcome.bytesFreed());
        assertEquals(0, sizeAfter % SECTOR_BYTES);

        Map<Integer, Stored> after = stored(file);
        assertEquals(java.util.Set.of(0, 2, 40, 1023), after.keySet());
        for (int index : after.keySet()) {
            assertArrayEquals(before.get(index).sectors(), after.get(index).sectors(), "sectors of chunk " + index);
            assertEquals(before.get(index).timestamp(), after.get(index).timestamp(), "timestamp of chunk " + index);
            assertReadable(file, index, 100L * index);
        }
        // Compacted: chunks start right after the header and follow each other without gaps.
        long expectedSize = 2L * SECTOR_BYTES;
        for (Stored s : after.values()) {
            expectedSize += s.sectors().length;
        }
        assertEquals(expectedSize, sizeAfter);
        try (RegionFile region = RegionFile.open(file)) {
            for (int i : new int[] {1, 3, 41, 500}) {
                assertFalse(region.hasChunk(i));
                assertEquals(0, region.timestamp(i), "removed chunks have no timestamp");
            }
        }
        assertTrue(leftoverTempFiles().isEmpty());
    }

    @Test
    void removingEveryChunkDeletesTheFile() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(5, 5, chunk(pos, 165, 1), ZLIB)
                .write(dir, 0, 0);
        long size = Files.size(file);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(0, 165, 900), ALL);

        assertEquals(new RegionRewriter.Outcome(2, 0, true, size, 0), outcome);
        assertFalse(Files.exists(file));
        assertTrue(leftoverTempFiles().isEmpty());
    }

    @Test
    void nothingToRemoveLeavesTheFileAlone() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder().put(0, 0, chunk(pos, 0, 1), ZLIB).write(dir, 0, 0);
        byte[] before = Files.readAllBytes(file);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(1, 2, 3), ALL);

        assertEquals(new RegionRewriter.Outcome(0, 1, false, 0, 0), outcome);
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void missingFileIsANoOp() throws IOException {
        Path file = dir.resolve("r.3.4.mca");
        assertNull(RegionRewriter.check(file, set(0), ALL));
        assertEquals(RegionRewriter.Outcome.NOTHING, RegionRewriter.apply(file, set(0, 1), ALL));
        assertFalse(Files.exists(file));
    }

    @Test
    void emptyFileIsANoOp() throws IOException {
        Path file = dir.resolve("r.0.0.mca");
        Files.write(file, new byte[0]);
        assertNull(RegionRewriter.check(file, set(0), ALL));
        assertEquals(RegionRewriter.Outcome.NOTHING, RegionRewriter.apply(file, set(0), ALL));
        assertTrue(Files.exists(file));
        assertEquals(0, Files.size(file));
    }

    @Test
    void notARegionFileNameIsRejected() {
        Path linear = dir.resolve("r.0.0.linear");
        assertThrows(IllegalArgumentException.class, () -> RegionRewriter.apply(linear, set(0), ALL));
    }

    @Test
    void applyingTheSameSetTwiceDoesNothingTheSecondTime() throws IOException {
        RegionPos pos = new RegionPos(1, -1);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 10), ZLIB)
                .put(1, 0, chunk(pos, 1, 20), ZLIB)
                .put(2, 0, chunk(pos, 2, 30), ZLIB)
                .write(dir, pos.x(), pos.z());
        BitSet delete = set(1);

        RegionRewriter.Outcome first = RegionRewriter.apply(file, delete, ALL);
        assertEquals(1, first.removed());
        byte[] afterFirst = Files.readAllBytes(file);

        RegionRewriter.Outcome second = RegionRewriter.apply(file, delete, ALL);
        assertEquals(new RegionRewriter.Outcome(0, 2, false, 0, 0), second);
        assertArrayEquals(afterFirst, Files.readAllBytes(file));
        assertReadable(file, 0, 10);
        assertReadable(file, 2, 30);
    }

    @Test
    void externalFileOfRemovedChunkIsDeletedAndKeptOneStays() throws IOException {
        RegionPos pos = new RegionPos(-1, -1);
        int removedIndex = 3 + 2 * 32;
        int keptIndex = 4 + 2 * 32;
        Path file = new RegionFileBuilder()
                .putExternal(3, 2, chunk(pos, removedIndex, 5), ZLIB)
                .putExternal(4, 2, chunk(pos, keptIndex, 99_999), ZLIB)
                .put(0, 0, chunk(pos, 0, 7), ZLIB)
                .write(dir, pos.x(), pos.z());
        Path removedMcc = dir.resolve("c." + pos.chunkX(removedIndex) + "." + pos.chunkZ(removedIndex) + ".mcc");
        Path keptMcc = dir.resolve("c." + pos.chunkX(keptIndex) + "." + pos.chunkZ(keptIndex) + ".mcc");
        assertEquals("c.-29.-30.mcc", removedMcc.getFileName().toString());
        assertTrue(Files.exists(removedMcc));
        assertTrue(Files.exists(keptMcc));
        long mccSize = Files.size(removedMcc);
        long sizeBefore = Files.size(file);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(removedIndex), ALL);

        assertEquals(1, outcome.removed());
        assertEquals(2, outcome.kept());
        assertEquals(sizeBefore - Files.size(file) + mccSize, outcome.bytesFreed());
        assertFalse(Files.exists(removedMcc));
        assertTrue(Files.exists(keptMcc));
        assertReadable(file, keptIndex, 99_999);
        assertReadable(file, 0, 7);
    }

    @Test
    void externalFileIsDeletedEvenWhenTheHeaderNoLongerListsTheChunk() throws IOException {
        // A rewrite that stopped after the move but before the .mcc was deleted.
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder().put(0, 0, chunk(pos, 0, 7), ZLIB).write(dir, 0, 0);
        Path mcc = dir.resolve("c.5.0.mcc");
        Files.write(mcc, new byte[123]);
        byte[] before = Files.readAllBytes(file);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(5), ALL);

        assertFalse(Files.exists(mcc));
        assertEquals(new RegionRewriter.Outcome(0, 1, false, 123, 0), outcome);
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void externalFileIsDeletedWhenTheRegionFileIsAlreadyGone() throws IOException {
        Path file = dir.resolve("r.0.0.mca");
        Path mcc = dir.resolve("c.1.0.mcc");
        Files.write(mcc, new byte[50]);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(1), ALL);

        assertFalse(Files.exists(mcc));
        assertEquals(new RegionRewriter.Outcome(0, 0, false, 50, 0), outcome);
    }

    @Test
    void truncatedHeaderIsReportedAndNotTouched() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder().put(0, 0, chunk(pos, 0, 1), ZLIB).write(dir, 0, 0);
        truncate(file, 5000);
        byte[] before = Files.readAllBytes(file);

        String problem = RegionRewriter.check(file, set(0), ALL);
        assertNotNull(problem);
        assertTrue(problem.contains("header is cut off"), problem);

        IOException e = assertThrows(IOException.class, () -> RegionRewriter.apply(file, set(0), ALL));
        assertTrue(e.getMessage().contains("header is cut off"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertTrue(leftoverTempFiles().isEmpty());
    }

    /** Builds a file with chunks 0, 1 and 2, then breaks the location of chunk 2. */
    private Path withBrokenLocation(int offset, int sectors) throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        return new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(1, 0, chunk(pos, 1, 1), ZLIB)
                .put(2, 0, chunk(pos, 2, 1), ZLIB)
                .setLocation(2, offset, sectors)
                .write(dir, 0, 0);
    }

    private void assertBrokenKeptLocation(Path file) throws IOException {
        byte[] before = Files.readAllBytes(file);
        BitSet delete = set(0); // chunk 2 (broken) is kept

        String problem = RegionRewriter.check(file, delete, ALL);
        assertNotNull(problem);
        assertTrue(problem.contains("chunk slot 2 has a broken location"), problem);

        IOException e = assertThrows(IOException.class, () -> RegionRewriter.apply(file, delete, ALL));
        assertTrue(e.getMessage().contains("broken location"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertTrue(leftoverTempFiles().isEmpty());
    }

    @Test
    void keptChunkPointingIntoTheHeaderIsReported() throws IOException {
        assertBrokenKeptLocation(withBrokenLocation(1, 1));
    }

    @Test
    void keptChunkWithZeroSectorsIsReported() throws IOException {
        assertBrokenKeptLocation(withBrokenLocation(2, 0));
    }

    @Test
    void keptChunkPastTheEndOfTheFileIsReported() throws IOException {
        assertBrokenKeptLocation(withBrokenLocation(500, 1));
    }

    @Test
    void keptChunkStartingExactlyAtTheEndOfTheFileIsReported() throws IOException {
        Path file = withBrokenLocation(2, 1);
        long sectors = Files.size(file) / SECTOR_BYTES;
        Path again = withBrokenLocation((int) sectors, 1);
        assertBrokenKeptLocation(again);
    }

    @Test
    void brokenLocationOfARemovedChunkIsFine() throws IOException {
        Path file = withBrokenLocation(500, 1);
        BitSet delete = set(2);
        assertNull(RegionRewriter.check(file, delete, ALL));

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, delete, ALL);

        assertEquals(1, outcome.removed());
        assertEquals(2, outcome.kept());
        assertReadable(file, 0, 1);
        assertReadable(file, 1, 1);
    }

    @Test
    void unpaddedLastSectorIsPaddedWithZeros() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        byte[] small = TestChunks.modernSpec(1, 0, 4242, FULL, DATA_VERSION_1_21_1).sections(0).toBytes();
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(1, 0, small, NONE)
                .write(dir, 0, 0);
        Map<Integer, Stored> before = stored(file);
        int lastStart;
        try (RegionFile region = RegionFile.open(file)) {
            assertEquals(1, region.sectorCount(1));
            lastStart = region.sectorOffset(1) * SECTOR_BYTES;
        }
        // Cut the file right after chunk 1's data: its last sector is no longer complete.
        int payloadLength = ByteBuffer.wrap(Files.readAllBytes(file), lastStart, 4).getInt();
        long cut = lastStart + 4L + payloadLength;
        assertTrue(cut % SECTOR_BYTES != 0);
        truncate(file, cut);
        assertReadable(file, 1, 4242);
        assertNull(RegionRewriter.check(file, set(0), ALL));

        RegionRewriter.apply(file, set(0), ALL);

        assertEquals(3L * SECTOR_BYTES, Files.size(file));
        assertArrayEquals(before.get(1).sectors(), stored(file).get(1).sectors());
        assertReadable(file, 1, 4242);
    }

    @Test
    void staleTempFileIsReplaced() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 11), ZLIB)
                .put(1, 0, chunk(pos, 1, 22), ZLIB)
                .write(dir, 0, 0);
        Path temp = tempFileOf(file);
        assertEquals(".r.0.0.mca.chunkdust-tmp", temp.getFileName().toString());
        Files.write(temp, new byte[] {1, 2, 3, 4, 5});

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(0), ALL);

        assertEquals(1, outcome.removed());
        assertFalse(Files.exists(temp));
        assertReadable(file, 1, 22);
        try (RegionFile region = RegionFile.open(file)) {
            assertEquals(1, region.chunkCount());
        }
    }

    @Test
    void staleTempFileIsRemovedEvenWhenNothingIsWritten() throws IOException {
        Path file = dir.resolve("r.0.0.mca");
        Path temp = tempFileOf(file);
        Files.write(temp, new byte[] {9});

        RegionRewriter.apply(file, set(0), ALL);

        assertFalse(Files.exists(temp));
    }

    // ---- savedUpTo ----

    private static final long SAVED_UP_TO = 1_750_000_000L;

    @Test
    void chunksSavedAfterSavedUpToAreKeptWithTheirExternalFile() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .putExternal(3, 0, chunk(pos, 3, 33), ZLIB)
                .put(4, 0, chunk(pos, 4, 44), ZLIB)
                .put(5, 0, chunk(pos, 5, 55), ZLIB)
                .putExternal(6, 0, chunk(pos, 6, 66), ZLIB)
                .setTimestamp(3, (int) SAVED_UP_TO + 1)
                .setTimestamp(4, (int) SAVED_UP_TO - 1)
                .setTimestamp(5, (int) SAVED_UP_TO)
                .setTimestamp(6, (int) SAVED_UP_TO - 10)
                .write(dir, 0, 0);
        Path newerMcc = dir.resolve("c.3.0.mcc");
        Path olderMcc = dir.resolve("c.6.0.mcc");
        Path absentMcc = dir.resolve("c.9.0.mcc");
        Files.write(absentMcc, new byte[10]);
        assertTrue(Files.exists(newerMcc));
        assertTrue(Files.exists(olderMcc));
        BitSet delete = set(3, 4, 5, 6, 9);
        assertNull(RegionRewriter.check(file, delete, SAVED_UP_TO));

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, delete, SAVED_UP_TO);

        assertEquals(3, outcome.removed(), "4, 5 (exactly at savedUpTo) and 6");
        assertEquals(2, outcome.kept());
        assertEquals(1, outcome.newer());
        assertFalse(outcome.fileDeleted());
        try (RegionFile region = RegionFile.open(file)) {
            assertTrue(region.hasChunk(0));
            assertTrue(region.hasChunk(3));
            assertFalse(region.hasChunk(4));
            assertFalse(region.hasChunk(5));
            assertFalse(region.hasChunk(6));
            assertEquals((int) SAVED_UP_TO + 1, region.timestamp(3));
        }
        assertTrue(Files.exists(newerMcc), "a kept newer chunk keeps its external file");
        assertFalse(Files.exists(olderMcc));
        assertFalse(Files.exists(absentMcc), "an absent chunk's external file still goes");
        assertReadable(file, 3, 33);
        assertReadable(file, 0, 1);
    }

    @Test
    void chunkExactlyAtSavedUpToIsRemoved() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(1, 0, chunk(pos, 1, 2), ZLIB)
                .setTimestamp(1, (int) SAVED_UP_TO)
                .write(dir, 0, 0);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(1), SAVED_UP_TO);

        assertEquals(new RegionRewriter.Outcome(1, 1, false, outcome.bytesFreed(), 0), outcome);
        assertTrue(outcome.bytesFreed() > 0);
        try (RegionFile region = RegionFile.open(file)) {
            assertFalse(region.hasChunk(1));
        }
    }

    @Test
    void onlyNewerChunksInTheSetLeaveTheFileUnchanged() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(1, 0, chunk(pos, 1, 2), ZLIB)
                .setTimestamp(0, (int) SAVED_UP_TO + 100)
                .setTimestamp(1, (int) SAVED_UP_TO + 100)
                .write(dir, 0, 0);
        byte[] before = Files.readAllBytes(file);

        RegionRewriter.Outcome outcome = RegionRewriter.apply(file, set(0, 1), SAVED_UP_TO);

        assertEquals(new RegionRewriter.Outcome(0, 2, false, 0, 2), outcome);
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void timestampWithTheHighBitSetIsUnsigned() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        int highBit = 0x8000_0001; // 2147483649 seconds, in 2038
        Path file = new RegionFileBuilder()
                .put(0, 0, chunk(pos, 0, 1), ZLIB)
                .put(1, 0, chunk(pos, 1, 2), ZLIB)
                .setTimestamp(1, highBit)
                .write(dir, 0, 0);
        byte[] before = Files.readAllBytes(file);

        // Read as a signed int the timestamp would be negative and look older than anything.
        RegionRewriter.Outcome kept = RegionRewriter.apply(file, set(1), 2_000_000_000L);
        assertEquals(0, kept.removed());
        assertEquals(1, kept.newer());
        assertArrayEquals(before, Files.readAllBytes(file));

        RegionRewriter.Outcome justBefore = RegionRewriter.apply(file, set(1), 2_147_483_648L);
        assertEquals(1, justBefore.newer());

        RegionRewriter.Outcome removed = RegionRewriter.apply(file, set(1), 2_147_483_649L);
        assertEquals(1, removed.removed());
        assertEquals(0, removed.newer());
        try (RegionFile region = RegionFile.open(file)) {
            assertFalse(region.hasChunk(1));
            assertTrue(region.hasChunk(0));
        }
    }

    @Test
    void newerChunkWithABrokenLocationCountsAsKept() throws IOException {
        Path file = withBrokenLocation(500, 1);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            ByteBuffer timestamp = ByteBuffer.allocate(4).putInt(0, (int) SAVED_UP_TO + 5);
            channel.write(timestamp, SECTOR_BYTES + 2 * 4L);
        }
        byte[] before = Files.readAllBytes(file);
        BitSet delete = set(0, 2);

        // Old enough: chunk 2 is removed, so its location doesn't matter.
        assertNull(RegionRewriter.check(file, delete, ALL));
        // Newer: chunk 2 stays, and a kept chunk can't point past the end of the file.
        String problem = RegionRewriter.check(file, delete, SAVED_UP_TO);
        assertNotNull(problem);
        assertTrue(problem.contains("chunk slot 2 has a broken location"), problem);

        IOException e = assertThrows(IOException.class, () -> RegionRewriter.apply(file, delete, SAVED_UP_TO));
        assertTrue(e.getMessage().contains("broken location"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertTrue(leftoverTempFiles().isEmpty());
    }

    @Test
    void directoryNamedLikeARegionFileIsRejected() throws IOException {
        Path file = dir.resolve("r.0.0.mca");
        Files.createDirectories(file);
        Path mcc = dir.resolve("c.0.0.mcc");
        Files.write(mcc, new byte[3]);

        assertNotNull(RegionRewriter.check(file, set(0), ALL));
        assertThrows(IOException.class, () -> RegionRewriter.apply(file, set(0), ALL));
        assertTrue(Files.isDirectory(file));
        assertTrue(Files.exists(mcc), "nothing is deleted when the region path is wrong");
    }
}
