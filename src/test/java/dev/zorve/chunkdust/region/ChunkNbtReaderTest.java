package dev.zorve.chunkdust.region;

import static dev.zorve.chunkdust.testutil.NbtWriter.compound;
import static dev.zorve.chunkdust.testutil.NbtWriter.compoundList;
import static dev.zorve.chunkdust.testutil.NbtWriter.emptyList;
import static dev.zorve.chunkdust.testutil.NbtWriter.intList;
import static dev.zorve.chunkdust.testutil.NbtWriter.stringList;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_16_5;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_17_1;
import static dev.zorve.chunkdust.testutil.TestChunks.DATA_VERSION_1_21_1;
import static dev.zorve.chunkdust.testutil.TestChunks.FULL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.nbt.NbtFormatException;
import dev.zorve.chunkdust.testutil.NbtWriter;
import dev.zorve.chunkdust.testutil.TestChunks;
import dev.zorve.chunkdust.testutil.TestChunks.Field;
import dev.zorve.chunkdust.testutil.TestChunks.Order;
import dev.zorve.chunkdust.testutil.TestChunks.Spec;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ChunkNbtReaderTest {

    private static ChunkData read(byte[] nbt, boolean blockEntities) throws IOException {
        return ChunkNbtReader.read(new ByteArrayInputStream(nbt), blockEntities);
    }

    private static ChunkData read(Spec spec, boolean blockEntities) throws IOException {
        return read(spec.toBytes(), blockEntities);
    }

    /** Bytes that can't be parsed as the rest of a compound: an unknown tag type straight away. */
    private static final byte[] GARBAGE = {(byte) 0xEE, (byte) 0xFF, 0x13, 0x37, 0, 0, 0, 0};

    @Nested
    class Layouts {

        @Test
        void modernChunk() throws IOException {
            ChunkData data = read(TestChunks.modern(-3, 17, 6000L, FULL, DATA_VERSION_1_21_1), false);
            assertEquals(DATA_VERSION_1_21_1, data.dataVersion());
            assertTrue(data.hasPosition());
            assertEquals(-3, data.xPos());
            assertEquals(17, data.zPos());
            assertTrue(data.hasInhabitedTime());
            assertEquals(6000L, data.inhabitedTime());
            assertEquals(FULL, data.status());
            assertFalse(data.legacyLayout());
            assertTrue(data.isFullyGenerated());
            assertEquals(List.of(), data.blockEntityIds());
        }

        @Test
        void legacyChunk() throws IOException {
            ChunkData data = read(TestChunks.legacy(100, -200, 12_345L, "full", DATA_VERSION_1_16_5), false);
            assertEquals(DATA_VERSION_1_16_5, data.dataVersion());
            assertTrue(data.hasPosition());
            assertEquals(100, data.xPos());
            assertEquals(-200, data.zPos());
            assertEquals(12_345L, data.inhabitedTime());
            assertEquals("full", data.status());
            assertTrue(data.legacyLayout());
            assertTrue(data.isFullyGenerated());
        }

        @ParameterizedTest
        @EnumSource(Order.class)
        void everyFieldOrderGivesTheSameResult(Order order) throws IOException {
            for (boolean be : new boolean[] {false, true}) {
                ChunkData modern = read(TestChunks.modernSpec(7, 8, 999L, FULL, DATA_VERSION_1_21_1,
                        "minecraft:chest", "minecraft:sign").order(order), be);
                assertEquals(7, modern.xPos());
                assertEquals(8, modern.zPos());
                assertEquals(999L, modern.inhabitedTime());
                assertEquals(FULL, modern.status());
                assertEquals(DATA_VERSION_1_21_1, modern.dataVersion());
                assertEquals(be ? List.of("minecraft:chest", "minecraft:sign") : List.of(), modern.blockEntityIds());

                ChunkData legacy = read(TestChunks.legacySpec(7, 8, 999L, "full", DATA_VERSION_1_17_1,
                        "minecraft:furnace").order(order), be);
                assertEquals(7, legacy.xPos());
                assertEquals(8, legacy.zPos());
                assertEquals(999L, legacy.inhabitedTime());
                assertEquals("full", legacy.status());
                assertEquals(DATA_VERSION_1_17_1, legacy.dataVersion());
                assertTrue(legacy.legacyLayout());
                assertEquals(be ? List.of("minecraft:furnace") : List.of(), legacy.blockEntityIds());
            }
        }

        @Test
        void randomEntryOrdersGiveTheSameResult() throws IOException {
            String[] ids = {"minecraft:chest", "minecraft:barrel", "minecraft:hopper"};
            for (long seed = 0; seed < 60; seed++) {
                for (boolean be : new boolean[] {false, true}) {
                    ChunkData modern = read(TestChunks.modernSpec(-1, -1, seed, FULL, DATA_VERSION_1_21_1, ids)
                            .shuffle(seed), be);
                    assertEquals(-1, modern.xPos(), "seed " + seed);
                    assertEquals(-1, modern.zPos(), "seed " + seed);
                    assertEquals(seed, modern.inhabitedTime(), "seed " + seed);
                    assertEquals(FULL, modern.status(), "seed " + seed);
                    assertEquals(be ? List.of(ids) : List.of(), modern.blockEntityIds(), "seed " + seed);

                    ChunkData legacy = read(TestChunks.legacySpec(31, 0, seed, "full", DATA_VERSION_1_16_5, ids)
                            .shuffle(seed), be);
                    assertEquals(31, legacy.xPos(), "seed " + seed);
                    assertEquals(0, legacy.zPos(), "seed " + seed);
                    assertEquals(seed, legacy.inhabitedTime(), "seed " + seed);
                    assertEquals(DATA_VERSION_1_16_5, legacy.dataVersion(), "seed " + seed);
                    assertTrue(legacy.legacyLayout(), "seed " + seed);
                    assertEquals(be ? List.of(ids) : List.of(), legacy.blockEntityIds(), "seed " + seed);
                }
            }
        }

        @Test
        void fieldsAfterHugeListsAreStillFound() throws IOException {
            // ~3 MB of sections before the fields.
            Spec modern = TestChunks.modernSpec(1, 2, 3L, FULL, DATA_VERSION_1_21_1, "minecraft:chest")
                    .sections(24).large(3 * 1024 * 1024).order(Order.FIELDS_LAST);
            ChunkData data = read(modern, true);
            assertEquals(1, data.xPos());
            assertEquals(2, data.zPos());
            assertEquals(3L, data.inhabitedTime());
            assertEquals(List.of("minecraft:chest"), data.blockEntityIds());

            Spec legacy = TestChunks.legacySpec(1, 2, 3L, "full", DATA_VERSION_1_16_5, "minecraft:chest")
                    .sections(16).large(3 * 1024 * 1024).order(Order.FIELDS_LAST);
            data = read(legacy, true);
            assertEquals(3L, data.inhabitedTime());
            assertEquals(DATA_VERSION_1_16_5, data.dataVersion());
            assertEquals(List.of("minecraft:chest"), data.blockEntityIds());
        }

        @Test
        void dataVersionAfterLevelIsFound() throws IOException {
            // MIXED order puts DataVersion after Level for legacy chunks.
            ChunkData data = read(TestChunks.legacySpec(0, 0, 1L, "full", 1976).order(Order.MIXED), false);
            assertEquals(1976, data.dataVersion());
            assertTrue(data.legacyLayout());
        }

        @Test
        void dataVersionInsideLevelIsIgnored() throws IOException {
            byte[] nbt = TestChunks.legacySpec(0, 0, 1L, "full", 1976).omit(Field.DATA_VERSION)
                    .extra("DataVersion", NbtWriter.ofInt(4444)).toBytes();
            ChunkData data = read(nbt, false);
            assertEquals(-1, data.dataVersion());
        }

        @Test
        void legacyFieldsOutsideLevelStillCount() throws IOException {
            // Fields at the root next to a Level compound: whatever is found is used.
            byte[] nbt = NbtWriter.toBytes(compound()
                    .putInt("DataVersion", 1343)
                    .putCompound("Level", compound().putInt("xPos", 4).putInt("zPos", 5))
                    .putLong("InhabitedTime", 77));
            ChunkData data = read(nbt, false);
            assertTrue(data.legacyLayout());
            assertEquals(77, data.inhabitedTime());
            assertEquals(4, data.xPos());
        }

        @Test
        void levelThatIsNotACompoundIsSkipped() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 5L, FULL, DATA_VERSION_1_21_1)
                    .extra("Level", NbtWriter.ofString("not a compound")).toBytes();
            ChunkData data = read(nbt, false);
            assertFalse(data.legacyLayout());
            assertEquals(5L, data.inhabitedTime());
        }

        @Test
        void nestedLevelInsideLevelIsNotEntered() throws IOException {
            byte[] nbt = NbtWriter.toBytes(compound()
                    .putInt("DataVersion", 1343)
                    .putCompound("Level", compound()
                            .putCompound("Level", compound().putLong("InhabitedTime", 999))
                            .putInt("xPos", 1).putInt("zPos", 1).putLong("InhabitedTime", 5)
                            .putString("Status", "full")));
            ChunkData data = read(nbt, false);
            assertEquals(5, data.inhabitedTime());
        }

        @Test
        void fieldsInsideNestedCompoundsAreNotUsed() throws IOException {
            // A chunk whose only xPos/InhabitedTime live in nested data must not pick those up.
            byte[] nbt = NbtWriter.toBytes(compound()
                    .putInt("DataVersion", DATA_VERSION_1_21_1)
                    .putCompound("structures", compound().putInt("xPos", 9).putInt("zPos", 9)
                            .putLong("InhabitedTime", 1_000_000).putString("Status", "minecraft:full"))
                    .putList("block_entities", compoundList(compound().putString("id", "minecraft:chest")
                            .putLong("InhabitedTime", 5)))
                    .putList("sections", compoundList(compound().putInt("xPos", 3))));
            ChunkData data = read(nbt, true);
            assertFalse(data.hasPosition());
            assertFalse(data.hasInhabitedTime());
            assertNull(data.status());
        }
    }

    @Nested
    class Status {

        @ParameterizedTest
        @CsvSource(nullValues = "NULL", value = {
                "minecraft:full, full, true",
                "full, full, true",
                "minecraft:features, features, false",
                "features, features, false",
                "minecraft:empty, empty, false",
                "minecraft:structure_starts, structure_starts, false",
                "minecraft:light, light, false",
                "postprocessed, postprocessed, false",
                "NULL, NULL, true",
                "'', '', false",
                "minecraft:, '', false",
                "Full, Full, false",
                "minecraft:minecraft:full, minecraft:full, false"})
        void statusPathAndFullyGenerated(String status, String path, boolean full) throws IOException {
            ChunkData data = read(TestChunks.modernSpec(0, 0, 0, status, DATA_VERSION_1_21_1), false);
            assertEquals(status, data.status());
            assertEquals(path, data.statusPath());
            assertEquals(full, data.isFullyGenerated());
        }

        @Test
        void legacyStatusWithoutNamespace() throws IOException {
            ChunkData data = read(TestChunks.legacy(0, 0, 0, "carved", DATA_VERSION_1_16_5), false);
            assertEquals("carved", data.statusPath());
            assertFalse(data.isFullyGenerated());
        }

        @Test
        void lowercaseStatusFrom26point4IsRead() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 0, null, DATA_VERSION_1_21_1)
                    .extra("status", NbtWriter.ofString("minecraft:features")).toBytes();
            ChunkData data = read(nbt, false);
            assertEquals("features", data.statusPath());
            assertFalse(data.isFullyGenerated());
        }

        @Test
        void statusOfTheWrongTypeIsTreatedAsMissing() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 0, null, DATA_VERSION_1_21_1)
                    .extra("Status", NbtWriter.ofInt(5)).toBytes();
            ChunkData data = read(nbt, false);
            assertNull(data.status());
        }
    }

    @Nested
    class InhabitedTime {

        @ParameterizedTest
        @CsvSource({"1, 100", "1, -5", "2, 30000", "2, -1", "3, 2000000000", "3, -2000000000",
                "4, 5000000000", "4, 9223372036854775807", "4, 0"})
        void wholeNumberTypes(int tagType, long value) throws IOException {
            for (Spec spec : List.of(
                    TestChunks.modernSpec(0, 0, value, FULL, DATA_VERSION_1_21_1).inhabitedTimeAs(tagType),
                    TestChunks.legacySpec(0, 0, value, "full", DATA_VERSION_1_16_5).inhabitedTimeAs(tagType))) {
                ChunkData data = read(spec, false);
                assertTrue(data.hasInhabitedTime());
                assertEquals(value, data.inhabitedTime());
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {NbtWriter.FLOAT, NbtWriter.DOUBLE, NbtWriter.STRING})
        void otherTypesCountAsMissing(int tagType) throws IOException {
            ChunkData data = read(TestChunks.modernSpec(0, 0, 6000, FULL, DATA_VERSION_1_21_1)
                    .inhabitedTimeAs(tagType), false);
            assertFalse(data.hasInhabitedTime());
            assertEquals(0, data.inhabitedTime());
            // The rest is still read.
            assertTrue(data.hasPosition());
        }

        @Test
        void missing() throws IOException {
            ChunkData data = read(TestChunks.modernSpec(0, 0, 6000, FULL, DATA_VERSION_1_21_1)
                    .omit(Field.INHABITED_TIME), true);
            assertFalse(data.hasInhabitedTime());
        }

        @Test
        void duplicateKeyLastOneWinsUntilComplete() throws IOException {
            // With Status still missing, the second InhabitedTime is read and overwrites the first.
            byte[] nbt = NbtWriter.toBytes(compound()
                    .putInt("DataVersion", DATA_VERSION_1_21_1).putInt("xPos", 0).putInt("zPos", 0)
                    .putLong("InhabitedTime", 1).putLong("InhabitedTime", 2).putString("Status", FULL));
            assertEquals(2, read(nbt, false).inhabitedTime());
        }
    }

    @Nested
    class OtherFields {

        @Test
        void missingPositionOrDataVersion() throws IOException {
            ChunkData noX = read(TestChunks.modernSpec(1, 1, 1, FULL, 3000).omit(Field.X_POS), false);
            assertFalse(noX.hasPosition());
            ChunkData noZ = read(TestChunks.modernSpec(1, 1, 1, FULL, 3000).omit(Field.Z_POS), false);
            assertFalse(noZ.hasPosition());
            ChunkData noDv = read(TestChunks.modernSpec(1, 1, 1, FULL, 3000).omit(Field.DATA_VERSION), false);
            assertEquals(-1, noDv.dataVersion());
            assertTrue(noDv.hasPosition());
        }

        @Test
        void positionOfTheWrongTypeCountsAsMissing() throws IOException {
            byte[] nbt = TestChunks.modernSpec(1, 1, 1, FULL, 3000).omit(Field.X_POS)
                    .extra("xPos", NbtWriter.ofString("1")).toBytes();
            assertFalse(read(nbt, false).hasPosition());
        }

        @Test
        void positionAsOtherWholeNumberTypes() throws IOException {
            byte[] nbt = NbtWriter.toBytes(compound().putInt("DataVersion", 3000).putByte("xPos", -5)
                    .putShort("zPos", 300).putLong("InhabitedTime", 1).putString("Status", FULL));
            ChunkData data = read(nbt, false);
            assertEquals(-5, data.xPos());
            assertEquals(300, data.zPos());
        }

        @Test
        void extremeCoordinates() throws IOException {
            ChunkData data = read(TestChunks.modern(-1_875_000, 1_874_999, 1, FULL, DATA_VERSION_1_21_1), false);
            assertEquals(-1_875_000, data.xPos());
            assertEquals(1_874_999, data.zPos());
        }

        @Test
        void minimalChunk() throws IOException {
            byte[] nbt = NbtWriter.toBytes(compound().putInt("xPos", 0).putInt("zPos", 0).putLong("InhabitedTime", 0));
            ChunkData data = read(nbt, true);
            assertTrue(data.hasPosition());
            assertTrue(data.hasInhabitedTime());
            assertEquals(-1, data.dataVersion());
            assertNull(data.status());
            assertFalse(data.legacyLayout());
        }

        @Test
        void rootNameIsIgnored() throws IOException {
            byte[] nbt = NbtWriter.toBytes("some root name", compound().putInt("xPos", 3).putInt("zPos", 4)
                    .putLong("InhabitedTime", 5));
            ChunkData data = read(nbt, false);
            assertEquals(3, data.xPos());
        }

        @Test
        void blockEntityIdListIsImmutable() throws IOException {
            ChunkData data = read(TestChunks.modern(0, 0, 0, FULL, 3000, "minecraft:chest"), true);
            assertThrows(UnsupportedOperationException.class, () -> data.blockEntityIds().add("x"));
        }
    }

    @Nested
    class BlockEntities {

        private static final String[] IDS = {"minecraft:chest", "minecraft:barrel", "minecraft:shulker_box",
                "minecraft:sign", "minecraft:chest"};

        @Test
        void collectedOnlyWhenAsked() throws IOException {
            assertEquals(List.of(), read(TestChunks.modern(0, 0, 0, FULL, 3000, IDS), false).blockEntityIds());
            assertEquals(List.of(), read(TestChunks.legacy(0, 0, 0, "full", 2586, IDS), false).blockEntityIds());
        }

        @Test
        void modernIdsInOrderWithDuplicatesAndWithoutNestedItemIds() throws IOException {
            ChunkData data = read(TestChunks.modern(0, 0, 0, FULL, 3000, IDS), true);
            assertEquals(Arrays.asList(IDS), data.blockEntityIds());
        }

        @Test
        void legacyIdsFromTileEntities() throws IOException {
            ChunkData data = read(TestChunks.legacy(0, 0, 0, "full", 2586, IDS), true);
            assertEquals(Arrays.asList(IDS), data.blockEntityIds());
        }

        @Test
        void emptyListsBothElementTypes() throws IOException {
            assertEquals(List.of(), read(TestChunks.modern(0, 0, 0, FULL, 3000), true).blockEntityIds());
            assertEquals(List.of(), read(TestChunks.modernSpec(0, 0, 0, FULL, 3000)
                    .emptyBlockEntitiesAsCompoundList(), true).blockEntityIds());
            assertEquals(List.of(), read(TestChunks.legacy(0, 0, 0, "full", 2586), true).blockEntityIds());
            assertEquals(List.of(), read(TestChunks.legacySpec(0, 0, 0, "full", 2586)
                    .emptyBlockEntitiesAsCompoundList(), true).blockEntityIds());
        }

        @Test
        void missingListStillGivesTheOtherFields() throws IOException {
            ChunkData data = read(TestChunks.modernSpec(4, 5, 6, FULL, 3000).omit(Field.BLOCK_ENTITIES), true);
            assertEquals(List.of(), data.blockEntityIds());
            assertEquals(6, data.inhabitedTime());
            assertEquals(5, data.zPos());
        }

        @Test
        void listInTheWrongPlaceForTheLayoutIsIgnored() throws IOException {
            // Modern chunk with a TileEntities list at the root: not block entities for this layout.
            byte[] modern = TestChunks.modernSpec(0, 0, 0, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .extra("TileEntities", compoundList(compound().putString("id", "minecraft:chest"))).toBytes();
            assertEquals(List.of(), read(modern, true).blockEntityIds());

            // Legacy chunk with block_entities inside Level: also ignored.
            byte[] legacy = TestChunks.legacySpec(0, 0, 0, "full", 2586).omit(Field.BLOCK_ENTITIES)
                    .extra("block_entities", compoundList(compound().putString("id", "minecraft:chest"))).toBytes();
            assertEquals(List.of(), read(legacy, true).blockEntityIds());
        }

        @Test
        void oddEntriesAreSkipped() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 0, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .extra("block_entities", compoundList(
                            compound().putInt("id", 5),                                  // id not a string
                            compound(),                                                  // no id
                            compound().putString("ID", "minecraft:wrong_case"),
                            compound().putCompound("nested", compound().putString("id", "minecraft:nested")),
                            compound().putString("id", ""),
                            compound().putString("id", "minecraft:chest").putString("id", "minecraft:twice")))
                    .toBytes();
            assertEquals(List.of("", "minecraft:chest", "minecraft:twice"), read(nbt, true).blockEntityIds());
        }

        @Test
        void listOfNonCompoundsGivesNoIds() throws IOException {
            for (NbtWriter.ListTag list : List.of(stringList("minecraft:chest"), intList(1, 2, 3),
                    NbtWriter.listOfLists(compoundList(compound().putString("id", "minecraft:chest"))))) {
                byte[] nbt = TestChunks.modernSpec(0, 0, 7, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                        .extra("block_entities", list).toBytes();
                ChunkData data = read(nbt, true);
                assertEquals(List.of(), data.blockEntityIds());
                assertEquals(7, data.inhabitedTime());
            }
        }

        @Test
        void blockEntitiesThatAreNotAListAreSkipped() throws IOException {
            byte[] nbt = TestChunks.modernSpec(0, 0, 7, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .extra("block_entities", compound().putString("id", "minecraft:chest")).toBytes();
            ChunkData data = read(nbt, true);
            assertEquals(List.of(), data.blockEntityIds());
            assertEquals(7, data.inhabitedTime());
        }

        @Test
        void manyBlockEntities() throws IOException {
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < 2000; i++) {
                ids.add("minecraft:block_" + i);
            }
            ChunkData data = read(TestChunks.modern(0, 0, 0, FULL, 3000, ids.toArray(String[]::new)), true);
            assertEquals(ids, data.blockEntityIds());
        }

        @Test
        void corruptEntryInsideTheListFails() {
            byte[] nbt = TestChunks.modernSpec(0, 0, 0, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .extra("block_entities", compoundList(compound().put("bad", NbtWriter.raw(77, new byte[0]))))
                    .toBytes();
            assertThrows(NbtFormatException.class, () -> read(nbt, true));
        }
    }

    @Nested
    class EarlyStop {

        @Test
        void garbageAfterTheLastNeededFieldIsNeverRead() throws IOException {
            ChunkData modern = read(TestChunks.modernSpec(2, 3, 4, FULL, 3000).garbageAfterFields(GARBAGE), false);
            assertEquals(4, modern.inhabitedTime());
            assertEquals(3, modern.zPos());

            ChunkData legacy = read(TestChunks.legacySpec(2, 3, 4, "full", 2586).garbageAfterFields(GARBAGE), false);
            assertEquals(4, legacy.inhabitedTime());
            assertEquals(2586, legacy.dataVersion());
            assertTrue(legacy.legacyLayout());
        }

        @Test
        void garbageAfterBlockEntitiesIsNeverReadEitherWhenTheyAreAsked() throws IOException {
            ChunkData data = read(TestChunks.modernSpec(2, 3, 4, FULL, 3000, "minecraft:chest")
                    .garbageAfterFields(GARBAGE), true);
            assertEquals(List.of("minecraft:chest"), data.blockEntityIds());
        }

        @Test
        void streamThatEndsRightAfterTheFieldsIsFine() throws IOException {
            ChunkData data = read(TestChunks.modernSpec(2, 3, 4, FULL, 3000).garbageAfterFields(new byte[0]), false);
            assertEquals(4, data.inhabitedTime());
        }

        @Test
        void withBlockEntitiesAskedButMissingTheReaderKeepsGoingAndHitsTheGarbage() {
            byte[] nbt = TestChunks.modernSpec(2, 3, 4, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .garbageAfterFields(GARBAGE).toBytes();
            assertThrows(NbtFormatException.class, () -> read(nbt, true));
        }

        @Test
        void withoutStatusTheReaderKeepsGoing() {
            // Chunks with no Status can't finish early, so trailing garbage is reached.
            byte[] nbt = TestChunks.modernSpec(2, 3, 4, null, 3000).garbageAfterFields(GARBAGE).toBytes();
            assertThrows(NbtFormatException.class, () -> read(nbt, false));
        }

        @Test
        void truncatedBeforeTheFieldsAreCompleteIsEof() {
            byte[] full = TestChunks.modernSpec(2, 3, 4, FULL, 3000).order(Order.FIELDS_LAST).toBytes();
            // Cut somewhere inside the big filler, before any read field.
            byte[] cut = Arrays.copyOf(full, full.length / 2);
            IOException e = assertThrows(IOException.class, () -> read(cut, false));
            assertInstanceOf(EOFException.class, e);
        }

        @Test
        void everyTruncationOfASmallChunkFailsOrGivesAPartialResultWithoutCrashing() {
            byte[] full = TestChunks.modernSpec(2, 3, 4, FULL, 3000, "minecraft:chest").sections(1).toBytes();
            for (int cut = 0; cut < full.length; cut++) {
                byte[] part = Arrays.copyOf(full, cut);
                try {
                    ChunkData data = read(part, true);
                    // Only possible if every field was found before the cut.
                    assertTrue(data.hasInhabitedTime() && data.hasPosition() && data.status() != null,
                            "cut at " + cut + " returned incomplete data without an error");
                } catch (IOException expected) {
                    // fine
                }
            }
        }
    }

    @Nested
    class Malformed {

        @ParameterizedTest
        @ValueSource(ints = {NbtWriter.LIST, NbtWriter.INT, NbtWriter.STRING, NbtWriter.BYTE_ARRAY})
        void rootNotACompound(int type) {
            NbtWriter.Tag root = switch (type) {
                case NbtWriter.LIST -> compoundList(compound());
                case NbtWriter.INT -> NbtWriter.ofInt(1);
                case NbtWriter.STRING -> NbtWriter.ofString("x");
                default -> NbtWriter.ofByteArray(new byte[3]);
            };
            byte[] nbt = NbtWriter.toBytes("", root);
            assertThrows(NbtFormatException.class, () -> read(nbt, false));
        }

        @Test
        void rootEndTag() {
            assertThrows(NbtFormatException.class, () -> read(new byte[] {0}, false));
        }

        @Test
        void unknownRootType() {
            assertThrows(NbtFormatException.class, () -> read(new byte[] {99, 0, 0}, false));
        }

        @Test
        void emptyInput() {
            assertThrows(EOFException.class, () -> read(new byte[0], false));
        }

        @Test
        void emptyRootCompound() throws IOException {
            ChunkData data = read(NbtWriter.toBytes(compound()), true);
            assertFalse(data.hasInhabitedTime());
            assertFalse(data.hasPosition());
            assertEquals(-1, data.dataVersion());
        }

        @Test
        void deeplyNestedFillerFailsCleanly() {
            NbtWriter.Compound inner = compound();
            NbtWriter.Compound current = inner;
            for (int i = 0; i < 2000; i++) {
                NbtWriter.Compound next = compound();
                current.putCompound("c", next);
                current = next;
            }
            byte[] deep = NbtWriter.toBytes(compound().putCompound("deep", inner).putInt("xPos", 0));
            Throwable thrown = assertThrows(Throwable.class, () -> read(deep, false));
            assertInstanceOf(NbtFormatException.class, thrown);
        }

        @Test
        void deepNestingInsideLegacyLevelFailsCleanly() {
            NbtWriter.Compound inner = compound();
            NbtWriter.Compound current = inner;
            for (int i = 0; i < 1000; i++) {
                NbtWriter.ListTag list = NbtWriter.list(NbtWriter.COMPOUND);
                NbtWriter.Compound next = compound();
                list.add(next);
                current.putList("l", list);
                current = next;
            }
            byte[] nbt = NbtWriter.toBytes(compound().putCompound("Level", compound().putCompound("x", inner)));
            Throwable thrown = assertThrows(Throwable.class, () -> read(nbt, false));
            assertInstanceOf(NbtFormatException.class, thrown);
        }

        @Test
        void negativeListLengthInsideTheChunk() {
            byte[] nbt = NbtWriter.toBytes(compound().putList("bad", NbtWriter.intList(1).lengthOverride(-1))
                    .putInt("xPos", 0));
            assertThrows(NbtFormatException.class, () -> read(nbt, false));
        }

        @Test
        void emptyListUsedAsBlockEntitiesWithEndElementsAndLength() {
            byte[] nbt = TestChunks.modernSpec(0, 0, 0, FULL, 3000).omit(Field.BLOCK_ENTITIES)
                    .extra("block_entities", emptyList().lengthOverride(2)).toBytes();
            assertThrows(NbtFormatException.class, () -> read(nbt, true));
        }
    }
}
