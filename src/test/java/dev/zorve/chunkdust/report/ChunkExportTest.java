package dev.zorve.chunkdust.report;

import static dev.zorve.chunkdust.scan.ReportScanFixtures.chunk;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.zorve.chunkdust.scan.RegionResult;
import dev.zorve.chunkdust.scan.ReportScanFixtures;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChunkExportTest {

    private static final String ID = "2026-12-13_14-55-03";
    private static final String ODD_NAME = "my \"odd\", world";

    @TempDir
    Path temp;

    /** One world with an awkward name and regions added out of order. */
    private ScanResult unordered() {
        WorldScanResult world = ReportScanFixtures.world(ReportScanFixtures.target(ODD_NAME, UUID.randomUUID(),
                World.Environment.CUSTOM, temp.resolve("odd"), ReportScanFixtures.settings()));
        RegionResult r10 = ReportScanFixtures.region(world, 1, 0);
        RegionResult r00 = ReportScanFixtures.region(world, 0, 0);
        RegionResult r0m1 = ReportScanFixtures.region(world, 0, -1);
        ReportScanFixtures.region(world, 2, 2);
        RegionResult rm15 = ReportScanFixtures.region(world, -1, 5);

        chunk(world, r10, 0, Verdict.DELETE_UNFINISHED, 1, null, 4096);
        chunk(world, r00, 1023, Verdict.KEEP_CLAIM, 6000, "GriefDefender", 4096);
        chunk(world, r0m1, 33, Verdict.DELETE_BELOW_THRESHOLD, 30, null, 4096);
        chunk(world, r0m1, 2, Verdict.KEEP_INHABITED, 72_000, null, 4096);
        chunk(world, rm15, 0, Verdict.KEEP_UNREADABLE, 0, null, 4096);
        return new ScanResult(ID, "Console", ReportSamples.STARTED, ReportSamples.FINISHED,
                ScanResult.State.COMPLETED, List.of(world));
    }

    private static Set<String> fileNames(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        }
    }

    @Test
    void csvIsSortedAndEscaped() throws IOException {
        Path file = ChunkExport.writeCsv(unordered(), temp.resolve("reports"));
        assertEquals(temp.resolve("reports").resolve(ID + "-chunks.csv"), file);

        String text = Files.readString(file, StandardCharsets.UTF_8);
        String w = "\"my \"\"odd\"\", world\"";
        String expected = String.join("\r\n",
                "world,chunkX,chunkZ,region,inhabitedTicks,inhabited,verdict,delete",
                w + ",-32,160,r.-1.5.mca,0,0s,KEEP_UNREADABLE,false",
                w + ",2,-32,r.0.-1.mca,72000,1h,KEEP_INHABITED,false",
                w + ",1,-31,r.0.-1.mca,30,1s10t,DELETE_BELOW_THRESHOLD,true",
                w + ",31,31,r.0.0.mca,6000,5m,KEEP_CLAIM,false",
                w + ",32,0,r.1.0.mca,1,1t,DELETE_UNFINISHED,true") + "\r\n";
        assertEquals(expected, text);
        assertEquals(Set.of(ID + "-chunks.csv"), fileNames(temp.resolve("reports")), "no temp files left");
    }

    @Test
    void csvHasOneRowPerChunkAcrossWorlds() throws IOException {
        Path file = ChunkExport.writeCsv(ReportSamples.sample(ID, temp), temp.resolve("reports"));
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1 + 6, lines.size());
        assertEquals(ChunkExport.CSV_HEADER, lines.get(0));
        assertEquals("world,0,0,r.0.0.mca,100,5s,DELETE_BELOW_THRESHOLD,true", lines.get(1));
        assertEquals("world,3,0,r.0.0.mca,0,0s,KEEP_UNREADABLE,false", lines.get(4));
        assertEquals("world_nether,-27,0,r.-1.0.mca,7,7t,DELETE_UNFINISHED,true", lines.get(5));
        assertEquals("world_nether,-24,1,r.-1.0.mca,50,2s10t,KEEP_CLAIM,false", lines.get(6));
    }

    @Test
    void csvCellQuotesOnlyWhenNeeded() {
        assertEquals("world", ChunkExport.csvCell("world"));
        assertEquals("\"a,b\"", ChunkExport.csvCell("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", ChunkExport.csvCell("say \"hi\""));
        assertEquals("\"two\nlines\"", ChunkExport.csvCell("two\nlines"));
        assertEquals("", ChunkExport.csvCell(null));
    }

    @Test
    void jsonParsesBackWithSameRowsAndOrder() throws IOException {
        Path file = ChunkExport.writeJson(unordered(), temp.resolve("reports"));
        assertEquals(temp.resolve("reports").resolve(ID + "-chunks.json"), file);

        JsonObject json;
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            json = JsonParser.parseReader(in).getAsJsonObject();
        }
        assertEquals(ID, json.get("id").getAsString());
        JsonArray worlds = json.getAsJsonArray("worlds");
        assertEquals(1, worlds.size());
        JsonObject world = worlds.get(0).getAsJsonObject();
        assertEquals(ODD_NAME, world.get("name").getAsString());

        JsonArray chunks = world.getAsJsonArray("chunks");
        assertEquals(5, chunks.size());
        int[][] coords = {{-32, 160}, {2, -32}, {1, -31}, {31, 31}, {32, 0}};
        for (int i = 0; i < coords.length; i++) {
            JsonObject c = chunks.get(i).getAsJsonObject();
            assertEquals(coords[i][0], c.get("x").getAsInt(), "x of row " + i);
            assertEquals(coords[i][1], c.get("z").getAsInt(), "z of row " + i);
        }
        JsonObject below = chunks.get(2).getAsJsonObject();
        assertEquals(30, below.get("inhabitedTicks").getAsLong());
        assertEquals("DELETE_BELOW_THRESHOLD", below.get("verdict").getAsString());
        assertEquals(true, below.get("delete").getAsBoolean());
        assertEquals(Set.of("x", "z", "inhabitedTicks", "verdict", "delete"), below.keySet());
        assertFalse(chunks.get(3).getAsJsonObject().get("delete").getAsBoolean());

        assertEquals(Set.of(ID + "-chunks.json"), fileNames(temp.resolve("reports")), "no temp files left");
    }

    @Test
    void jsonCoversEveryWorld() throws IOException {
        Path file = ChunkExport.writeJson(ReportSamples.sample(ID, temp), temp.resolve("reports"));
        JsonObject json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray worlds = json.getAsJsonArray("worlds");
        assertEquals("world", worlds.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(4, worlds.get(0).getAsJsonObject().getAsJsonArray("chunks").size());
        assertEquals("world_nether", worlds.get(1).getAsJsonObject().get("name").getAsString());
        assertEquals(2, worlds.get(1).getAsJsonObject().getAsJsonArray("chunks").size());
    }

    @Test
    void exportsOverwriteAndRejectBadIds() throws IOException {
        Path reports = temp.resolve("reports");
        ChunkExport.writeCsv(unordered(), reports);
        ChunkExport.writeCsv(unordered(), reports);
        ChunkExport.writeJson(unordered(), reports);
        ChunkExport.writeJson(unordered(), reports);
        assertEquals(Set.of(ID + "-chunks.csv", ID + "-chunks.json"), fileNames(reports));

        ScanResult bad = ReportSamples.empty("../escape", temp);
        assertThrows(IllegalArgumentException.class, () -> ChunkExport.writeCsv(bad, reports));
        assertThrows(IllegalArgumentException.class, () -> ChunkExport.writeJson(bad, reports));
    }
}
