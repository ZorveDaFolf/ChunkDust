package dev.zorve.chunkdust.region;

import java.util.List;

/**
 * The few fields ChunkDust reads from a chunk's NBT.
 *
 * @param dataVersion    the chunk's DataVersion, or -1 if it has none (very old chunks)
 * @param hasPosition    whether both xPos and zPos were present
 * @param xPos           chunk x as stored in the chunk (only meaningful if {@code hasPosition})
 * @param zPos           chunk z as stored in the chunk (only meaningful if {@code hasPosition})
 * @param hasInhabitedTime whether InhabitedTime was present
 * @param inhabitedTime  InhabitedTime in ticks
 * @param status         raw Status string ("minecraft:full", or "full" in old chunks), or null if missing
 * @param legacyLayout   true if the data was wrapped in a "Level" compound (chunks saved before 1.18)
 * @param blockEntityIds block entity ids, only filled when they were asked for, otherwise empty
 */
public record ChunkData(
        int dataVersion,
        boolean hasPosition,
        int xPos,
        int zPos,
        boolean hasInhabitedTime,
        long inhabitedTime,
        String status,
        boolean legacyLayout,
        List<String> blockEntityIds) {

    public ChunkData {
        blockEntityIds = List.copyOf(blockEntityIds);
    }

    /** Status without the "minecraft:" namespace, or null if there was no Status. */
    public String statusPath() {
        if (status == null) {
            return null;
        }
        return status.startsWith("minecraft:") ? status.substring("minecraft:".length()) : status;
    }

    /**
     * Whether the chunk finished generating. Chunks with no Status at all (saved before 1.14)
     * count as finished, because they can't be proven unfinished.
     */
    public boolean isFullyGenerated() {
        String path = statusPath();
        return path == null || path.equals("full");
    }
}
