package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.protection.Zone;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Teleports a player to the middle of a zone, Folia-safe: the safe spot is looked up on the region that
 * owns the target chunk, the teleport itself runs on the player's thread with {@code teleportAsync}.
 */
final class ZoneTeleport {

    /** Ground that hurts or traps whoever stands on it. */
    private static final Set<Material> BAD_GROUND = EnumSet.of(Material.LAVA, Material.MAGMA_BLOCK,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.CACTUS, Material.POWDER_SNOW,
            Material.POINTED_DRIPSTONE);

    /** Blocks a player shouldn't stand in, even though they can walk through them. */
    private static final Set<Material> BAD_SPACE = EnumSet.of(Material.LAVA, Material.FIRE, Material.SOUL_FIRE,
            Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.POWDER_SNOW, Material.COBWEB,
            Material.END_PORTAL, Material.NETHER_PORTAL, Material.END_GATEWAY, Material.WATER);

    private ZoneTeleport() {
    }

    /** The zone's world if it's loaded: by UUID first, then by name. Safe on any thread. */
    static World world(Zone zone) {
        World world = zone.worldId() != null ? Bukkit.getWorld(zone.worldId()) : null;
        if (world == null && zone.worldName() != null) {
            world = Bukkit.getWorld(zone.worldName());
        }
        return world;
    }

    /** Starts the teleport. Call on the player's own thread; the player hears back in chat. */
    static void teleport(Gui gui, Player player, Zone zone) {
        World world = world(zone);
        if (world == null) {
            gui.deny(player);
            gui.plugin().messages().send(player, "gui.protections.teleport-no-world",
                    Placeholder.unparsed("name", zone.name()),
                    Placeholder.unparsed("world", zone.worldName() != null ? zone.worldName()
                            : String.valueOf(zone.worldId())));
            return;
        }
        // Middle of the zone in blocks. With an even width that's a chunk border; the block just west/north
        // of it is used.
        long midX = Math.floorDiv(((long) zone.minChunkX() << 4) + ((long) zone.maxChunkX() << 4) + 15, 2);
        long midZ = Math.floorDiv(((long) zone.minChunkZ() << 4) + ((long) zone.maxChunkZ() << 4) + 15, 2);
        int blockX = (int) midX;
        int blockZ = (int) midZ;
        int chunkX = blockX >> 4;
        int chunkZ = blockZ >> 4;
        Location here = player.getLocation();
        float yaw = here.getYaw();
        float pitch = here.getPitch();
        player.closeInventory();
        gui.plugin().messages().send(player, "gui.protections.teleporting", Placeholder.unparsed("name", zone.name()));
        onChunk(gui, player, zone, world, chunkX, chunkZ, () -> world.getChunkAtAsync(chunkX, chunkZ)
                .whenComplete((chunk, error) -> {
                    if (error != null) {
                        failed(gui, player, zone, error);
                        return;
                    }
                    // The future may complete on another thread; blocks are read on the owning region.
                    onChunk(gui, player, zone, world, chunkX, chunkZ,
                            () -> go(gui, player, zone, world, chunkX, chunkZ, blockX, blockZ, yaw, pitch));
                }));
    }

    /** Finds the spot and teleports. Runs on the region that owns the chunk. */
    private static void go(Gui gui, Player player, Zone zone, World world, int chunkX, int chunkZ, int blockX,
                           int blockZ, float yaw, float pitch) {
        Location spot;
        try {
            spot = safeSpot(world, chunkX, chunkZ, blockX, blockZ);
        } catch (RuntimeException e) {
            failed(gui, player, zone, e);
            return;
        }
        if (spot == null) {
            gui.tasks().forPlayer(player, () -> {
                gui.deny(player);
                gui.plugin().messages().send(player, "gui.protections.teleport-no-spot",
                        Placeholder.unparsed("name", zone.name()));
            });
            return;
        }
        spot.setYaw(yaw);
        spot.setPitch(pitch);
        gui.tasks().forPlayer(player, () -> player.teleportAsync(spot, PlayerTeleportEvent.TeleportCause.PLUGIN)
                .whenComplete((done, error) -> {
                    if (error != null) {
                        failed(gui, player, zone, error);
                    } else if (!Boolean.TRUE.equals(done)) {
                        // Another plugin cancelled the teleport.
                        gui.tasks().forPlayer(player, () -> gui.plugin().messages().send(player,
                                "gui.protections.teleport-cancelled"));
                    }
                }));
    }

    /** Runs on the region that owns the chunk; tells the player if that can't be scheduled. */
    private static void onChunk(Gui gui, Player player, Zone zone, World world, int chunkX, int chunkZ,
                                Runnable task) {
        try {
            gui.tasks().forChunk(world, chunkX, chunkZ, task);
        } catch (RuntimeException e) {
            // The world was unloaded in the meantime, or the scheduler refuses tasks while disabling.
            failed(gui, player, zone, e);
        }
    }

    private static void failed(Gui gui, Player player, Zone zone, Throwable error) {
        gui.plugin().getLogger().log(Level.WARNING, "Couldn't teleport " + player.getName() + " to zone "
                + zone.name(), error);
        gui.tasks().forPlayer(player, () -> {
            gui.deny(player);
            gui.plugin().messages().send(player, "gui.protections.teleport-failed",
                    Placeholder.unparsed("name", zone.name()));
        });
    }

    /**
     * A spot in the chunk where a player can stand, as close to the preferred column as possible, or null.
     * In worlds with a ceiling (the nether) only spots below the bedrock roof count. Call on the region
     * that owns the chunk.
     */
    static Location safeSpot(World world, int chunkX, int chunkZ, int preferX, int preferZ) {
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        List<int[]> columns = new ArrayList<>(256);
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                columns.add(new int[] {baseX + dx, baseZ + dz});
            }
        }
        columns.sort(Comparator.comparingLong(c -> square(c[0] - (long) preferX) + square(c[1] - (long) preferZ)));
        int min = world.getMinHeight();
        boolean ceiling = world.hasCeiling();
        // The highest block a player may stand in: below the roof in the nether, the build limit elsewhere.
        int top = ceiling ? Math.min(world.getMaxHeight(), min + world.getLogicalHeight()) - 1
                : world.getMaxHeight() - 1;
        for (int[] column : columns) {
            int x = column[0];
            int z = column[1];
            if (ceiling) {
                // From just under the roof downwards: the first space with two free blocks over safe ground.
                for (int feet = top - 1; feet > min; feet--) {
                    if (fits(world, x, feet, z, top)) {
                        return new Location(world, x + 0.5, feet, z + 0.5);
                    }
                }
            } else {
                int feet = world.getHighestBlockYAt(x, z) + 1;
                if (feet > min && fits(world, x, feet, z, top)) {
                    return new Location(world, x + 0.5, feet, z + 0.5);
                }
            }
        }
        return null;
    }

    private static boolean fits(World world, int x, int feet, int z, int top) {
        if (feet + 1 > top) {
            return false;
        }
        Block ground = world.getBlockAt(x, feet - 1, z);
        Block body = world.getBlockAt(x, feet, z);
        Block head = world.getBlockAt(x, feet + 1, z);
        return goodGround(ground) && free(body) && free(head);
    }

    private static boolean goodGround(Block block) {
        Material type = block.getType();
        return type == Material.WATER || (type.isSolid() && !BAD_GROUND.contains(type));
    }

    private static boolean free(Block block) {
        return block.isPassable() && !BAD_SPACE.contains(block.getType());
    }

    private static long square(long value) {
        return value * value;
    }
}
