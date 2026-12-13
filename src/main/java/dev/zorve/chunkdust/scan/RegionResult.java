package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.region.RegionPos;

/**
 * Per-chunk results of one region, stored compactly: a verdict code and InhabitedTime per header slot.
 * Written by one scan thread, read only after the scan is done.
 */
public final class RegionResult {

    private final RegionPos pos;
    private final byte[] verdicts = new byte[1024];
    private final int[] inhabited = new int[1024];
    private String problem;

    public RegionResult(RegionPos pos) {
        this.pos = pos;
    }

    public RegionPos pos() {
        return pos;
    }

    void set(int index, Verdict verdict, long inhabitedTicks) {
        verdicts[index] = verdict.code();
        // Capped at Integer.MAX_VALUE ticks (over 3 years), which is plenty for reports.
        inhabited[index] = (int) Math.min(Integer.MAX_VALUE, Math.max(0, inhabitedTicks));
    }

    /** Verdict for a header slot, or null if there is no chunk there. */
    public Verdict verdict(int index) {
        return Verdict.fromCode(verdicts[index]);
    }

    /** InhabitedTime in ticks (0 for unreadable chunks), capped at Integer.MAX_VALUE. */
    public int inhabitedTime(int index) {
        return inhabited[index];
    }

    /** Why the whole region couldn't be scanned, or null if it was scanned. */
    public String problem() {
        return problem;
    }

    void problem(String problem) {
        this.problem = problem;
    }
}
