package dev.zorve.chunkdust.protection;

import java.time.Instant;

/**
 * What {@code /dust providers} shows for one claim plugin.
 *
 * @param pluginVersion  version of the installed plugin, or null if it isn't installed
 * @param areas          areas found by the last snapshot (0 if there was none)
 * @param lastSnapshot   when the last snapshot was taken, or null
 * @param error          why the provider failed, only for {@link State#ERROR}
 */
public record ProviderStatus(ProviderSpec spec, State state, String pluginVersion, int areas, int padding,
                             Instant lastSnapshot, String error) {

    public enum State {
        /** Installed, turned on and working. */
        ACTIVE,
        /** Turned off under protection.providers in config.yml (installed or not). */
        DISABLED,
        /** The server doesn't know the plugin and there's no data folder of it either. */
        NOT_INSTALLED,
        /**
         * Its data folder exists but the plugin isn't loaded (removed, or its jar failed to load). Ignored:
         * its areas aren't protected and every scan warns about it.
         */
        FILES_ONLY,
        /**
         * Turned on, but its areas couldn't be read: the plugin is installed but not enabled (it failed to
         * start), ChunkDust can't read that plugin yet, or reading it threw.
         */
        ERROR
    }
}
