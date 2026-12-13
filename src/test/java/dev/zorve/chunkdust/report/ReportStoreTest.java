package dev.zorve.chunkdust.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportStoreTest {

    private static final String ID = "2026-12-13_14-55-03";

    @TempDir
    Path temp;

    private Path reports() {
        return temp.resolve("reports");
    }

    private static Set<String> fileNames(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        }
    }

    @Test
    void savedJsonHasExpectedShapeAndValues() throws IOException {
        ReportStore store = new ReportStore(reports());
        JsonObject written = store.save(ReportSamples.sample(ID, temp), 10);

        Path file = reports().resolve(ID + ".json");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("\n  \"type\""), "summary should be pretty-printed");
        JsonObject json = JsonParser.parseString(text).getAsJsonObject();
        assertEquals(written, json);

        assertEquals(2, json.get("format").getAsInt());
        assertEquals("scan", json.get("type").getAsString());
        assertEquals(ID, json.get("id").getAsString());
        assertEquals("COMPLETED", json.get("state").getAsString());
        assertEquals("Console", json.get("startedBy").getAsString());
        assertEquals("2026-12-13T13:55:03Z", json.get("startedAt").getAsString());
        assertEquals("2026-12-13T13:55:05.250Z", json.get("finishedAt").getAsString());
        assertEquals(2250L, json.get("durationMillis").getAsLong());

        JsonObject totals = json.getAsJsonObject("totals");
        assertEquals(6, totals.get("chunks").getAsLong());
        assertEquals(2, totals.get("toDelete").getAsLong());
        assertEquals(4, totals.get("kept").getAsLong());
        assertEquals(1, totals.get("unreadable").getAsLong());
        assertEquals(4096 + 8192, totals.get("bytesFreed").getAsLong());

        JsonArray protections = json.getAsJsonArray("protections");
        assertEquals(2, protections.size());
        JsonObject gd = protections.get(1).getAsJsonObject();
        assertEquals("griefdefender", gd.get("id").getAsString());
        assertEquals("GriefDefender", gd.get("name").getAsString());
        assertEquals(12, gd.get("areas").getAsInt());
        assertEquals(1, gd.get("padding").getAsInt());
        assertEquals("Towny: not readable yet", json.getAsJsonArray("protectionWarnings").get(0).getAsString());

        JsonArray worlds = json.getAsJsonArray("worlds");
        assertEquals(2, worlds.size());
        JsonObject world = worlds.get(0).getAsJsonObject();
        assertEquals("world", world.get("name").getAsString());
        assertEquals(ReportSamples.OVERWORLD_ID.toString(), world.get("uuid").getAsString());
        assertEquals("NORMAL", world.get("environment").getAsString());
        assertEquals(temp.resolve("world").toAbsolutePath().normalize().toString(),
                world.get("folder").getAsString());
        assertEquals(3, world.get("regionFiles").getAsInt());
        assertEquals(12_288L, world.get("regionBytes").getAsLong());
        assertEquals(4, world.get("chunks").getAsLong());
        assertEquals(1, world.get("toDelete").getAsLong());
        assertEquals(3, world.get("kept").getAsLong());
        assertEquals(1, world.get("unreadable").getAsLong());
        assertEquals(4096, world.get("bytesFreed").getAsLong());

        JsonObject settings = world.getAsJsonObject("settings");
        assertTrue(settings.get("enabled").getAsBoolean());
        assertEquals("5m", settings.get("threshold").getAsString());
        assertEquals(6000L, settings.get("thresholdTicks").getAsLong());
        assertTrue(settings.get("deleteUnfinishedChunks").getAsBoolean());
        assertTrue(settings.get("keepUnreadableChunks").getAsBoolean());
        assertEquals(256, settings.get("keepSpawnRadius").getAsInt());
        JsonObject keepRadius = settings.getAsJsonObject("keepRadius");
        assertEquals("10, -20", keepRadius.get("center").getAsString());
        assertEquals(64, keepRadius.get("radius").getAsInt());
        JsonObject maxRadius = settings.getAsJsonObject("maxRadius");
        assertEquals(5000, maxRadius.get("radius").getAsInt());
        assertEquals("spawn", maxRadius.get("center").getAsString());

        JsonObject counts = world.getAsJsonObject("counts");
        assertEquals(Set.of("DELETE_BELOW_THRESHOLD", "KEEP_INHABITED", "KEEP_SPAWN_RADIUS", "KEEP_UNREADABLE"),
                counts.keySet(), "only non-zero verdicts are listed");
        assertEquals(1, counts.get("KEEP_SPAWN_RADIUS").getAsLong());
        JsonObject keptBySource = world.getAsJsonObject("keptBySource");
        assertEquals(Set.of("spawn radius"), keptBySource.keySet());
        assertEquals(1, keptBySource.get("spawn radius").getAsLong());
        assertEquals(1, world.get("problemCount").getAsLong());
        assertEquals("r.0.0.mca chunk 3,0: bad compression",
                world.getAsJsonArray("problemSamples").get(0).getAsString());
        assertEquals("r.5.5.mca: can't read header", world.getAsJsonArray("errors").get(0).getAsString());

        JsonObject nether = worlds.get(1).getAsJsonObject();
        assertEquals("NETHER", nether.get("environment").getAsString());
        assertEquals("1m", nether.getAsJsonObject("settings").get("threshold").getAsString());
        assertEquals(1, nether.getAsJsonObject("keptBySource").get("GriefDefender").getAsLong());
        assertEquals(0, nether.getAsJsonArray("errors").size());
    }

    @Test
    void resultsWithoutProtectionsWriteEmptyLists() {
        JsonObject json = ReportStore.toJson(ReportSamples.empty(ID, temp));
        assertEquals(0, json.getAsJsonArray("protections").size());
        assertEquals(0, json.getAsJsonArray("protectionWarnings").size());
    }

    @Test
    void formatOneReportsStillLoad() throws IOException {
        // A report saved before protection providers existed: no "protections", no "protectionWarnings".
        String old = """
                {
                  "format": 1,
                  "type": "scan",
                  "id": "2026-01-02_03-04-05",
                  "state": "COMPLETED",
                  "startedBy": "Console",
                  "durationMillis": 10,
                  "totals": {"chunks": 1, "toDelete": 0, "kept": 1, "unreadable": 0, "bytesFreed": 0},
                  "worlds": [{"name": "world", "chunks": 1, "counts": {"KEEP_SPAWN_RADIUS": 1},
                              "keptBySource": {"spawn radius": 1}, "errors": []}]
                }
                """;
        Files.createDirectories(reports());
        Files.writeString(reports().resolve("2026-01-02_03-04-05.json"), old);
        ReportStore store = new ReportStore(reports());
        JsonObject loaded = store.load("2026-01-02_03-04-05").orElseThrow();
        assertEquals(1, loaded.get("format").getAsInt());
        assertFalse(loaded.has("protections"));
        assertEquals(List.of("2026-01-02_03-04-05"), store.listIds());
    }

    @Test
    void saveLeavesNoTempFiles() throws IOException {
        ReportStore store = new ReportStore(reports());
        store.save(ReportSamples.sample(ID, temp), 10);
        store.save(ReportSamples.sample(ID, temp), 10);
        assertEquals(Set.of(ID + ".json"), fileNames(reports()));
    }

    @Test
    void pruningKeepsNewestAndIgnoresOtherFiles() throws IOException {
        Files.createDirectories(reports());
        Set<String> unrelated = Set.of("notes.txt", "foo.json", "2026-1-01_00-00-00.json", "backup.json.tmp",
                "2026-01-01_00-00-00.json.bak");
        for (String name : unrelated) {
            Files.writeString(reports().resolve(name), "keep me");
        }
        Files.createDirectories(reports().resolve("2026-01-01_00-00-09.json"));

        ReportStore store = new ReportStore(reports());
        List<String> ids = List.of("2026-01-01_00-00-01", "2026-01-01_00-00-02", "2026-01-01_00-00-03",
                "2026-01-01_00-00-04", "2026-01-01_00-00-05");
        for (String id : ids) {
            store.save(ReportSamples.empty(id, temp), 100);
        }
        Files.writeString(reports().resolve("2026-01-01_00-00-01-chunks.csv"), "x");
        Files.writeString(reports().resolve("2026-01-01_00-00-01-chunks.json"), "{}");
        Files.writeString(reports().resolve("2026-01-01_00-00-05-chunks.csv"), "x");

        store.save(ReportSamples.empty("2026-01-01_00-00-06", temp), 3);

        assertEquals(List.of("2026-01-01_00-00-06", "2026-01-01_00-00-05", "2026-01-01_00-00-04"), store.listIds());
        Set<String> names = fileNames(reports());
        assertTrue(names.containsAll(unrelated), "unrelated files are never touched");
        assertTrue(Files.isDirectory(reports().resolve("2026-01-01_00-00-09.json")));
        assertFalse(names.contains("2026-01-01_00-00-01-chunks.csv"), "exports of pruned reports go too");
        assertFalse(names.contains("2026-01-01_00-00-01-chunks.json"));
        assertTrue(names.contains("2026-01-01_00-00-05-chunks.csv"), "exports of kept reports stay");
    }

    @Test
    void keepBelowOneStillKeepsTheNewReport() throws IOException {
        ReportStore store = new ReportStore(reports());
        store.save(ReportSamples.empty("2026-01-01_00-00-01", temp), 5);
        store.save(ReportSamples.empty("2026-01-01_00-00-02", temp), 0);
        assertEquals(List.of("2026-01-01_00-00-02"), store.listIds());
    }

    @Test
    void loadListAndLatest() throws IOException {
        ReportStore store = new ReportStore(reports());
        assertEquals(List.of(), store.listIds(), "missing folder means no reports");
        assertEquals(Optional.empty(), store.latestId());
        assertEquals(Optional.empty(), store.load(ID));

        store.save(ReportSamples.empty("2026-12-13_14-55-03", temp), 10);
        store.save(ReportSamples.empty("2026-12-13_14-55-03-10", temp), 10);
        store.save(ReportSamples.empty("2026-12-13_14-55-03-2", temp), 10);
        store.save(ReportSamples.sample("2025-06-01_08-00-00", temp), 10);

        assertEquals(List.of("2026-12-13_14-55-03-10", "2026-12-13_14-55-03-2", "2026-12-13_14-55-03",
                "2025-06-01_08-00-00"), store.listIds());
        assertEquals(Optional.of("2026-12-13_14-55-03-10"), store.latestId());

        JsonObject loaded = store.load("2025-06-01_08-00-00").orElseThrow();
        assertEquals(ReportStore.toJson(ReportSamples.sample("2025-06-01_08-00-00", temp)), loaded);
        assertEquals(Optional.empty(), store.load("2024-01-01_00-00-00"));
    }

    @Test
    void loadRejectsBadIds() throws IOException {
        Files.createDirectories(temp.resolve("x"));
        Files.writeString(temp.resolve("x.json"), "{\"secret\":true}");
        ReportStore store = new ReportStore(reports());
        for (String bad : new String[] {"../x", "..\\x", "2026-12-13_14-55-03/../../x", "", "x",
                "2026-12-13_14-55-03.json", "2026-12-13_14-55-03-", " 2026-12-13_14-55-03"}) {
            assertEquals(Optional.empty(), store.load(bad), bad);
        }
        assertEquals(Optional.empty(), store.load(null));
        assertThrows(IllegalArgumentException.class,
                () -> store.save(ReportSamples.empty("../2026-12-13_14-55-03", temp), 10));
        assertThrows(IllegalArgumentException.class, () -> store.summaryFile("../x"));
    }

    @Test
    void loadReportsBrokenFiles() throws IOException {
        Files.createDirectories(reports());
        Files.writeString(reports().resolve(ID + ".json"), "{ not json");
        assertThrows(IOException.class, () -> new ReportStore(reports()).load(ID));
        Files.writeString(reports().resolve(ID + ".json"), "[1, 2]");
        assertThrows(IOException.class, () -> new ReportStore(reports()).load(ID));
    }

    @Test
    void newIdFormatsInTheGivenZone() {
        Instant time = Instant.parse("2026-12-13T13:55:03.987Z");
        assertEquals("2026-12-13_13-55-03", ReportStore.newId(time, ZoneOffset.UTC));
        assertEquals("2026-12-13_14-55-03", ReportStore.newId(time, ZoneId.of("Europe/Berlin")));
        assertEquals("0999-01-02_03-04-05",
                ReportStore.newId(Instant.parse("0999-01-02T03:04:05Z"), ZoneOffset.UTC));
        assertTrue(ReportStore.isValidId(ReportStore.newId(Instant.now(), ZoneId.systemDefault())));
    }

    @Test
    void uniqueIdAppendsCounter() throws IOException {
        ReportStore store = new ReportStore(reports());
        Instant time = Instant.parse("2026-12-13T13:55:03Z");
        assertEquals("2026-12-13_13-55-03", store.uniqueId(time, ZoneOffset.UTC));

        store.save(ReportSamples.empty("2026-12-13_13-55-03", temp), 10);
        assertEquals("2026-12-13_13-55-03-2", store.uniqueId(time, ZoneOffset.UTC));

        store.save(ReportSamples.empty("2026-12-13_13-55-03-2", temp), 10);
        String third = store.uniqueId(time, ZoneOffset.UTC);
        assertEquals("2026-12-13_13-55-03-3", third);
        assertTrue(ReportStore.isValidId(third));
    }
}
