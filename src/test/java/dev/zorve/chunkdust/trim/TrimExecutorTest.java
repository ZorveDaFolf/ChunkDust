package dev.zorve.chunkdust.trim;

import static dev.zorve.chunkdust.testutil.RegionFileBuilder.ZLIB;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.region.RegionRewriter;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.testutil.RegionFileBuilder;
import dev.zorve.chunkdust.testutil.TestChunks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.World;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs whole trims on fake dimension folders.
 *
 * <p>Default layout of world "world" (threshold 6000 ticks, no spawn radius, zone "base" on chunk 4,0):
 * <ul>
 *   <li>r.-1.0: only busy chunks, nothing to delete</li>
 *   <li>r.0.0: chunks 0..5 with InhabitedTime 100, 10000, 50, 20000, 10 (zone), 0; so 0, 2 and 5 go</li>
 *   <li>r.1.1: two unused chunks, the whole region goes</li>
 * </ul>
 * entities/ has the same chunks plus index 7, poi/ has chunks 0, 2 and 4.
 */
class TrimExecutorTest {

    static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    static final long THRESHOLD = 6000;
    static final String JOB_ID = "job-1";

    /** InhabitedTime per header index of r.0.0. */
    static final Map<Integer, Long> R00 = new LinkedHashMap<>();

    static {
        R00.put(0, 100L);
        R00.put(1, 10_000L);
        R00.put(2, 50L);
        R00.put(3, 20_000L);
        R00.put(4, 10L);
        R00.put(5, 0L);
    }

    static final Set<Integer> R00_RULE_DELETES = Set.of(0, 2, 5);

    @TempDir
    Path temp;

    Path world;
    Path journalFile;
    Logger log;

    @BeforeEach
    void setUp() throws IOException {
        world = temp.resolve("server").resolve("world").toAbsolutePath();
        journalFile = temp.resolve("plugin").resolve("jobs").resolve("journal").resolve(JOB_ID + ".log");
        log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        buildDefaultWorld(world);
    }

    // ---- building worlds ----

    static Path dir(Path dimension, String kind) {
        return dimension.resolve(kind);
    }

    /** Writes a region file with these chunks (header index to InhabitedTime). */
    static Path writeRegion(Path folder, int regionX, int regionZ, Map<Integer, Long> chunks) throws IOException {
        RegionPos pos = new RegionPos(regionX, regionZ);
        RegionFileBuilder builder = new RegionFileBuilder();
        chunks.forEach((index, time) -> builder.put(index & 31, index >> 5,
                TestChunks.simple(pos.chunkX(index), pos.chunkZ(index), time), ZLIB));
        return builder.write(folder, regionX, regionZ);
    }

    static Map<Integer, Long> chunks(int... indexes) {
        Map<Integer, Long> map = new TreeMap<>();
        for (int i : indexes) {
            map.put(i, 1L);
        }
        return map;
    }

    static void buildDefaultWorld(Path dimension) throws IOException {
        writeRegion(dir(dimension, "region"), -1, 0, Map.of(0, 50_000L, 31, 7000L));
        writeRegion(dir(dimension, "region"), 0, 0, R00);
        writeRegion(dir(dimension, "region"), 1, 1, Map.of(0, 5L, 1, 6L));

        Map<Integer, Long> entities = new TreeMap<>(R00);
        entities.put(7, 1L);
        writeRegion(dir(dimension, "entities"), 0, 0, entities);
        writeRegion(dir(dimension, "entities"), 1, 1, chunks(0));
        writeRegion(dir(dimension, "entities"), -1, 0, chunks(0));

        writeRegion(dir(dimension, "poi"), 0, 0, chunks(0, 2, 4));
        writeRegion(dir(dimension, "poi"), 1, 1, chunks(1));
    }

    static WorldSettings settings() {
        return new WorldSettings(true, THRESHOLD, true, true, 0, RadiusSetting.OFF, RadiusSetting.OFF);
    }

    static TrimJob.WorldEntry entry(String name, UUID uuid, Path folder) {
        return new TrimJob.WorldEntry(name, uuid, World.Environment.NORMAL, folder, settings(), 0, 0);
    }

    TrimJob job(TrimJob.WorldEntry... worlds) {
        return new TrimJob(JOB_ID, Instant.parse("2026-12-13T12:00:00Z"), "Console", "scan-1", 0, 0, ZoneOffset.UTC,
                Set.of(), List.of(worlds), false);
    }

    TrimJob job() {
        return job(entry("world", WORLD, world));
    }

    static ProtectionSnapshot zoneOnChunk(int chunkX, int chunkZ) {
        return new ProtectionSnapshot(Instant.EPOCH, List.of(
                new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true, List.of(
                        new ChunkRect(WORLD, "world", chunkX, chunkZ, chunkX, chunkZ, SourceSnapshot.ZONES,
                                "base")))));
    }

    TrimExecutor.Outcome run(TrimJob job) {
        return new TrimExecutor(job, zoneOnChunk(4, 0), journalFile, log).run("2026-12-13_13-00-00");
    }

    // ---- reading results ----

    /** Header indexes present in a region file; empty if the file is gone. */
    static Set<Integer> present(Path file) throws IOException {
        Set<Integer> set = new TreeSet<>();
        if (!Files.exists(file)) {
            return set;
        }
        try (RegionFile region = RegionFile.open(file)) {
            for (int i = 0; i < RegionFile.CHUNKS; i++) {
                if (region.hasChunk(i)) {
                    set.add(i);
                }
            }
        }
        return set;
    }

    Set<Integer> present(String kind, String fileName) throws IOException {
        return present(dir(world, kind).resolve(fileName));
    }

    static Set<Integer> minus(Set<Integer> all, Set<Integer> removed) {
        Set<Integer> set = new TreeSet<>(all);
        set.removeAll(removed);
        return set;
    }

    /** Every file under the folder with its bytes, to check nothing changed. */
    static Map<String, byte[]> snapshotFiles(Path root) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                files.put(root.relativize(p).toString(), Files.readAllBytes(p));
            }
        }
        return files;
    }

    static void assertSameFiles(Map<String, byte[]> before, Map<String, byte[]> after) {
        assertEquals(before.keySet(), after.keySet());
        before.forEach((name, bytes) -> assertArrayEquals(bytes, after.get(name), name + " changed"));
    }

    static BitSet bits(Set<Integer> indexes) {
        BitSet set = new BitSet();
        indexes.forEach(set::set);
        return set;
    }

    void writeJournal(String... regionLines) throws IOException {
        StringBuilder text = new StringBuilder("CHUNKDUST-JOURNAL 1 " + JOB_ID + "\n");
        for (String line : regionLines) {
            text.append(line).append('\n');
        }
        Files.createDirectories(journalFile.getParent());
        Files.writeString(journalFile, text, StandardCharsets.US_ASCII);
    }

    /**
     * Time written into pre-written journals: after every fixture chunk was saved (their header timestamps are
     * around {@link RegionFileBuilder#DEFAULT_TIMESTAMP}), so the journaled chunks are old enough to remove.
     */
    static final long JOURNAL_TIME = RegionFileBuilder.DEFAULT_TIMESTAMP + 1_000_000L;

    static String regionLine(int world, int x, int z, Set<Integer> delete) {
        return regionLine(world, x, z, JOURNAL_TIME, delete);
    }

    static String regionLine(int world, int x, int z, long savedUpTo, Set<Integer> delete) {
        return "REGION " + world + " " + x + " " + z + " " + savedUpTo + " " + TrimJournal.encode(bits(delete));
    }

    /** Checks a REGION line the executor wrote: key and set, and a time between the two given seconds. */
    static void assertRegionLine(String line, int world, int x, int z, Set<Integer> delete, long from, long to) {
        String[] parts = line.split(" ");
        assertEquals(6, parts.length, line);
        assertEquals(regionLine(world, x, z, Long.parseLong(parts[4]), delete), line);
        long time = Long.parseLong(parts[4]);
        assertTrue(time >= from && time <= to, "time " + time + " should be between " + from + " and " + to);
    }

    List<String> journalLines() throws IOException {
        return Files.readAllLines(journalFile, StandardCharsets.US_ASCII);
    }

    // ---- normal runs ----

    @Test
    void deletesUnusedChunksFromAllThreeFolders() throws IOException {
        long from = Instant.now().getEpochSecond();
        byte[] untouched = Files.readAllBytes(dir(world, "region").resolve("r.-1.0.mca"));
        byte[] untouchedEntities = Files.readAllBytes(dir(world, "entities").resolve("r.-1.0.mca"));

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertNull(outcome.refusal());
        assertTrue(outcome.errors().isEmpty(), () -> String.valueOf(outcome.errors()));
        assertEquals(5, outcome.chunksDeleted());
        assertEquals(2, outcome.regions());
        assertEquals(0, outcome.rolledForward());
        assertTrue(outcome.bytesFreed() > 0);

        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
        assertEquals(Set.of(1, 3, 4, 7), present("entities", "r.0.0.mca"));
        assertEquals(Set.of(4), present("poi", "r.0.0.mca"));
        for (String kind : List.of("region", "entities", "poi")) {
            assertFalse(Files.exists(dir(world, kind).resolve("r.1.1.mca")), kind + "/r.1.1.mca should be gone");
        }
        assertArrayEquals(untouched, Files.readAllBytes(dir(world, "region").resolve("r.-1.0.mca")));
        assertArrayEquals(untouchedEntities, Files.readAllBytes(dir(world, "entities").resolve("r.-1.0.mca")));

        // Kept chunks still read fine with their InhabitedTime.
        try (RegionFile region = RegionFile.open(dir(world, "region").resolve("r.0.0.mca"))) {
            for (int i : List.of(1, 3, 4)) {
                assertEquals(R00.get(i), region.readChunk(i, false).data().inhabitedTime());
            }
        }

        long to = Instant.now().getEpochSecond();
        List<String> lines = journalLines();
        assertEquals(6, lines.size(), lines::toString);
        assertEquals("CHUNKDUST-JOURNAL 1 " + JOB_ID, lines.get(0));
        assertRegionLine(lines.get(1), 0, 0, 0, R00_RULE_DELETES, from, to);
        assertEquals("DONE 0 0 0", lines.get(2));
        assertRegionLine(lines.get(3), 0, 1, 1, Set.of(0, 1), from, to);
        assertEquals("DONE 0 1 1", lines.get(4));
        assertEquals("JOB DONE", lines.get(5));
    }

    @Test
    void frozenSettingsOfTheJobAreUsed() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(0, 0, 1), ZLIB)
                .put(2, 0, TestChunks.modern(pos.chunkX(2), 0, 1, TestChunks.FULL, TestChunks.DATA_VERSION_1_21_1,
                        "minecraft:chest"), ZLIB)
                .put(5, 0, TestChunks.simple(5, 0, 1), ZLIB)
                .write(dir(world, "region"), 0, 0);
        WorldSettings spawnRadius = new WorldSettings(true, THRESHOLD, true, true, 8, RadiusSetting.OFF,
                RadiusSetting.OFF);
        TrimJob job = new TrimJob(JOB_ID, Instant.EPOCH, "Console", "scan-1", 0, 0, ZoneOffset.UTC,
                Set.of("minecraft:chest"), List.of(new TrimJob.WorldEntry("world", WORLD, World.Environment.NORMAL,
                world, spawnRadius, 0, 0)), false);

        assertEquals(TrimExecutor.State.DONE, run(job).state());

        // 0 is in the spawn radius, 2 has a chest, 5 is unused.
        assertEquals(Set.of(0, 2), present("region", "r.0.0.mca"));
    }

    @Test
    void reportCountsMatchWhatWasDecided() {
        TrimExecutor.Outcome outcome = run(job());

        assertNotNull(outcome.report());
        assertEquals("2026-12-13_13-00-00", outcome.report().id());
        assertEquals("Console", outcome.report().startedBy());
        assertEquals(1, outcome.report().worlds().size());
        WorldScanResult w = outcome.report().worlds().getFirst();
        assertEquals("world", w.worldName());
        assertEquals(3, w.regionFiles());
        assertEquals(10, w.totalChunks());
        assertEquals(5, w.toDelete());
        assertEquals(5, w.kept());
        assertEquals(5, w.count(Verdict.DELETE_BELOW_THRESHOLD));
        assertEquals(4, w.count(Verdict.KEEP_INHABITED));
        assertEquals(1, w.count(Verdict.KEEP_MANUAL_ZONE));
        assertEquals(Map.of("zone base", 1L), w.keptBySource());
        assertTrue(w.errors().isEmpty());
        assertEquals(1, outcome.report().protections().size());
    }

    @Test
    void chunksExactlyAtTheThresholdAreKept() throws IOException {
        writeRegion(dir(world, "region"), 0, 0, Map.of(0, THRESHOLD - 1, 1, THRESHOLD));

        run(job());

        assertEquals(Set.of(1), present("region", "r.0.0.mca"));
    }

    @Test
    void secondRunOfAFinishedJobChangesNothing() throws IOException {
        run(job());
        List<String> journal = journalLines();

        // Something new that the rules would delete: a finished job must not touch it.
        writeRegion(dir(world, "region"), 5, 5, chunks(0));
        Map<String, byte[]> withNew = snapshotFiles(world);
        TrimExecutor.Outcome again = run(job());

        assertEquals(TrimExecutor.State.DONE, again.state());
        assertEquals(0, again.chunksDeleted());
        assertSameFiles(withNew, snapshotFiles(world));
        assertEquals(journal, journalLines());
    }

    @Test
    void worldsAreJournaledByIndex() throws IOException {
        Path nether = temp.resolve("server").resolve("world_nether").resolve("DIM-1").toAbsolutePath();
        writeRegion(dir(nether, "region"), 0, 0, Map.of(0, 1L, 1, 99_999L));
        TrimJob job = job(entry("world", WORLD, world), entry("world_nether", null, nether));

        TrimExecutor.Outcome outcome = run(job);

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertEquals(Set.of(1), present(dir(nether, "region").resolve("r.0.0.mca")));
        String nl = journalLines().stream().filter(l -> l.startsWith("REGION 1 0 0 ")).findFirst().orElseThrow();
        assertRegionLine(nl, 1, 0, 0, Set.of(0), 0, Instant.now().getEpochSecond());
        assertTrue(journalLines().contains("DONE 1 0 0"));
        assertEquals(2, outcome.report().worlds().size());
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
    }

    @Test
    void leftoverTempFilesAreRemoved() throws IOException {
        Path stale = dir(world, "entities").resolve(".r.0.0.mca" + RegionRewriter.TEMP_SUFFIX);
        Path staleUntouchedRegion = dir(world, "poi").resolve(".r.9.9.mca" + RegionRewriter.TEMP_SUFFIX);
        Files.write(stale, new byte[] {1, 2, 3});
        Files.write(staleUntouchedRegion, new byte[] {4});

        assertEquals(TrimExecutor.State.DONE, run(job()).state());

        assertFalse(Files.exists(stale));
        assertFalse(Files.exists(staleUntouchedRegion));
    }

    // ---- crash recovery ----

    @Test
    void unfinishedJournalRegionUsesTheJournaledSetNotTheRules() throws IOException {
        // The journal says chunks 1 and 3 (busy ones the rules would keep) go; 0, 2 and 5 aren't in the set.
        writeJournal(regionLine(0, 0, 0, Set.of(1, 3)));

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertEquals(1, outcome.rolledForward());
        assertEquals(1, outcome.regions(), "only r.1.1 was trimmed by the rules");
        assertEquals(Set.of(0, 2, 4, 5), present("region", "r.0.0.mca"));
        assertEquals(Set.of(0, 2, 4, 5, 7), present("entities", "r.0.0.mca"));
        assertEquals(Set.of(0, 2, 4), present("poi", "r.0.0.mca"));
        assertFalse(Files.exists(dir(world, "region").resolve("r.1.1.mca")));

        List<String> lines = journalLines();
        assertEquals(1, lines.stream().filter(l -> l.startsWith("REGION 0 0 0 ")).count(),
                "the rules must not be applied again to a journaled region");
        assertTrue(lines.contains("DONE 0 0 0"));
        assertEquals("JOB DONE", lines.getLast());
        // r.0.0 isn't part of this start's report: it was never read again.
        assertEquals(4, outcome.report().worlds().getFirst().totalChunks());
    }

    @Test
    void regionRewrittenButEntitiesAndPoiNotIsFinished() throws IOException {
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        // The server stopped after region/ was moved into place but before entities/ and poi/ were.
        RegionRewriter.apply(dir(world, "region").resolve("r.0.0.mca"), bits(R00_RULE_DELETES), JOURNAL_TIME);
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
        assertEquals(Set.of(0, 1, 2, 3, 4, 5, 7), present("entities", "r.0.0.mca"));

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertEquals(1, outcome.rolledForward());
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
        assertEquals(Set.of(1, 3, 4, 7), present("entities", "r.0.0.mca"));
        assertEquals(Set.of(4), present("poi", "r.0.0.mca"));
        assertTrue(journalLines().contains("DONE 0 0 0"));
    }

    @Test
    void allThreeRewrittenButNoDoneLineIsJustMarkedDone() throws IOException {
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        for (String kind : List.of("region", "entities", "poi")) {
            RegionRewriter.apply(dir(world, kind).resolve("r.0.0.mca"), bits(R00_RULE_DELETES), JOURNAL_TIME);
        }
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertEquals(1, outcome.rolledForward());
        for (String kind : List.of("region", "entities", "poi")) {
            String name = Path.of(kind, "r.0.0.mca").toString();
            assertArrayEquals(before.get(name), Files.readAllBytes(world.resolve(name)), name + " changed");
        }
        assertTrue(journalLines().contains("DONE 0 0 0"));
    }

    @Test
    void regionAlreadyDeletedButEntitiesAndPoiNotIsFinished() throws IOException {
        writeJournal(regionLine(0, 1, 1, Set.of(0, 1)));
        // Every chunk of r.1.1 went, so region/r.1.1.mca was deleted before the server stopped.
        Files.delete(dir(world, "region").resolve("r.1.1.mca"));

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertEquals(1, outcome.rolledForward());
        assertFalse(Files.exists(dir(world, "entities").resolve("r.1.1.mca")));
        assertFalse(Files.exists(dir(world, "poi").resolve("r.1.1.mca")));
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
    }

    @Test
    void finishedJournalRegionIsSkipped() throws IOException {
        // Journal says r.0.0 was done with an empty set: it must not be read or trimmed again.
        writeJournal(regionLine(0, 0, 0, Set.of()), "DONE 0 0 0");
        byte[] before = Files.readAllBytes(dir(world, "region").resolve("r.0.0.mca"));

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertEquals(0, outcome.rolledForward());
        assertArrayEquals(before, Files.readAllBytes(dir(world, "region").resolve("r.0.0.mca")));
        assertFalse(Files.exists(dir(world, "region").resolve("r.1.1.mca")));
    }

    @Test
    void failingRollForwardStaysOpenAndIsFinishedLater() throws IOException {
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        // entities/r.0.0.mca has a kept chunk (1) with a broken location, so it can't be rewritten.
        Path entities = dir(world, "entities").resolve("r.0.0.mca");
        Map<Integer, Long> entityChunks = new TreeMap<>(R00);
        RegionPos pos = new RegionPos(0, 0);
        RegionFileBuilder broken = new RegionFileBuilder();
        entityChunks.forEach((i, t) -> broken.put(i & 31, i >> 5, TestChunks.simple(pos.chunkX(i), pos.chunkZ(i), t),
                ZLIB));
        broken.setLocation(1, 900, 1).write(dir(world, "entities"), 0, 0);
        byte[] brokenBytes = Files.readAllBytes(entities);

        TrimExecutor.Outcome first = run(job());

        assertEquals(TrimExecutor.State.INCOMPLETE, first.state());
        assertEquals(0, first.rolledForward());
        assertEquals(1, first.errors().size(), () -> String.valueOf(first.errors()));
        assertTrue(first.errors().getFirst().contains("r.0.0.mca"), first.errors().getFirst());
        assertArrayEquals(brokenBytes, Files.readAllBytes(entities));
        List<String> lines = journalLines();
        assertFalse(lines.contains("DONE 0 0 0"));
        assertFalse(lines.contains("JOB DONE"));
        // The rest of the job still ran.
        assertFalse(Files.exists(dir(world, "region").resolve("r.1.1.mca")));

        // The admin repairs the file; the next start finishes the region with the journaled set.
        writeRegion(dir(world, "entities"), 0, 0, entityChunks);
        TrimExecutor.Outcome second = run(job());

        assertEquals(TrimExecutor.State.DONE, second.state(), () -> String.valueOf(second.errors()));
        assertEquals(1, second.rolledForward());
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"));
        assertEquals(Set.of(1, 3, 4), present("entities", "r.0.0.mca"));
        assertEquals(Set.of(4), present("poi", "r.0.0.mca"));
        assertEquals("JOB DONE", journalLines().getLast());
    }

    /** Writes a region file with these chunks (index to InhabitedTime), all saved at the given time. */
    static void writeRegionSavedAt(Path folder, Map<Integer, Long> chunks, long savedAt) throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        RegionFileBuilder builder = new RegionFileBuilder();
        chunks.forEach((index, time) -> builder.put(index & 31, index >> 5,
                TestChunks.simple(pos.chunkX(index), pos.chunkZ(index), time), ZLIB)
                .setTimestamp(index, (int) savedAt));
        builder.write(folder, 0, 0);
    }

    @Test
    void chunksSavedAfterAnIncompleteRunAreNotDeletedByTheRetry() throws IOException {
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        Path entities = dir(world, "entities").resolve("r.0.0.mca");
        // entities/r.0.0.mca can't be rewritten at this start (stands in for a file locked by another program).
        byte[] broken = Files.readAllBytes(entities);
        java.nio.ByteBuffer.wrap(broken).putInt(4, (900 << 8) | 1);
        Files.write(entities, broken);

        TrimExecutor.Outcome first = run(job());
        assertEquals(TrimExecutor.State.INCOMPLETE, first.state());
        assertEquals(Set.of(1, 3, 4), present("region", "r.0.0.mca"), "region/ was already rewritten");

        // TrimStartup returns and worlds load. A player walks into chunk 0, it regenerates and they build a
        // base there with a villager and a bed. Everything is saved after the journaled time. Chunk 2 still
        // has old entity and poi data that was never rewritten.
        long later = JOURNAL_TIME + 3600;
        Map<Integer, Long> live = new TreeMap<>(Map.of(0, 500_000L, 1, 10_000L, 3, 20_000L, 4, 10L));
        writeRegionSavedAt(dir(world, "region"), live, later);
        RegionPos pos = new RegionPos(0, 0);
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(0, 0, 1), ZLIB).setTimestamp(0, (int) later)
                .put(1, 0, TestChunks.simple(1, 0, 1), ZLIB).setTimestamp(1, (int) JOURNAL_TIME - 50)
                .put(2, 0, TestChunks.simple(pos.chunkX(2), 0, 1), ZLIB).setTimestamp(2, (int) JOURNAL_TIME - 50)
                .write(dir(world, "entities"), 0, 0); // the lock is gone at the next start
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(0, 0, 1), ZLIB).setTimestamp(0, (int) later)
                .put(2, 0, TestChunks.simple(2, 0, 1), ZLIB).setTimestamp(2, (int) JOURNAL_TIME)
                .put(4, 0, TestChunks.simple(4, 0, 1), ZLIB)
                .write(dir(world, "poi"), 0, 0);

        TrimExecutor.Outcome second = run(job());

        assertEquals(TrimExecutor.State.DONE, second.state(), () -> String.valueOf(second.errors()));
        assertEquals(1, second.rolledForward());
        assertEquals(Set.of(0, 1, 3, 4), present("region", "r.0.0.mca"),
                "the base built after the incomplete run must not be deleted");
        assertEquals(Set.of(0, 1), present("entities", "r.0.0.mca"), "old chunk 2 goes, new chunk 0 stays");
        assertEquals(Set.of(0, 4), present("poi", "r.0.0.mca"), "chunk 2 saved exactly at the journaled time goes");
        try (RegionFile region = RegionFile.open(dir(world, "region").resolve("r.0.0.mca"))) {
            assertEquals(500_000L, region.readChunk(0, false).data().inhabitedTime());
        }
        assertEquals("JOB DONE", journalLines().getLast());
    }

    @Test
    void aChunkNewerInOneFileIsKeptInAllThree() throws IOException {
        // Chunk 0 is in the journaled delete set. Since then its terrain was saved again (a player built
        // there), but its entities and POIs weren't touched, so those files still have the old timestamp.
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        long later = JOURNAL_TIME + 3600;
        Map<Integer, Long> live = new TreeMap<>(Map.of(0, 500_000L, 1, 10_000L, 3, 20_000L, 4, 10L));
        writeRegionSavedAt(dir(world, "region"), live, later);
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(0, 0, 1), ZLIB).setTimestamp(0, (int) JOURNAL_TIME - 50)
                .put(1, 0, TestChunks.simple(1, 0, 1), ZLIB).setTimestamp(1, (int) JOURNAL_TIME - 50)
                .write(dir(world, "entities"), 0, 0);
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(0, 0, 1), ZLIB).setTimestamp(0, (int) JOURNAL_TIME - 50)
                .write(dir(world, "poi"), 0, 0);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state(), () -> String.valueOf(outcome.errors()));
        assertTrue(present("region", "r.0.0.mca").contains(0), "the new terrain stays");
        assertTrue(present("entities", "r.0.0.mca").contains(0), "so do its entities, although they're older");
        assertTrue(present("poi", "r.0.0.mca").contains(0), "and its POIs");
    }

    // ---- refusals ----

    @Test
    void missingWorldFolderRefusesEverything() throws IOException {
        Path gone = temp.resolve("server").resolve("world_gone").toAbsolutePath();
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job(entry("world", WORLD, world), entry("world_gone", null, gone)));

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertNotNull(outcome.refusal());
        assertTrue(outcome.refusal().contains("world_gone"), outcome.refusal());
        assertNull(outcome.report());
        assertSameFiles(before, snapshotFiles(world));
        assertFalse(Files.exists(journalFile));
    }

    @Test
    void otherRegionFormatRefusesEverything() throws IOException {
        Files.write(dir(world, "region").resolve("r.0.0.linear"), new byte[] {1, 2, 3});
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertTrue(outcome.refusal().contains("r.0.0.linear"), outcome.refusal());
        assertSameFiles(before, snapshotFiles(world));
        assertFalse(Files.exists(journalFile));
    }

    @Test
    void otherRegionFormatInPoiRefusesEverything() throws IOException {
        Files.write(dir(world, "poi").resolve("r.1.1.b_linear"), new byte[] {1});
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertSameFiles(before, snapshotFiles(world));
    }

    @Test
    void refusalDoesNotFinishJournaledRegionsEither() throws IOException {
        writeJournal(regionLine(0, 0, 0, R00_RULE_DELETES));
        Files.write(dir(world, "entities").resolve("r.0.0.linear"), new byte[] {1});
        Map<String, byte[]> before = snapshotFiles(world);
        List<String> journal = journalLines();

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertSameFiles(before, snapshotFiles(world));
        assertEquals(journal, journalLines());
    }

    @Test
    void journalOfAnotherJobRefuses() throws IOException {
        Files.createDirectories(journalFile.getParent());
        Files.writeString(journalFile, "CHUNKDUST-JOURNAL 1 other-job\n", StandardCharsets.US_ASCII);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertTrue(outcome.refusal().contains("journal"), outcome.refusal());
        assertSameFiles(before, snapshotFiles(world));
    }

    @Test
    void journalNamingAnUnknownWorldRefuses() throws IOException {
        writeJournal(regionLine(3, 0, 0, Set.of(0)));
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.REFUSED, outcome.state());
        assertTrue(outcome.refusal().contains("#3"), outcome.refusal());
        assertSameFiles(before, snapshotFiles(world));
    }

    // ---- cancelled jobs ----

    @Test
    void cancelledJobOnlyFinishesJournaledRegions() throws IOException {
        writeJournal(regionLine(0, 0, 0, Set.of(0)));

        TrimExecutor.Outcome outcome = run(job().asCancelled());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertEquals(1, outcome.rolledForward());
        assertEquals(0, outcome.regions());
        assertEquals(minus(R00.keySet(), Set.of(0)), present("region", "r.0.0.mca"));
        assertEquals(Set.of(2, 4), present("poi", "r.0.0.mca"));
        // r.1.1 would be deleted by the rules, but nothing new is deleted for a cancelled job.
        assertEquals(Set.of(0, 1), present("region", "r.1.1.mca"));
        assertTrue(outcome.report().worlds().isEmpty());
        assertEquals("JOB DONE", journalLines().getLast());
    }

    @Test
    void cancelledJobWithoutJournalChangesNothing() throws IOException {
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job().asCancelled());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertEquals(0, outcome.chunksDeleted());
        assertSameFiles(before, snapshotFiles(world));
    }

    // ---- damaged regions ----

    @Test
    void brokenKeptLocationInEntitiesLeavesTheWholeRegionAlone() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        RegionFileBuilder entities = new RegionFileBuilder();
        R00.forEach((i, t) -> entities.put(i & 31, i >> 5, TestChunks.simple(pos.chunkX(i), pos.chunkZ(i), t), ZLIB));
        entities.setLocation(1, 900, 1).write(dir(world, "entities"), 0, 0);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        for (String kind : List.of("region", "entities", "poi")) {
            String name = Path.of(kind, "r.0.0.mca").toString();
            assertArrayEquals(before.get(name), Files.readAllBytes(world.resolve(name)), name + " changed");
        }
        assertEquals(1, outcome.errors().size(), () -> String.valueOf(outcome.errors()));
        String error = outcome.errors().getFirst();
        assertTrue(error.contains("entities/") && error.contains("broken location"), error);
        assertTrue(outcome.report().worlds().getFirst().errors().contains(error));
        assertFalse(journalLines().stream().anyMatch(l -> l.startsWith("REGION 0 0 0 ")));
        // Other regions are still trimmed.
        assertFalse(Files.exists(dir(world, "region").resolve("r.1.1.mca")));
        assertEquals(1, outcome.regions());
        assertEquals("JOB DONE", journalLines().getLast());
    }

    @Test
    void truncatedRegionHeaderIsLeftAloneAndReported() throws IOException {
        Path file = dir(world, "region").resolve("r.0.0.mca");
        byte[] cut = new byte[3000];
        System.arraycopy(Files.readAllBytes(file), 0, cut, 0, cut.length);
        Files.write(file, cut);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertArrayEquals(cut, Files.readAllBytes(file));
        assertArrayEquals(before.get(Path.of("entities", "r.0.0.mca").toString()),
                Files.readAllBytes(dir(world, "entities").resolve("r.0.0.mca")));
        assertEquals(1, outcome.errors().size(), () -> String.valueOf(outcome.errors()));
        assertTrue(outcome.errors().getFirst().contains("r.0.0.mca"), outcome.errors().getFirst());
        assertFalse(journalLines().stream().anyMatch(l -> l.startsWith("REGION 0 0 0 ")));
    }

    @Test
    void unreadableChunkIsKept() throws IOException {
        RegionPos pos = new RegionPos(0, 0);
        new RegionFileBuilder()
                .put(0, 0, TestChunks.simple(pos.chunkX(0), pos.chunkZ(0), 1), ZLIB)
                .putRaw(1, 0, RegionFileBuilder.payload(ZLIB, new byte[] {1, 2, 3, 4}))
                .write(dir(world, "region"), 0, 0);

        TrimExecutor.Outcome outcome = run(job());

        assertEquals(TrimExecutor.State.DONE, outcome.state());
        assertEquals(Set.of(1), present("region", "r.0.0.mca"));
        assertEquals(1, outcome.report().worlds().getFirst().unreadable());
    }
}
