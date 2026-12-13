package dev.zorve.chunkdust.protection.provider;

import com.griefdefender.api.GriefDefender;
import com.griefdefender.api.claim.Claim;
import com.griefdefender.api.claim.ClaimManager;
import com.griefdefender.lib.flowpowered.math.vector.Vector3i;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;

/**
 * GriefDefender: every top-level claim (basic, admin and town claims). Subdivisions and claims inside a
 * town lie within their parent, so the parent already covers them. Wilderness is skipped.
 *
 * <p>Only loaded when GriefDefender is enabled.
 */
final class GriefDefenderProvider implements ProtectionProvider {

    @Override
    public List<ChunkRect> snapshot(List<World> worlds, String providerId) {
        List<ChunkRect> areas = new ArrayList<>();
        for (World world : worlds) {
            UUID worldId = world.getUID();
            ClaimManager manager = GriefDefender.getCore().getClaimManager(worldId);
            if (manager == null) {
                // The API doesn't say why there's no manager (claims turned off in this world, or the world's
                // claim data failed to load), so this can't be read as "no claims here".
                throw new IllegalStateException("GriefDefender has no claim data for the world " + world.getName()
                        + ". If claims are turned off in that world on purpose, set"
                        + " protection.providers." + providerId + ".enabled: false (GriefDefender's claims are"
                        + " then not protected in any world)");
            }
            // The set is live and not thread-safe: copy it before walking it.
            for (Claim claim : List.copyOf(manager.getWorldClaims())) {
                if (claim.isWilderness()) {
                    continue;
                }
                Vector3i lesser = claim.getLesserBoundaryCorner();
                Vector3i greater = claim.getGreaterBoundaryCorner();
                areas.add(ChunkRect.ofBlocks(worldId, world.getName(), lesser.getX(), lesser.getZ(),
                        greater.getX(), greater.getZ(), providerId, label(claim)));
            }
        }
        return areas;
    }

    private static String label(Claim claim) {
        if (claim.isAdminClaim()) {
            return "admin claim";
        }
        String owner = claim.getOwnerName();
        return owner == null || owner.isBlank() ? "claim" : owner + "'s claim";
    }
}
