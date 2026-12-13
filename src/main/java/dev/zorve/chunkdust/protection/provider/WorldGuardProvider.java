package dev.zorve.chunkdust.protection.provider;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionType;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionProvider;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.World;

/**
 * WorldGuard: every region with a physical area. The global region ({@code __global__}) is skipped, and
 * polygon regions are protected by their bounding box.
 *
 * <p>Only loaded when WorldGuard is enabled.
 */
final class WorldGuardProvider implements ProtectionProvider {

    /** WorldEdit 7.3+ has x()/z(); older FastAsyncWorldEdit builds only have getX()/getZ(). */
    private static volatile boolean recordAccessors = true;

    @Override
    public List<ChunkRect> snapshot(List<World> worlds, String providerId) {
        WorldGuardPlatform platform = WorldGuard.getInstance().getPlatform();
        List<ChunkRect> areas = new ArrayList<>();
        for (World world : worlds) {
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            RegionManager manager = platform.getRegionContainer().get(weWorld);
            if (manager == null) {
                if (!platform.getGlobalStateManager().get(weWorld).useRegions) {
                    continue; // regions are turned off for this world in WorldGuard's config
                }
                throw new IllegalStateException("WorldGuard has no region data for " + world.getName()
                        + ". It may have failed to load the regions; check the console.");
            }
            for (ProtectedRegion region : List.copyOf(manager.getRegions().values())) {
                if (region.getType() == RegionType.GLOBAL || !region.isPhysicalArea()) {
                    continue;
                }
                BlockVector3 min = region.getMinimumPoint();
                BlockVector3 max = region.getMaximumPoint();
                areas.add(ChunkRect.ofBlocks(world.getUID(), world.getName(), x(min), z(min), x(max), z(max),
                        providerId, "region " + region.getId()));
            }
        }
        return areas;
    }

    private static int x(BlockVector3 vector) {
        if (recordAccessors) {
            try {
                return vector.x();
            } catch (NoSuchMethodError e) {
                recordAccessors = false;
            }
        }
        return legacyX(vector);
    }

    private static int z(BlockVector3 vector) {
        if (recordAccessors) {
            try {
                return vector.z();
            } catch (NoSuchMethodError e) {
                recordAccessors = false;
            }
        }
        return legacyZ(vector);
    }

    @SuppressWarnings("removal")
    private static int legacyX(BlockVector3 vector) {
        return vector.getX();
    }

    @SuppressWarnings("removal")
    private static int legacyZ(BlockVector3 vector) {
        return vector.getZ();
    }
}
