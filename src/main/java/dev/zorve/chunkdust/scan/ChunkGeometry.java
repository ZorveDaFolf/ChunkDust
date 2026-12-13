package dev.zorve.chunkdust.scan;

/** Distance checks between chunks and circles in block coordinates. */
public final class ChunkGeometry {

    private ChunkGeometry() {
    }

    /**
     * Whether any block of the chunk lies within {@code radius} blocks of the center. Using the nearest
     * block (not the chunk middle) errs on the side of keeping chunks at the edge of a circle.
     */
    public static boolean touchesCircle(int chunkX, int chunkZ, long centerX, long centerZ, long radius) {
        long minX = (long) chunkX << 4;
        long minZ = (long) chunkZ << 4;
        long dx = axisDistance(centerX, minX, minX + 15);
        long dz = axisDistance(centerZ, minZ, minZ + 15);
        return dx * dx + dz * dz <= radius * radius;
    }

    /** Distance in blocks from the chunk's farthest block to the center, rounded up. */
    public static long farthestBlockDistance(int chunkX, int chunkZ, long centerX, long centerZ) {
        long minX = (long) chunkX << 4;
        long minZ = (long) chunkZ << 4;
        long dx = Math.max(Math.abs(centerX - minX), Math.abs(centerX - (minX + 15)));
        long dz = Math.max(Math.abs(centerZ - minZ), Math.abs(centerZ - (minZ + 15)));
        return (long) Math.ceil(Math.sqrt((double) dx * dx + (double) dz * dz));
    }

    private static long axisDistance(long point, long min, long max) {
        if (point < min) {
            return min - point;
        }
        if (point > max) {
            return point - max;
        }
        return 0;
    }

    /** Packs chunk coordinates into one long, same layout as Paper's chunk keys. */
    public static long chunkKey(int chunkX, int chunkZ) {
        return (chunkX & 0xFFFFFFFFL) | ((chunkZ & 0xFFFFFFFFL) << 32);
    }
}
