package dev.zorve.chunkdust.region;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Dev-only check against region files written by real servers. Looks under {@code run/} (where the local
 * test servers live) for {@code region/r.X.Z.mca} files and reads every chunk in them. Skipped when there are
 * none, so it does nothing on CI or a fresh clone.
 *
 * <p>Only files in folders named {@code region} are read: {@code entities/} and {@code poi/} files use the
 * same container but hold different NBT (no InhabitedTime or xPos/zPos), so the chunk reader rejects them.
 */
class RealWorldRegionTest {

    private static final Path RUN = Path.of("run");
    private static final int MAX_DEPTH = 8;

    private static List<Path> findRegionFiles() throws IOException {
        if (!Files.isDirectory(RUN)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(RUN, MAX_DEPTH)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> RegionPos.parseFileName(p.getFileName().toString()).isPresent())
                    .filter(p -> p.getParent() != null && p.getParent().getFileName().toString().equals("region"))
                    .sorted()
                    .toList();
        }
    }

    /** The folder directly under run/, e.g. "paper-1.21.11". */
    private static String serverOf(Path file) {
        return RUN.relativize(file).getName(0).toString();
    }

    private static final class Summary {
        int files;
        int chunks;
        int external;
        long bytes;
        final TreeSet<Integer> compressions = new TreeSet<>();
        final TreeSet<Integer> dataVersions = new TreeSet<>();
        final TreeSet<String> statuses = new TreeSet<>();
        long minInhabited = Long.MAX_VALUE;
        long maxInhabited = Long.MIN_VALUE;
        int blockEntities;
        int legacy;
    }

    @Test
    void everyChunkInTheLocalTestWorldsIsReadable() throws IOException {
        List<Path> files = findRegionFiles();
        assumeTrue(!files.isEmpty(), "no region files under run/, start a local test server first");

        Map<String, Summary> summaries = new TreeMap<>();
        List<String> failures = new ArrayList<>();

        for (Path file : files) {
            Summary summary = summaries.computeIfAbsent(serverOf(file), k -> new Summary());
            summary.files++;
            summary.bytes += Files.size(file);
            try (RegionFile region = RegionFile.open(file)) {
                if (region.headerTruncated()) {
                    failures.add(file + ": header truncated");
                    continue;
                }
                for (int index = 0; index < RegionFile.CHUNKS; index++) {
                    if (!region.hasChunk(index)) {
                        continue;
                    }
                    ChunkReadResult plain = region.readChunk(index, false);
                    ChunkReadResult withBe = region.readChunk(index, true);
                    String where = file + " index " + index;
                    if (!plain.readable() || !withBe.readable()) {
                        failures.add(where + ": " + (plain.readable() ? withBe.problem() : plain.problem()));
                        continue;
                    }
                    ChunkData data = plain.data();
                    ChunkData full = withBe.data();
                    if (data.xPos() != region.pos().chunkX(index) || data.zPos() != region.pos().chunkZ(index)) {
                        failures.add(where + ": position " + data.xPos() + "," + data.zPos());
                    }
                    if (data.dataVersion() <= 3000) {
                        failures.add(where + ": DataVersion " + data.dataVersion());
                    }
                    if (data.inhabitedTime() < 0) {
                        failures.add(where + ": InhabitedTime " + data.inhabitedTime());
                    }
                    if (data.status() == null) {
                        failures.add(where + ": no Status");
                    }
                    if (!data.blockEntityIds().isEmpty()) {
                        failures.add(where + ": block entities returned without asking for them");
                    }
                    if (full.inhabitedTime() != data.inhabitedTime() || full.xPos() != data.xPos()
                            || full.zPos() != data.zPos() || full.dataVersion() != data.dataVersion()
                            || !String.valueOf(full.status()).equals(String.valueOf(data.status()))
                            || full.legacyLayout() != data.legacyLayout()) {
                        failures.add(where + ": reading with and without block entities disagrees");
                    }
                    for (String id : full.blockEntityIds()) {
                        if (!id.contains(":")) {
                            failures.add(where + ": odd block entity id '" + id + "'");
                        }
                    }

                    summary.chunks++;
                    summary.compressions.add(plain.compression());
                    summary.dataVersions.add(data.dataVersion());
                    summary.statuses.add(data.statusPath());
                    summary.minInhabited = Math.min(summary.minInhabited, data.inhabitedTime());
                    summary.maxInhabited = Math.max(summary.maxInhabited, data.inhabitedTime());
                    summary.blockEntities += full.blockEntityIds().size();
                    if (plain.external()) {
                        summary.external++;
                    }
                    if (data.legacyLayout()) {
                        summary.legacy++;
                    }
                }
            }
        }

        summaries.forEach((server, s) -> System.out.printf(
                "%s: %d region files (%,d bytes), %d chunks (%d external, %d legacy layout), compression %s,"
                        + " DataVersion %s, InhabitedTime %d..%d ticks, %d block entities, statuses %s%n",
                server, s.files, s.bytes, s.chunks, s.external, s.legacy, s.compressions, s.dataVersions,
                s.chunks == 0 ? 0 : s.minInhabited, s.chunks == 0 ? 0 : s.maxInhabited, s.blockEntities,
                s.statuses));

        assertTrue(failures.isEmpty(), () -> failures.size() + " problem(s):\n" + String.join("\n",
                failures.subList(0, Math.min(50, failures.size()))));
        assertTrue(summaries.values().stream().mapToInt(s -> s.chunks).sum() > 0, "found files but no chunks");
    }
}
