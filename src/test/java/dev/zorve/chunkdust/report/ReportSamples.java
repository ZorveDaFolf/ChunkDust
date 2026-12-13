package dev.zorve.chunkdust.report;

import static dev.zorve.chunkdust.scan.ReportScanFixtures.chunk;

import dev.zorve.chunkdust.protection.ProtectionSummary;
import dev.zorve.chunkdust.scan.RegionResult;
import dev.zorve.chunkdust.scan.ReportScanFixtures;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;

/** Small hand-built scan results shared by the report tests. */
final class ReportSamples {

    static final UUID OVERWORLD_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    static final UUID NETHER_ID = UUID.fromString("66666666-7777-8888-9999-000000000000");
    static final Instant STARTED = Instant.parse("2026-12-13T13:55:03Z");
    static final Instant FINISHED = Instant.parse("2026-12-13T13:55:05.250Z");

    private ReportSamples() {
    }

    /**
     * Two worlds, six chunks: world "world" has region 0,0 with a deleted, an inhabited, a spawn-protected
     * and an unreadable chunk; "world_nether" has region -1,0 with an unfinished and a claimed chunk.
     */
    static ScanResult sample(String id, Path root) {
        WorldScanResult overworld = ReportScanFixtures.world(ReportScanFixtures.target("world", OVERWORLD_ID,
                World.Environment.NORMAL, root.resolve("world"), ReportScanFixtures.settings()));
        ReportScanFixtures.regionFiles(overworld, 3, 12_288L);
        RegionResult r00 = ReportScanFixtures.region(overworld, 0, 0);
        chunk(overworld, r00, 0, Verdict.DELETE_BELOW_THRESHOLD, 100, null, 4096);
        chunk(overworld, r00, 1, Verdict.KEEP_INHABITED, 12_000, null, 4096);
        chunk(overworld, r00, 2, Verdict.KEEP_SPAWN_RADIUS, 0, "spawn radius", 4096);
        chunk(overworld, r00, 3, Verdict.KEEP_UNREADABLE, 0, null, 4096);
        ReportScanFixtures.problem(overworld, "r.0.0.mca chunk 3,0: bad compression");
        ReportScanFixtures.error(overworld, "r.5.5.mca: can't read header");

        WorldScanResult nether = ReportScanFixtures.world(ReportScanFixtures.target("world_nether", NETHER_ID,
                World.Environment.NETHER, root.resolve("world_nether").resolve("DIM-1"),
                ReportScanFixtures.settings().withThreshold(1200)));
        ReportScanFixtures.regionFiles(nether, 1, 8192L);
        RegionResult rm10 = ReportScanFixtures.region(nether, -1, 0);
        chunk(nether, rm10, 5, Verdict.DELETE_UNFINISHED, 7, null, 8192);
        chunk(nether, rm10, 40, Verdict.KEEP_CLAIM, 50, "GriefDefender", 4096);

        return new ScanResult(id, "Console", STARTED, FINISHED, ScanResult.State.COMPLETED,
                List.of(overworld, nether))
                .withProtections(List.of(
                        new ProtectionSummary("zones", "zone", 2, 0),
                        new ProtectionSummary("griefdefender", "GriefDefender", 12, 1)),
                        List.of("Towny: not readable yet"));
    }

    /** A result with one world and no chunks, for tests that only care about files. */
    static ScanResult empty(String id, Path root) {
        WorldScanResult world = ReportScanFixtures.world(ReportScanFixtures.target("world", OVERWORLD_ID,
                World.Environment.NORMAL, root.resolve("world"), ReportScanFixtures.settings()));
        return new ScanResult(id, "Console", STARTED, FINISHED, ScanResult.State.COMPLETED, List.of(world));
    }
}
