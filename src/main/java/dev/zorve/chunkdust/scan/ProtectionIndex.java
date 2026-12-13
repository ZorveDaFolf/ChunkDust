package dev.zorve.chunkdust.scan;

/**
 * Answers "is this chunk protected, and by what?" for one world. Implementations must be safe to call
 * from several scan threads at once, so they're built on the main thread and never change afterwards.
 */
public interface ProtectionIndex {

    /**
     * A protection that covers a chunk.
     *
     * @param source names the protection in reports and counts, e.g. "GriefDefender" or "spawn radius"
     * @param detail which area exactly, e.g. a claim owner or zone name; null if there's nothing to add
     */
    record Match(Verdict verdict, String source, String detail) {
        public Match {
            if (verdict.delete()) {
                throw new IllegalArgumentException("A protection must keep the chunk: " + verdict);
            }
        }

        public Match(Verdict verdict, String source) {
            this(verdict, source, null);
        }
    }

    /** The first protection covering the chunk, or null if nothing protects it. */
    Match find(int chunkX, int chunkZ);

    ProtectionIndex NONE = (x, z) -> null;

    /**
     * Combines indexes. When several cover a chunk, the match whose verdict comes first in {@link Verdict}
     * wins (zones before spawn radius before force-loaded before claims before player points), and on a tie
     * the index listed first wins. That keeps the reported reason in the order the rules are documented.
     */
    static ProtectionIndex combine(ProtectionIndex... indexes) {
        ProtectionIndex[] copy = indexes.clone();
        return (x, z) -> {
            Match best = null;
            for (ProtectionIndex index : copy) {
                Match match = index.find(x, z);
                if (match != null && (best == null || match.verdict().ordinal() < best.verdict().ordinal())) {
                    best = match;
                }
            }
            return best;
        };
    }
}
