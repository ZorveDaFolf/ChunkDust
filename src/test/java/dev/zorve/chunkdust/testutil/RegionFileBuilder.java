package dev.zorve.chunkdust.testutil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import net.jpountz.lz4.LZ4BlockOutputStream;

/**
 * Writes Anvil region files ({@code r.X.Z.mca}) for tests, the same way the game does.
 *
 * <p>Header in sectors 0 and 1 (1024 location entries, then 1024 timestamps), chunk data from sector 2 on,
 * each chunk padded to whole 4096-byte sectors. Chunks are laid out in header index order. Locations and
 * timestamps can be overridden afterwards to build broken files.
 */
public final class RegionFileBuilder {

    public static final int SECTOR_BYTES = 4096;
    public static final int CHUNKS = 1024;

    public static final int GZIP = 1;
    public static final int ZLIB = 2;
    public static final int NONE = 3;
    public static final int LZ4 = 4;
    public static final int EXTERNAL_FLAG = 128;

    /** Timestamp written for chunks unless {@link #setTimestamp(int, int)} says otherwise. */
    public static final int DEFAULT_TIMESTAMP = 1_700_000_000;

    private sealed interface Entry permits InRegion, External {}

    /** Bytes stored in the region: 4-byte length + type byte + data. */
    private record InRegion(byte[] payload) implements Entry {}

    /** A 5-byte stub in the region plus data in a c.X.Z.mcc file. */
    private record External(int typeByte, byte[] mccContent) implements Entry {}

    private final Map<Integer, Entry> chunks = new TreeMap<>();
    private final Map<Integer, Integer> locationOverrides = new TreeMap<>();
    private final Map<Integer, Integer> timestamps = new TreeMap<>();
    private byte[] trailingBytes = new byte[0];

    /** Header index for local chunk coordinates (0..31 each). */
    public static int index(int localX, int localZ) {
        if (localX < 0 || localX > 31 || localZ < 0 || localZ > 31) {
            throw new IllegalArgumentException("Local chunk coords must be 0..31, got " + localX + "," + localZ);
        }
        return localX + localZ * 32;
    }

    /** Stores a chunk in the region, compressed with the given id (1 gzip, 2 zlib, 3 none, 4 LZ4). */
    public RegionFileBuilder put(int localX, int localZ, byte[] uncompressedNbt, int compressionId) {
        byte[] data = compress(uncompressedNbt, compressionId);
        chunks.put(index(localX, localZ), new InRegion(payload(compressionId, data)));
        return this;
    }

    /**
     * Stores a chunk the way the game stores oversized chunks: a stub in the region with the compression id
     * plus 128 and a length of 1, and the compressed data in {@code c.<chunkX>.<chunkZ>.mcc} next to it.
     */
    public RegionFileBuilder putExternal(int localX, int localZ, byte[] uncompressedNbt, int compressionId) {
        return putExternalRaw(localX, localZ, compressionId | EXTERNAL_FLAG, compress(uncompressedNbt, compressionId));
    }

    /**
     * External chunk with full control: the type byte goes into the stub as is, and {@code mccContent} is
     * written to the {@code .mcc} file as is. Pass null content to leave the {@code .mcc} file out.
     */
    public RegionFileBuilder putExternalRaw(int localX, int localZ, int typeByte, byte[] mccContent) {
        chunks.put(index(localX, localZ), new External(typeByte, mccContent == null ? null : mccContent.clone()));
        return this;
    }

    /** Stores these exact bytes as the chunk's payload, starting with the 4-byte length and the type byte. */
    public RegionFileBuilder putRaw(int localX, int localZ, byte[] payloadIncludingLengthAndType) {
        chunks.put(index(localX, localZ), new InRegion(payloadIncludingLengthAndType.clone()));
        return this;
    }

    /** Writes this raw location entry for an index instead of the computed one. */
    public RegionFileBuilder setLocation(int index, int sectorOffset, int sectorCount) {
        checkIndex(index);
        if (sectorOffset < 0 || sectorOffset > 0xFFFFFF || sectorCount < 0 || sectorCount > 0xFF) {
            throw new IllegalArgumentException("offset must fit in 3 bytes and count in 1 byte");
        }
        locationOverrides.put(index, (sectorOffset << 8) | sectorCount);
        return this;
    }

    /** Writes this raw 4-byte location entry for an index. */
    public RegionFileBuilder setRawLocation(int index, int entry) {
        locationOverrides.put(checkIndex(index), entry);
        return this;
    }

    public RegionFileBuilder setTimestamp(int index, int epochSeconds) {
        timestamps.put(checkIndex(index), epochSeconds);
        return this;
    }

    /** Appends bytes after the last sector (not padded). */
    public RegionFileBuilder trailingBytes(byte[] bytes) {
        this.trailingBytes = bytes.clone();
        return this;
    }

    /** Writes {@code r.<regionX>.<regionZ>.mca} (and any .mcc files) into {@code dir} and returns its path. */
    public Path write(Path dir, int regionX, int regionZ) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve("r." + regionX + "." + regionZ + ".mca");
        Files.write(file, toBytes(dir, regionX, regionZ));
        return file;
    }

    /** The region file bytes, also writing any .mcc files into {@code dir}. */
    private byte[] toBytes(Path dir, int regionX, int regionZ) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(2 * SECTOR_BYTES);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int nextSector = 2;
        for (Map.Entry<Integer, Entry> e : chunks.entrySet()) {
            int index = e.getKey();
            byte[] stored = switch (e.getValue()) {
                case InRegion inRegion -> inRegion.payload();
                case External external -> {
                    if (external.mccContent() != null) {
                        int chunkX = regionX * 32 + (index & 31);
                        int chunkZ = regionZ * 32 + (index >> 5);
                        Files.write(dir.resolve("c." + chunkX + "." + chunkZ + ".mcc"), external.mccContent());
                    }
                    yield ByteBuffer.allocate(5).putInt(1).put((byte) external.typeByte()).array();
                }
            };
            int sectors = Math.max(1, (stored.length + SECTOR_BYTES - 1) / SECTOR_BYTES);
            if (sectors > 255 && !locationOverrides.containsKey(index)) {
                throw new IllegalArgumentException("Chunk " + index + " needs " + sectors
                        + " sectors; use putExternal for chunks over 255 sectors");
            }
            header.putInt(index * 4, (nextSector << 8) | (sectors & 0xFF));
            body.write(stored);
            body.write(new byte[sectors * SECTOR_BYTES - stored.length]);
            nextSector += sectors;
            header.putInt(SECTOR_BYTES + index * 4, DEFAULT_TIMESTAMP + index);
        }
        locationOverrides.forEach((index, entry) -> header.putInt(index * 4, entry));
        timestamps.forEach((index, value) -> header.putInt(SECTOR_BYTES + index * 4, value));

        ByteArrayOutputStream all = new ByteArrayOutputStream(header.capacity() + body.size() + trailingBytes.length);
        all.write(header.array());
        body.writeTo(all);
        all.write(trailingBytes);
        return all.toByteArray();
    }

    // ---- helpers usable on their own ----

    /** A chunk payload as stored in a region: 4-byte length (data length + 1), type byte, data. */
    public static byte[] payload(int typeByte, byte[] data) {
        return ByteBuffer.allocate(5 + data.length).putInt(data.length + 1).put((byte) typeByte).put(data).array();
    }

    /** Compresses like the game does for that compression id. */
    public static byte[] compress(byte[] data, int compressionId) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            switch (compressionId) {
                case GZIP -> {
                    try (OutputStream out = new GZIPOutputStream(bytes)) {
                        out.write(data);
                    }
                }
                case ZLIB -> {
                    try (OutputStream out = new DeflaterOutputStream(bytes)) {
                        out.write(data);
                    }
                }
                case NONE -> bytes.write(data);
                case LZ4 -> {
                    try (OutputStream out = new LZ4BlockOutputStream(bytes)) {
                        out.write(data);
                    }
                }
                default -> throw new IllegalArgumentException("Can't compress with id " + compressionId);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static int checkIndex(int index) {
        if (index < 0 || index >= CHUNKS) {
            throw new IllegalArgumentException("Index must be 0..1023, got " + index);
        }
        return index;
    }
}
