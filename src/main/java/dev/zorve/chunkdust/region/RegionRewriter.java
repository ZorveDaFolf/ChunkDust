package dev.zorve.chunkdust.region;

import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;

/**
 * Removes chunks from one region file ({@code region/}, {@code entities/} or {@code poi/}).
 *
 * <p>The file is never edited in place. A compacted copy without the removed chunks is written next to
 * it, flushed to disk and moved over the original, so the file on disk is always either fully old or
 * fully new. Kept chunks are copied byte for byte (no recompressing) and keep their timestamps. A region
 * that ends up empty is deleted. External chunk files ({@code c.X.Z.mcc}) of removed chunks are deleted
 * after the move.
 *
 * <p>Applying the same delete set twice is harmless: chunks that are already gone are skipped. That's
 * what lets a trim interrupted by a crash be finished on the next start.
 *
 * <p>Only chunks last saved at or before {@code savedUpTo} (epoch seconds, compared with the header
 * timestamp) are removed. If a trim couldn't finish a region and the world was played in before the next
 * start, a chunk that was regenerated and saved in the meantime is newer than that and is kept.
 */
public final class RegionRewriter {

    /** Suffix of the temp files this class writes. Region folder listings ignore them. */
    public static final String TEMP_SUFFIX = ".chunkdust-tmp";

    /**
     * What a rewrite did.
     *
     * @param removed     chunks removed from the header
     * @param kept        chunks left in the file
     * @param fileDeleted the file was deleted because no chunk was left
     * @param newer       chunks in the delete set that were kept because they were saved after
     *                    {@code savedUpTo}
     * @param bytesFreed  file size before minus after, plus the size of deleted external chunk files
     */
    public record Outcome(int removed, int kept, boolean fileDeleted, long bytesFreed, int newer) {
        public static final Outcome NOTHING = new Outcome(0, 0, false, 0, 0);
    }

    private RegionRewriter() {
    }

    /**
     * Checks, without changing anything, that {@link #apply} can rewrite this file. A file that doesn't
     * exist or is empty is fine (there's nothing to remove).
     *
     * @return why the file can't be rewritten, or null if it can
     */
    public static String check(Path file, BitSet delete, long savedUpTo) {
        try {
            if (!Files.exists(file)) {
                return null;
            }
            if (!Files.isRegularFile(file)) {
                return file.getFileName() + " isn't a regular file";
            }
            long size = Files.size(file);
            if (size == 0) {
                return null;
            }
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                int[] header = readHeader(channel, size);
                return problem(file, header, size, header == null ? delete : removable(header, delete, savedUpTo));
            }
        } catch (IOException e) {
            return file.getFileName() + " can't be read: " + e.getMessage();
        }
    }

    /**
     * Removes every chunk whose header index is set in {@code delete}. A missing or empty file is left
     * alone. Deleted chunks' {@code .mcc} files are removed even if the header no longer lists the chunk,
     * which finishes a rewrite that was cut off after the move.
     *
     * @throws IOException if the file can't be read or written; the original is then unchanged
     *                     (a temp file may be left behind, it's removed by the next rewrite)
     */
    public static Outcome apply(Path file, BitSet delete, long savedUpTo) throws IOException {
        RegionPos pos = RegionPos.parseFileName(file.getFileName().toString())
                .orElseThrow(() -> new IllegalArgumentException("Not a region file name: " + file.getFileName()));
        Path temp = file.resolveSibling("." + file.getFileName() + TEMP_SUFFIX);
        Files.deleteIfExists(temp);

        if (Files.exists(file) && !Files.isRegularFile(file)) {
            throw new IOException(file.getFileName() + " isn't a regular file");
        }
        Outcome outcome = Outcome.NOTHING;
        BitSet newer = new BitSet(RegionFile.CHUNKS);
        if (Files.isRegularFile(file) && Files.size(file) > 0) {
            outcome = rewrite(file, temp, delete, savedUpTo, newer);
        }
        // A chunk that stays because it's newer keeps its external file too.
        BitSet externals = (BitSet) delete.clone();
        externals.andNot(newer);
        long mccBytes = deleteExternalFiles(file, pos, externals);
        if (mccBytes > 0) {
            outcome = new Outcome(outcome.removed(), outcome.kept(), outcome.fileDeleted(),
                    outcome.bytesFreed() + mccBytes, outcome.newer());
        }
        return outcome;
    }

    /**
     * @param newer filled with the chunks of the delete set that are kept because they're newer
     */
    private static Outcome rewrite(Path file, Path temp, BitSet delete, long savedUpTo, BitSet newer)
            throws IOException {
        long size;
        long newSize;
        int removed = 0;
        int kept = 0;
        boolean written = false;
        try (FileChannel in = FileChannel.open(file, StandardOpenOption.READ)) {
            size = in.size();
            int[] header = readHeader(in, size);
            if (header == null) {
                throw new IOException(problem(file, null, size, delete));
            }
            BitSet remove = removable(header, delete, savedUpTo);
            for (int i = delete.nextSetBit(0); i >= 0 && i < RegionFile.CHUNKS; i = delete.nextSetBit(i + 1)) {
                if (header[i] != 0 && !remove.get(i)) {
                    newer.set(i);
                }
            }
            String problem = problem(file, header, size, remove);
            if (problem != null) {
                throw new IOException(problem);
            }
            ByteBuffer newHeader = ByteBuffer.allocate(RegionFile.HEADER_BYTES);
            int sector = 2;
            for (int i = 0; i < RegionFile.CHUNKS; i++) {
                int location = header[i];
                if (location == 0) {
                    continue;
                }
                if (remove.get(i)) {
                    removed++;
                    continue;
                }
                kept++;
                int sectors = location & 0xFF;
                newHeader.putInt(i * 4, (sector << 8) | sectors);
                newHeader.putInt(RegionFile.SECTOR_BYTES + i * 4, header[RegionFile.CHUNKS + i]);
                sector += sectors;
            }
            newSize = (long) sector * RegionFile.SECTOR_BYTES;
            // With nothing removed there's nothing to write; with nothing kept the whole file is deleted
            // below, once it's closed.
            if (removed > 0 && kept > 0) {
                try (FileChannel out = FileChannel.open(temp, StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE)) {
                    writeFully(out, newHeader);
                    for (int i = 0; i < RegionFile.CHUNKS; i++) {
                        int location = header[i];
                        if (location != 0 && !remove.get(i)) {
                            copySectors(in, size, location >>> 8, location & 0xFF, out);
                        }
                    }
                    if (out.size() != newSize) {
                        throw new IOException("wrote " + out.size() + " bytes instead of " + newSize);
                    }
                    out.force(true);
                }
                written = true;
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        if (removed == 0) {
            return new Outcome(0, kept, false, 0, newer.cardinality());
        }
        if (kept == 0) {
            Files.delete(file);
            AtomicFiles.syncDirectory(file.toAbsolutePath().getParent());
            return new Outcome(removed, 0, true, size, 0);
        }
        boolean moved = false;
        try {
            if (!written) {
                throw new IllegalStateException("temp file missing");
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(temp);
            }
        }
        AtomicFiles.syncDirectory(file.toAbsolutePath().getParent());
        return new Outcome(removed, kept, false, Math.max(0, size - newSize), newer.cardinality());
    }

    /**
     * The chunks of the delete set that this file holds with a timestamp after {@code savedUpTo}. A missing,
     * empty or damaged file gives an empty set ({@link #apply} reports the damage).
     */
    public static BitSet newer(Path file, BitSet delete, long savedUpTo) throws IOException {
        BitSet newer = new BitSet(RegionFile.CHUNKS);
        if (!Files.isRegularFile(file)) {
            return newer;
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            int[] header = readHeader(channel, channel.size());
            if (header == null) {
                return newer;
            }
            BitSet remove = removable(header, delete, savedUpTo);
            for (int i = delete.nextSetBit(0); i >= 0 && i < RegionFile.CHUNKS; i = delete.nextSetBit(i + 1)) {
                if (header[i] != 0 && !remove.get(i)) {
                    newer.set(i);
                }
            }
        }
        return newer;
    }

    /** The chunks of the delete set that are present and were last saved at or before {@code savedUpTo}. */
    private static BitSet removable(int[] header, BitSet delete, long savedUpTo) {
        BitSet remove = new BitSet(RegionFile.CHUNKS);
        for (int i = delete.nextSetBit(0); i >= 0 && i < RegionFile.CHUNKS; i = delete.nextSetBit(i + 1)) {
            long savedAt = Integer.toUnsignedLong(header[RegionFile.CHUNKS + i]);
            if (header[i] != 0 && savedAt <= savedUpTo) {
                remove.set(i);
            }
        }
        return remove;
    }

    /**
     * Why a file can't be rewritten: a cut-off header, or a kept chunk whose location makes no sense.
     * Removed chunks may point anywhere, they're simply dropped.
     */
    private static String problem(Path file, int[] header, long size, BitSet remove) {
        if (header == null) {
            return file.getFileName() + ": the header is cut off";
        }
        for (int i = 0; i < RegionFile.CHUNKS; i++) {
            int location = header[i];
            if (location == 0 || remove.get(i)) {
                continue;
            }
            int offset = location >>> 8;
            int sectors = location & 0xFF;
            if (offset < 2 || sectors == 0 || (long) offset * RegionFile.SECTOR_BYTES >= size) {
                return file.getFileName() + ": chunk slot " + i + " has a broken location (sector " + offset
                        + ", " + sectors + " sectors, file is " + size + " bytes). The region is left alone.";
            }
        }
        return null;
    }

    /** Locations (0..1023) followed by timestamps (1024..2047), or null if the header is cut off. */
    private static int[] readHeader(FileChannel channel, long size) throws IOException {
        if (size < RegionFile.HEADER_BYTES) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.allocate(RegionFile.HEADER_BYTES);
        readFully(channel, buffer, 0);
        int[] header = new int[RegionFile.CHUNKS * 2];
        for (int i = 0; i < header.length; i++) {
            header[i] = buffer.getInt(i * 4);
        }
        return header;
    }

    /**
     * Copies a chunk's sectors as stored. If the file ends inside them (files that weren't padded to a
     * full sector), the rest is written as zeros, which is how Minecraft reads it too.
     */
    private static void copySectors(FileChannel in, long size, int offset, int sectors, FileChannel out)
            throws IOException {
        long start = (long) offset * RegionFile.SECTOR_BYTES;
        long length = (long) sectors * RegionFile.SECTOR_BYTES;
        long available = Math.min(length, size - start);
        long copied = 0;
        while (copied < available) {
            long n = in.transferTo(start + copied, available - copied, out);
            if (n <= 0) {
                throw new EOFException("Unexpected end of file while copying a chunk");
            }
            copied += n;
        }
        if (available < length) {
            writeFully(out, ByteBuffer.allocate((int) (length - available)));
        }
    }

    private static long deleteExternalFiles(Path file, RegionPos pos, BitSet delete) throws IOException {
        long bytes = 0;
        for (int i = delete.nextSetBit(0); i >= 0 && i < RegionFile.CHUNKS; i = delete.nextSetBit(i + 1)) {
            Path mcc = file.resolveSibling("c." + pos.chunkX(i) + "." + pos.chunkZ(i) + ".mcc");
            try {
                long mccSize = Files.size(mcc);
                Files.delete(mcc);
                bytes += mccSize;
            } catch (NoSuchFileException e) {
                // Most chunks have no external file.
            }
        }
        return bytes;
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int n = channel.read(buffer, pos);
            if (n < 0) {
                throw new EOFException("Unexpected end of file");
            }
            pos += n;
        }
    }

    private static void writeFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }
}
