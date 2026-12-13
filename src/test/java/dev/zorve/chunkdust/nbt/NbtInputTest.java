package dev.zorve.chunkdust.nbt;

import static dev.zorve.chunkdust.testutil.NbtWriter.byteArrayList;
import static dev.zorve.chunkdust.testutil.NbtWriter.byteList;
import static dev.zorve.chunkdust.testutil.NbtWriter.compound;
import static dev.zorve.chunkdust.testutil.NbtWriter.compoundList;
import static dev.zorve.chunkdust.testutil.NbtWriter.doubleList;
import static dev.zorve.chunkdust.testutil.NbtWriter.emptyList;
import static dev.zorve.chunkdust.testutil.NbtWriter.floatList;
import static dev.zorve.chunkdust.testutil.NbtWriter.intArrayList;
import static dev.zorve.chunkdust.testutil.NbtWriter.intList;
import static dev.zorve.chunkdust.testutil.NbtWriter.listOfLists;
import static dev.zorve.chunkdust.testutil.NbtWriter.longArrayList;
import static dev.zorve.chunkdust.testutil.NbtWriter.longList;
import static dev.zorve.chunkdust.testutil.NbtWriter.shortList;
import static dev.zorve.chunkdust.testutil.NbtWriter.stringList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.testutil.NbtWriter;
import dev.zorve.chunkdust.testutil.NbtWriter.Compound;
import dev.zorve.chunkdust.testutil.NbtWriter.ListTag;
import dev.zorve.chunkdust.testutil.NbtWriter.Tag;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class NbtInputTest {

    private static final int SENTINEL = 0x5EED_CAFE;

    private static NbtInput input(byte[] bytes) {
        return new NbtInput(new ByteArrayInputStream(bytes));
    }

    /** Payload of {@code tag} followed by a sentinel int, so we can check skipping stopped at the right byte. */
    private static byte[] payloadThenSentinel(Tag tag) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        tag.writePayload(out);
        out.writeInt(SENTINEL);
        return bytes.toByteArray();
    }

    private static void assertSkipsExactly(Tag tag) throws IOException {
        byte[] bytes = payloadThenSentinel(tag);
        ByteArrayInputStream stream = new ByteArrayInputStream(bytes);
        NbtInput nbt = new NbtInput(stream);
        nbt.skipPayload(tag.type(), 0);
        assertEquals(4, stream.available(), "skip stopped at the wrong byte for type " + tag.type());
        assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT));
    }

    /** Raw list payload: element type, length, then the given element bytes. */
    private static byte[] rawList(int elementType, int length, byte[] elements) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(elementType);
        bytes.writeBytes(intBytes(length));
        bytes.writeBytes(elements);
        return bytes.toByteArray();
    }

    private static byte[] intBytes(int value) {
        return new byte[] {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    @Test
    void typeConstantsMatchTheNbtSpec() {
        assertEquals(0, NbtInput.END);
        assertEquals(1, NbtInput.BYTE);
        assertEquals(2, NbtInput.SHORT);
        assertEquals(3, NbtInput.INT);
        assertEquals(4, NbtInput.LONG);
        assertEquals(5, NbtInput.FLOAT);
        assertEquals(6, NbtInput.DOUBLE);
        assertEquals(7, NbtInput.BYTE_ARRAY);
        assertEquals(8, NbtInput.STRING);
        assertEquals(9, NbtInput.LIST);
        assertEquals(10, NbtInput.COMPOUND);
        assertEquals(11, NbtInput.INT_ARRAY);
        assertEquals(12, NbtInput.LONG_ARRAY);
        assertEquals(512, NbtInput.MAX_DEPTH);
    }

    @Nested
    class Skipping {

        static Stream<Arguments> everyTagType() {
            return Stream.of(
                    Arguments.of("byte", NbtWriter.ofByte(-7)),
                    Arguments.of("short", NbtWriter.ofShort(-30_000)),
                    Arguments.of("int", NbtWriter.ofInt(Integer.MIN_VALUE)),
                    Arguments.of("long", NbtWriter.ofLong(Long.MAX_VALUE)),
                    Arguments.of("float", NbtWriter.ofFloat(Float.NaN)),
                    Arguments.of("double", NbtWriter.ofDouble(-0.0)),
                    Arguments.of("byte array", NbtWriter.ofByteArray(new byte[] {1, 2, 3, 4, 5})),
                    Arguments.of("empty byte array", NbtWriter.ofByteArray()),
                    Arguments.of("string", NbtWriter.ofString("minecraft:oak_stairs")),
                    Arguments.of("empty string", NbtWriter.ofString("")),
                    Arguments.of("non ascii string", NbtWriter.ofString("\u0000 café 世界 😀")),
                    Arguments.of("int array", NbtWriter.ofIntArray(1, -2, 3)),
                    Arguments.of("empty int array", NbtWriter.ofIntArray()),
                    Arguments.of("long array", NbtWriter.ofLongArray(Long.MIN_VALUE, 0, Long.MAX_VALUE)),
                    Arguments.of("empty long array", NbtWriter.ofLongArray()),
                    Arguments.of("empty compound", compound()),
                    Arguments.of("compound", compound().putInt("a", 1).putString("b", "x").putLongArray("c", 1, 2)),
                    Arguments.of("empty list (END)", emptyList()),
                    Arguments.of("empty list (COMPOUND)", NbtWriter.list(NbtWriter.COMPOUND)),
                    Arguments.of("empty list (LONG)", NbtWriter.list(NbtWriter.LONG)),
                    Arguments.of("byte list", byteList(1, 2, 3)),
                    Arguments.of("short list", shortList(1, 2, 3)),
                    Arguments.of("int list", intList(1, 2, 3)),
                    Arguments.of("long list", longList(1, 2, 3)),
                    Arguments.of("float list", floatList(1f, 2f)),
                    Arguments.of("double list", doubleList(1d, 2d)),
                    Arguments.of("string list", stringList("a", "", "ééé")),
                    Arguments.of("byte array list", byteArrayList(new byte[] {1}, new byte[0], new byte[100])),
                    Arguments.of("int array list", intArrayList(new int[] {1, 2}, new int[0])),
                    Arguments.of("long array list", longArrayList(new long[] {1, 2}, new long[0])),
                    Arguments.of("compound list", compoundList(compound(), compound().putByte("x", 1))),
                    Arguments.of("list of empty lists", listOfLists(emptyList(), emptyList(), emptyList())),
                    Arguments.of("list of mixed lists", listOfLists(intList(1), emptyList(), stringList("a", "b"),
                            compoundList(compound().putString("id", "x")))),
                    Arguments.of("list of lists of lists", listOfLists(
                            listOfLists(listOfLists(intList(1, 2)), listOfLists()),
                            listOfLists(listOfLists(emptyList(), compoundList(compound().put("deep",
                                    listOfLists(longList(5)))))))));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("everyTagType")
        void skipsExactlyOneTag(String name, Tag tag) throws IOException {
            assertSkipsExactly(tag);
        }

        @Test
        void skipsACompoundHoldingEveryType() throws IOException {
            Compound all = compound();
            everyTagType().forEach(a -> all.put((String) a.get()[0], (Tag) a.get()[1]));
            assertSkipsExactly(all);
            assertSkipsExactly(compound().put("nested", all).put("again", compoundList(all, all)));
        }

        @Test
        void endTagHasNoPayload() throws IOException {
            NbtInput nbt = input(intBytes(SENTINEL));
            nbt.skipPayload(NbtInput.END, 0);
            assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT));
        }

        @Test
        void bigFixedSizeListsAreSkippedInOneGo() throws IOException {
            long[] values = new long[100_000];
            Arrays.fill(values, 42);
            assertSkipsExactly(longList(values));
            assertSkipsExactly(NbtWriter.ofLongArray(values));
        }

        @Test
        void longStringIsSkipped() throws IOException {
            // 65535 bytes is the most a modified UTF-8 string can hold.
            assertSkipsExactly(NbtWriter.ofString("x".repeat(65_535)));
            assertSkipsExactly(NbtWriter.ofString("é".repeat(32_767)));
        }

        @Test
        void skipStringReadsTheLengthAsUnsigned() throws IOException {
            // Length 0xFFFF must be read as 65535, not -1.
            byte[] bytes = new byte[2 + 65_535 + 4];
            bytes[0] = (byte) 0xFF;
            bytes[1] = (byte) 0xFF;
            System.arraycopy(intBytes(SENTINEL), 0, bytes, bytes.length - 4, 4);
            NbtInput nbt = input(bytes);
            nbt.skipString();
            assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT));
        }
    }

    @Nested
    class Reading {

        @Test
        void readTypeAcceptsEveryKnownType() throws IOException {
            for (int type = 0; type <= 12; type++) {
                assertEquals(type, input(new byte[] {(byte) type}).readType());
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {13, 14, 99, 127, 128, 200, 255})
        void readTypeRejectsUnknownTypes(int type) {
            assertThrows(NbtFormatException.class, () -> input(new byte[] {(byte) type}).readType());
        }

        @Test
        void readTypeOnEmptyInputIsEof() {
            assertThrows(EOFException.class, () -> input(new byte[0]).readType());
        }

        @Test
        void readIntegerForEveryWholeNumberType() throws IOException {
            assertEquals(-1, input(new byte[] {(byte) 0xFF}).readInteger(NbtInput.BYTE));
            assertEquals(127, input(new byte[] {127}).readInteger(NbtInput.BYTE));
            assertEquals(-2, input(new byte[] {(byte) 0xFF, (byte) 0xFE}).readInteger(NbtInput.SHORT));
            assertEquals(Integer.MIN_VALUE, input(intBytes(Integer.MIN_VALUE)).readInteger(NbtInput.INT));
            byte[] longBytes = NbtWriter.payloadBytes(NbtWriter.ofLong(Long.MIN_VALUE + 5));
            assertEquals(Long.MIN_VALUE + 5, input(longBytes).readInteger(NbtInput.LONG));
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 5, 6, 7, 8, 9, 10, 11, 12, 13, -1})
        void readIntegerRejectsOtherTypes(int type) {
            assertThrows(NbtFormatException.class, () -> input(new byte[16]).readInteger(type));
        }

        @Test
        void isIntegerOnlyForWholeNumbers() {
            for (int type = -1; type <= 14; type++) {
                boolean expected = type >= 1 && type <= 4;
                assertEquals(expected, NbtInput.isInteger(type), "type " + type);
            }
        }

        @Test
        void readStringRoundTripsModifiedUtf8() throws IOException {
            String value = "\u0000minecraft:é世😀";
            assertEquals(value, input(NbtWriter.utf(value)).readString());
            assertEquals("", input(NbtWriter.utf("")).readString());
        }

        @Test
        void readListHeader() throws IOException {
            NbtInput.ListHeader header = input(rawList(NbtInput.COMPOUND, 7, new byte[0])).readListHeader();
            assertEquals(NbtInput.COMPOUND, header.elementType());
            assertEquals(7, header.length());
        }

        @Test
        void emptyListOfEndIsFine() throws IOException {
            NbtInput.ListHeader header = input(rawList(NbtInput.END, 0, new byte[0])).readListHeader();
            assertEquals(new NbtInput.ListHeader(NbtInput.END, 0), header);
        }
    }

    @Nested
    class Malformed {

        @ParameterizedTest
        @ValueSource(ints = {-1, -2, Integer.MIN_VALUE})
        void negativeListLength(int length) {
            byte[] bytes = rawList(NbtInput.INT, length, new byte[0]);
            assertThrows(NbtFormatException.class, () -> input(bytes).skipPayload(NbtInput.LIST, 0));
            assertThrows(NbtFormatException.class, () -> input(bytes).readListHeader());
        }

        @ParameterizedTest
        @ValueSource(ints = {NbtInput.BYTE_ARRAY, NbtInput.INT_ARRAY, NbtInput.LONG_ARRAY})
        void negativeArrayLength(int type) {
            for (int length : new int[] {-1, -100, Integer.MIN_VALUE}) {
                assertThrows(NbtFormatException.class, () -> input(intBytes(length)).skipPayload(type, 0),
                        "type " + type + " length " + length);
            }
        }

        @Test
        void listOfEndWithElements() {
            byte[] bytes = rawList(NbtInput.END, 3, new byte[0]);
            assertThrows(NbtFormatException.class, () -> input(bytes).skipPayload(NbtInput.LIST, 0));
        }

        @ParameterizedTest
        @ValueSource(ints = {13, 99, 255})
        void unknownTypeInsideACompound(int type) {
            byte[] bytes = concat(new byte[] {(byte) type}, NbtWriter.utf("bad"), new byte[8], new byte[] {0});
            assertThrows(NbtFormatException.class, () -> input(bytes).skipPayload(NbtInput.COMPOUND, 0));
        }

        @ParameterizedTest
        @ValueSource(ints = {13, 99, 255})
        void unknownListElementType(int type) {
            byte[] bytes = rawList(type, 1, new byte[8]);
            assertThrows(NbtFormatException.class, () -> input(bytes).skipPayload(NbtInput.LIST, 0));
        }

        @Test
        void unknownTypePassedToSkipPayload() {
            assertThrows(NbtFormatException.class, () -> input(new byte[16]).skipPayload(13, 0));
            assertThrows(NbtFormatException.class, () -> input(new byte[16]).skipPayload(-1, 0));
        }

        @Test
        void unknownTypeDeepInsideNestedData() {
            Compound deep = compound().put("list", compoundList(compound().put("bad",
                    NbtWriter.raw(42, new byte[4]))));
            byte[] bytes = NbtWriter.payloadBytes(compound().putInt("ok", 1).put("deep", deep));
            assertThrows(NbtFormatException.class, () -> input(bytes).skipPayload(NbtInput.COMPOUND, 0));
        }

        @Test
        void hugeArrayLengthWithShortDataIsEofNotOutOfMemory() {
            assertThrows(EOFException.class,
                    () -> input(intBytes(Integer.MAX_VALUE)).skipPayload(NbtInput.LONG_ARRAY, 0));
            assertThrows(EOFException.class,
                    () -> input(intBytes(Integer.MAX_VALUE)).skipPayload(NbtInput.BYTE_ARRAY, 0));
            assertThrows(EOFException.class,
                    () -> input(intBytes(Integer.MAX_VALUE)).skipPayload(NbtInput.INT_ARRAY, 0));
        }

        @Test
        void hugeListLengthWithShortDataIsEof() {
            for (int type : new int[] {NbtInput.LONG, NbtInput.BYTE, NbtInput.COMPOUND, NbtInput.LIST,
                    NbtInput.STRING, NbtInput.LONG_ARRAY}) {
                byte[] bytes = rawList(type, Integer.MAX_VALUE, new byte[0]);
                assertThrows(EOFException.class, () -> input(bytes).skipPayload(NbtInput.LIST, 0), "type " + type);
            }
        }
    }

    @Nested
    class Depth {

        private static byte[] nestedCompounds(int levels) {
            // Payload of a compound that contains a compound that contains ... (levels compounds in total).
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 1; i < levels; i++) {
                out.write(NbtInput.COMPOUND);
                out.writeBytes(NbtWriter.utf("c"));
            }
            for (int i = 0; i < levels; i++) {
                out.write(NbtInput.END);
            }
            return out.toByteArray();
        }

        private static byte[] nestedLists(int levels) {
            // Payload of a list of lists of ... ending in an empty list (levels lists in total).
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 1; i < levels; i++) {
                out.write(NbtInput.LIST);
                out.writeBytes(intBytes(1));
            }
            out.write(NbtInput.END);
            out.writeBytes(intBytes(0));
            return out.toByteArray();
        }

        @Test
        void moderateNestingIsFine() throws IOException {
            for (int levels : new int[] {1, 2, 50, 200, 500}) {
                byte[] compounds = concat(nestedCompounds(levels), intBytes(SENTINEL));
                NbtInput nbt = input(compounds);
                nbt.skipPayload(NbtInput.COMPOUND, 0);
                assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT), levels + " compounds");

                byte[] lists = concat(nestedLists(levels), intBytes(SENTINEL));
                nbt = input(lists);
                nbt.skipPayload(NbtInput.LIST, 0);
                assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT), levels + " lists");
            }
        }

        @Test
        void limitIsExactlyMaxDepth() throws IOException {
            // Starting at depth 0, the innermost of N nested compounds is at depth N - 1.
            input(nestedCompounds(NbtInput.MAX_DEPTH + 1)).skipPayload(NbtInput.COMPOUND, 0);
            assertThrows(NbtFormatException.class,
                    () -> input(nestedCompounds(NbtInput.MAX_DEPTH + 2)).skipPayload(NbtInput.COMPOUND, 0));
            // The depth argument itself is checked too.
            input(new byte[] {0}).skipPayload(NbtInput.COMPOUND, NbtInput.MAX_DEPTH);
            assertThrows(NbtFormatException.class,
                    () -> input(new byte[] {0}).skipPayload(NbtInput.COMPOUND, NbtInput.MAX_DEPTH + 1));
            assertThrows(NbtFormatException.class,
                    () -> input(new byte[] {1}).skipPayload(NbtInput.BYTE, NbtInput.MAX_DEPTH + 1));
        }

        @ParameterizedTest
        @ValueSource(ints = {600, 10_000, 200_000})
        void deepCompoundsFailCleanly(int levels) {
            byte[] bytes = nestedCompounds(levels);
            Throwable thrown = assertThrows(Throwable.class, () -> input(bytes).skipPayload(NbtInput.COMPOUND, 0));
            assertInstanceOf(NbtFormatException.class, thrown, "expected NbtFormatException, got " + thrown);
        }

        @ParameterizedTest
        @ValueSource(ints = {600, 10_000, 200_000})
        void deepListsFailCleanly(int levels) {
            byte[] bytes = nestedLists(levels);
            Throwable thrown = assertThrows(Throwable.class, () -> input(bytes).skipPayload(NbtInput.LIST, 0));
            assertInstanceOf(NbtFormatException.class, thrown, "expected NbtFormatException, got " + thrown);
        }

        @Test
        void deepMixOfListsAndCompoundsFailsCleanly() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < 5_000; i++) {
                // compound entry holding a list of one compound
                out.write(NbtInput.LIST);
                out.writeBytes(NbtWriter.utf("l"));
                out.write(NbtInput.COMPOUND);
                out.writeBytes(intBytes(1));
            }
            byte[] bytes = out.toByteArray();
            Throwable thrown = assertThrows(Throwable.class, () -> input(bytes).skipPayload(NbtInput.COMPOUND, 0));
            assertInstanceOf(NbtFormatException.class, thrown, "expected NbtFormatException, got " + thrown);
        }
    }

    @Nested
    class Truncated {

        private static final Compound SAMPLE = compound()
                .putByte("b", 1).putShort("s", 2).putInt("i", 3).putLong("l", 4).putFloat("f", 5).putDouble("d", 6)
                .putByteArray("ba", new byte[] {1, 2, 3})
                .putString("str", "hello é")
                .putIntArray("ia", 1, 2)
                .putLongArray("la", 1, 2)
                .putList("list", compoundList(compound().putString("id", "x"), compound()))
                .putList("lol", listOfLists(intList(1, 2), emptyList()))
                .putCompound("c", compound().putCompound("cc", compound().putLong("x", 1)));

        @Test
        void everyTruncationPointIsEof() {
            byte[] full = NbtWriter.payloadBytes(SAMPLE);
            for (int cut = 0; cut < full.length; cut++) {
                byte[] part = Arrays.copyOf(full, cut);
                int at = cut;
                IOException e = assertThrows(IOException.class,
                        () -> input(part).skipPayload(NbtInput.COMPOUND, 0), "cut at " + at);
                assertInstanceOf(EOFException.class, e, "cut at " + at + " gave " + e);
            }
        }

        @Test
        void fullSampleSkipsCleanly() throws IOException {
            assertSkipsExactly(SAMPLE);
        }

        @Test
        void truncatedReadsAreEof() {
            assertThrows(EOFException.class, () -> input(new byte[] {0, 5, 'a'}).readString());
            assertThrows(EOFException.class, () -> input(new byte[] {0, 5}).skipString());
            assertThrows(EOFException.class, () -> input(new byte[] {1, 2, 3}).readInteger(NbtInput.INT));
            assertThrows(EOFException.class, () -> input(new byte[] {NbtInput.INT, 0}).readListHeader());
        }

        @Test
        void streamThatReturnsFewBytesAtATimeStillWorks() throws IOException {
            byte[] full = concat(NbtWriter.payloadBytes(SAMPLE), intBytes(SENTINEL));
            InputStream slow = new ByteArrayInputStream(full) {
                @Override
                public synchronized int read(byte[] b, int off, int len) {
                    return super.read(b, off, Math.min(len, 1));
                }

                @Override
                public synchronized long skip(long n) {
                    return super.skip(Math.min(n, 1));
                }
            };
            NbtInput nbt = new NbtInput(slow);
            nbt.skipPayload(NbtInput.COMPOUND, 0);
            assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT));
        }

        @Test
        void streamWhoseSkipDoesNothingStillWorks() throws IOException {
            byte[] full = concat(NbtWriter.payloadBytes(SAMPLE), intBytes(SENTINEL));
            InputStream noSkip = new ByteArrayInputStream(full) {
                @Override
                public synchronized long skip(long n) {
                    return 0;
                }
            };
            NbtInput nbt = new NbtInput(noSkip);
            nbt.skipPayload(NbtInput.COMPOUND, 0);
            assertEquals(SENTINEL, nbt.readInteger(NbtInput.INT));
        }
    }

    @Test
    void fixtureWriterProducesWellFormedDocuments() throws IOException {
        // Sanity check of NbtWriter itself: root type, empty name, payload, nothing left over.
        byte[] doc = NbtWriter.toBytes(compound().putInt("x", 1));
        ByteArrayInputStream stream = new ByteArrayInputStream(doc);
        NbtInput nbt = new NbtInput(stream);
        assertEquals(NbtInput.COMPOUND, nbt.readType());
        assertEquals("", nbt.readString());
        nbt.skipPayload(NbtInput.COMPOUND, 0);
        assertEquals(0, stream.available());

        ListTag mixed = NbtWriter.list(NbtWriter.INT);
        assertThrows(IllegalArgumentException.class, () -> mixed.add(NbtWriter.ofLong(1)));
        assertTrue(doc.length > 0);
    }
}
