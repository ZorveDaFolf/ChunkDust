package dev.zorve.chunkdust.config;

import dev.zorve.chunkdust.util.TimeParser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Typed view of config.yml. Built once per load or reload; invalid values fall back to safe
 * defaults and are reported through the warning consumer.
 */
public final class PluginConfig {

    /** Safe fallback for every world-level option. */
    private static final WorldSettings BUILT_IN_DEFAULTS =
            new WorldSettings(false, 6000L, true, true, 256, 0, 0, 0, 0);

    private final WorldSettings defaults;
    private final Map<String, WorldSettings> worlds = new HashMap<>();
    private final int scanThreads;
    private final boolean saveWorldsBeforeScan;
    private final boolean blockEntitiesEnabled;
    private final Set<String> blockEntityIds;
    private final boolean forceLoadedChunks;
    private final int reportsToKeep;
    private final Consumer<String> warn;

    private PluginConfig(FileConfiguration config, Consumer<String> warn) {
        this.warn = warn;
        this.defaults = readWorld(config.getConfigurationSection("defaults"), BUILT_IN_DEFAULTS, "defaults");
        ConfigurationSection worldSection = config.getConfigurationSection("worlds");
        if (worldSection != null) {
            for (String name : worldSection.getKeys(false)) {
                worlds.put(name, readWorld(worldSection.getConfigurationSection(name), defaults, "worlds." + name));
            }
        }
        this.scanThreads = clamp(config.getInt("execution.scan-threads", 2), 1, 16, "execution.scan-threads");
        this.saveWorldsBeforeScan = config.getBoolean("execution.save-worlds-before-scan", true);
        this.blockEntitiesEnabled = config.getBoolean("protection.block-entities.enabled", false);
        List<String> ids = new ArrayList<>();
        for (String id : config.getStringList("protection.block-entities.ids")) {
            String normalized = id.trim().toLowerCase(Locale.ROOT);
            ids.add(normalized.contains(":") ? normalized : "minecraft:" + normalized);
        }
        this.blockEntityIds = Set.copyOf(ids);
        this.forceLoadedChunks = config.getBoolean("protection.force-loaded-chunks", true);
        this.reportsToKeep = clamp(config.getInt("reports.keep", 10), 1, 1000, "reports.keep");
    }

    public static PluginConfig load(FileConfiguration config, Consumer<String> warn) {
        return new PluginConfig(config, warn);
    }

    /** Settings for a world: its own section under {@code worlds} merged over {@code defaults}. */
    public WorldSettings world(String worldName) {
        return worlds.getOrDefault(worldName, defaults);
    }

    public WorldSettings defaults() {
        return defaults;
    }

    public int scanThreads() {
        return scanThreads;
    }

    public boolean saveWorldsBeforeScan() {
        return saveWorldsBeforeScan;
    }

    public boolean blockEntitiesEnabled() {
        return blockEntitiesEnabled;
    }

    /** Namespaced, lower-case block entity ids that keep a chunk when the check is on. */
    public Set<String> blockEntityIds() {
        return blockEntityIds;
    }

    public boolean forceLoadedChunks() {
        return forceLoadedChunks;
    }

    public int reportsToKeep() {
        return reportsToKeep;
    }

    private WorldSettings readWorld(ConfigurationSection s, WorldSettings fallback, String path) {
        if (s == null) {
            return fallback;
        }
        long threshold = fallback.thresholdTicks();
        if (s.contains("threshold")) {
            String raw = s.getString("threshold");
            try {
                threshold = TimeParser.parseTicks(raw);
            } catch (IllegalArgumentException e) {
                warn.accept(path + ".threshold: " + e.getMessage() + " Using "
                        + TimeParser.formatCompact(threshold) + ".");
            }
        }
        return new WorldSettings(
                s.getBoolean("enabled", fallback.enabled()),
                threshold,
                s.getBoolean("delete-unfinished-chunks", fallback.deleteUnfinishedChunks()),
                s.getBoolean("keep-unreadable-chunks", fallback.keepUnreadableChunks()),
                nonNegative(s, "keep-spawn-radius", fallback.keepSpawnRadius(), path),
                s.getInt("keep-radius.center-x", fallback.keepRadiusCenterX()),
                s.getInt("keep-radius.center-z", fallback.keepRadiusCenterZ()),
                nonNegative(s, "keep-radius.radius", fallback.keepRadius(), path),
                nonNegative(s, "max-radius", fallback.maxRadius(), path));
    }

    private int nonNegative(ConfigurationSection s, String key, int fallback, String path) {
        if (!s.contains(key)) {
            return fallback;
        }
        int value = s.getInt(key, fallback);
        if (value < 0) {
            warn.accept(path + "." + key + " can't be negative. Using " + fallback + ".");
            return fallback;
        }
        return value;
    }

    private int clamp(int value, int min, int max, String path) {
        if (value < min || value > max) {
            int clamped = Math.max(min, Math.min(max, value));
            warn.accept(path + " must be between " + min + " and " + max + ". Using " + clamped + ".");
            return clamped;
        }
        return value;
    }
}
