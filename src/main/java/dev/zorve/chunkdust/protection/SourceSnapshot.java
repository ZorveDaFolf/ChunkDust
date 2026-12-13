package dev.zorve.chunkdust.protection;

import dev.zorve.chunkdust.scan.Verdict;
import java.util.List;
import java.util.Objects;

/**
 * Everything one protection source covered when the snapshot was taken: a claim plugin, the manual zones,
 * force-loaded chunks or player points.
 *
 * @param id      stable id, e.g. {@code griefdefender}, {@code zones}
 * @param name    name shown in reports, e.g. {@code GriefDefender}
 * @param verdict the keep reason chunks in these areas get
 * @param padding extra chunks kept around every area, applied when the snapshot is turned into a lookup
 * @param perArea count kept chunks per area ("zone spawn") instead of per source ("GriefDefender")
 * @param areas   the areas exactly as the source reported them, without padding
 */
public record SourceSnapshot(String id, String name, Verdict verdict, int padding, boolean perArea,
                             List<ChunkRect> areas) {

    public static final String ZONES = "zones";
    public static final String FORCE_LOADED = "force-loaded";
    public static final String PLAYERS = "players";

    public SourceSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(verdict, "verdict");
        if (verdict.delete()) {
            throw new IllegalArgumentException("A protection must keep chunks, not " + verdict);
        }
        if (padding < 0) {
            throw new IllegalArgumentException("Padding can't be negative: " + padding);
        }
        areas = List.copyOf(areas);
    }

    /** The name kept chunks are counted under in reports. */
    public String reportSource(ChunkRect area) {
        return perArea && area.label() != null ? name + " " + area.label() : name;
    }
}
