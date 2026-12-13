package dev.zorve.chunkdust.region;

/**
 * Outcome of reading one chunk from a region file.
 *
 * @param data          the chunk's fields, or null if the chunk couldn't be read
 * @param problem       why the chunk couldn't be read, or null if it was read fine
 * @param compression   the compression id from the chunk header (without the external flag), or -1 if unknown
 * @param external      whether the data lives in a separate {@code c.X.Z.mcc} file
 */
public record ChunkReadResult(ChunkData data, String problem, int compression, boolean external) {

    public static ChunkReadResult ok(ChunkData data, int compression, boolean external) {
        return new ChunkReadResult(data, null, compression, external);
    }

    public static ChunkReadResult unreadable(String problem, int compression, boolean external) {
        return new ChunkReadResult(null, problem, compression, external);
    }

    public boolean readable() {
        return data != null;
    }
}
