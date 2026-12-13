package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.world.DimensionFolder;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Everything a scan needs to know about one world, captured on the global region thread (the main thread on
 * Paper) so scan threads never touch the Bukkit API.
 */
public record WorldTarget(
        String worldName,
        UUID worldId,
        World.Environment environment,
        DimensionFolder folder,
        WorldSettings settings,
        int spawnBlockX,
        int spawnBlockZ,
        ChunkRules rules) {

    /**
     * Captures a world. Must run on the global region thread: force-loaded chunks can only be read there.
     *
     * @param thresholdOverride ticks from --threshold, or null to use the configured threshold
     */
    public static WorldTarget capture(World world, PluginConfig config, Long thresholdOverride) {
        WorldSettings settings = config.world(world.getName());
        if (thresholdOverride != null) {
            settings = settings.withThreshold(thresholdOverride);
        }
        Location spawn = world.getSpawnLocation();
        Set<Long> forceLoaded = new HashSet<>();
        if (config.forceLoadedChunks()) {
            for (Chunk chunk : world.getForceLoadedChunks()) {
                forceLoaded.add(ChunkGeometry.chunkKey(chunk.getX(), chunk.getZ()));
            }
        }
        ProtectionIndex protections = new BuiltInProtections(settings, spawn.getBlockX(), spawn.getBlockZ(), forceLoaded);
        Set<String> blockEntityIds = config.blockEntitiesEnabled() ? config.blockEntityIds() : Set.of();
        return new WorldTarget(world.getName(), world.getUID(), world.getEnvironment(), DimensionFolder.of(world),
                settings, spawn.getBlockX(), spawn.getBlockZ(), new ChunkRules(settings, protections, blockEntityIds,
                spawn.getBlockX(), spawn.getBlockZ()));
    }
}
