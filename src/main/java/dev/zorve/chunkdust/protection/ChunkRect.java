package dev.zorve.chunkdust.protection;

import java.util.Objects;
import java.util.UUID;

/**
 * A protected rectangle of chunks in one world. Both corners are inclusive chunk coordinates, so a single
 * chunk is a rectangle with {@code min == max}. The constructor sorts the corners, so callers can pass
 * them in any order.
 *
 * @param worldId   the world's UUID, or null if only the name is known
 * @param worldName the world's name (used when there is no UUID)
 * @param source    id of what protects the area, e.g. {@code griefdefender} or {@code zones}
 * @param label     short human readable description, e.g. the claim owner or zone name (may be null)
 */
public record ChunkRect(UUID worldId, String worldName, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ,
                        String source, String label) {

    public ChunkRect {
        if (worldId == null && worldName == null) {
            throw new IllegalArgumentException("A protected area needs a world id or a world name");
        }
        Objects.requireNonNull(source, "source");
        if (minChunkX > maxChunkX) {
            int swap = minChunkX;
            minChunkX = maxChunkX;
            maxChunkX = swap;
        }
        if (minChunkZ > maxChunkZ) {
            int swap = minChunkZ;
            minChunkZ = maxChunkZ;
            maxChunkZ = swap;
        }
    }

    /**
     * The chunks covered by two block corners. Corners are inclusive (as claim plugins report them), so
     * every chunk that holds at least one block of the area is included. {@code >> 4} rounds toward
     * negative infinity, so block -1 is in chunk -1 and block -16 is in chunk -1 too.
     */
    public static ChunkRect ofBlocks(UUID worldId, String worldName, int blockX1, int blockZ1, int blockX2, int blockZ2,
                                     String source, String label) {
        return new ChunkRect(worldId, worldName, blockX1 >> 4, blockZ1 >> 4, blockX2 >> 4, blockZ2 >> 4, source, label);
    }

    /** A square of {@code (2 * radius + 1)^2} chunks centered on a chunk. */
    public static ChunkRect around(UUID worldId, String worldName, int chunkX, int chunkZ, int radius,
                                   String source, String label) {
        if (radius < 0) {
            throw new IllegalArgumentException("Radius can't be negative: " + radius);
        }
        return new ChunkRect(worldId, worldName, clamp((long) chunkX - radius), clamp((long) chunkZ - radius),
                clamp((long) chunkX + radius), clamp((long) chunkZ + radius), source, label);
    }

    /** The same area grown by {@code chunks} on every side. Zero or less returns this rectangle. */
    public ChunkRect padded(int chunks) {
        if (chunks <= 0) {
            return this;
        }
        return new ChunkRect(worldId, worldName, clamp((long) minChunkX - chunks), clamp((long) minChunkZ - chunks),
                clamp((long) maxChunkX + chunks), clamp((long) maxChunkZ + chunks), source, label);
    }

    public boolean contains(int chunkX, int chunkZ) {
        return chunkX >= minChunkX && chunkX <= maxChunkX && chunkZ >= minChunkZ && chunkZ <= maxChunkZ;
    }

    /** Number of chunks in the rectangle. */
    public long chunkCount() {
        return ((long) maxChunkX - minChunkX + 1) * ((long) maxChunkZ - minChunkZ + 1);
    }

    /**
     * Whether the area belongs to the given world. Compares UUIDs when both sides have one (a world
     * that was deleted and recreated under the same name is a different world), names otherwise
     * (ignoring case, like Bukkit does).
     */
    public boolean inWorld(UUID id, String name) {
        if (worldId != null && id != null) {
            return worldId.equals(id);
        }
        return worldName != null && worldName.equalsIgnoreCase(name);
    }

    private static int clamp(long value) {
        return Math.clamp(value, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }
}
