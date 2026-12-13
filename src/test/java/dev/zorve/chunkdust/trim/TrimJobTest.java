package dev.zorve.chunkdust.trim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrimJobTest {

    static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @TempDir
    Path temp;

    static TrimJob sample(Path root) {
        WorldSettings overworld = new WorldSettings(true, 6000, true, true, 256,
                new RadiusSetting(500, true, 0, 0), new RadiusSetting(10_000, false, 100, -250));
        WorldSettings nether = new WorldSettings(true, 1200, false, false, 0, RadiusSetting.OFF, RadiusSetting.OFF);
        return new TrimJob("2026-12-13_14-55-03", Instant.parse("2026-12-13T13:55:03.123Z"), "Steve",
                "2026-12-13_14-50-00", 1234, 5_678_901_234L, ZoneId.of("Europe/Amsterdam"),
                Set.of("minecraft:chest", "minecraft:barrel"),
                List.of(new TrimJob.WorldEntry("world", WORLD, World.Environment.NORMAL,
                                root.resolve("world").toAbsolutePath(), overworld, 16, -32),
                        new TrimJob.WorldEntry("world_nether", null, World.Environment.NETHER,
                                root.resolve("world_nether").resolve("DIM-1").toAbsolutePath(), nether, 0, 0)),
                false);
    }

    private Path file() {
        return temp.resolve("jobs").resolve("pending.json");
    }

    private JsonObject savedJson() throws IOException {
        sample(temp).save(file());
        return JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** Saves the sample, lets the test change the JSON, writes it back and expects load to fail. */
    private IOException rejected(Consumer<JsonObject> change) throws IOException {
        JsonObject json = savedJson();
        change.accept(json);
        Files.writeString(file(), json.toString(), StandardCharsets.UTF_8);
        return assertThrows(IOException.class, () -> TrimJob.load(file()), json::toString);
    }

    private static JsonObject world(JsonObject json) {
        return json.getAsJsonArray("worlds").get(0).getAsJsonObject();
    }

    private static JsonObject settings(JsonObject json) {
        return world(json).getAsJsonObject("settings");
    }

    @Test
    void saveAndLoadRoundTrip() throws IOException {
        TrimJob job = sample(temp);
        job.save(file());
        TrimJob loaded = TrimJob.load(file());
        assertEquals(job, loaded);

        assertNull(loaded.worlds().get(1).uuid());
        assertTrue(loaded.worlds().get(0).settings().keepRadius().centerAtSpawn());
        RadiusSetting max = loaded.worlds().get(0).settings().maxRadius();
        assertFalse(max.centerAtSpawn());
        assertEquals(100, max.centerX());
        assertEquals(-250, max.centerZ());
        assertEquals(10_000, max.radius());
    }

    @Test
    void savedJsonHasTheExpectedShape() throws IOException {
        JsonObject json = savedJson();
        assertEquals(1, json.get("format").getAsInt());
        assertEquals("trim", json.get("type").getAsString());
        assertEquals("2026-12-13_14-55-03", json.get("id").getAsString());
        assertEquals("2026-12-13T13:55:03.123Z", json.get("createdAt").getAsString());
        assertEquals("Europe/Amsterdam", json.get("timezone").getAsString());
        assertFalse(json.get("cancelled").getAsBoolean());
        JsonArray ids = json.getAsJsonArray("blockEntityIds");
        assertEquals("minecraft:barrel", ids.get(0).getAsString(), "ids are sorted");
        assertEquals("minecraft:chest", ids.get(1).getAsString());
        JsonObject settings = settings(json);
        assertEquals("spawn", settings.getAsJsonObject("keepRadius").get("center").getAsString());
        assertEquals("100, -250", settings.getAsJsonObject("maxRadius").get("center").getAsString());
        JsonObject nether = json.getAsJsonArray("worlds").get(1).getAsJsonObject();
        assertTrue(!nether.has("uuid") || nether.get("uuid").isJsonNull());
    }

    @Test
    void cancelledRoundTrip() throws IOException {
        TrimJob job = sample(temp).asCancelled();
        assertTrue(job.cancelled());
        job.save(file());
        assertEquals(job, TrimJob.load(file()));
        assertTrue(TrimJob.load(file()).cancelled());
    }

    @Test
    void uuidWrittenAsNullLoadsAsNull() throws IOException {
        JsonObject json = savedJson();
        world(json).add("uuid", com.google.gson.JsonNull.INSTANCE);
        Files.writeString(file(), json.toString(), StandardCharsets.UTF_8);
        assertNull(TrimJob.load(file()).worlds().get(0).uuid());
    }

    @Test
    void missingFileIsNoSuchFile() {
        assertThrows(NoSuchFileException.class, () -> TrimJob.load(temp.resolve("nope.json")));
    }

    @Test
    void brokenJsonIsRejected() throws IOException {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), "{\"format\": 1,", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> TrimJob.load(file()));
        Files.writeString(file(), "[]", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> TrimJob.load(file()));
        Files.writeString(file(), "", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> TrimJob.load(file()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"format", "type", "id", "createdAt", "createdBy", "scanId", "expectedChunks",
            "expectedBytes", "timezone", "cancelled", "blockEntityIds", "worlds"})
    void missingTopLevelKeyIsRejected(String key) throws IOException {
        rejected(json -> json.remove(key));
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "environment", "folder", "spawnX", "spawnZ", "settings"})
    void missingWorldKeyIsRejected(String key) throws IOException {
        rejected(json -> world(json).remove(key));
    }

    @ParameterizedTest
    @ValueSource(strings = {"thresholdTicks", "deleteUnfinishedChunks", "keepUnreadableChunks", "keepSpawnRadius",
            "keepRadius", "maxRadius"})
    void missingSettingIsRejected(String key) throws IOException {
        rejected(json -> settings(json).remove(key));
    }

    @Test
    void missingRadiusPartsAreRejected() throws IOException {
        rejected(json -> settings(json).getAsJsonObject("keepRadius").remove("radius"));
        rejected(json -> settings(json).getAsJsonObject("maxRadius").remove("center"));
    }

    @Test
    void wrongTypesAreRejected() throws IOException {
        rejected(json -> json.addProperty("format", "1"));
        rejected(json -> json.addProperty("cancelled", "false"));
        rejected(json -> json.addProperty("cancelled", 0));
        rejected(json -> json.addProperty("expectedChunks", 1.5));
        rejected(json -> json.addProperty("expectedChunks", "12"));
        rejected(json -> json.addProperty("createdAt", 5));
        rejected(json -> json.addProperty("createdBy", true));
        rejected(json -> json.add("createdBy", com.google.gson.JsonNull.INSTANCE));
        rejected(json -> json.add("worlds", new JsonObject()));
        rejected(json -> json.add("blockEntityIds", new JsonPrimitive("minecraft:chest")));
        rejected(json -> {
            JsonArray ids = new JsonArray();
            ids.add(new JsonObject());
            json.add("blockEntityIds", ids);
        });
        rejected(json -> {
            JsonArray worlds = new JsonArray();
            worlds.add("world");
            json.add("worlds", worlds);
        });
        rejected(json -> world(json).add("settings", new JsonArray()));
        rejected(json -> world(json).addProperty("spawnX", "0"));
        rejected(json -> world(json).addProperty("uuid", 5));
        rejected(json -> settings(json).addProperty("keepSpawnRadius", 1e12));
        rejected(json -> settings(json).addProperty("deleteUnfinishedChunks", "yes"));
        rejected(json -> settings(json).add("keepRadius", new JsonPrimitive(5)));
    }

    @Test
    void badValuesAreRejected() throws IOException {
        rejected(json -> json.addProperty("type", "scan"));
        rejected(json -> json.addProperty("createdAt", "yesterday"));
        rejected(json -> json.addProperty("timezone", "Mars/Olympus_Mons"));
        rejected(json -> json.add("worlds", new JsonArray()));
        rejected(json -> world(json).addProperty("environment", "MOON"));
        rejected(json -> world(json).addProperty("uuid", "not-a-uuid"));
        rejected(json -> settings(json).addProperty("thresholdTicks", -1));
        rejected(json -> settings(json).addProperty("keepSpawnRadius", -5));
        rejected(json -> settings(json).getAsJsonObject("keepRadius").addProperty("radius", -1));
        rejected(json -> settings(json).getAsJsonObject("maxRadius").addProperty("center", "here"));
        rejected(json -> settings(json).getAsJsonObject("maxRadius").addProperty("center", "1, 2, 3"));
    }

    @Test
    void environmentIsReadIgnoringCase() throws IOException {
        JsonObject json = savedJson();
        world(json).addProperty("environment", "normal");
        Files.writeString(file(), json.toString(), StandardCharsets.UTF_8);
        assertEquals(World.Environment.NORMAL, TrimJob.load(file()).worlds().get(0).environment());
    }

    @ParameterizedTest
    @ValueSource(strings = {"world", "worlds/world", "./world", ".."})
    void relativeFolderIsRejected(String folder) throws IOException {
        IOException e = rejected(json -> world(json).addProperty("folder", folder));
        assertTrue(e.getMessage().contains("absolute"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../evil", "a b", "job.json", "x/y", "x\\y"})
    void badIdIsRejected(String id) throws IOException {
        rejected(json -> json.addProperty("id", id));
        assertThrows(IllegalArgumentException.class, () -> withId(id));
    }

    @Test
    void idLengthIsLimited() throws IOException {
        withId("a".repeat(64));
        assertThrows(IllegalArgumentException.class, () -> withId("a".repeat(65)));
        rejected(json -> json.addProperty("id", "a".repeat(65)));
    }

    private TrimJob withId(String id) {
        TrimJob s = sample(temp);
        return new TrimJob(id, s.createdAt(), s.createdBy(), s.scanId(), s.expectedChunks(), s.expectedBytes(),
                s.timezone(), s.blockEntityIds(), s.worlds(), false);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 99})
    void unknownFormatIsRejected(int format) throws IOException {
        IOException e = rejected(json -> json.addProperty("format", format));
        assertTrue(e.getMessage().contains("format"), e.getMessage());
    }

    @Test
    void constructorChecks() {
        TrimJob s = sample(temp);
        assertThrows(IllegalArgumentException.class, () -> new TrimJob(s.id(), s.createdAt(), s.createdBy(),
                s.scanId(), 0, 0, s.timezone(), Set.of(), List.of(), false));
        WorldSettings settings = s.worlds().get(0).settings();
        assertThrows(IllegalArgumentException.class, () -> new TrimJob.WorldEntry("world", null,
                World.Environment.NORMAL, Path.of("world"), settings, 0, 0));
    }

    @Test
    void listsAreCopied() {
        TrimJob s = sample(temp);
        assertThrows(UnsupportedOperationException.class, () -> s.worlds().clear());
        assertThrows(UnsupportedOperationException.class, () -> s.blockEntityIds().clear());
    }

    @Test
    void savingOverwritesAtomically() throws IOException {
        sample(temp).save(file());
        TrimJob cancelled = sample(temp).asCancelled();
        cancelled.save(file());
        assertEquals(cancelled, TrimJob.load(file()));
        try (var files = Files.list(file().getParent())) {
            assertEquals(List.of("pending.json"), files.map(p -> p.getFileName().toString()).toList());
        }
    }
}
