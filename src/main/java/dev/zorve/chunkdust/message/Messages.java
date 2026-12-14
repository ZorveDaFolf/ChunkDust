package dev.zorve.chunkdust.message;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Loads messages.yml and renders entries with MiniMessage.
 * Keys missing from the server's copy fall back to the defaults bundled in the jar.
 */
public final class Messages {

    private static final String FILE_NAME = "messages.yml";

    private final JavaPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private YamlConfiguration config = new YamlConfiguration();

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        File file = new File(plugin.getDataFolder(), FILE_NAME);
        if (!file.exists()) {
            plugin.saveResource(FILE_NAME, false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource(FILE_NAME)) {
            if (in != null) {
                loaded.setDefaults(YamlConfiguration.loadConfiguration(
                        new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (java.io.IOException e) {
            plugin.getLogger().warning("Couldn't read the bundled messages.yml: " + e.getMessage());
        }
        config = loaded;
    }

    /** Raw MiniMessage string for a key, or a visible marker if the key doesn't exist. */
    public String raw(String key) {
        String value = config.getString(key);
        return value != null ? value : "<red>Missing message: " + key + "</red>";
    }

    public Component get(String key, TagResolver... resolvers) {
        return parse(raw(key), resolvers);
    }

    /** Renders MiniMessage text with the prefix and the given placeholders. */
    public Component parse(String text, TagResolver... resolvers) {
        TagResolver prefix = Placeholder.parsed("prefix", config.getString("prefix", ""));
        return miniMessage.deserialize(text, TagResolver.resolver(prefix, TagResolver.resolver(resolvers)));
    }

    /**
     * The lines of a key: a YAML list, or a string split at line breaks. A missing key gives one visible
     * marker line.
     */
    public java.util.List<String> rawLines(String key) {
        if (config.isList(key)) {
            return config.getStringList(key);
        }
        return java.util.List.of(raw(key).split("\n", -1));
    }

    public void send(CommandSender sender, String key, TagResolver... resolvers) {
        sender.sendMessage(get(key, resolvers));
    }
}
