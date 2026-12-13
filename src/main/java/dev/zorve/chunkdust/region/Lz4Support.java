package dev.zorve.chunkdust.region;

import java.io.InputStream;

/**
 * LZ4 chunk decompression through lz4-java, which the server ships (vanilla uses it).
 * The lz4 classes are only touched inside {@link Streams}, so ChunkDust still loads if they're missing;
 * LZ4 chunks then count as unreadable and are kept.
 */
final class Lz4Support {

    static final boolean AVAILABLE = detect();

    private Lz4Support() {
    }

    private static boolean detect() {
        try {
            Class.forName("net.jpountz.lz4.LZ4BlockInputStream", false, Lz4Support.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** Wraps a stream of LZ4 block-format data. Only call when {@link #AVAILABLE} is true. */
    static InputStream wrap(InputStream compressed) {
        return Streams.wrap(compressed);
    }

    private static final class Streams {
        static InputStream wrap(InputStream compressed) {
            // Vanilla writes with new LZ4BlockOutputStream(out), so the defaults match.
            return new net.jpountz.lz4.LZ4BlockInputStream(compressed);
        }
    }
}
