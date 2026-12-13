package dev.zorve.chunkdust.region;

import static dev.zorve.chunkdust.testutil.RegionFileBuilder.GZIP;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.LZ4;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.NONE;
import static dev.zorve.chunkdust.testutil.RegionFileBuilder.ZLIB;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_16_5;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_21_1;
import static dev.zorve.chunkdust.testutil.TestChunks.FULL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.testutil.NbtWriter;
import dev.zorve.chunkdust.testutil.RegionFileBuilder;
import dev.zorve.chunkdust.testutil.TestChunks;
import dev.zorve.chunkdust.testutil.TestChunks.Field;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RegionFileTest {

    private static final int[] COMPRESSIONS = {GZIP, ZLIB, NONE, LZ4};

    @TempDir
    Path dir;

    private static ChunkReadResult read(Path file, int index, boolean blockEntities) throws IOException {
        try (RegionFile region = RegionFile.open(file)) {
            return region.readChunk(index, blockEntities);
        }
    }

    private static void assertUnreadable(ChunkReadResult result, String problemPart) {
        assertFalse(result.readable(), "expected unreadable, got " + result);
        assertNull(result.data());
        assertNotNull(result.problem());
        assertFalse(result.problem().isBlank());
        assertTrue(result.problem().toLowerCase(Locale.ROOT).contains(problemPart.toLowerCase(Locale.ROOT)),
                "problem '" + result.problem() + "' should mention '" + problemPart + "'");
    }

    private static void truncate(Path file, long size) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(size);
        }
    }

    private static byte[] randomBytes(long seed, int count) {
        byte[] bytes = new byte[count];
        new SplittableRandom(seed).nextBytes(bytes);
        return bytes;
    }

    /** A chunk small enough to fit one sector. */
    private static byte[] tiny(int chunkX, int chunkZ) {
        return TestChunks.modernSpec(chunkX, chunkZ, 1, FULL, DATA_VERSION_1_21_1).sections(0).toBytes();
    }

    @Test
    void lz4IsAvailableOnTheTestClasspath() {
        assertTrue(Lz4Support.AVAILABLE);
    }

    @Nested
    class RoundTrip {

        static Stream<Arguments> compressions() {
            return Arrays.stream(COMPRESSIONS).boxed().flatMap(c -> Stream.of(
                    Arguments.of(c, false), Arguments.of(c, true)));
        }

        @ParameterizedTest(name = "compression {0}, external {1}")
        @MethodSource("compressions")
        void modernAndLegacyChunks(int compression, boolean external) throws IOException {
            RegionFileBuilder builder = new RegionFileBuilder();
            byte[] modern = TestChunks.modern(-32 + 3, -64 + 4, 6000L, FULL, DATA_VERSION_1_21_1,
                    "minecraft:chest", "minecraft:furnace");
            byte[] legacy = TestChunks.legacy(-32 + 31, -64 + 31, 7L, "full", DATA_VERSION_1_16_5, "minecraft:sign");
            if (external) {
                builder.putExternal(3, 4, modern, compression).putExternal(31, 31, legacy, compression);
            } else {
                builder.put(3, 4, modern, compression).put(31, 31, legacy, compression);
            }
            Path file = builder.write(dir, -1, -2);

            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(new RegionPos(-1, -2), region.pos());
                assertEquals(2, region.chunkCount());
                int modernIndex = RegionPos.chunkIndex(-29, -60);
                assertEquals(3 + 4 * 32, modernIndex);

                for (boolean be : new boolean[] {false, true}) {
                    ChunkReadResult m = region.readChunk(modernIndex, be);
                    assertTrue(m.readable(), () -> "modern: " + m.problem());
                    assertNull(m.problem());
                    assertEquals(compression, m.compression());
                    assertEquals(external, m.external());
                    assertEquals(-29, m.data().xPos());
                    assertEquals(-60, m.data().zPos());
                    assertEquals(6000L, m.data().inhabitedTime());
                    assertEquals(DATA_VERSION_1_21_1, m.data().dataVersion());
                    assertFalse(m.data().legacyLayout());
                    assertEquals(be ? List.of("minecraft:chest", "minecraft:furnace") : List.of(),
                            m.data().blockEntityIds());

                    ChunkReadResult l = region.readChunk(1023, be);
                    assertTrue(l.readable(), () -> "legacy: " + l.problem());
                    assertEquals(compression, l.compression());
                    assertEquals(external, l.external());
                    assertEquals(-1, l.data().xPos());
                    assertEquals(-33, l.data().zPos());
                    assertEquals(7L, l.data().inhabitedTime());
                    assertTrue(l.data().legacyLayout());
                    assertEquals(be ? List.of("minecraft:sign") : List.of(), l.data().blockEntityIds());
                }
            }
        }

        @ParameterizedTest(name = "compression {0}")
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void hugeExternalChunk(int compression) throws IOException {
            byte[] huge = TestChunks.modernSpec(5, 6, 123_456L, FULL, DATA_VERSION_1_21_1, "minecraft:chest")
                    .large(2_500_000).toBytes();
            assertTrue(huge.length > 2_500_000);
            Path file = new RegionFileBuilder().putExternal(5, 6, huge, compression).write(dir, 0, 0);
            assertTrue(Files.size(dir.resolve("c.5.6.mcc")) > 255 * 4096, "external data must not fit a region");

            try (RegionFile region = RegionFile.open(file)) {
                int index = RegionPos.chunkIndex(5, 6);
                assertEquals(1, region.sectorCount(index));
                assertEquals(dir.resolve("c.5.6.mcc"), region.externalFile(index));
                for (boolean be : new boolean[] {false, true}) {
                    ChunkReadResult result = region.readChunk(index, be);
                    assertTrue(result.readable(), result::problem);
                    assertTrue(result.external());
                    assertEquals(123_456L, result.data().inhabitedTime());
                    assertEquals(be ? List.of("minecraft:chest") : List.of(), result.data().blockEntityIds());
                }
            }
        }

        @ParameterizedTest(name = "compression {0}")
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void bigChunkSpanningManySectors(int compression) throws IOException {
            byte[] big = TestChunks.modernSpec(1, 1, 99L, FULL, DATA_VERSION_1_21_1).large(600_000).toBytes();
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), compression)
                    .put(1, 1, big, compression)
                    .put(2, 1, TestChunks.simple(2, 1, 3), compression)
                    .write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                int index = RegionPos.chunkIndex(1, 1);
                assertTrue(region.sectorCount(index) > 100, "sectors: " + region.sectorCount(index));
                assertEquals(99L, region.readChunk(index, true).data().inhabitedTime());
                assertEquals(1L, region.readChunk(0, false).data().inhabitedTime());
                assertEquals(3L, region.readChunk(RegionPos.chunkIndex(2, 1), false).data().inhabitedTime());
            }
        }

        @Test
        void allCompressionsMixedInOneRegion() throws IOException {
            RegionFileBuilder builder = new RegionFileBuilder();
            for (int i = 0; i < 16; i++) {
                int compression = COMPRESSIONS[i % 4];
                byte[] nbt = TestChunks.simple(32 + i, 32, i * 100L);
                if (i >= 8) {
                    builder.putExternal(i, 0, nbt, compression);
                } else {
                    builder.put(i, 0, nbt, compression);
                }
            }
            Path file = builder.write(dir, 1, 1);
            try (RegionFile region = RegionFile.open(file)) {
                for (int i = 0; i < 16; i++) {
                    ChunkReadResult result = region.readChunk(i, false);
                    assertTrue(result.readable(), result::problem);
                    assertEquals(COMPRESSIONS[i % 4], result.compression());
                    assertEquals(i >= 8, result.external());
                    assertEquals(i * 100L, result.data().inhabitedTime());
                }
            }
        }

        @Test
        void chunkThatExactlyFillsItsSectors() throws IOException {
            // Payload = 4-byte length + type byte + data. Make it exactly 4096 bytes.
            int base = TestChunks.modernSpec(0, 0, 1, FULL, 3000).sections(0)
                    .extra("pad", NbtWriter.ofByteArray()).toBytes().length;
            int pad = 4096 - 5 - base;
            byte[] exact = TestChunks.modernSpec(0, 0, 1, FULL, 3000).sections(0)
                    .extra("pad", NbtWriter.ofByteArray(new byte[pad])).toBytes();
            assertEquals(4096 - 5, exact.length);
            byte[] oneMore = TestChunks.modernSpec(0, 0, 1, FULL, 3000).sections(0)
                    .extra("pad", NbtWriter.ofByteArray(new byte[pad + 1])).toBytes();

            Path file = new RegionFileBuilder().put(0, 0, exact, NONE).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(1, region.sectorCount(0));
                assertEquals(3 * 4096, region.fileSize());
                assertTrue(region.readChunk(0, true).readable());
            }

            // One byte more needs a second sector; claiming only one must be refused.
            Path tooLong = new RegionFileBuilder().put(0, 0, oneMore, NONE).setLocation(0, 2, 1)
                    .write(dir.resolve("b"), 0, 0);
            assertUnreadable(read(tooLong, 0, false), "longer than");
        }

        @Test
        void lastChunkWithoutSectorPaddingIsStillReadable() throws IOException {
            byte[] nbt = TestChunks.simple(0, 0, 42);
            byte[] data = RegionFileBuilder.compress(nbt, ZLIB);
            Path file = new RegionFileBuilder().put(0, 0, nbt, ZLIB).write(dir, 0, 0);
            truncate(file, 2 * 4096 + 5 + data.length);
            ChunkReadResult result = read(file, 0, false);
            assertTrue(result.readable(), result::problem);
            assertEquals(42, result.data().inhabitedTime());
        }

        @Test
        void wholeRegionWithAll1024Chunks() throws IOException {
            RegionFileBuilder builder = new RegionFileBuilder();
            for (int index = 0; index < 1024; index++) {
                int lx = index & 31;
                int lz = index >> 5;
                int cx = -64 + lx;
                int cz = 96 + lz;
                byte[] nbt = index % 3 == 0
                        ? TestChunks.legacySpec(cx, cz, index * 7L, "full", DATA_VERSION_1_16_5, "minecraft:chest")
                                .sections(1).toBytes()
                        : TestChunks.modernSpec(cx, cz, index * 7L, FULL, DATA_VERSION_1_21_1, "minecraft:chest")
                                .sections(1).toBytes();
                builder.put(lx, lz, nbt, COMPRESSIONS[index % 4]);
            }
            Path file = builder.write(dir, -2, 3);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(1024, region.chunkCount());
                assertFalse(region.headerTruncated());
                for (int index = 0; index < 1024; index++) {
                    assertTrue(region.hasChunk(index));
                    ChunkReadResult result = region.readChunk(index, index % 2 == 0);
                    int i = index;
                    assertTrue(result.readable(), () -> "index " + i + ": " + result.problem());
                    assertEquals(region.pos().chunkX(index), result.data().xPos());
                    assertEquals(region.pos().chunkZ(index), result.data().zPos());
                    assertEquals(index * 7L, result.data().inhabitedTime());
                    assertEquals(index % 3 == 0, result.data().legacyLayout());
                    assertEquals(index % 2 == 0 ? List.of("minecraft:chest") : List.of(),
                            result.data().blockEntityIds());
                }
            }
        }

        @Test
        void readingTheSameChunkTwiceGivesTheSameResult() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 5), GZIP).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(region.readChunk(0, true), region.readChunk(0, true));
            }
        }
    }

    @Nested
    class Header {

        @Test
        void metadata() throws IOException {
            Path file = new RegionFileBuilder()
                    .put(0, 0, tiny(0, 0), ZLIB)
                    .put(5, 2, tiny(5, 2), ZLIB)
                    .putExternal(31, 31, tiny(31, 31), ZLIB)
                    .setTimestamp(0, 1_234_567_890)
                    .setTimestamp(1023, -1)
                    .write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(file, region.path());
                assertEquals(Files.size(file), region.fileSize());
                assertFalse(region.isEmptyFile());
                assertFalse(region.headerTruncated());
                assertEquals(3, region.chunkCount());
                assertTrue(region.hasChunk(0));
                assertTrue(region.hasChunk(5 + 2 * 32));
                assertTrue(region.hasChunk(1023));
                assertFalse(region.hasChunk(1));
                assertFalse(region.hasChunk(1022));
                assertEquals(2, region.sectorOffset(0));
                assertEquals(1, region.sectorCount(0));
                assertEquals(3, region.sectorOffset(5 + 2 * 32));
                assertEquals(4, region.sectorOffset(1023));
                assertEquals(0, region.sectorOffset(1));
                assertEquals(0, region.sectorCount(1));
                assertEquals(1_234_567_890, region.timestamp(0));
                assertEquals(-1, region.timestamp(1023));
                assertEquals(RegionFileBuilder.DEFAULT_TIMESTAMP + 5 + 2 * 32, region.timestamp(5 + 2 * 32));
                assertEquals(0, region.timestamp(1));
                assertEquals(dir.resolve("c.31.31.mcc"), region.externalFile(1023));
            }
        }

        @Test
        void maximumLocationValuesAreReadUnsigned() throws IOException {
            Path file = new RegionFileBuilder().setLocation(7, 0xFFFFFF, 0xFF).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(0xFFFFFF, region.sectorOffset(7));
                assertEquals(255, region.sectorCount(7));
                assertTrue(region.hasChunk(7));
                assertUnreadable(region.readChunk(7, false), "past the end");
            }
        }

        @Test
        void externalFileUsesAbsoluteChunkCoordinates() throws IOException {
            Path file = new RegionFileBuilder().write(dir, -1, -1);
            try (RegionFile region = RegionFile.open(file)) {
                assertEquals(dir.resolve("c.-1.-1.mcc"), region.externalFile(1023));
                assertEquals(dir.resolve("c.-32.-32.mcc"), region.externalFile(0));
                assertEquals(dir.resolve("c.-1.-32.mcc"), region.externalFile(31));
            }
            Path other = new RegionFileBuilder().write(dir, 2, -3);
            try (RegionFile region = RegionFile.open(other)) {
                assertEquals(dir.resolve("c.64.-96.mcc"), region.externalFile(0));
                assertEquals(dir.resolve("c.95.-65.mcc"), region.externalFile(1023));
            }
        }

        @Test
        void negativeRegionReadsChunkMinusOneMinusOneAtIndex1023() throws IOException {
            Path file = new RegionFileBuilder().put(31, 31, TestChunks.simple(-1, -1, 77), GZIP).write(dir, -1, -1);
            assertEquals(1023, RegionPos.chunkIndex(-1, -1));
            ChunkReadResult result = read(file, 1023, false);
            assertTrue(result.readable(), result::problem);
            assertEquals(-1, result.data().xPos());
            assertEquals(77, result.data().inhabitedTime());
        }

        @Test
        void zeroByteFile() throws IOException {
            Path file = Files.write(dir.resolve("r.0.0.mca"), new byte[0]);
            try (RegionFile region = RegionFile.open(file)) {
                assertTrue(region.isEmptyFile());
                assertFalse(region.headerTruncated());
                assertEquals(0, region.chunkCount());
                assertEquals(0, region.fileSize());
                for (int i = 0; i < 1024; i++) {
                    assertFalse(region.hasChunk(i));
                }
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 100, 4095, 4096, 4100, 8191})
        void truncatedHeader(int size) throws IOException {
            Path full = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP)
                    .put(1, 0, TestChunks.simple(1, 0, 1), GZIP).write(dir, 0, 0);
            truncate(full, size);
            try (RegionFile region = RegionFile.open(full)) {
                assertTrue(region.headerTruncated());
                assertFalse(region.isEmptyFile());
                // Entries that were cut off read as absent; entries that survived point past the end.
                for (int i = 0; i < 1024; i++) {
                    if (region.hasChunk(i)) {
                        assertUnreadable(region.readChunk(i, false), "past the end");
                    }
                }
            }
        }

        @Test
        void headerOnlyFileHasNoChunks() throws IOException {
            Path file = new RegionFileBuilder().write(dir, 0, 0);
            assertEquals(8192, Files.size(file));
            try (RegionFile region = RegionFile.open(file)) {
                assertFalse(region.headerTruncated());
                assertFalse(region.isEmptyFile());
                assertEquals(0, region.chunkCount());
            }
        }

        @Test
        void trailingBytesAfterTheLastSectorAreIgnored() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 9), LZ4)
                    .trailingBytes(randomBytes(1, 777)).write(dir, 0, 0);
            ChunkReadResult result = read(file, 0, true);
            assertTrue(result.readable(), result::problem);
            assertEquals(9, result.data().inhabitedTime());
        }

        @Test
        void indexChecks() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertThrows(IllegalArgumentException.class, () -> region.readChunk(1, false));
                assertThrows(IllegalArgumentException.class, () -> region.readChunk(1023, true));
                for (int bad : new int[] {-1, 1024, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                    List<Executable> calls = List.of(
                            () -> region.readChunk(bad, false),
                            () -> region.hasChunk(bad),
                            () -> region.sectorOffset(bad),
                            () -> region.sectorCount(bad),
                            () -> region.timestamp(bad));
                    for (Executable call : calls) {
                        assertThrows(IndexOutOfBoundsException.class, call, "index " + bad);
                    }
                }
            }
        }

        @Test
        void openRejectsOtherFileNames() throws IOException {
            Path file = new RegionFileBuilder().write(dir, 0, 0);
            Path renamed = Files.copy(file, dir.resolve("r.0.0.mca.bak"));
            assertThrows(IllegalArgumentException.class, () -> RegionFile.open(renamed));
            Path linear = Files.copy(file, dir.resolve("r.0.0.linear"));
            assertThrows(IllegalArgumentException.class, () -> RegionFile.open(linear));
        }

        @Test
        void openMissingFile() {
            assertThrows(NoSuchFileException.class, () -> RegionFile.open(dir.resolve("r.9.9.mca")));
        }

        @Test
        void readAfterCloseIsAnIoError() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP).write(dir, 0, 0);
            RegionFile region = RegionFile.open(file);
            region.close();
            assertThrows(IOException.class, () -> region.readChunk(0, false));
            assertDoesNotThrow(region::close);
        }
    }

    @Nested
    class Unreadable {

        private ChunkReadResult readOnly(RegionFileBuilder builder, int index) throws IOException {
            return read(builder.write(dir, 0, 0), index, false);
        }

        @Test
        void offsetPointsIntoTheHeader() throws IOException {
            assertUnreadable(readOnly(new RegionFileBuilder().setLocation(0, 0, 1), 0), "header");
            assertUnreadable(readOnly(new RegionFileBuilder().setLocation(0, 1, 1), 0), "header");
            assertUnreadable(readOnly(new RegionFileBuilder().setLocation(0, 1, 5), 0), "header");
        }

        @Test
        void zeroSectors() throws IOException {
            RegionFileBuilder builder = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP)
                    .setLocation(0, 2, 0);
            ChunkReadResult result = readOnly(builder, 0);
            assertUnreadable(result, "zero sectors");
            assertEquals(-1, result.compression());
        }

        @Test
        void offsetPastEndOfFile() throws IOException {
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP)
                    .setLocation(1, 50, 1), 1), "past the end");
        }

        @Test
        void chunkStartsInTheLastFourBytesOfTheFile() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP).write(dir, 0, 0);
            truncate(file, 2 * 4096 + 3);
            assertUnreadable(read(file, 0, false), "past the end");
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
        void lengthZeroOrNegative(int length) throws IOException {
            byte[] payload = ByteBuffer.allocate(4096).putInt(length).put((byte) GZIP).array();
            ChunkReadResult result = readOnly(new RegionFileBuilder().putRaw(0, 0, payload), 0);
            assertUnreadable(result, "no data");
            assertEquals(GZIP, result.compression());
        }

        @Test
        void lengthOneMeansNoDataAfterTheTypeByte() throws IOException {
            byte[] payload = ByteBuffer.allocate(5).putInt(1).put((byte) ZLIB).array();
            assertUnreadable(readOnly(new RegionFileBuilder().putRaw(0, 0, payload), 0), "corrupt");
        }

        @ParameterizedTest
        @ValueSource(ints = {4093, 4094, 10_000, Integer.MAX_VALUE})
        void lengthLongerThanItsSectors(int length) throws IOException {
            byte[] payload = ByteBuffer.allocate(4096).putInt(length).put((byte) NONE).array();
            assertUnreadable(readOnly(new RegionFileBuilder().putRaw(0, 0, payload), 0), "longer than");
        }

        @Test
        void dataRunsPastTheEndOfTheFile() throws IOException {
            byte[] big = TestChunks.modernSpec(0, 0, 1, FULL, 3000).large(20_000).toBytes();
            Path file = new RegionFileBuilder().put(0, 0, big, NONE).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertTrue(region.sectorCount(0) >= 5);
            }
            truncate(file, 3 * 4096);
            assertUnreadable(read(file, 0, false), "past the end");
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 5, 6, 99, 126, 127})
        void unsupportedCompressionIds(int id) throws IOException {
            byte[] data = RegionFileBuilder.compress(TestChunks.simple(0, 0, 1), ZLIB);
            ChunkReadResult result = readOnly(new RegionFileBuilder()
                    .putRaw(0, 0, RegionFileBuilder.payload(id, data)), 0);
            assertUnreadable(result, "unsupported compression type " + id);
            assertEquals(id, result.compression());
            assertFalse(result.external());
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 5, 99, 127})
        void unsupportedCompressionIdsInExternalChunks(int id) throws IOException {
            byte[] data = RegionFileBuilder.compress(TestChunks.simple(0, 0, 1), NONE);
            ChunkReadResult result = readOnly(new RegionFileBuilder().putExternalRaw(0, 0, id | 128, data), 0);
            assertUnreadable(result, "unsupported compression type " + id);
            assertEquals(id, result.compression());
            assertTrue(result.external());
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void missingExternalFile(int compression) throws IOException {
            ChunkReadResult result = readOnly(new RegionFileBuilder()
                    .putExternalRaw(4, 0, compression | 128, null), 4);
            assertUnreadable(result, "missing");
            assertTrue(result.problem().contains("c.4.0.mcc"), result.problem());
            assertTrue(result.external());
            assertEquals(compression, result.compression());
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, LZ4})
        void garbageCompressedBytes(int compression) throws IOException {
            for (long seed = 0; seed < 20; seed++) {
                byte[] garbage = randomBytes(seed, 300);
                // Make sure zlib/gzip/lz4 headers are wrong, so it can't accidentally be valid.
                garbage[0] = (byte) 0xFF;
                RegionFileBuilder builder = new RegionFileBuilder()
                        .putRaw(0, 0, RegionFileBuilder.payload(compression, garbage))
                        .putExternalRaw(1, 0, compression | 128, garbage);
                Path file = builder.write(dir.resolve("s" + seed), 0, 0);
                ChunkReadResult inRegion = read(file, 0, false);
                assertUnreadable(inRegion, "corrupt");
                assertEquals(compression, inRegion.compression());
                ChunkReadResult external = read(file, 1, false);
                assertUnreadable(external, "corrupt");
                assertTrue(external.external());
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void cutOffCompressedStream(int compression) throws IOException {
            byte[] data = RegionFileBuilder.compress(TestChunks.modernSpec(0, 0, 1, FULL, 3000)
                    .order(TestChunks.Order.FIELDS_LAST).toBytes(), compression);
            byte[] half = Arrays.copyOf(data, data.length / 2);
            Path file = new RegionFileBuilder()
                    .putRaw(0, 0, RegionFileBuilder.payload(compression, half))
                    .putExternalRaw(1, 0, compression | 128, half)
                    .write(dir, 0, 0);
            assertUnreadable(read(file, 0, false), "corrupt");
            assertUnreadable(read(file, 1, false), "corrupt");
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void emptyExternalFile(int compression) throws IOException {
            ChunkReadResult result = readOnly(new RegionFileBuilder()
                    .putExternalRaw(0, 0, compression | 128, new byte[0]), 0);
            assertUnreadable(result, "corrupt");
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void validCompressionButGarbageNbt(int compression) throws IOException {
            byte[] garbage = randomBytes(7, 500);
            garbage[0] = 99; // unknown root tag type
            Path file = new RegionFileBuilder().put(0, 0, garbage, compression).putExternal(1, 0, garbage, compression)
                    .write(dir, 0, 0);
            assertUnreadable(read(file, 0, false), "corrupt");
            assertUnreadable(read(file, 1, true), "corrupt");
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void rootNotACompound(int compression) throws IOException {
            byte[] nbt = NbtWriter.toBytes("", NbtWriter.compoundList(NbtWriter.compound().putInt("xPos", 0)));
            ChunkReadResult result = readOnly(new RegionFileBuilder().put(0, 0, nbt, compression), 0);
            assertUnreadable(result, "compound");
        }

        @Test
        void missingInhabitedTime() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 1, FULL, 3000).omit(Field.INHABITED_TIME).toBytes();
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, nbt, GZIP), 0), "InhabitedTime");
            byte[] legacy = TestChunks.legacySpec(0, 0, 1, "full", 2586).omit(Field.INHABITED_TIME).toBytes();
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, legacy, GZIP), 0), "InhabitedTime");
            byte[] wrongType = TestChunks.modernSpec(0, 0, 1, FULL, 3000).inhabitedTimeAs(NbtWriter.DOUBLE).toBytes();
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, wrongType, GZIP), 0), "InhabitedTime");
        }

        @Test
        void missingPosition() throws IOException {
            byte[] noX = TestChunks.modernSpec(0, 0, 1, FULL, 3000).omit(Field.X_POS).toBytes();
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, noX, ZLIB), 0), "xPos");
            byte[] noZ = TestChunks.legacySpec(0, 0, 1, "full", 2586).omit(Field.Z_POS).toBytes();
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, noZ, ZLIB), 0), "zPos");
        }

        @Test
        void positionMismatch() throws IOException {
            byte[] nbt = TestChunks.simple(5, 5, 1);
            ChunkReadResult result = readOnly(new RegionFileBuilder().put(0, 0, nbt, ZLIB), 0);
            assertUnreadable(result, "5,5");
            assertTrue(result.problem().contains("0,0"), result.problem());
        }

        @Test
        void chunkFromAnotherRegionAtTheSameLocalSpot() throws IOException {
            // Same local index (0,0) but region 1,0: the local coords match, the absolute ones don't.
            byte[] nbt = TestChunks.simple(32, 0, 1);
            assertUnreadable(readOnly(new RegionFileBuilder().put(0, 0, nbt, ZLIB), 0), "32,0");
        }

        @Test
        void twoLocationsSharingTheSameSectors() throws IOException {
            RegionFileBuilder builder = new RegionFileBuilder().put(0, 0, tiny(0, 0), ZLIB)
                    .setLocation(1, 2, 1);
            Path file = builder.write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                assertTrue(region.readChunk(0, false).readable());
                assertUnreadable(region.readChunk(1, false), "but is stored at 1,0");
            }
        }

        @Test
        void noUnreadablePathThrows() throws IOException {
            // Many broken chunks in one region: every read returns a result, nothing throws.
            RegionFileBuilder builder = new RegionFileBuilder();
            List<Integer> broken = new ArrayList<>();
            int i = 0;
            builder.setLocation(i, 0, 1);
            broken.add(i++);
            builder.setLocation(i, 2, 0);
            broken.add(i++);
            builder.setLocation(i, 4000, 2);
            broken.add(i++);
            builder.putRaw(i & 31, i >> 5, ByteBuffer.allocate(8).putInt(0).put((byte) 2).array());
            broken.add(i++);
            builder.putRaw(i & 31, i >> 5, ByteBuffer.allocate(8).putInt(9000).put((byte) 2).array());
            broken.add(i++);
            builder.putRaw(i & 31, i >> 5, RegionFileBuilder.payload(127, new byte[10]));
            broken.add(i++);
            builder.putExternalRaw(i & 31, i >> 5, 2 | 128, null);
            broken.add(i++);
            builder.putRaw(i & 31, i >> 5, RegionFileBuilder.payload(GZIP, randomBytes(3, 50)));
            broken.add(i++);
            builder.put(i & 31, i >> 5, randomBytes(4, 50), LZ4);
            broken.add(i++);
            builder.put(i & 31, i >> 5, TestChunks.simple(500, 500, 1), NONE);
            broken.add(i++);
            Path file = builder.write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                for (int index : broken) {
                    ChunkReadResult result = assertDoesNotThrow(() -> region.readChunk(index, true));
                    assertAll(() -> assertFalse(result.readable(), "index " + index),
                            () -> assertNotNull(result.problem(), "index " + index));
                }
            }
        }
    }

    @Nested
    class FileHandles {

        /**
         * After any read, the .mcc file must be closed again. On Windows a file that is still open can't be
         * replaced with an atomic move (AccessDeniedException), which is exactly what the rewriter will do.
         * A plain delete is no good as a check: Java opens files with share-delete there, so it succeeds.
         * On other systems replacing an open file always works, so these tests only catch leaks on Windows.
         */
        private void assertMccCanBeReplaced(int compression, byte[] mccContent) throws IOException {
            Path regionDir = Files.createTempDirectory(dir, "r");
            Path file = new RegionFileBuilder().putExternalRaw(0, 0, compression | 128, mccContent)
                    .write(regionDir, 0, 0);
            Path mcc = regionDir.resolve("c.0.0.mcc");
            try (RegionFile region = RegionFile.open(file)) {
                region.readChunk(0, false);
                assertReplaceable(mcc);
            }
        }

        private static void assertReplaceable(Path target) throws IOException {
            Path temp = Files.write(target.resolveSibling(target.getFileName() + ".tmp"), new byte[] {1});
            assertDoesNotThrow(() -> Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING), target.getFileName() + " is still open");
        }

        @ParameterizedTest
        @ValueSource(ints = {GZIP, ZLIB, NONE, LZ4})
        void readableExternalChunkIsClosed(int compression) throws IOException {
            assertMccCanBeReplaced(compression, RegionFileBuilder.compress(TestChunks.simple(0, 0, 1), compression));
        }

        @ParameterizedTest
        @ValueSource(ints = {ZLIB, NONE, LZ4, 99})
        void brokenExternalChunkIsClosed(int compression) throws IOException {
            assertMccCanBeReplaced(compression, randomBytes(9, 100));
            assertMccCanBeReplaced(compression, new byte[0]);
        }

        @Test
        void brokenExternalGzipChunkIsClosed() throws IOException {
            assertMccCanBeReplaced(GZIP, randomBytes(9, 100));
            assertMccCanBeReplaced(GZIP, new byte[0]);
        }

        @Test
        void regionFileIsClosedByClose() throws IOException {
            Path file = new RegionFileBuilder().put(0, 0, TestChunks.simple(0, 0, 1), GZIP)
                    .putRaw(1, 0, RegionFileBuilder.payload(GZIP, randomBytes(1, 40))).write(dir, 0, 0);
            try (RegionFile region = RegionFile.open(file)) {
                region.readChunk(0, true);
                region.readChunk(1, true);
            }
            assertReplaceable(file);
        }
    }
}
