package dev.zorve.chunkdust.scan;

import java.time.Instant;
import java.util.List;

/**
 * A finished (or stopped) scan.
 *
 * @param id         report id, also used as the report file name
 * @param startedBy  player or "Console"
 */
public record ScanResult(String id, String startedBy, Instant startedAt, Instant finishedAt, State state,
                         List<WorldScanResult> worlds) {

    public enum State { COMPLETED, CANCELLED, FAILED }

    public ScanResult {
        worlds = List.copyOf(worlds);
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
