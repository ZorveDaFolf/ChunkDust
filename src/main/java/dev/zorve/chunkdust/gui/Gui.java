package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.util.Tasks;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Everything the menus share: text, sounds, the chat prompt, config writes and the command logic they
 * reuse. One per plugin instance.
 */
public final class Gui {

    private static final Sound CLICK = Sound.sound(Key.key("minecraft:ui.button.click"), Sound.Source.MASTER, 0.5f, 1f);
    private static final Sound DENY = Sound.sound(Key.key("minecraft:entity.villager.no"), Sound.Source.MASTER, 0.7f, 1f);
    private static final Sound SUCCESS =
            Sound.sound(Key.key("minecraft:entity.player.levelup"), Sound.Source.MASTER, 0.6f, 1.2f);

    private final ChunkDustPlugin plugin;
    private final DustCommand commands;
    private final GuiText text;
    private final ChatPrompt prompt;
    private final ConfigEditor config;
    private final WorldCards worldCards;

    public Gui(ChunkDustPlugin plugin, DustCommand commands) {
        this.plugin = plugin;
        this.commands = commands;
        this.text = new GuiText(plugin.messages());
        this.prompt = new ChatPrompt(plugin, this);
        this.config = new ConfigEditor(plugin);
        this.worldCards = new WorldCards(this);
        plugin.getServer().getPluginManager().registerEvents(new MenuListener(this), plugin);
        plugin.getServer().getPluginManager().registerEvents(prompt, plugin);
    }

    public ChunkDustPlugin plugin() {
        return plugin;
    }

    public Tasks tasks() {
        return plugin.tasks();
    }

    /** The command handlers, so menus do exactly what the commands do. */
    public DustCommand commands() {
        return commands;
    }

    public GuiText text() {
        return text;
    }

    public ChatPrompt prompt() {
        return prompt;
    }

    public ConfigEditor config() {
        return config;
    }

    public WorldCards worldCards() {
        return worldCards;
    }

    /** Opens the main menu. Call on the player's own thread. */
    public void openMain(Player player) {
        new MainMenu(this, player).open();
    }

    /** A breadcrumb title: {@code ChunkDust > part > part}. */
    public Component title(Component... parts) {
        Component title = plugin.messages().get("gui.title.root");
        Component separator = plugin.messages().get("gui.title.separator");
        for (Component part : parts) {
            title = title.append(separator).append(part);
        }
        return title;
    }

    /** A breadcrumb title from keys under {@code gui.title.}: {@code crumbs("trim", "threshold")}. */
    public Component crumbs(String... keys) {
        Component[] parts = new Component[keys.length];
        for (int i = 0; i < keys.length; i++) {
            parts[i] = plugin.messages().get("gui.title." + keys[i]);
        }
        return title(parts);
    }

    // ---- sounds ----

    public void click(Player player) {
        play(player, CLICK);
    }

    public void deny(Player player) {
        play(player, DENY);
    }

    public void success(Player player) {
        play(player, SUCCESS);
    }

    private void play(Player player, Sound sound) {
        if (plugin.pluginConfig().guiSounds()) {
            player.playSound(sound, Sound.Emitter.self());
        }
    }

    /** Draws a live menu again every second until it's closed. */
    void refreshWhileOpen(Menu menu) {
        menu.player().getScheduler().runAtFixedRate(plugin, task -> {
            if (!menu.isOpen()) {
                task.cancel();
                return;
            }
            menu.redraw();
        }, null, 20L, 20L);
    }

    /**
     * Closes every open ChunkDust menu. Called when the plugin is disabled: with the listener gone, items
     * could be taken out of a menu that stays open.
     */
    public void closeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu) {
                    player.closeInventory();
                }
            } catch (RuntimeException ignored) {
                // Folia refuses this off the player's thread; the server is stopping then anyway.
            }
        }
    }
}
