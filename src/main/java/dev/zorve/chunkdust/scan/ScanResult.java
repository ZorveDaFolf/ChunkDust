package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.protection.ProtectionSummary;
import java.time.Instant;
import java.util.List;

/**
 * A finished (or stopped) scan.
 *
 * @param id                  report id, also used as the report file name
 * @param startedBy           player or "Console"
 * @param protections         what each protection source contributed (claims, zones, player points ...)
 * @param protectionWarnings  sources that failed and were left out because abort-if-provider-fails is off
 */
public record ScanResult(String id, String startedBy, Instant startedAt, Instant finishedAt, State state,
                         List<WorldScanResult> worlds, List<ProtectionSummary> protections,
                         List<String> protectionWarnings) {

    public enum State { COMPLETED, CANCELLED, FAILED }

    public ScanResult {
        worlds = List.copyOf(worlds);
        protections = List.copyOf(protections);
        protectionWarnings = List.copyOf(protectionWarnings);
    }

    /** A result without protection details. */
    public ScanResult(String id, String startedBy, Instant startedAt, Instant finishedAt, State state,
                      List<WorldScanResult> worlds) {
        this(id, startedBy, startedAt, finishedAt, state, worlds, List.of(), List.of());
    }

    /** The same result with protection details attached. */
    public ScanResult withProtections(List<ProtectionSummary> summaries, List<String> warnings) {
        return new ScanResult(id, startedBy, startedAt, finishedAt, state, worlds, summaries, warnings);
    }

    public long totalChunks() {
        return worlds.stream().mapToLong(WorldScanResult::totalChunks).sum();
    }

    public long toDelete() {
        return worlds.stream().mapToLong(WorldScanResult::toDelete).sum();
    }

    public long kept() {
        return worlds.stream().mapToLong(WorldScanResult::kept).sum();
    }

    public long unreadable() {
        return worlds.stream().mapToLong(WorldScanResult::unreadable).sum();
    }

    public long bytesFreed() {
        return worlds.stream().mapToLong(WorldScanResult::bytesFreed).sum();
    }

    public boolean hasErrors() {
        return worlds.stream().anyMatch(w -> !w.errors().isEmpty());
    }
}
