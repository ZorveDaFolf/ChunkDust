package dev.zorve.chunkdust.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Player logout positions and respawn points, read through the server's own player API so it works with
 * every supported Minecraft version (the player data folder and format changed over time).
 *
 * <p>Respawn points are read without validating them. Validating would load the chunk the bed is in, which
 * is slow, and on Folia not allowed from the global region:
 * <ul>
 *   <li>Paper 1.21.x and newer: {@code OfflinePlayer#getRespawnLocation(false)}, looked up at runtime
 *       because the 1.20.6 API we compile against doesn't have it.</li>
 *   <li>Older servers: {@code HumanEntity#getPotentialBedLocation()} for online players, and
 *       {@code OfflinePlayer#getRespawnLocation()} for offline players, which on those versions only reads
 *       the saved data.</li>
 * </ul>
 */
public final class PlayerPoints {

    /** {@code Location getRespawnLocation(boolean loadLocationAndValidate)}, or null on older servers. */
    private static final MethodHandle RESPAWN_UNCHECKED = findRespawnUnchecked();

    private PlayerPoints() {
    }

    /**
     * One saved position of one player.
     *
     * @param area the chunks it protects, or null when its world isn't loaded (then it protects nothing)
     */
    public record Point(UUID playerId, ChunkRect area) {
    }

    /** Online players found by {@link #captureOnline}, and their points. */
    public record Online(Set<UUID> playerIds, List<Point> points) {
        public Online {
            playerIds = Set.copyOf(playerIds);
            points = List.copyOf(points);
        }
    }

    /**
     * The areas that protect chunks in the worlds being looked at.
     *
     * @param unresolved points left out because their world isn't loaded
     */
    public record Selection(List<ChunkRect> areas, int unresolved) {
        public Selection {
            areas = List.copyOf(areas);
        }
    }

    private static MethodHandle findRespawnUnchecked() {
        try {
            return MethodHandles.publicLookup().findVirtual(OfflinePlayer.class, "getRespawnLocation",
                    MethodType.methodType(Location.class, boolean.class));
        } catch (NoSuchMethodException | IllegalAccessException e) {
            return null;
        }
    }

    /**
     * Points of everyone online: where they stand now (where they'd log out if the server stopped) and their
     * respawn point. Call on the global region thread; both reads only copy fields, no chunk is touched.
     */
    public static Online captureOnline(ProtectionSettings settings) {
        Set<UUID> ids = new HashSet<>();
        List<Point> points = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            ids.add(player.getUniqueId());
            collect(player, player.getName(), settings, points);
        }
        return new Online(ids, points);
    }

    /**
     * Points of every player who isn't in {@code skip}, from their saved data, in every world. Reads one
     * file per player, so run it off the server threads.
     */
    public static List<Point> readOffline(ProtectionSettings settings, Set<UUID> skip) {
        List<Point> points = new ArrayList<>();
        for (OfflinePlayer player : Bukkit.getOfflinePlayers()) {
            if (skip.contains(player.getUniqueId())) {
                continue;
            }
            String name = player.getName();
            collect(player, name != null ? name : player.getUniqueId().toString(), settings, points);
        }
        return points;
    }

    /**
     * The areas of the points that lie in the given worlds, leaving out the players in {@code skipPlayers}
     * (whose fresher points come from somewhere else). Points whose world isn't loaded are counted.
     */
    public static Selection select(Collection<Point> points, Set<UUID> worldIds, Set<UUID> skipPlayers) {
        List<ChunkRect> areas = new ArrayList<>();
        int unresolved = 0;
        for (Point point : points) {
            if (skipPlayers.contains(point.playerId())) {
                continue;
            }
            if (point.area() == null) {
                unresolved++;
            } else if (worldIds.contains(point.area().worldId())) {
                areas.add(point.area());
            }
        }
        return new Selection(areas, unresolved);
    }

    private static void collect(OfflinePlayer player, String name, ProtectionSettings settings, List<Point> out) {
        int radius = settings.playerRadius();
        UUID id = player.getUniqueId();
        if (settings.playerLastLogout()) {
            add(out, id, player.getLocation(), radius, name + " logout point");
        }
        if (settings.playerRespawnPoints()) {
            add(out, id, respawnLocation(player), radius, name + " respawn point");
        }
    }

    private static Location respawnLocation(OfflinePlayer player) {
        if (RESPAWN_UNCHECKED != null) {
            try {
                return (Location) RESPAWN_UNCHECKED.invokeExact(player, false);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
        if (player instanceof Player online) {
            return online.getPotentialBedLocation();
        }
        return player.getRespawnLocation();
    }

    private static void add(List<Point> out, UUID playerId, Location location, int radius, String label) {
        if (location == null) {
            return; // nothing saved
        }
        World world;
        try {
            world = location.getWorld();
        } catch (IllegalArgumentException e) {
            world = null; // the world was unloaded
        }
        if (world == null) {
            out.add(new Point(playerId, null));
            return;
        }
        out.add(new Point(playerId,
                area(world.getUID(), world.getName(), location.getX(), location.getZ(), radius, label)));
    }

    /** The chunks within {@code radius} chunks of a position given in (fractional) block coordinates. */
    public static ChunkRect area(UUID worldId, String worldName, double x, double z, int radius, String label) {
        int chunkX = ((int) Math.floor(x)) >> 4;
        int chunkZ = ((int) Math.floor(z)) >> 4;
        return ChunkRect.around(worldId, worldName, chunkX, chunkZ, radius, SourceSnapshot.PLAYERS, label);
    }
}
