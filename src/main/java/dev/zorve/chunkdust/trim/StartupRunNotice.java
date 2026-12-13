package dev.zorve.chunkdust.trim;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

/** Tells admins who join what the trim at this start did, once per player until the next restart. */
public final class StartupRunNotice implements Listener {

    /** Permission of the players who are told. */
    public static final String PERMISSION = "chunkdust.notify";

    private final Plugin plugin;
    private final BiConsumer<CommandSender, TrimStartup.Run> send;
    private final TrimStartup.Run run;
    private final Set<UUID> told = ConcurrentHashMap.newKeySet();

    public StartupRunNotice(Plugin plugin, BiConsumer<CommandSender, TrimStartup.Run> send, TrimStartup.Run run) {
        this.plugin = plugin;
        this.send = send;
        this.run = run;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission(PERMISSION) && told.add(player.getUniqueId())) {
            // A short delay so the message isn't buried under the join messages.
            player.getScheduler().runDelayed(plugin, task -> send.accept(player, run), null, 40L);
        }
    }
}
