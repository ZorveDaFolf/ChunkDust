package dev.zorve.chunkdust.config;

/**
 * Trim settings for one world, after merging the world's own section over {@code defaults}.
 *
 * @param enabled                whether this world may be scanned or trimmed at all
 * @param thresholdTicks         chunks below this InhabitedTime get deleted
 * @param deleteUnfinishedChunks delete chunks whose Status isn't full
 * @param keepUnreadableChunks   keep chunks whose data can't be read
 * @param keepSpawnRadius        blocks around world spawn that are always kept (0 = off)
 * @param keepRadiusCenterX      center of the always-keep circle (block x)
 * @param keepRadiusCenterZ      center of the always-keep circle (block z)
 * @param keepRadius             radius of the always-keep circle in blocks (0 = off)
 * @param maxRadius              delete everything further than this from 0,0, in blocks (0 = off)
 */
public record WorldSettings(
        boolean enabled,
        long thresholdTicks,
        boolean deleteUnfinishedChunks,
        boolean keepUnreadableChunks,
        int keepSpawnRadius,
        int keepRadiusCenterX,
        int keepRadiusCenterZ,
        int keepRadius,
        int maxRadius) {

    /** Same settings with another threshold (used for --threshold overrides). */
    public WorldSettings withThreshold(long ticks) {
        return new WorldSettings(enabled, ticks, deleteUnfinishedChunks, keepUnreadableChunks,
                keepSpawnRadius, keepRadiusCenterX, keepRadiusCenterZ, keepRadius, maxRadius);
    }
}
