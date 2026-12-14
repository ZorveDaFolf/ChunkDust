package dev.zorve.chunkdust.gui;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * Asks a player to type a value in chat (a zone name, a custom threshold). The menu closes while they
 * type, the answer never shows up in chat, and the question times out after 30 seconds. Typing
 * {@code cancel} gives up.
 */
public final class ChatPrompt implements Listener {

    /** How long a question waits for an answer. */
    public static final long TIMEOUT_TICKS = 30L * 20L;

    private record Pending(long id, Consumer<String> answer, Runnable cancelled) {
    }

    /** An answer that was just taken, so the same message in the other chat event is swallowed too. */
    private record Taken(String text, long at) {
    }

    private final Plugin plugin;
    private final Gui gui;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Taken> taken = new ConcurrentHashMap<>();
    private long nextId;

    ChatPrompt(Plugin plugin, Gui gui) {
        this.plugin = plugin;
        this.gui = gui;
    }

    /**
     * Closes the player's menu and asks a question. Call on the player's own thread. Both callbacks run on
     * the player's thread; {@code cancelled} also runs on a timeout or when the player types "cancel".
     *
     * @param questionKey message under gui. explaining what to type
     */
    public void ask(Player player, String questionKey, Consumer<String> answer, Runnable cancelled) {
        long id;
        synchronized (this) {
            id = ++nextId;
        }
        pending.put(player.getUniqueId(), new Pending(id, answer, cancelled));
        player.closeInventory();
        player.sendMessage(gui.text().get(questionKey));
        player.sendMessage(gui.text().get("gui.prompt.how",
                Placeholder.unparsed("seconds", String.valueOf(TIMEOUT_TICKS / 20L))));
        player.getScheduler().runDelayed(plugin, task -> {
            Pending current = pending.get(player.getUniqueId());
            if (current != null && current.id() == id && pending.remove(player.getUniqueId(), current)) {
                player.sendMessage(gui.text().get("gui.prompt.timed-out"));
                current.cancelled().run();
            }
        }, null, TIMEOUT_TICKS);
    }

    /** Whether the player is being asked something right now. */
    public boolean isAsking(Player player) {
        return pending.containsKey(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        if (take(event.getPlayer(), text)) {
            event.setCancelled(true);
        }
    }

    /** Some chat plugins still use the old chat event, so answers are taken from that one too. */
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLegacyChat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
        if (take(event.getPlayer(), event.getMessage())) {
            event.setCancelled(true);
        }
    }

    /** Takes the message as an answer if a question is open. Runs on a chat thread. */
    private boolean take(Player player, String text) {
        UUID id = player.getUniqueId();
        Pending question = pending.remove(id);
        if (question == null) {
            // Paper fires both chat events for one message: swallow the second copy too.
            Taken last = taken.get(id);
            return last != null && last.text().equals(text) && System.currentTimeMillis() - last.at() < 2000L;
        }
        taken.put(id, new Taken(text, System.currentTimeMillis()));
        String answer = text.trim();
        gui.tasks().forPlayer(player, () -> {
            if (answer.equalsIgnoreCase("cancel")) {
                player.sendMessage(gui.text().get("gui.prompt.cancelled"));
                question.cancelled().run();
            } else {
                question.answer().accept(answer);
            }
        });
        return true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
        taken.remove(event.getPlayer().getUniqueId());
    }
}
