package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.WorldSettings;
import java.util.HashSet;
import java.util.Set;

/**
 * Protections that need no other plugin: spawn radius, the keep-radius circle and force-loaded chunks.
 * Immutable once built, so scan threads can share it.
 */
public final class BuiltInProtections implements ProtectionIndex {

    private static final Match SPAWN = new Match(Verdict.KEEP_SPAWN_RADIUS, "spawn radius");
    private static final Match KEEP_RADIUS = new Match(Verdict.KEEP_KEEP_RADIUS, "keep radius");
    private static final Match FORCE_LOADED = new Match(Verdict.KEEP_FORCE_LOADED, "force-loaded");

    private final int spawnX;
    private final int spawnZ;
    private final int spawnRadius;
    private final int keepCenterX;
    private final int keepCenterZ;
    private final int keepRadius;
    private final Set<Long> forceLoaded;

    /**
     * @param forceLoadedKeys chunk keys from {@link ChunkGeometry#chunkKey(int, int)}, read on the main thread
     */
    public BuiltInProtections(WorldSettings settings, int spawnBlockX, int spawnBlockZ, Set<Long> forceLoadedKeys) {
        this.spawnX = spawnBlockX;
        this.spawnZ = spawnBlockZ;
        this.spawnRadius = settings.keepSpawnRadius();
        this.keepCenterX = settings.keepRadius().resolveX(spawnBlockX);
        this.keepCenterZ = settings.keepRadius().resolveZ(spawnBlockZ);
        this.keepRadius = settings.keepRadius().radius();
        this.forceLoaded = Set.copyOf(new HashSet<>(forceLoadedKeys));
    }

    @Override
    public Match find(int chunkX, int chunkZ) {
        if (spawnRadius > 0 && ChunkGeometry.touchesCircle(chunkX, chunkZ, spawnX, spawnZ, spawnRadius)) {
            return SPAWN;
        }
        if (keepRadius > 0 && ChunkGeometry.touchesCircle(chunkX, chunkZ, keepCenterX, keepCenterZ, keepRadius)) {
            return KEEP_RADIUS;
        }
        if (!forceLoaded.isEmpty() && forceLoaded.contains(ChunkGeometry.chunkKey(chunkX, chunkZ))) {
            return FORCE_LOADED;
        }
        return null;
    }
}
