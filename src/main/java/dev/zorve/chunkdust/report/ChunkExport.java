package dev.zorve.chunkdust.report;

import com.google.gson.stream.JsonWriter;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.scan.RegionResult;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.util.TimeParser;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Per-chunk exports of a scan that is still in memory. The saved summary JSON only has totals, so
 * these are the only place the verdict of every single chunk ends up on disk.
 *
 * <p>Both formats are written row by row, so even a world with millions of chunks needs little memory.
 */
public final class ChunkExport {

    /** CSV header line, without the line break. */
    public static final String CSV_HEADER = "world,chunkX,chunkZ,region,inhabitedTicks,inhabited,verdict,delete";

    private static final String CSV_NEWLINE = "\r\n";
    private static final Comparator<RegionResult> REGION_ORDER = Comparator
            .comparingInt((RegionResult r) -> r.pos().x())
            .thenComparingInt(r -> r.pos().z());

    private ChunkExport() {
    }

    /**
     * Writes {@code <id>-chunks.csv} with one row per chunk: world, chunk coordinates, region file,
     * InhabitedTime in ticks and in compact form, verdict and whether it would be deleted.
     * Regions are sorted by x then z, chunks by their index in the region.
     *
     * @return the written file
     * @throws IllegalArgumentException if the result's id isn't a valid report id
     */
    public static Path writeCsv(ScanResult result, Path reportsDir) throws IOException {
        ReportStore.requireValidId(result.id());
        Path target = reportsDir.resolve(result.id() + ReportStore.CSV_EXPORT_SUFFIX);
        ReportStore.writeAtomically(target, out -> {
            out.write(CSV_HEADER);
            out.write(CSV_NEWLINE);
            for (WorldScanResult world : result.worlds()) {
                String worldCell = csvCell(world.worldName());
                for (RegionResult region : sortedRegions(world)) {
                    writeCsvRegion(out, worldCell, region);
                }
            }
        });
        return target;
    }

    private static void writeCsvRegion(Writer out, String worldCell, RegionResult region) throws IOException {
        RegionPos pos = region.pos();
        String regionCell = csvCell(pos.fileName());
        StringBuilder line = new StringBuilder(96);
        for (int index = 0; index < 1024; index++) {
            Verdict verdict = region.verdict(index);
            if (verdict == null) {
                continue;
            }
            int ticks = region.inhabitedTime(index);
            line.setLength(0);
            line.append(worldCell).append(',')
                    .append(pos.chunkX(index)).append(',')
                    .append(pos.chunkZ(index)).append(',')
                    .append(regionCell).append(',')
                    .append(ticks).append(',')
                    .append(TimeParser.formatCompact(ticks)).append(',')
                    .append(verdict.name()).append(',')
                    .append(verdict.delete())
                    .append(CSV_NEWLINE);
            out.append(line);
        }
    }

    /**
     * Writes {@code <id>-chunks.json}:
     * {@code {"id":..., "worlds":[{"name":..., "chunks":[{"x":..,"z":..,"inhabitedTicks":..,
     * "verdict":"..","delete":bool}, ...]}]}}. Chunk order matches the CSV export.
     *
     * @return the written file
     * @throws IllegalArgumentException if the result's id isn't a valid report id
     */
    public static Path writeJson(ScanResult result, Path reportsDir) throws IOException {
        ReportStore.requireValidId(result.id());
        Path target = reportsDir.resolve(result.id() + ReportStore.JSON_EXPORT_SUFFIX);
        ReportStore.writeAtomically(target, out -> {
            JsonWriter json = new JsonWriter(out);
            json.setHtmlSafe(false);
            json.beginObject();
            json.name("id").value(result.id());
            json.name("worlds").beginArray();
            for (WorldScanResult world : result.worlds()) {
                json.beginObject();
                json.name("name").value(world.worldName());
                json.name("chunks").beginArray();
                for (RegionResult region : sortedRegions(world)) {
                    writeJsonRegion(json, region);
                }
                json.endArray();
                json.endObject();
            }
            json.endArray();
            json.endObject();
            json.flush();
        });
        return target;
    }

    private static void writeJsonRegion(JsonWriter json, RegionResult region) throws IOException {
        RegionPos pos = region.pos();
        for (int index = 0; index < 1024; index++) {
            Verdict verdict = region.verdict(index);
            if (verdict == null) {
                continue;
            }
            json.beginObject();
            json.name("x").value(pos.chunkX(index));
            json.name("z").value(pos.chunkZ(index));
            json.name("inhabitedTicks").value(region.inhabitedTime(index));
            json.name("verdict").value(verdict.name());
            json.name("delete").value(verdict.delete());
            json.endObject();
        }
    }

    private static List<RegionResult> sortedRegions(WorldScanResult world) {
        List<RegionResult> regions = new ArrayList<>(world.regions());
        regions.sort(REGION_ORDER);
        return regions;
    }

    /** Quotes a CSV cell when it holds a comma, quote or line break; quotes inside are doubled. */
    static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuotes = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ',' || c == '"' || c == '\n' || c == '\r') {
                needsQuotes = true;
                break;
            }
        }
        if (!needsQuotes) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
