package dev.zorve.chunkdust.testutil;

import java.io.ByteArrayOutputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Small binary NBT writer for tests (Java edition: big-endian, names in modified UTF-8).
 *
 * <p>Build a tree with {@link #compound()} and the {@code put...} methods, then turn it into bytes with
 * {@link #toBytes(Compound)}. Entry order is kept exactly as added and duplicate names are allowed, so
 * tests can place fields wherever they like. {@link #raw(int, byte[])} and {@link Compound#rawBytes(byte[])}
 * let tests inject malformed data on purpose.
 */
public final class NbtWriter {

    public static final int END = 0;
    public static final int BYTE = 1;
    public static final int SHORT = 2;
    public static final int INT = 3;
    public static final int LONG = 4;
    public static final int FLOAT = 5;
    public static final int DOUBLE = 6;
    public static final int BYTE_ARRAY = 7;
    public static final int STRING = 8;
    public static final int LIST = 9;
    public static final int COMPOUND = 10;
    public static final int INT_ARRAY = 11;
    public static final int LONG_ARRAY = 12;

    private NbtWriter() {
    }

    /** One NBT tag: its type id and a way to write its payload. */
    public interface Tag {
        int type();

        void writePayload(DataOutput out) throws IOException;
    }

    @FunctionalInterface
    private interface PayloadWriter {
        void write(DataOutput out) throws IOException;
    }

    private record SimpleTag(int type, PayloadWriter writer) implements Tag {
        @Override
        public void writePayload(DataOutput out) throws IOException {
            writer.write(out);
        }
    }

    // ---- single tags ----

    public static Tag ofByte(int value) {
        return new SimpleTag(BYTE, out -> out.writeByte(value));
    }

    public static Tag ofShort(int value) {
        return new SimpleTag(SHORT, out -> out.writeShort(value));
    }

    public static Tag ofInt(int value) {
        return new SimpleTag(INT, out -> out.writeInt(value));
    }

    public static Tag ofLong(long value) {
        return new SimpleTag(LONG, out -> out.writeLong(value));
    }

    public static Tag ofFloat(float value) {
        return new SimpleTag(FLOAT, out -> out.writeFloat(value));
    }

    public static Tag ofDouble(double value) {
        return new SimpleTag(DOUBLE, out -> out.writeDouble(value));
    }

    public static Tag ofString(String value) {
        Objects.requireNonNull(value, "value");
        return new SimpleTag(STRING, out -> out.writeUTF(value));
    }

    public static Tag ofByteArray(byte... values) {
        byte[] copy = values.clone();
        return new SimpleTag(BYTE_ARRAY, out -> {
            out.writeInt(copy.length);
            out.write(copy);
        });
    }

    public static Tag ofIntArray(int... values) {
        int[] copy = values.clone();
        return new SimpleTag(INT_ARRAY, out -> {
            out.writeInt(copy.length);
            for (int v : copy) {
                out.writeInt(v);
            }
        });
    }

    public static Tag ofLongArray(long... values) {
        long[] copy = values.clone();
        return new SimpleTag(LONG_ARRAY, out -> {
            out.writeInt(copy.length);
            for (long v : copy) {
                out.writeLong(v);
            }
        });
    }

    /** A tag of any type id (also invalid ones) whose payload is exactly {@code payload}. */
    public static Tag raw(int type, byte[] payload) {
        byte[] copy = payload.clone();
        return new SimpleTag(type, out -> out.write(copy));
    }

    public static Compound compound() {
        return new Compound();
    }

    /** An empty list. Vanilla writes empty lists with element type END. */
    public static ListTag emptyList() {
        return new ListTag(END);
    }

    public static ListTag list(int elementType) {
        return new ListTag(elementType);
    }

    public static ListTag listOf(Tag... elements) {
        if (elements.length == 0) {
            return emptyList();
        }
        ListTag list = new ListTag(elements[0].type());
        for (Tag element : elements) {
            list.add(element);
        }
        return list;
    }

    public static ListTag byteList(int... values) {
        ListTag list = new ListTag(BYTE);
        for (int v : values) {
            list.add(ofByte(v));
        }
        return list;
    }

    public static ListTag shortList(int... values) {
        ListTag list = new ListTag(SHORT);
        for (int v : values) {
            list.add(ofShort(v));
        }
        return list;
    }

    public static ListTag intList(int... values) {
        ListTag list = new ListTag(INT);
        for (int v : values) {
            list.add(ofInt(v));
        }
        return list;
    }

    public static ListTag longList(long... values) {
        ListTag list = new ListTag(LONG);
        for (long v : values) {
            list.add(ofLong(v));
        }
        return list;
    }

    public static ListTag floatList(float... values) {
        ListTag list = new ListTag(FLOAT);
        for (float v : values) {
            list.add(ofFloat(v));
        }
        return list;
    }

    public static ListTag doubleList(double... values) {
        ListTag list = new ListTag(DOUBLE);
        for (double v : values) {
            list.add(ofDouble(v));
        }
        return list;
    }

    public static ListTag stringList(String... values) {
        ListTag list = new ListTag(STRING);
        for (String v : values) {
            list.add(ofString(v));
        }
        return list;
    }

    public static ListTag byteArrayList(byte[]... values) {
        ListTag list = new ListTag(BYTE_ARRAY);
        for (byte[] v : values) {
            list.add(ofByteArray(v));
        }
        return list;
    }

    public static ListTag intArrayList(int[]... values) {
        ListTag list = new ListTag(INT_ARRAY);
        for (int[] v : values) {
            list.add(ofIntArray(v));
        }
        return list;
    }

    public static ListTag longArrayList(long[]... values) {
        ListTag list = new ListTag(LONG_ARRAY);
        for (long[] v : values) {
            list.add(ofLongArray(v));
        }
        return list;
    }

    public static ListTag compoundList(Compound... values) {
        ListTag list = new ListTag(COMPOUND);
        for (Compound v : values) {
            list.add(v);
        }
        return list;
    }

    public static ListTag listOfLists(ListTag... values) {
        ListTag list = new ListTag(LIST);
        for (ListTag v : values) {
            list.add(v);
        }
        return list;
    }

    // ---- containers ----

    /** A list tag. The element type is fixed when created; elements of other types are rejected. */
    public static final class ListTag implements Tag {
        private final int elementType;
        private final List<Tag> elements = new ArrayList<>();
        private Integer lengthOverride;

        private ListTag(int elementType) {
            this.elementType = elementType;
        }

        public ListTag add(Tag element) {
            if (element.type() != elementType) {
                throw new IllegalArgumentException("List of type " + elementType + " can't hold type " + element.type());
            }
            elements.add(element);
            return this;
        }

        /** Writes this length instead of the real one (for corrupt data tests). */
        public ListTag lengthOverride(int length) {
            this.lengthOverride = length;
            return this;
        }

        public int elementType() {
            return elementType;
        }

        public List<Tag> elements() {
            return Collections.unmodifiableList(elements);
        }

        @Override
        public int type() {
            return LIST;
        }

        @Override
        public void writePayload(DataOutput out) throws IOException {
            out.writeByte(elementType);
            out.writeInt(lengthOverride != null ? lengthOverride : elements.size());
            for (Tag element : elements) {
                element.writePayload(out);
            }
        }
    }

    /** A compound tag. Keeps insertion order and allows duplicate names. */
    public static final class Compound implements Tag {

        private sealed interface Entry permits Named, Raw {}

        private record Named(String name, Tag tag) implements Entry {}

        private record Raw(byte[] bytes) implements Entry {}

        private final List<Entry> entries = new ArrayList<>();
        private boolean writeEnd = true;

        private Compound() {
        }

        public Compound put(String name, Tag tag) {
            entries.add(new Named(Objects.requireNonNull(name, "name"), Objects.requireNonNull(tag, "tag")));
            return this;
        }

        public Compound putByte(String name, int value) {
            return put(name, ofByte(value));
        }

        public Compound putBoolean(String name, boolean value) {
            return put(name, ofByte(value ? 1 : 0));
        }

        public Compound putShort(String name, int value) {
            return put(name, ofShort(value));
        }

        public Compound putInt(String name, int value) {
            return put(name, ofInt(value));
        }

        public Compound putLong(String name, long value) {
            return put(name, ofLong(value));
        }

        public Compound putFloat(String name, float value) {
            return put(name, ofFloat(value));
        }

        public Compound putDouble(String name, double value) {
            return put(name, ofDouble(value));
        }

        public Compound putString(String name, String value) {
            return put(name, ofString(value));
        }

        public Compound putByteArray(String name, byte... values) {
            return put(name, ofByteArray(values));
        }

        public Compound putIntArray(String name, int... values) {
            return put(name, ofIntArray(values));
        }

        public Compound putLongArray(String name, long... values) {
            return put(name, ofLongArray(values));
        }

        public Compound putList(String name, ListTag list) {
            return put(name, list);
        }

        public Compound putCompound(String name, Compound compound) {
            return put(name, compound);
        }

        /** Writes these bytes verbatim at this position (no type id, no name). For corrupt data tests. */
        public Compound rawBytes(byte[] bytes) {
            entries.add(new Raw(bytes.clone()));
            return this;
        }

        /** Leaves out the closing END tag (for truncated data tests). */
        public Compound withoutEnd() {
            this.writeEnd = false;
            return this;
        }

        public int size() {
            return entries.size();
        }

        @Override
        public int type() {
            return COMPOUND;
        }

        @Override
        public void writePayload(DataOutput out) throws IOException {
            for (Entry entry : entries) {
                switch (entry) {
                    case Named named -> {
                        out.writeByte(named.tag().type());
                        out.writeUTF(named.name());
                        named.tag().writePayload(out);
                    }
                    case Raw raw -> out.write(raw.bytes());
                }
            }
            if (writeEnd) {
                out.writeByte(END);
            }
        }
    }

    // ---- serialization ----

    /** A whole NBT document: root compound with an empty name, as stored in region files. */
    public static byte[] toBytes(Compound root) {
        return toBytes("", root);
    }

    /** A whole NBT document with any root tag and name. */
    public static byte[] toBytes(String rootName, Tag root) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(root.type());
            out.writeUTF(rootName);
            root.writePayload(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Only the payload of a tag (no type id, no name). */
    public static byte[] payloadBytes(Tag tag) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            tag.writePayload(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** A tag name or string payload as written in NBT (2-byte length + modified UTF-8). */
    public static byte[] utf(String value) {
        return payloadBytes(ofString(value));
    }
}
