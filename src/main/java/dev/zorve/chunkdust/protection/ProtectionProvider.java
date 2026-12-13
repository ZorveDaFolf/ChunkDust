package dev.zorve.chunkdust.protection;

import java.util.List;
import org.bukkit.World;

/**
 * Reads the protected areas of one claim or region plugin.
 *
 * <p>Implementations live in {@code dev.zorve.chunkdust.protection.provider}, one class per plugin, and are
 * only loaded by {@link ProtectionRegistry} after it checked that their plugin is enabled. They may use
 * the plugin's classes freely; nothing else in ChunkDust may.
 */
public interface ProtectionProvider {

    /**
     * Copies the plugin's areas in the given worlds. Called on the global region thread (the main thread on
     * Paper), because claim plugins don't expect to be read from other threads. Must copy everything it
     * needs right away and return plain data.
     *
     * <p>Anything thrown here, including {@link LinkageError}s from an incompatible plugin version, marks
     * the provider as failed. A failed provider is never treated as "nothing is protected".
     *
     * @param providerId id to put in {@link ChunkRect#source()}
     * @return areas without padding
     */
    List<ChunkRect> snapshot(List<World> worlds, String providerId) throws Exception;
}
