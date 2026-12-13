package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.WorldSettings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Totals and per-region details of a scan for one world. Thread-safe while the scan runs. */
public final class WorldScanResult {

    /** Default for how many unreadable chunks are listed by name. The rest are only counted. */
    public static final int DEFAULT_PROBLEM_SAMPLES = 25;

    private final WorldTarget target;
    private final int maxProblemSamples;
    private final long[] counts = new long[Verdict.values().length];
    private final Map<String, Long> keptBySource = new TreeMap<>();
    private final List<String> problems = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final List<RegionResult> regions = new ArrayList<>();
    private int regionFiles;
    private long regionBytes;
    private long bytesFreed;
    private long problemCount;

    public WorldScanResult(WorldTarget target) {
        this(target, DEFAULT_PROBLEM_SAMPLES);
    }

    public WorldScanResult(WorldTarget target, int maxProblemSamples) {
        this.target = target;
        this.maxProblemSamples = Math.max(0, maxProblemSamples);
    }

    public WorldTarget target() {
        return target;
    }

    public String worldName() {
        return target.worldName();
    }

    public WorldSettings settings() {
        return target.settings();
    }

    public synchronized void regionFiles(int files, long bytes) {
        this.regionFiles = files;
        this.regionBytes = bytes;
    }

    synchronized void count(Verdict verdict, String source, long bytes) {
        counts[verdict.ordinal()]++;
        if (verdict.delete()) {
            bytesFreed += bytes;
        } else if (source != null) {
            keptBySource.merge(source, 1L, Long::sum);
        }
    }

    synchronized void problem(String description) {
        problemCount++;
        if (problems.size() < maxProblemSamples) {
            problems.add(description);
        }
    }

    public synchronized void error(String description) {
        errors.add(description);
    }

    synchronized void addRegion(RegionResult region) {
        regions.add(region);
    }

    public synchronized long count(Verdict verdict) {
        return counts[verdict.ordinal()];
    }

    public synchronized Map<Verdict, Long> counts() {
        Map<Verdict, Long> map = new EnumMap<>(Verdict.class);
        for (Verdict v : Verdict.values()) {
            if (counts[v.ordinal()] > 0) {
                map.put(v, counts[v.ordinal()]);
            }
        }
        return map;
    }

    public synchronized long totalChunks() {
        long total = 0;
        for (long c : counts) {
            total += c;
        }
        return total;
    }

    public synchronized long toDelete() {
        long total = 0;
        for (Verdict v : Verdict.values()) {
            if (v.delete()) {
                total += counts[v.ordinal()];
            }
        }
        return total;
    }

    public synchronized long kept() {
        return totalChunks() - toDelete();
    }

    public synchronized long unreadable() {
        return counts[Verdict.KEEP_UNREADABLE.ordinal()] + counts[Verdict.DELETE_UNREADABLE.ordinal()];
    }

    /** Kept chunks by what protected them (spawn radius, force-loaded, a claim plugin, ...). */
    public synchronized Map<String, Long> keptBySource() {
        return Map.copyOf(keptBySource);
    }

    /** A sample of unreadable chunks with the reason, at most the configured number. */
    public synchronized List<String> problemSamples() {
        return List.copyOf(problems);
    }

    public synchronized long problemCount() {
        return problemCount;
    }

    /** Problems that stopped a region or the whole world from being scanned. */
    public synchronized List<String> errors() {
        return List.copyOf(errors);
    }

    public synchronized List<RegionResult> regions() {
        return Collections.unmodifiableList(new ArrayList<>(regions));
    }

    public synchronized int regionFiles() {
        return regionFiles;
    }

    public synchronized long regionBytes() {
        return regionBytes;
    }

    /** Estimated bytes freed: the sectors (and external files) of chunks that would be deleted. */
    public synchronized long bytesFreed() {
        return bytesFreed;
    }
}
