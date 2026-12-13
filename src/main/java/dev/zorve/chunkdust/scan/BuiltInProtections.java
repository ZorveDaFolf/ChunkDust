package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.WorldSettings;

/**
 * Protections that come straight from the world settings: the spawn radius and the keep-radius circle.
 * Everything that needs the live server (zones, force-loaded chunks, claims, player points) is part of the
 * {@link dev.zorve.chunkdust.protection.ProtectionSnapshot} instead. Immutable, so scan threads can share it.
 */
public final class BuiltInProtections implements ProtectionIndex {

    private static final Match SPAWN = new Match(Verdict.KEEP_SPAWN_RADIUS, "spawn radius");
    private static final Match KEEP_RADIUS = new Match(Verdict.KEEP_KEEP_RADIUS, "keep radius");

    private final int spawnX;
    private final int spawnZ;
    private final int spawnRadius;
    private final int keepCenterX;
    private final int keepCenterZ;
    private final int keepRadius;

    public BuiltInProtections(WorldSettings settings, int spawnBlockX, int spawnBlockZ) {
        this.spawnX = spawnBlockX;
        this.spawnZ = spawnBlockZ;
        this.spawnRadius = settings.keepSpawnRadius();
        this.keepCenterX = settings.keepRadius().resolveX(spawnBlockX);
        this.keepCenterZ = settings.keepRadius().resolveZ(spawnBlockZ);
        this.keepRadius = settings.keepRadius().radius();
    }

    @Override
    public Match find(int chunkX, int chunkZ) {
        if (spawnRadius > 0 && ChunkGeometry.touchesCircle(chunkX, chunkZ, spawnX, spawnZ, spawnRadius)) {
            return SPAWN;
        }
        if (keepRadius > 0 && ChunkGeometry.touchesCircle(chunkX, chunkZ, keepCenterX, keepCenterZ, keepRadius)) {
            return KEEP_RADIUS;
        }
        return null;
    }
}
