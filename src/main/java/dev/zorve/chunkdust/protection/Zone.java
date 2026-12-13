package dev.zorve.chunkdust.protection;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A protected zone added with {@code /dust protect}. Stored in chunk coordinates, corners inclusive.
 *
 * @param worldId   UUID of the world (null in hand-edited files that only name the world)
 * @param createdBy player name or "Console"
 */
public record Zone(String name, UUID worldId, String worldName, int minChunkX, int minChunkZ, int maxChunkX,
                   int maxChunkZ, String createdBy, Instant createdAt) {

    /** Letters, digits, - and _, up to 32 characters. Also safe as a YAML key. */
    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    public Zone {
        Objects.requireNonNull(name, "name");
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid zone name: " + name);
        }
        if (worldId == null && worldName == null) {
            throw new IllegalArgumentException("Zone " + name + " has no world");
        }
        ChunkRect sorted = new ChunkRect(worldId, worldName, minChunkX, minChunkZ, maxChunkX, maxChunkZ, "x", null);
        minChunkX = sorted.minChunkX();
        minChunkZ = sorted.minChunkZ();
        maxChunkX = sorted.maxChunkX();
        maxChunkZ = sorted.maxChunkZ();
    }

    public static boolean isValidName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    /** The zone as a protected area. */
    public ChunkRect toRect() {
        return new ChunkRect(worldId, worldName, minChunkX, minChunkZ, maxChunkX, maxChunkZ, SourceSnapshot.ZONES,
                name);
    }

    public long chunkCount() {
        return toRect().chunkCount();
    }
}
