package dev.zorve.chunkdust.protection;

import java.util.Map;

/**
 * The {@code protection} section of config.yml (except block entities, which are a scan rule).
 *
 * @param defaultPadding        padding for claim plugins that don't set their own
 * @param providers             per claim plugin: on/off and padding, by {@link ProviderSpec#id()}
 * @param abortIfProviderFails  stop the scan when any source fails instead of going on without it
 * @param forceLoadedChunks     keep force-loaded chunks
 * @param playerLastLogout      keep chunks around where players logged out (or stand right now)
 * @param playerRespawnPoints   keep chunks around player respawn points (beds, anchors, /spawnpoint)
 * @param playerRadius          chunks kept around each player point
 */
public record ProtectionSettings(int defaultPadding, Map<String, Provider> providers, boolean abortIfProviderFails,
                                 boolean forceLoadedChunks, boolean playerLastLogout, boolean playerRespawnPoints,
                                 int playerRadius) {

    /** Settings for one claim plugin. */
    public record Provider(boolean enabled, int padding) {
    }

    public static final ProtectionSettings DEFAULTS =
            new ProtectionSettings(1, Map.of(), true, true, true, true, 2);

    public ProtectionSettings {
        providers = Map.copyOf(providers);
    }

    /** Settings for a claim plugin: its own section, or on with the default padding. */
    public Provider provider(String id) {
        Provider own = providers.get(id);
        return own != null ? own : new Provider(true, defaultPadding);
    }

    public boolean playerPoints() {
        return playerLastLogout || playerRespawnPoints;
    }
}
