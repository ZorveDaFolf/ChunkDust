package dev.zorve.chunkdust.protection.provider;

import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionProvider;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * GriefPrevention: every top-level claim, admin claims included. Subclaims lie within their parent.
 *
 * <p>Only loaded when GriefPrevention is enabled.
 */
final class GriefPreventionProvider implements ProtectionProvider {

    @Override
    public List<ChunkRect> snapshot(List<World> worlds, String providerId) {
        Set<UUID> wanted = new HashSet<>();
        for (World world : worlds) {
            wanted.add(world.getUID());
        }
        List<ChunkRect> areas = new ArrayList<>();
        // getClaims() is a view of a live list: copy it first.
        for (Claim claim : new ArrayList<>(GriefPrevention.instance.dataStore.getClaims())) {
            Location lesser = claim.getLesserBoundaryCorner();
            Location greater = claim.getGreaterBoundaryCorner();
            World world;
            try {
                world = lesser.getWorld();
            } catch (IllegalArgumentException e) {
                // Paper throws when the world the location points to was unloaded. If it was loaded again
                // under the same name, this claim may well be in a world we scan, so don't guess.
                throw new IllegalStateException("claim #" + claim.getID() + " points to a world that was unloaded."
                        + " Load that world again or restart the server, then try again", e);
            }
            if (world == null) {
                throw new IllegalStateException("claim #" + claim.getID() + " has no world");
            }
            if (!wanted.contains(world.getUID())) {
                continue;
            }
            areas.add(ChunkRect.ofBlocks(world.getUID(), world.getName(), lesser.getBlockX(), lesser.getBlockZ(),
                    greater.getBlockX(), greater.getBlockZ(), providerId,
                    (claim.isAdminClaim() ? "admin claim #" : "claim #") + claim.getID()));
        }
        return areas;
    }
}
