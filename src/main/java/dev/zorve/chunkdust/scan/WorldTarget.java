package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.world.DimensionFolder;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Everything a scan needs to know about one world. The world data is captured on the global region thread
 * (the main thread on Paper) so scan threads never touch the Bukkit API.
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
     * A world's data without the rules, captured on the global region thread before the protection snapshot
     * is ready.
     */
    public record Capture(String worldName, UUID worldId, World.Environment environment, DimensionFolder folder,
                          WorldSettings settings, int spawnBlockX, int spawnBlockZ) {

        /** Turns the capture into a target. Pure data, any thread. */
        public WorldTarget withProtections(ProtectionSnapshot protections, Set<String> keepBlockEntityIds) {
            ProtectionIndex index = ProtectionIndex.combine(
                    protections.indexFor(worldId, worldName),
                    new BuiltInProtections(settings, spawnBlockX, spawnBlockZ));
            return new WorldTarget(worldName, worldId, environment, folder, settings, spawnBlockX, spawnBlockZ,
                    new ChunkRules(settings, index, keepBlockEntityIds, spawnBlockX, spawnBlockZ));
        }
    }

    /**
     * Captures a world's data. Call on the global region thread.
     *
     * @param thresholdOverride ticks from --threshold, or null to use the configured threshold
     */
    public static Capture capture(World world, PluginConfig config, Long thresholdOverride) {
        WorldSettings settings = config.world(world.getName());
        if (thresholdOverride != null) {
            settings = settings.withThreshold(thresholdOverride);
        }
        Location spawn = world.getSpawnLocation();
        return new Capture(world.getName(), world.getUID(), world.getEnvironment(), DimensionFolder.of(world),
                settings, spawn.getBlockX(), spawn.getBlockZ());
    }

    /** Block entity ids that keep a chunk with this config, or an empty set when the check is off. */
    public static Set<String> keepBlockEntityIds(PluginConfig config) {
        return config.blockEntitiesEnabled() ? config.blockEntityIds() : Set.of();
    }
}
