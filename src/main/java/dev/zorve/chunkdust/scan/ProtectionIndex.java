package dev.zorve.chunkdust.scan;

/**
 * Answers "is this chunk protected, and by what?" for one world. Implementations must be safe to call
 * from several scan threads at once, so they're built on the main thread and never change afterwards.
 */
public interface ProtectionIndex {

    /** A protection that covers a chunk. {@code source} names it in reports, e.g. "GriefDefender". */
    record Match(Verdict verdict, String source) {
        public Match {
            if (verdict.delete()) {
                throw new IllegalArgumentException("A protection must keep the chunk: " + verdict);
            }
        }
    }

    /** The first protection covering the chunk, or null if nothing protects it. */
    Match find(int chunkX, int chunkZ);

    ProtectionIndex NONE = (x, z) -> null;
}
