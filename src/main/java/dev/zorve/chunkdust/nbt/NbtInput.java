package dev.zorve.chunkdust.nbt;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Low level streaming access to binary NBT (big-endian, Java edition).
 * Nothing is buffered into a tree: callers read the parts they care about and skip the rest.
 */
public final class NbtInput {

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

    /** Same limit vanilla uses. Deeper data is treated as corrupt instead of risking a stack overflow. */
    public static final int MAX_DEPTH = 512;

    private final DataInputStream in;

    public NbtInput(InputStream in) {
        this.in = in instanceof DataInputStream data ? data : new DataInputStream(in);
    }

    /** Reads a tag type id and checks it is a known type. */
    public int readType() throws IOException {
        int type = in.readUnsignedByte();
        if (type > LONG_ARRAY) {
            throw new NbtFormatException("Unknown tag type " + type);
        }
        return type;
    }

    /** Reads a tag name or string payload (modified UTF-8). */
    public String readString() throws IOException {
        return in.readUTF();
    }

    public void skipString() throws IOException {
        skip(in.readUnsignedShort());
    }

    /** Whether a tag type holds a whole number (byte, short, int or long). */
    public static boolean isInteger(int type) {
        return type == BYTE || type == SHORT || type == INT || type == LONG;
    }

    /** Reads a byte, short, int or long payload as a long. */
    public long readInteger(int type) throws IOException {
        return switch (type) {
            case BYTE -> in.readByte();
            case SHORT -> in.readShort();
            case INT -> in.readInt();
            case LONG -> in.readLong();
            default -> throw new NbtFormatException("Tag type " + type + " is not a whole number");
        };
    }

    /** Reads the element type and length that start a list payload. */
    public ListHeader readListHeader() throws IOException {
        int elementType = readType();
        int length = in.readInt();
        if (length < 0) {
            throw new NbtFormatException("Negative list length " + length);
        }
        if (elementType == END && length > 0) {
            throw new NbtFormatException("List of END tags with length " + length);
        }
        return new ListHeader(elementType, length);
    }

    public record ListHeader(int elementType, int length) {}

    /** Skips the payload of a tag of the given type. {@code depth} is the nesting level of that tag. */
    public void skipPayload(int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new NbtFormatException("NBT nested deeper than " + MAX_DEPTH);
        }
        switch (type) {
            case END -> { }
            case BYTE -> skip(1);
            case SHORT -> skip(2);
            case INT, FLOAT -> skip(4);
            case LONG, DOUBLE -> skip(8);
            case BYTE_ARRAY -> skip(readArrayLength());
            case STRING -> skipString();
            case INT_ARRAY -> skip(readArrayLength() * 4L);
            case LONG_ARRAY -> skip(readArrayLength() * 8L);
            case LIST -> {
                ListHeader header = readListHeader();
                long fixedSize = fixedPayloadSize(header.elementType());
                if (fixedSize >= 0) {
                    skip(fixedSize * header.length());
                } else {
                    for (int i = 0; i < header.length(); i++) {
                        skipPayload(header.elementType(), depth + 1);
                    }
                }
            }
            case COMPOUND -> {
                while (true) {
                    int entryType = readType();
                    if (entryType == END) {
                        break;
                    }
                    skipString();
                    skipPayload(entryType, depth + 1);
                }
            }
            default -> throw new NbtFormatException("Unknown tag type " + type);
        }
    }

    /** Payload size of fixed-size types, or -1 for types with a variable size. */
    private static long fixedPayloadSize(int type) {
        return switch (type) {
            case END -> 0;
            case BYTE -> 1;
            case SHORT -> 2;
            case INT, FLOAT -> 4;
            case LONG, DOUBLE -> 8;
            default -> -1;
        };
    }

    private int readArrayLength() throws IOException {
        int length = in.readInt();
        if (length < 0) {
            throw new NbtFormatException("Negative array length " + length);
        }
        return length;
    }

    private void skip(long bytes) throws IOException {
        // skipNBytes throws EOFException if the stream ends early, which is what we want for corrupt data.
        in.skipNBytes(bytes);
    }
}
