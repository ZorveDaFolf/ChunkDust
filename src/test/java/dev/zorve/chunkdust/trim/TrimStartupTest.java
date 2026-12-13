package dev.zorve.chunkdust.trim;

import static dev.zorve.chunkdust.trim.TrimExecutorTest.WORLD;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.buildDefaultWorld;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.dir;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.entry;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.present;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.regionLine;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.snapshotFiles;
import static dev.zorve.chunkdust.trim.TrimExecutorTest.zoneOnChunk;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.report.ReportStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrimStartupTest {

    static final String JOB_ID = TrimExecutorTest.JOB_ID;

    @TempDir
    Path temp;

    Path world;
    Path pluginFolder;
    TrimJobStore store;
    ReportStore reports;
    Logger log;
    final List<LogRecord> logged = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        world = temp.resolve("server").resolve("world").toAbsolutePath();
        buildDefaultWorld(world);
        pluginFolder = temp.resolve("plugins").resolve("ChunkDust");
        store = new TrimJobStore(pluginFolder);
        reports = new ReportStore(pluginFolder.resolve("reports"));
        log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    TrimJob job() {
        return new TrimJob(JOB_ID, Instant.parse("2026-12-13T12:00:00Z"), "Console", "scan-1", 5, 1000,
                ZoneOffset.UTC, Set.of(), List.of(entry("world", WORLD, world)), false);
    }

    TrimStartup.Run run(int loadedWorlds) {
        return TrimStartup.run(store, reports, loadedWorlds, log);
    }

    boolean loggedSevere(String part) {
        return logged.stream().anyMatch(r -> r.getLevel() == Level.SEVERE && r.getMessage().contains(part));
    }

    static JsonObject readJson(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    List<String> journalFiles() throws IOException {
        if (!Files.isDirectory(store.journalDir())) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(store.journalDir())) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    // ---- nothing queued ----

    @Test
    void noPendingJobReturnsNull() throws IOException {
        Map<String, byte[]> before = snapshotFiles(world);
        assertNull(run(0));
        assertTrue(TrimExecutorTest.snapshotFiles(world).keySet().equals(before.keySet()));
        assertFalse(Files.exists(pluginFolder.resolve("reports")));
    }

    @Test
    void orphanJournalsAreCleanedWhenNothingIsQueued() throws IOException {
        Files.createDirectories(store.journalDir());
        Path finished = store.journalFile("old-done");
        Files.writeString(finished, "CHUNKDUST-JOURNAL 1 old-done\nJOB DONE\n", StandardCharsets.US_ASCII);
        Path unfinished = store.journalFile("old-open");
        Files.writeString(unfinished, "CHUNKDUST-JOURNAL 1 old-open\n" + regionLine(0, 0, 0, Set.of(1)) + "\n",
                StandardCharsets.US_ASCII);

        assertNull(run(0));

        assertFalse(Files.exists(finished));
        assertFalse(Files.exists(unfinished));
        assertEquals(List.of("old-open.log.orphaned"), journalFiles());
        assertTrue(loggedSevere("old-open.log.orphaned"));
    }

    @Test
    void orphanedNamesThatAreTakenGetANumber() throws IOException {
        Files.createDirectories(store.journalDir());
        Path journal = store.journalFile("old-open");
        Files.writeString(store.journalDir().resolve("old-open.log.orphaned"), "first", StandardCharsets.US_ASCII);
        Files.writeString(store.journalDir().resolve("old-open.log.orphaned-2"), "second", StandardCharsets.US_ASCII);
        String text = "CHUNKDUST-JOURNAL 1 old-open\n" + regionLine(0, 0, 0, Set.of(1)) + "\n";
        Files.writeString(journal, text, StandardCharsets.US_ASCII);

        assertNull(run(0));

        assertEquals(List.of("old-open.log.orphaned", "old-open.log.orphaned-2", "old-open.log.orphaned-3"),
                journalFiles());
        assertEquals("first", Files.readString(store.journalDir().resolve("old-open.log.orphaned")));
        assertEquals("second", Files.readString(store.journalDir().resolve("old-open.log.orphaned-2")));
        assertEquals(text, Files.readString(store.journalDir().resolve("old-open.log.orphaned-3")));
        assertTrue(loggedSevere("old-open.log.orphaned-3"));

        // The same job id orphaned once more keeps counting.
        Files.writeString(journal, text, StandardCharsets.US_ASCII);
        store.cleanOrphanJournals(log);
        assertTrue(journalFiles().contains("old-open.log.orphaned-4"));
        assertFalse(Files.exists(journal));
    }

    @Test
    void orphanJournalsAreLeftAloneWhileAJobIsPending() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Files.createDirectories(store.journalDir());
        Path other = store.journalFile("someone-else");
        Files.writeString(other, "CHUNKDUST-JOURNAL 1 someone-else\n", StandardCharsets.US_ASCII);

        store.cleanOrphanJournals(log);

        assertTrue(Files.exists(other));
    }

    @Test
    void unreadablePendingFileRefuses() throws IOException {
        Files.createDirectories(store.pendingFile().getParent());
        Files.writeString(store.pendingFile(), "{ not json", StandardCharsets.UTF_8);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(0);

        assertNotNull(result);
        assertEquals(TrimExecutor.State.REFUSED, result.state());
        assertNull(result.jobId());
        assertNotNull(result.refusal());
        assertTrue(Files.exists(store.pendingFile()));
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
    }

    // ---- refusals ----

    @Test
    void loadedWorldsRefuse() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(1);

        assertEquals(TrimExecutor.State.REFUSED, result.state());
        assertEquals(JOB_ID, result.jobId());
        assertTrue(result.refusal().contains("already loaded"), result.refusal());
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
        assertTrue(Files.exists(store.pendingFile()));
        assertTrue(Files.exists(store.snapshotFile(JOB_ID)));
        assertFalse(Files.exists(store.journalFile(JOB_ID)));
        assertTrue(loggedSevere("didn't run"));
    }

    @Test
    void missingSnapshotRefuses() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Files.delete(store.snapshotFile(JOB_ID));
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.REFUSED, result.state());
        assertTrue(result.refusal().contains("snapshot"), result.refusal());
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
        assertTrue(Files.exists(store.pendingFile()));
        assertFalse(Files.exists(store.journalFile(JOB_ID)));
    }

    @Test
    void brokenSnapshotRefuses() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Files.writeString(store.snapshotFile(JOB_ID), "{\"format\": 1}", StandardCharsets.UTF_8);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.REFUSED, result.state());
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
        assertTrue(Files.exists(store.pendingFile()));
    }

    @Test
    void executorRefusalKeepsTheJobQueued() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Files.write(dir(world, "region").resolve("r.0.0.linear"), new byte[] {1});
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.REFUSED, result.state());
        assertTrue(result.refusal().contains("r.0.0.linear"), result.refusal());
        assertNull(result.reportId());
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
        assertTrue(Files.exists(store.pendingFile()));
        assertTrue(Files.exists(store.snapshotFile(JOB_ID)));
        assertFalse(Files.exists(pluginFolder.resolve("reports")));
    }

    // ---- runs ----

    @Test
    void successfulRunArchivesTheJobAndSavesATrimReport() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        assertEquals(Optional.of(job()), store.pending());

        TrimStartup.Run result = run(0);

        assertNotNull(result);
        assertEquals(TrimExecutor.State.DONE, result.state());
        assertEquals(JOB_ID, result.jobId());
        assertNull(result.refusal());
        assertEquals(5, result.chunksDeleted());
        assertTrue(result.bytesFreed() > 0);
        assertEquals(0, result.errors());
        assertNotNull(result.reportId());

        assertEquals(Set.of(1, 3, 4), present(dir(world, "region").resolve("r.0.0.mca")));
        assertFalse(Files.exists(store.pendingFile()));
        assertFalse(Files.exists(store.snapshotFile(JOB_ID)));
        assertFalse(Files.exists(store.journalFile(JOB_ID)));
        assertEquals(List.of(), journalFiles());

        Path archived = store.doneDir().resolve(JOB_ID + ".json");
        assertTrue(Files.exists(archived));
        JsonObject done = readJson(archived);
        assertEquals(JOB_ID, done.getAsJsonObject("job").get("id").getAsString());
        assertEquals(job(), TrimJob.fromJson(done.getAsJsonObject("job")));
        JsonObject trim = done.getAsJsonObject("result");
        assertEquals("done", trim.get("state").getAsString());
        assertEquals(5, trim.get("chunksDeleted").getAsLong());
        assertEquals(2, trim.get("regions").getAsInt());
        assertEquals(0, trim.get("rolledForward").getAsInt());
        assertEquals(result.reportId(), trim.get("reportId").getAsString());
        assertEquals(0, trim.getAsJsonArray("errors").size());
        assertEquals(Optional.of(done), store.lastDone());

        JsonObject report = reports.load(result.reportId()).orElseThrow();
        assertEquals("trim", report.get("type").getAsString());
        assertEquals(JOB_ID, report.getAsJsonObject("trim").get("jobId").getAsString());
        assertEquals("scan-1", report.getAsJsonObject("trim").get("scanId").getAsString());
        assertEquals(5, report.getAsJsonObject("totals").get("toDelete").getAsLong());

        // Nothing is queued any more.
        assertNull(run(0));
    }

    @Test
    void incompleteRunKeepsTheJobAndJournal() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        // A started region whose entities file can't be rewritten (kept chunk 1 points past the end).
        Files.createDirectories(store.journalDir());
        Files.writeString(store.journalFile(JOB_ID), "CHUNKDUST-JOURNAL 1 " + JOB_ID + "\n"
                + regionLine(0, 0, 0, Set.of(0)) + "\n", StandardCharsets.US_ASCII);
        Path entities = dir(world, "entities").resolve("r.0.0.mca");
        byte[] bytes = Files.readAllBytes(entities);
        java.nio.ByteBuffer.wrap(bytes).putInt(4, (900 << 8) | 1);
        Files.write(entities, bytes);

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.INCOMPLETE, result.state());
        assertEquals(1, result.errors());
        assertArrayEquals(bytes, Files.readAllBytes(entities));
        assertTrue(Files.exists(store.pendingFile()));
        assertTrue(Files.exists(store.snapshotFile(JOB_ID)));
        assertTrue(Files.exists(store.journalFile(JOB_ID)));
        assertFalse(Files.exists(store.doneDir().resolve(JOB_ID + ".json")));
        assertNotNull(result.reportId(), "the report of an unfinished run is still saved");
        assertTrue(loggedSevere("not finished"));
    }

    @Test
    void cancelledJobWithoutSnapshotFinishesStartedRegions() throws IOException {
        store.queue(job(), zoneOnChunk(4, 0));
        Files.createDirectories(store.journalDir());
        Files.writeString(store.journalFile(JOB_ID), "CHUNKDUST-JOURNAL 1 " + JOB_ID + "\n"
                + regionLine(0, 0, 0, Set.of(0)) + "\n", StandardCharsets.US_ASCII);
        assertEquals(TrimJobStore.CancelResult.FINISH_STARTED, store.cancel("Steve"));
        assertTrue(store.pending().orElseThrow().cancelled());
        Files.delete(store.snapshotFile(JOB_ID));

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.DONE, result.state());
        assertEquals(1, result.chunksDeleted());
        assertEquals(Set.of(1, 2, 3, 4, 5), present(dir(world, "region").resolve("r.0.0.mca")));
        assertEquals(Set.of(0, 1), present(dir(world, "region").resolve("r.1.1.mca")), "nothing new is deleted");
        JsonObject done = readJson(store.doneDir().resolve(JOB_ID + ".json"));
        assertEquals("cancelled", done.getAsJsonObject("result").get("state").getAsString());
        assertFalse(Files.exists(store.pendingFile()));
        assertFalse(Files.exists(store.journalFile(JOB_ID)));
    }

    @Test
    void journalAlreadyDoneIsArchivedWithoutTouchingFiles() throws IOException {
        // The last start finished the job but couldn't archive it.
        store.queue(job(), zoneOnChunk(4, 0));
        Files.createDirectories(store.journalDir());
        Files.writeString(store.journalFile(JOB_ID), "CHUNKDUST-JOURNAL 1 " + JOB_ID + "\nJOB DONE\n",
                StandardCharsets.US_ASCII);
        Map<String, byte[]> before = snapshotFiles(world);

        TrimStartup.Run result = run(0);

        assertEquals(TrimExecutor.State.DONE, result.state());
        assertEquals(0, result.chunksDeleted());
        TrimExecutorTest.assertSameFiles(before, snapshotFiles(world));
        assertFalse(Files.exists(store.pendingFile()));
        assertTrue(Files.exists(store.doneDir().resolve(JOB_ID + ".json")));
    }

    // ---- store ----

    @Test
    void queueRefusesASecondJob() throws IOException {
        store.queue(job(), ProtectionSnapshot.empty(Instant.EPOCH));
        assertThrows(IllegalStateException.class, () -> store.queue(job(), ProtectionSnapshot.empty(Instant.EPOCH)));
        assertEquals(ProtectionSnapshot.empty(Instant.EPOCH), store.loadSnapshot(JOB_ID));
    }

    @Test
    void cancelBeforeTheJobStartedArchivesIt() throws IOException {
        assertEquals(TrimJobStore.CancelResult.NOTHING_PENDING, store.cancel("Steve"));
        store.queue(job(), zoneOnChunk(4, 0));
        assertFalse(store.started(JOB_ID));

        assertEquals(TrimJobStore.CancelResult.CANCELLED, store.cancel("Steve"));

        assertFalse(store.hasPending());
        assertFalse(Files.exists(store.snapshotFile(JOB_ID)));
        JsonObject done = store.lastDone().orElseThrow();
        assertEquals("cancelled", done.getAsJsonObject("result").get("state").getAsString());
        assertEquals("Steve", done.getAsJsonObject("result").get("cancelledBy").getAsString());
        assertNull(run(0));
    }

    @Test
    void storePathsRejectBadIds() {
        assertThrows(IllegalArgumentException.class, () -> store.journalFile("../x"));
        assertThrows(IllegalArgumentException.class, () -> store.snapshotFile("a/b"));
    }
}
