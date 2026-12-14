package dev.zorve.chunkdust.util;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Runs code on the right thread on both Paper and Folia. Uses Paper's region-aware schedulers, which
 * Paper runs on the main thread and Folia runs on the owning region. Never use BukkitScheduler: it
 * throws on Folia.
 *
 * <ul>
 *   <li>{@link #global}: world-wide state such as force-loaded chunks and spawn location</li>
 *   <li>{@link #forPlayer}: anything touching a player (messages, boss bars, location, menus)</li>
 *   <li>{@link #forChunk}: blocks and chunk data at one place in a world</li>
 *   <li>{@link #async}: file and disk work</li>
 * </ul>
 */
public final class Tasks {

    private static final boolean FOLIA = detectFolia();

    private final Plugin plugin;

    public Tasks(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Whether the server runs Folia (regionised multithreading). */
    public static boolean isFolia() {
        return FOLIA;
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Runs on the global region (the main thread on Paper), on the next tick. */
    public void global(Runnable task) {
        Bukkit.getGlobalRegionScheduler().execute(plugin, task);
    }

    /** Runs on the global region after a delay. */
    public void globalLater(Runnable task, long ticks) {
        Bukkit.getGlobalRegionScheduler().runDelayed(plugin, scheduled -> task.run(), Math.max(1L, ticks));
    }

    /** Runs off the server threads. */
    public void async(Runnable task) {
        Bukkit.getAsyncScheduler().runNow(plugin, scheduled -> task.run());
    }

    /** Runs on the thread that owns the player. Skipped if the player has left. */
    public void forPlayer(Player player, Runnable task) {
        player.getScheduler().execute(plugin, task, null, 1L);
    }

    /** Runs on the region that owns the chunk (the main thread on Paper), on the next tick. */
    public void forChunk(World world, int chunkX, int chunkZ, Runnable task) {
        Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, task);
    }

    /** Runs where it's safe to talk to this sender: the player's own thread, or the global region. */
    public void forSender(CommandSender sender, Runnable task) {
        if (sender instanceof Player player) {
            forPlayer(player, task);
        } else {
            global(task);
        }
    }
}
