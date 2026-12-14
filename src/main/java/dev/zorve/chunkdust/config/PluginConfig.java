package dev.zorve.chunkdust.config;

import dev.zorve.chunkdust.protection.ProtectionSettings;
import dev.zorve.chunkdust.protection.ProviderSpec;
import dev.zorve.chunkdust.util.TimeParser;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Typed view of config.yml. Built once per load or reload; invalid values fall back to safe
 * defaults and are reported through the warning consumer.
 */
public final class PluginConfig {

    /** Safe fallback for every world-level option. */
    private static final WorldSettings BUILT_IN_DEFAULTS =
            new WorldSettings(false, 6000L, true, true, 256, RadiusSetting.OFF, RadiusSetting.OFF);

    private final Consumer<String> warn;
    private final WorldSettings defaults;
    private final Map<String, WorldSettings> worlds = new HashMap<>();

    private final boolean saveWorldsBeforeScan;
    private final int scanThreads;
    private final boolean scanBossBar;
    private final BossBar.Color scanBossBarColor;
    private final int logProgressEvery;

    private final boolean blockEntitiesEnabled;
    private final Set<String> blockEntityIds;
    private final ProtectionSettings protection;

    private final boolean restartAfterQueue;
    private final String restartMethod;

    private final int reportsToKeep;
    private final int problemSamples;
    private final String defaultExportFormat;
    private final ZoneId timezone;
    private final boolean guiSounds;

    private PluginConfig(FileConfiguration config, Consumer<String> warn) {
        this.warn = warn;
        this.defaults = readWorld(config.getConfigurationSection("defaults"), BUILT_IN_DEFAULTS, "defaults");
        ConfigurationSection worldSection = config.getConfigurationSection("worlds");
        if (worldSection != null) {
            for (String name : worldSection.getKeys(false)) {
                worlds.put(name, readWorld(worldSection.getConfigurationSection(name), defaults, "worlds." + name));
            }
        }

        this.saveWorldsBeforeScan = config.getBoolean("scan.save-worlds-first", true);
        this.scanThreads = clamp(config.getInt("scan.threads", 2), 1, 16, "scan.threads");
        this.scanBossBar = config.getBoolean("scan.bossbar", true);
        this.scanBossBarColor = bossBarColor(config.getString("scan.bossbar-color", "BLUE"));
        this.logProgressEvery = clamp(config.getInt("scan.log-progress-every", 10), 0, 100, "scan.log-progress-every");

        this.blockEntitiesEnabled = config.getBoolean("protection.block-entities.enabled", false);
        List<String> ids = new ArrayList<>();
        for (String id : config.getStringList("protection.block-entities.ids")) {
            String normalized = id.trim().toLowerCase(Locale.ROOT);
            ids.add(normalized.contains(":") ? normalized : "minecraft:" + normalized);
        }
        this.blockEntityIds = Set.copyOf(ids);
        this.protection = readProtection(config);

        this.restartAfterQueue = config.getBoolean("execution.restart-after-queue", false);
        this.restartMethod = restartMethod(config.getString("execution.restart-method", "spigot"));
        this.reportsToKeep = clamp(config.getInt("reports.keep", 10), 1, 1000, "reports.keep");
        this.problemSamples = clamp(config.getInt("reports.problem-samples", 25), 0, 10_000, "reports.problem-samples");
        this.defaultExportFormat = exportFormat(config.getString("reports.default-export-format", "json"));
        this.timezone = zone(config.getString("reports.timezone", ""));
        this.guiSounds = config.getBoolean("gui.sounds", true);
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

    public boolean saveWorldsBeforeScan() {
        return saveWorldsBeforeScan;
    }

    public int scanThreads() {
        return scanThreads;
    }

    public boolean scanBossBar() {
        return scanBossBar;
    }

    public BossBar.Color scanBossBarColor() {
        return scanBossBarColor;
    }

    /** Percent steps between console progress lines, 0 for none. */
    public int logProgressEvery() {
        return logProgressEvery;
    }

    public boolean blockEntitiesEnabled() {
        return blockEntitiesEnabled;
    }

    /** Namespaced, lower-case block entity ids that keep a chunk when the check is on. */
    public Set<String> blockEntityIds() {
        return blockEntityIds;
    }

    /** Zones, claim plugins, force-loaded chunks and player points. */
    public ProtectionSettings protection() {
        return protection;
    }

    /** Restart the server right after a trim is confirmed. */
    public boolean restartAfterQueue() {
        return restartAfterQueue;
    }

    /** "spigot" (the restart script from spigot.yml) or "shutdown". */
    public String restartMethod() {
        return restartMethod;
    }

    private String restartMethod(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.equals("spigot") || value.equals("shutdown")) {
            return value;
        }
        warn.accept("execution.restart-method must be \"spigot\" or \"shutdown\", not \"" + raw
                + "\". Using \"spigot\".");
        return "spigot";
    }

    public int reportsToKeep() {
        return reportsToKeep;
    }

    /** How many unreadable chunks a report lists by name. */
    public int problemSamples() {
        return problemSamples;
    }

    /** "json" or "csv". */
    public String defaultExportFormat() {
        return defaultExportFormat;
    }

    public ZoneId timezone() {
        return timezone;
    }

    /** Menu click sounds. */
    public boolean guiSounds() {
        return guiSounds;
    }

    private ProtectionSettings readProtection(FileConfiguration config) {
        ProtectionSettings d = ProtectionSettings.DEFAULTS;
        int defaultPadding = clamp(config.getInt("protection.default-padding", d.defaultPadding()), 0, 64,
                "protection.default-padding");
        Map<String, ProtectionSettings.Provider> providers = new HashMap<>();
        ConfigurationSection section = config.getConfigurationSection("protection.providers");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                String path = "protection.providers." + id;
                if (ProviderSpec.byId(id) == null) {
                    warn.accept(path + ": unknown plugin. Known ones are "
                            + String.join(", ", ProviderSpec.KNOWN.stream().map(ProviderSpec::id).toList()) + ".");
                    continue;
                }
                ConfigurationSection s = section.getConfigurationSection(id);
                if (s == null) {
                    warn.accept(path + " needs enabled and padding, like:  " + id + ": { enabled: true, padding: 1 }."
                            + " Using enabled: true, padding: " + defaultPadding + ".");
                    continue;
                }
                int padding = s.contains("padding")
                        ? clamp(s.getInt("padding", defaultPadding), 0, 64, path + ".padding")
                        : defaultPadding;
                providers.put(id, new ProtectionSettings.Provider(s.getBoolean("enabled", true), padding));
            }
        }
        return new ProtectionSettings(defaultPadding, providers,
                config.getBoolean("protection.abort-if-provider-fails", d.abortIfProviderFails()),
                config.getBoolean("protection.force-loaded-chunks", d.forceLoadedChunks()),
                config.getBoolean("protection.players.last-logout", d.playerLastLogout()),
                config.getBoolean("protection.players.respawn-points", d.playerRespawnPoints()),
                clamp(config.getInt("protection.players.radius", d.playerRadius()), 0, 32,
                        "protection.players.radius"));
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
                radius(s, "keep-radius", fallback.keepRadius(), path),
                radius(s, "max-radius", fallback.maxRadius(), path));
    }

    private RadiusSetting radius(ConfigurationSection s, String key, RadiusSetting fallback, String path) {
        if (!s.contains(key)) {
            return fallback;
        }
        if (!s.isConfigurationSection(key)) {
            warn.accept(path + "." + key + " needs a radius and a center, like:  " + key + ": { radius: 0, center: spawn }."
                    + " Using " + fallback.radius() + " around " + fallback.centerText() + ".");
            return fallback;
        }
        String keyPath = path + "." + key;
        int radius = nonNegative(s, key + ".radius", fallback.radius(), path);
        if (!s.contains(key + ".center")) {
            return new RadiusSetting(radius, fallback.centerAtSpawn(), fallback.centerX(), fallback.centerZ());
        }
        try {
            return RadiusSetting.parseCenter(radius, s.getString(key + ".center"));
        } catch (IllegalArgumentException e) {
            warn.accept(keyPath + ".center: " + e.getMessage() + " Using " + fallback.centerText() + ".");
            return new RadiusSetting(radius, fallback.centerAtSpawn(), fallback.centerX(), fallback.centerZ());
        }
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

    private BossBar.Color bossBarColor(String value) {
        try {
            return BossBar.Color.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            warn.accept("scan.bossbar-color: unknown color \"" + value + "\". Using BLUE.");
            return BossBar.Color.BLUE;
        }
    }

    private String exportFormat(String value) {
        String format = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (format.equals("json") || format.equals("csv")) {
            return format;
        }
        warn.accept("reports.default-export-format must be json or csv, not \"" + value + "\". Using json.");
        return "json";
    }

    private ZoneId zone(String value) {
        if (value == null || value.isBlank()) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneId.of(value.trim());
        } catch (DateTimeException e) {
            warn.accept("reports.timezone: unknown timezone \"" + value + "\". Using the server's timezone.");
            return ZoneId.systemDefault();
        }
    }
}
