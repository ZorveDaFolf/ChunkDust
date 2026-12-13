package dev.zorve.chunkdust.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.scan.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ZoneStoreTest {

    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID NETHER = UUID.fromString("99999999-2222-3333-4444-555555555555");
    private static final Instant CREATED = Instant.parse("2026-12-13T13:55:03Z");
    private static final List<WorldRef> LOADED = List.of(new WorldRef(WORLD, "world"),
            new WorldRef(NETHER, "world_nether"));

    @TempDir
    Path temp;

    private Path file() {
        return temp.resolve("zones.yml");
    }

    private static Zone zone(String name, int x1, int z1, int x2, int z2) {
        return new Zone(name, WORLD, "world", x1, z1, x2, z2, "Console", CREATED);
    }

    @Test
    void missingFileMeansNoZones() {
        ZoneStore store = new ZoneStore(file());
        store.load();
        assertNull(store.loadError());
        assertEquals(List.of(), store.zones());
        SourceSnapshot snapshot = clean(store.snapshot(LOADED));
        assertEquals(Verdict.KEEP_MANUAL_ZONE, snapshot.verdict());
        assertEquals(0, snapshot.padding());
        assertTrue(snapshot.areas().isEmpty());
    }

    @Test
    void addSaveAndLoadAgain() throws IOException {
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(zone("spawn-town", 5, -5, -5, 5));
        store.add(zone("Base_2", -100, -100, -90, -95));
        store.add(new Zone("nether_hub", null, "world_nether", 0, 0, 1, 1, "Steve", null));

        ZoneStore reloaded = new ZoneStore(file());
        reloaded.load();
        assertNull(reloaded.loadError());
        assertEquals(store.zones(), reloaded.zones());
        assertEquals(List.of("Base_2", "nether_hub", "spawn-town"), reloaded.zones().stream().map(Zone::name).toList());

        Zone town = reloaded.find("SPAWN-TOWN").orElseThrow();
        assertEquals(-5, town.minChunkX(), "corners are sorted");
        assertEquals(5, town.maxChunkX());
        assertEquals(121, town.chunkCount());
        assertEquals(WORLD, town.worldId());
        assertEquals(CREATED, town.createdAt());

        SourceSnapshot snapshot = clean(reloaded.snapshot(LOADED));
        assertEquals(3, snapshot.areas().size());
        assertEquals(new ChunkRect(NETHER, "world_nether", 0, 0, 1, 1, SourceSnapshot.ZONES, "nether_hub"),
                snapshot.areas().get(1), "a zone without a world id gets the loaded world's id");
        ChunkRect rect = snapshot.areas().get(2);
        assertEquals(new ChunkRect(WORLD, "world", -5, -5, 5, 5, SourceSnapshot.ZONES, "spawn-town"), rect);
        assertEquals("zone spawn-town", snapshot.reportSource(rect));
    }

    @Test
    void namesAreUniqueIgnoringCase() throws IOException {
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(zone("base", 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> store.add(zone("BASE", 1, 1, 1, 1)));
        assertEquals(1, store.zones().size());
    }

    @Test
    void remove() throws IOException {
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(zone("a", 0, 0, 0, 0));
        store.add(zone("b", 0, 0, 0, 0));
        assertEquals(Optional.empty(), store.remove("c"));
        assertEquals("a", store.remove("A").orElseThrow().name());

        ZoneStore reloaded = new ZoneStore(file());
        reloaded.load();
        assertEquals(List.of("b"), reloaded.zones().stream().map(Zone::name).toList());
    }

    @Test
    void invalidNames() {
        for (String bad : new String[] {"", "has space", "dot.name", "../x", "a".repeat(33), "\u00e9t\u00e9"}) {
            assertFalse(Zone.isValidName(bad), bad);
            assertThrows(IllegalArgumentException.class, () -> zone(bad, 0, 0, 0, 0), bad);
        }
        assertTrue(Zone.isValidName("a".repeat(32)));
        assertFalse(Zone.isValidName(null));
    }

    @Test
    void handEditedFileWithWorldNameOnly() throws IOException {
        Files.writeString(file(), """
                zones:
                  farm:
                    world: world
                    min-x: -3
                    min-z: 4
                    max-x: 2
                    max-z: 9
                """, StandardCharsets.UTF_8);
        ZoneStore store = new ZoneStore(file());
        store.load();
        assertNull(store.loadError());
        Zone farm = store.find("farm").orElseThrow();
        assertNull(farm.worldId());
        assertNull(farm.createdAt());
        assertEquals("?", farm.createdBy());
        assertEquals(new ChunkRect(WORLD, "world", -3, 4, 2, 9, SourceSnapshot.ZONES, "farm"),
                clean(store.snapshot(LOADED)).areas().getFirst());
    }

    @Test
    void brokenFilesBlockEverything() throws IOException {
        String[] broken = {
                "zones: [1, 2",
                "zones: nope",
                "zones:\n  a: 5\n",
                "zones:\n  a:\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones:\n  a:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n",
                "zones:\n  a:\n    world: w\n    min-x: zero\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones:\n  a:\n    world-id: not-a-uuid\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones:\n  a:\n    world: w\n    created-at: today\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones:\n  bad name:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones:\n  a:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n"
                        + "  A:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                // The same key twice: Bukkit would silently keep only the last one.
                "zones:\n  a:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n"
                        + "  a:\n    world: w\n    min-x: 5\n    min-z: 5\n    max-x: 6\n    max-z: 6\n",
                "zones:\n  a:\n    world: w\n    min-x: 0\n    min-x: 3\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                "zones: {}\nzones: {}\n",
                // Empty, or without a zones section: someone emptied it by hand, or it's the wrong file.
                "",
                "   \n",
                "# only a comment\n",
                "zone:\n  a:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                // An unknown tag: SnakeYAML throws its own exception, not Bukkit's.
                "zones: !!com.example.Thing {}\n",
                "zones:\n  a: !!java.net.URL [\"http://example.invalid\"]\n",
        };
        for (String text : broken) {
            Files.writeString(file(), text, StandardCharsets.UTF_8);
            ZoneStore store = new ZoneStore(file());
            store.load();
            assertNotNull(store.loadError(), text);
            assertEquals(List.of(), store.zones());
            ZoneStore.ZoneSnapshot snapshot = store.snapshot(LOADED);
            assertEquals(1, snapshot.problems().size(), text);
            assertTrue(snapshot.problems().getFirst().startsWith("zones.yml: "));
            assertTrue(snapshot.source().areas().isEmpty());
            assertThrows(IllegalStateException.class, () -> store.add(zone("x", 0, 0, 0, 0)), text);
            assertThrows(IllegalStateException.class, () -> store.remove("a"), text);
            assertEquals(text, Files.readString(file(), StandardCharsets.UTF_8), "a broken file is never overwritten");
        }
    }

    @Test
    void fixingTheFileAndReloadingClearsTheError() throws IOException {
        Files.writeString(file(), "zones: [", StandardCharsets.UTF_8);
        ZoneStore store = new ZoneStore(file());
        store.load();
        assertNotNull(store.loadError());
        Files.writeString(file(), "zones: {}\n", StandardCharsets.UTF_8);
        store.load();
        assertNull(store.loadError());
        assertEquals(List.of(), store.zones());
    }

    @Test
    void failedSaveChangesNothing() throws IOException {
        // A non-empty folder where the file should be: the final move fails.
        Path target = temp.resolve("blocked.yml");
        Files.createDirectories(target.resolve("inside"));
        ZoneStore store = new ZoneStore(target);
        store.load();
        assertNotNull(store.loadError(), "a folder can't be read as zones.yml");

        Path okFile = temp.resolve("ok.yml");
        ZoneStore ok = new ZoneStore(okFile);
        ok.load();
        ok.add(zone("keep", 0, 0, 0, 0));
        Files.delete(okFile);
        Files.createDirectories(okFile.resolve("inside"));
        assertThrows(IOException.class, () -> ok.add(zone("lost", 1, 1, 1, 1)));
        assertEquals(List.of("keep"), ok.zones().stream().map(Zone::name).toList());
        assertThrows(IOException.class, () -> ok.remove("keep"));
        assertEquals(List.of("keep"), ok.zones().stream().map(Zone::name).toList());
    }

    @Test
    void duplicateZoneNamesInTheFileAreReportedByName() throws IOException {
        Files.writeString(file(), "zones:\n  base:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n"
                + "    max-z: 1\n  base:\n    world: w\n    min-x: 0\n    min-z: 0\n    max-x: 1\n    max-z: 1\n",
                StandardCharsets.UTF_8);
        ZoneStore store = new ZoneStore(file());
        store.load();
        assertEquals("zones.base is listed twice", store.loadError());
    }

    @Test
    void zonesFollowTheirWorldByName() throws IOException {
        UUID oldId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(new Zone("base", oldId, "World", 1, 2, 3, 4, "Steve", CREATED));

        // uid.dat was regenerated: same world name (different case, too), new id.
        ZoneStore.ZoneSnapshot snapshot = store.snapshot(LOADED);
        assertTrue(snapshot.problems().isEmpty(), snapshot.problems().toString());
        assertEquals(1, snapshot.warnings().size());
        assertTrue(snapshot.warnings().getFirst().contains("zone base"), snapshot.warnings().getFirst());
        assertEquals(new ChunkRect(WORLD, "world", 1, 2, 3, 4, SourceSnapshot.ZONES, "base"),
                snapshot.source().areas().getFirst(), "the rect gets the loaded world's id and name");
    }

    @Test
    void zonesMatchByIdEvenIfTheWorldWasRenamed() throws IOException {
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(new Zone("base", NETHER, "old_name", 1, 2, 3, 4, "Steve", CREATED));
        ZoneStore.ZoneSnapshot snapshot = store.snapshot(LOADED);
        assertTrue(snapshot.warnings().isEmpty());
        assertEquals(new ChunkRect(NETHER, "world_nether", 1, 2, 3, 4, SourceSnapshot.ZONES, "base"),
                clean(snapshot).areas().getFirst());
    }

    @Test
    void zonesInWorldsThatArentLoadedAreWarnings() throws IOException {
        ZoneStore store = new ZoneStore(file());
        store.load();
        store.add(zone("home", 0, 0, 0, 0));
        store.add(new Zone("lost", UUID.randomUUID(), "skyblock", 0, 0, 0, 0, "Steve", CREATED));
        store.add(new Zone("lost2", null, "creative", 0, 0, 0, 0, "Steve", CREATED));

        ZoneStore.ZoneSnapshot snapshot = store.snapshot(LOADED);
        assertEquals(List.of(), snapshot.problems(), "an unloaded world can't be scanned, so it never blocks a scan");
        assertEquals(2, snapshot.warnings().size());
        assertTrue(snapshot.warnings().get(0).contains("zone lost: the world skyblock isn't loaded"),
                snapshot.warnings().get(0));
        assertTrue(snapshot.warnings().get(0).contains("/dust protect remove lost"));
        assertTrue(snapshot.warnings().get(1).contains("zone lost2: the world creative"));
        assertEquals(List.of("home"), snapshot.source().areas().stream().map(ChunkRect::label).toList(),
                "the zones that could be matched are still there");
    }

    @Test
    void textWithoutDuplicatesPasses() {
        ZoneStore.rejectDuplicateKeys("zones:\n  a:\n    world: w\n  b:\n    world: w\n");
        ZoneStore.rejectDuplicateKeys("base: &x {k: 1}\nother: *x\n");
        ZoneStore.rejectDuplicateKeys("zones: [\n"); // syntax errors are left to Bukkit's parser
    }

    /** The source of a snapshot that must have no problems or warnings. */
    private static SourceSnapshot clean(ZoneStore.ZoneSnapshot snapshot) {
        assertEquals(List.of(), snapshot.problems());
        assertEquals(List.of(), snapshot.warnings());
        return snapshot.source();
    }
}
