package dev.zorve.chunkdust.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.scan.ProtectionIndex;
import dev.zorve.chunkdust.scan.Verdict;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProtectionSnapshotTest {

    static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    static final UUID NETHER = UUID.fromString("66666666-7777-8888-9999-000000000000");
    static final Instant TAKEN = Instant.parse("2026-12-13T13:55:03.123Z");

    @TempDir
    Path temp;

    /** Zones, force-loaded chunks, a claim plugin and player points across two worlds. */
    static ProtectionSnapshot sample() {
        return new ProtectionSnapshot(TAKEN, List.of(
                new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true, List.of(
                        new ChunkRect(WORLD, "world", 10, 10, 12, 12, SourceSnapshot.ZONES, "spawn-town"),
                        new ChunkRect(null, "world_nether", -3, -3, -1, -1, SourceSnapshot.ZONES, "hub"))),
                new SourceSnapshot(SourceSnapshot.FORCE_LOADED, "force-loaded", Verdict.KEEP_FORCE_LOADED, 0, false,
                        List.of(new ChunkRect(WORLD, "world", 50, 50, 50, 50, SourceSnapshot.FORCE_LOADED, null))),
                new SourceSnapshot("griefdefender", "GriefDefender", Verdict.KEEP_CLAIM, 1, false, List.of(
                        ChunkRect.ofBlocks(WORLD, "world", 160, 160, 191, 191, "griefdefender", "Steve's claim"),
                        ChunkRect.ofBlocks(NETHER, "world_nether", -100, 0, -50, 20, "griefdefender",
                                "Alex's claim \"base\" \u00e9\u00e8 <b>"))),
                new SourceSnapshot(SourceSnapshot.PLAYERS, "player points", Verdict.KEEP_PLAYER_POINT, 0, false,
                        List.of(ChunkRect.around(WORLD, "world", -200, 300, 2, SourceSnapshot.PLAYERS,
                                "Steve logout point")))));
    }

    @Test
    void jsonRoundTrip() throws IOException {
        ProtectionSnapshot snapshot = sample();
        Path file = temp.resolve("snapshots").resolve("job.protections.json");
        snapshot.save(file);
        assertEquals(snapshot, ProtectionSnapshot.load(file));

        StringWriter out = new StringWriter();
        snapshot.write(out);
        assertEquals(snapshot, ProtectionSnapshot.read(new StringReader(out.toString())));
        assertTrue(out.toString().contains("\"format\": 1"));

        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(List.of(file.getFileName()), files.map(Path::getFileName).toList(), "no temp files left");
        }
    }

    @Test
    void emptySnapshotRoundTrip() throws IOException {
        ProtectionSnapshot empty = ProtectionSnapshot.empty(TAKEN);
        StringWriter out = new StringWriter();
        empty.write(out);
        assertEquals(empty, ProtectionSnapshot.read(new StringReader(out.toString())));
    }

    @Test
    void bigSnapshotRoundTrip() throws IOException {
        List<ChunkRect> areas = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            areas.add(ChunkRect.around(WORLD, "world", i, -i, 2, SourceSnapshot.PLAYERS, "player" + i));
        }
        ProtectionSnapshot big = new ProtectionSnapshot(TAKEN, List.of(new SourceSnapshot(SourceSnapshot.PLAYERS,
                "player points", Verdict.KEEP_PLAYER_POINT, 0, false, areas)));
        Path file = temp.resolve("big.json");
        big.save(file);
        assertEquals(big, ProtectionSnapshot.load(file));
    }

    @Test
    void brokenSnapshotsAreErrors() {
        String[] broken = {
                "",
                "[]",
                "{",
                "{\"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": []}",
                "{\"format\": 99, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": []}",
                "{\"format\": 1, \"sources\": []}",
                "{\"format\": 1, \"takenAt\": \"yesterday\", \"sources\": []}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"DELETE_BELOW_THRESHOLD\", \"padding\": 0, \"areas\": []}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_NOT_A_THING\", \"padding\": 0, \"areas\": []}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_CLAIM\", \"areas\": []}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_CLAIM\", \"padding\": -1, \"areas\": []}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_CLAIM\", \"padding\": 0, \"areas\": [{\"world\": \"w\", \"minX\": 1,"
                        + " \"minZ\": 1, \"maxX\": 2}]}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_CLAIM\", \"padding\": 0, \"areas\": [{\"minX\": 1, \"minZ\": 1,"
                        + " \"maxX\": 2, \"maxZ\": 2}]}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": [{\"id\": \"x\", \"name\": \"X\","
                        + " \"verdict\": \"KEEP_CLAIM\", \"padding\": 0, \"areas\": [{\"worldId\": \"nope\", \"minX\": 1,"
                        + " \"minZ\": 1, \"maxX\": 2, \"maxZ\": 2}]}]}",
                "{\"format\": 1, \"takenAt\": \"2026-12-13T13:55:03Z\", \"sources\": []} {}",
        };
        for (String text : broken) {
            assertThrows(IOException.class, () -> ProtectionSnapshot.read(new StringReader(text)), text);
        }
        assertThrows(IOException.class, () -> ProtectionSnapshot.load(temp.resolve("missing.json")));
    }

    @Test
    void unknownFieldsAreIgnored() throws IOException {
        String text = "{\"format\": 1, \"future\": {\"a\": [1, 2]}, \"takenAt\": \"2026-12-13T13:55:03Z\","
                + " \"sources\": [{\"id\": \"x\", \"name\": \"X\", \"verdict\": \"KEEP_CLAIM\", \"padding\": 2,"
                + " \"extra\": true, \"areas\": [{\"world\": \"w\", \"minX\": 3, \"minZ\": 1, \"maxX\": 2,"
                + " \"maxZ\": 2, \"note\": \"x\"}]}]}";
        ProtectionSnapshot snapshot = ProtectionSnapshot.read(new StringReader(text));
        SourceSnapshot source = snapshot.source("x");
        assertEquals(2, source.padding());
        assertEquals(new ChunkRect(null, "w", 2, 1, 3, 2, "x", null), source.areas().getFirst());
        assertNull(snapshot.source("y"));
    }

    @Test
    void indexAppliesPaddingPerSource() {
        ProtectionIndex index = sample().indexFor(WORLD, "world");
        // Claim covers chunks 10..11 (blocks 160..191); padding 1 makes it 9..12.
        ProtectionIndex.Match claim = index.find(9, 9);
        assertEquals(Verdict.KEEP_CLAIM, claim.verdict());
        assertEquals("GriefDefender", claim.source());
        assertEquals("Steve's claim", claim.detail());
        assertNull(index.find(13, 13));
        // Zones have no padding.
        assertEquals(Verdict.KEEP_MANUAL_ZONE, index.find(10, 10).verdict());
        // Force-loaded chunk 50,50 only.
        assertEquals(Verdict.KEEP_FORCE_LOADED, index.find(50, 50).verdict());
        assertNull(index.find(51, 50));
        // Player point radius 2 around -200, 300.
        assertEquals(Verdict.KEEP_PLAYER_POINT, index.find(-198, 302).verdict());
        assertNull(index.find(-197, 302));
    }

    @Test
    void zonesWinOverClaims() {
        // Zone 10..12 overlaps the padded claim 9..12: the zone is reported, counted per zone name.
        ProtectionIndex.Match match = sample().indexFor(WORLD, "world").find(12, 12);
        assertEquals(Verdict.KEEP_MANUAL_ZONE, match.verdict());
        assertEquals("zone spawn-town", match.source());
        assertEquals("spawn-town", match.detail());
    }

    @Test
    void indexOnlyHoldsTheWorldsAreas() {
        ProtectionSnapshot snapshot = sample();
        ProtectionIndex nether = snapshot.indexFor(NETHER, "world_nether");
        assertNull(nether.find(10, 10), "overworld zone isn't in the nether");
        // Zone stored by name only still matches the nether by name.
        assertEquals(Verdict.KEEP_MANUAL_ZONE, nether.find(-2, -2).verdict());
        // Nether claim blocks -100..-50 -> chunks -7..-4, padded -8..-3.
        assertEquals(Verdict.KEEP_CLAIM, nether.find(-8, 0).verdict());
        assertSame(ProtectionIndex.NONE, snapshot.indexFor(UUID.randomUUID(), "creative"));
    }

    @Test
    void hugeAreasAreFoundToo() {
        // Bigger than RectIndex.MAX_BUCKET_REGIONS, so it goes on the list that's always checked.
        ChunkRect huge = new ChunkRect(WORLD, "world", -100_000, -100_000, 100_000, 100_000, "worldguard", "region all");
        ChunkRect small = new ChunkRect(WORLD, "world", 5, 5, 5, 5, SourceSnapshot.ZONES, "tiny");
        ProtectionSnapshot snapshot = new ProtectionSnapshot(TAKEN, List.of(
                new SourceSnapshot("worldguard", "WorldGuard", Verdict.KEEP_CLAIM, 0, false, List.of(huge)),
                new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true, List.of(small))));
        ProtectionIndex index = snapshot.indexFor(WORLD, "world");
        assertEquals("WorldGuard", index.find(-99_999, 99_999).source());
        assertEquals("zone tiny", index.find(5, 5).source(), "the zone still wins inside the huge region");
        assertNull(index.find(100_001, 0));
    }

    @Test
    void summaries() {
        List<ProtectionSummary> summaries = sample().summaries();
        assertEquals(4, summaries.size());
        assertEquals(new ProtectionSummary("griefdefender", "GriefDefender", 2, 1), summaries.get(2));
        assertEquals(new ProtectionSummary(SourceSnapshot.ZONES, "zone", 2, 0), summaries.getFirst());
    }

    @Test
    void sourcesMustKeepChunks() {
        assertThrows(IllegalArgumentException.class, () -> new SourceSnapshot("x", "X",
                Verdict.DELETE_BELOW_THRESHOLD, 0, false, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SourceSnapshot("x", "X",
                Verdict.KEEP_CLAIM, -1, false, List.of()));
    }
}
