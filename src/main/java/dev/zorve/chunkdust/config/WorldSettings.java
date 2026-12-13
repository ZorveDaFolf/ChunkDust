package dev.zorve.chunkdust.config;

/**
 * Trim settings for one world, after merging the world's own section over {@code defaults}.
 *
 * @param enabled                whether this world may be scanned or trimmed at all
 * @param thresholdTicks         chunks below this InhabitedTime get deleted
 * @param deleteUnfinishedChunks delete chunks whose Status isn't full
 * @param keepUnreadableChunks   keep chunks whose data can't be read
 * @param keepSpawnRadius        blocks around world spawn that are always kept (0 = off)
 * @param keepRadius             circle that is always kept
 * @param maxRadius              everything outside this circle is deleted
 */
public record WorldSettings(
        boolean enabled,
        long thresholdTicks,
        boolean deleteUnfinishedChunks,
        boolean keepUnreadableChunks,
        int keepSpawnRadius,
        RadiusSetting keepRadius,
        RadiusSetting maxRadius) {

    /** Same settings with another threshold (used for --threshold overrides). */
    public WorldSettings withThreshold(long ticks) {
        return new WorldSettings(enabled, ticks, deleteUnfinishedChunks, keepUnreadableChunks,
                keepSpawnRadius, keepRadius, maxRadius);
    }
}
