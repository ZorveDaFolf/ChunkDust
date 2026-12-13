package dev.zorve.chunkdust.protection;

import java.util.List;

/**
 * A claim or region plugin ChunkDust knows about.
 *
 * @param id          config key under {@code protection.providers}
 * @param name        display name in reports and {@code /dust providers}
 * @param pluginName  name the plugin registers with the server
 * @param className   provider class, loaded by name only when the plugin is enabled so a missing plugin never
 *                    causes a {@link NoClassDefFoundError}; null when there's no integration yet
 * @param dataFolders folders under {@code plugins/} the plugin keeps its data in. If one exists while the
 *                    plugin isn't loaded, its jar probably failed to load and its claims are still real.
 */
public record ProviderSpec(String id, String name, String pluginName, String className, List<String> dataFolders) {

    private static final String PACKAGE = "dev.zorve.chunkdust.protection.provider.";

    /** Every known plugin, in the order they're checked and listed. */
    public static final List<ProviderSpec> KNOWN = List.of(
            new ProviderSpec("griefdefender", "GriefDefender", "GriefDefender", PACKAGE + "GriefDefenderProvider"),
            // GriefPrevention keeps its claims and config in plugins/GriefPreventionData.
            new ProviderSpec("griefprevention", "GriefPrevention", "GriefPrevention",
                    PACKAGE + "GriefPreventionProvider", List.of("GriefPreventionData", "GriefPrevention")),
            new ProviderSpec("worldguard", "WorldGuard", "WorldGuard", PACKAGE + "WorldGuardProvider"),
            new ProviderSpec("lands", "Lands", "Lands", null),
            new ProviderSpec("towny", "Towny", "Towny", null),
            new ProviderSpec("huskclaims", "HuskClaims", "HuskClaims", null),
            new ProviderSpec("residence", "Residence", "Residence", null),
            new ProviderSpec("plotsquared", "PlotSquared", "PlotSquared", null));

    public ProviderSpec {
        dataFolders = List.copyOf(dataFolders);
    }

    /** A plugin whose data folder is named after it. */
    public ProviderSpec(String id, String name, String pluginName, String className) {
        this(id, name, pluginName, className, List.of(pluginName));
    }

    /** Whether ChunkDust can read this plugin's areas yet. */
    public boolean supported() {
        return className != null;
    }

    /** The spec with this id, or null. */
    public static ProviderSpec byId(String id) {
        for (ProviderSpec spec : KNOWN) {
            if (spec.id().equals(id)) {
                return spec;
            }
        }
        return null;
    }
}
