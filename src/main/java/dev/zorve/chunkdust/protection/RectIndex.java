package dev.zorve.chunkdust.protection;

import dev.zorve.chunkdust.scan.ProtectionIndex;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fast "which protected area covers this chunk?" lookup for one world. Areas are bucketed by the region
 * (32x32 chunks) they touch, so a lookup only looks at the few areas near the chunk instead of every
 * claim on the server. Areas spanning a huge number of regions go into a short list that is always checked.
 *
 * <p>Immutable once built, so scan threads can share it.
 */
final class RectIndex implements ProtectionIndex {

    /** Areas touching more regions than this aren't copied into every bucket. */
    static final long MAX_BUCKET_REGIONS = 4096;

    /** {@code rank} is the position after sorting: lower wins. */
    private record Entry(ChunkRect area, Match match, int rank) {
    }

    private static final Entry[] NO_ENTRIES = new Entry[0];

    private final Map<Long, Entry[]> buckets;
    private final Entry[] large;
    private final int size;

    /**
     * @param areas padded areas with the match each one produces. Among overlapping areas the one with the
     *              earliest verdict wins, then the one listed first.
     */
    RectIndex(List<Map.Entry<ChunkRect, Match>> areas) {
        List<Map.Entry<ChunkRect, Match>> ordered = new ArrayList<>(areas);
        // Stable sort: same verdict keeps the given order.
        ordered.sort(Comparator.comparingInt(e -> e.getValue().verdict().ordinal()));
        List<Entry> sorted = new ArrayList<>(ordered.size());
        for (Map.Entry<ChunkRect, Match> area : ordered) {
            sorted.add(new Entry(area.getKey(), area.getValue(), sorted.size()));
        }

        Map<Long, List<Entry>> lists = new HashMap<>();
        List<Entry> largeList = new ArrayList<>();
        for (Entry entry : sorted) {
            ChunkRect r = entry.area();
            int minRx = r.minChunkX() >> 5;
            int maxRx = r.maxChunkX() >> 5;
            int minRz = r.minChunkZ() >> 5;
            int maxRz = r.maxChunkZ() >> 5;
            long regions = ((long) maxRx - minRx + 1) * ((long) maxRz - minRz + 1);
            if (regions > MAX_BUCKET_REGIONS) {
                largeList.add(entry);
                continue;
            }
            for (int rx = minRx; rx <= maxRx; rx++) {
                for (int rz = minRz; rz <= maxRz; rz++) {
                    lists.computeIfAbsent(regionKey(rx, rz), k -> new ArrayList<>()).add(entry);
                }
            }
        }
        Map<Long, Entry[]> frozen = new HashMap<>(lists.size() * 2);
        lists.forEach((key, list) -> frozen.put(key, list.toArray(NO_ENTRIES)));
        this.buckets = frozen;
        this.large = largeList.toArray(NO_ENTRIES);
        this.size = sorted.size();
    }

    /** Number of areas in the index. */
    int size() {
        return size;
    }

    @Override
    public Match find(int chunkX, int chunkZ) {
        Entry best = null;
        Entry[] bucket = buckets.get(regionKey(chunkX >> 5, chunkZ >> 5));
        if (bucket != null) {
            best = first(bucket, chunkX, chunkZ);
        }
        if (large.length > 0) {
            Entry other = first(large, chunkX, chunkZ);
            if (other != null && (best == null || other.rank() < best.rank())) {
                best = other;
            }
        }
        return best == null ? null : best.match();
    }

    private static Entry first(Entry[] entries, int chunkX, int chunkZ) {
        for (Entry entry : entries) {
            if (entry.area().contains(chunkX, chunkZ)) {
                return entry;
            }
        }
        return null;
    }

    private static long regionKey(int regionX, int regionZ) {
        return (regionX & 0xFFFFFFFFL) | ((long) regionZ << 32);
    }
}
