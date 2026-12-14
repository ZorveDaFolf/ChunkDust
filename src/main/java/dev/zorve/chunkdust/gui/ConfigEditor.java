package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Writes menu changes back to config.yml and applies them right away, like {@code /dust reload}. The file
 * is read fresh from disk before every change, so edits made by hand since the last reload aren't lost,
 * and comments are kept. A config.yml that can't be parsed is never overwritten.
 */
public final class ConfigEditor {

    private final ChunkDustPlugin plugin;

    ConfigEditor(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    private File file() {
        return new File(plugin.getDataFolder(), "config.yml");
    }

    /**
     * The config file as it is on disk, without the bundled defaults, so {@code contains} tells whether a
     * value is really written there. Null if the file can't be read.
     */
    public synchronized YamlConfiguration read() {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file());
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            return null;
        }
    }

    /** Sets one value (null removes it). See {@link #set(Map)}. */
    public String set(String path, Object value) {
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put(path, value);
        return set(changes);
    }

    /**
     * Writes values to config.yml and reloads the config. Null values remove the key.
     *
     * @return null if it worked, otherwise what went wrong (for the player)
     */
    public synchronized String set(Map<String, Object> changes) {
        File file = file();
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("Didn't save a menu change: config.yml can't be read (" + e.getMessage() + ")");
            return "config.yml can't be read, fix it first";
        }
        changes.forEach(yaml::set);
        String content = yaml.saveToString();
        try {
            AtomicFiles.write(file.toPath(), out -> out.write(content));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save config.yml", e);
            return "config.yml couldn't be saved: " + e.getMessage();
        }
        plugin.reloadAll();
        return null;
    }
}
