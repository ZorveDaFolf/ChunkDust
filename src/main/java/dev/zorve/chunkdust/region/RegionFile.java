package dev.zorve.chunkdust.region;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Read-only access to an Anvil region file ({@code r.X.Z.mca}).
 *
 * <p>Layout: 1024 four-byte location entries (3-byte sector offset, 1-byte sector count), then 1024
 * four-byte timestamps, then the chunk data in 4096-byte sectors. Each chunk starts with a 4-byte
 * length and a 1-byte compression id. If bit 128 of the id is set the data is in {@code c.X.Z.mcc}.
 *
 * <p>Problems with a single chunk never throw: they come back as an unreadable {@link ChunkReadResult}.
 * Instances are not thread-safe for concurrent {@link #close()}, but reads may happen from one thread at a time.
 */
public final class RegionFile implements Closeable {

    public static final int SECTOR_BYTES = 4096;
    public static final int CHUNKS = 1024;
    public static final int HEADER_BYTES = 2 * SECTOR_BYTES;

    public static final int COMPRESSION_GZIP = 1;
    public static final int COMPRESSION_ZLIB = 2;
    public static final int COMPRESSION_NONE = 3;
    public static final int COMPRESSION_LZ4 = 4;
    public static final int COMPRESSION_CUSTOM = 127;
    private static final int EXTERNAL_FLAG = 128;

    private final Path path;
    private final RegionPos pos;
    private final FileChannel channel;
    private final long fileSize;
    private final int headerBytesRead;
    private final int[] locations = new int[CHUNKS];
    private final int[] timestamps = new int[CHUNKS];

    private RegionFile(Path path, RegionPos pos, FileChannel channel) throws IOException {
        this.path = path;
        this.pos = pos;
        this.channel = channel;
        this.fileSize = channel.size();

        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
        int read = 0;
        while (header.hasRemaining()) {
            int n = channel.read(header, read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        this.headerBytesRead = read;
        // A truncated header leaves the missing entries at zero (the buffer starts zeroed), which reads
        // as "no chunk". The scanner checks headerTruncated() and refuses to touch such a region.
        for (int i = 0; i < CHUNKS; i++) {
            locations[i] = header.getInt(i * 4);
            timestamps[i] = header.getInt(SECTOR_BYTES + i * 4);
        }
    }

    /**
     * Opens a region file for reading.
     *
     * @throws IllegalArgumentException if the file name isn't {@code r.X.Z.mca}
     */
    public static RegionFile open(Path path) throws IOException {
        RegionPos pos = RegionPos.parseFileName(path.getFileName().toString())
                .orElseThrow(() -> new IllegalArgumentException("Not a region file name: " + path.getFileName()));
        FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
        try {
            return new RegionFile(path, pos, channel);
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    public Path path() {
        return path;
    }

    public RegionPos pos() {
        return pos;
    }

    public long fileSize() {
        return fileSize;
    }

    /** True for a zero-byte file, which Minecraft treats as a region with no chunks. */
    public boolean isEmptyFile() {
        return fileSize == 0;
    }

    /** True if the file is non-empty but shorter than the 8 KiB header. Such a region is damaged. */
    public boolean headerTruncated() {
        return fileSize > 0 && headerBytesRead < HEADER_BYTES;
    }

    public boolean hasChunk(int index) {
        return locations[checkIndex(index)] != 0;
    }

    /** Number of chunks the header says are present. */
    public int chunkCount() {
        int count = 0;
        for (int location : locations) {
            if (location != 0) {
                count++;
            }
        }
        return count;
    }

    /** Sector offset of a chunk (0 if absent). */
    public int sectorOffset(int index) {
        return locations[checkIndex(index)] >>> 8;
    }

    /** Number of 4 KiB sectors a chunk uses (0 if absent). */
    public int sectorCount(int index) {
        return locations[checkIndex(index)] & 0xFF;
    }

    /** Last save time of a chunk in epoch seconds, as stored in the header. */
    public int timestamp(int index) {
        return timestamps[checkIndex(index)];
    }

    /** Path of the external file that holds a chunk's data when it's too big for the region file. */
    public Path externalFile(int index) {
        checkIndex(index);
        return path.resolveSibling("c." + pos.chunkX(index) + "." + pos.chunkZ(index) + ".mcc");
    }

    /**
     * Reads one chunk's fields.
     *
     * @param index              header index, see {@link RegionPos#chunkIndex(int, int)}
     * @param readBlockEntities  also collect block entity ids
     * @throws IllegalArgumentException if there is no chunk at that index
     * @throws IOException          only for problems with the region file as a whole (it can't be read at all)
     */
    public ChunkReadResult readChunk(int index, boolean readBlockEntities) throws IOException {
        if (!hasChunk(index)) {
            throw new IllegalArgumentException("No chunk at index " + index + " in " + path.getFileName());
        }
        int offset = sectorOffset(index);
        int sectors = sectorCount(index);
        if (offset < 2) {
            return ChunkReadResult.unreadable("location points into the file header", -1, false);
        }
        if (sectors == 0) {
            return ChunkReadResult.unreadable("location has zero sectors", -1, false);
        }
        long start = (long) offset * SECTOR_BYTES;
        if (start + 5 > fileSize) {
            return ChunkReadResult.unreadable("chunk starts past the end of the file", -1, false);
        }

        ByteBuffer head = ByteBuffer.allocate(5);
        readFully(head, start);
        head.flip();
        int length = head.getInt();
        int typeByte = head.get() & 0xFF;
        boolean external = (typeByte & EXTERNAL_FLAG) != 0;
        int compression = typeByte & ~EXTERNAL_FLAG;

        if (length <= 0) {
            return ChunkReadResult.unreadable("chunk is allocated but has no data", compression, external);
        }

        InputStream raw;
        if (external) {
            Path mcc = externalFile(index);
            try {
                raw = Files.newInputStream(mcc);
            } catch (NoSuchFileException e) {
                return ChunkReadResult.unreadable("external chunk file " + mcc.getFileName() + " is missing",
                        compression, true);
            } catch (IOException e) {
                return ChunkReadResult.unreadable("can't open " + mcc.getFileName() + ": " + e.getMessage(),
                        compression, true);
            }
        } else {
            long dataLength = length - 1L;
            if (4L + length > (long) sectors * SECTOR_BYTES) {
                return ChunkReadResult.unreadable("chunk data is longer than its " + sectors + " sector(s)",
                        compression, false);
            }
            if (start + 5 + dataLength > fileSize) {
                return ChunkReadResult.unreadable("chunk data runs past the end of the file", compression, false);
            }
            ByteBuffer data = ByteBuffer.allocate((int) dataLength);
            readFully(data, start + 5);
            raw = new ByteArrayInputStream(data.array());
        }

        InputStream in;
        try {
            in = decompress(raw, compression);
        } catch (IOException | RuntimeException e) {
            // GZIPInputStream reads its header in the constructor, so it can fail before the
            // try-with-resources below owns the stream. Close the file here or it stays open.
            raw.close();
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return ChunkReadResult.unreadable("corrupt chunk data: " + message, compression, external);
        }
        if (in == null) {
            raw.close();
            String why = compression == COMPRESSION_LZ4
                    ? "LZ4 chunk but the server has no lz4-java library"
                    : "unsupported compression type " + compression;
            return ChunkReadResult.unreadable(why, compression, external);
        }
        try (in) {
            ChunkData data = ChunkNbtReader.read(in, readBlockEntities);
            String problem = validate(data, index);
            return problem == null
                    ? ChunkReadResult.ok(data, compression, external)
                    : ChunkReadResult.unreadable(problem, compression, external);
        } catch (IOException | RuntimeException e) {
            // RuntimeException covers lz4-java's LZ4Exception and similar decoder errors.
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return ChunkReadResult.unreadable("corrupt chunk data: " + message, compression, external);
        }
    }

    private String validate(ChunkData data, int index) {
        if (!data.hasInhabitedTime()) {
            return "chunk has no InhabitedTime";
        }
        if (!data.hasPosition()) {
            return "chunk has no xPos/zPos";
        }
        int expectedX = pos.chunkX(index);
        int expectedZ = pos.chunkZ(index);
        if (data.xPos() != expectedX || data.zPos() != expectedZ) {
            return "chunk says it is at " + data.xPos() + "," + data.zPos()
                    + " but is stored at " + expectedX + "," + expectedZ;
        }
        return null;
    }

    /** Returns a decompressing stream, or null if the compression type isn't supported. */
    private static InputStream decompress(InputStream raw, int compression) throws IOException {
        return switch (compression) {
            case COMPRESSION_GZIP -> new GZIPInputStream(raw);
            case COMPRESSION_ZLIB -> new InflaterInputStream(raw);
            case COMPRESSION_NONE -> raw;
            case COMPRESSION_LZ4 -> Lz4Support.AVAILABLE ? Lz4Support.wrap(raw) : null;
            default -> null; // 127 (custom) and anything unknown
        };
    }

    private void readFully(ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int n = channel.read(buffer, pos);
            if (n < 0) {
                throw new EOFException("Unexpected end of " + path.getFileName());
            }
            pos += n;
        }
    }

    private static int checkIndex(int index) {
        if (index < 0 || index >= CHUNKS) {
            throw new IndexOutOfBoundsException("Chunk index " + index + " is outside 0..1023");
        }
        return index;
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
