package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.world.DimensionFolder;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.bukkit.World;

/** Builds scan results for report tests through the package-private mutators of the scan classes. */
public final class ReportScanFixtures {

    private ReportScanFixtures() {
    }

    public static WorldSettings settings() {
        return new WorldSettings(true, 6000L, true, true, 256,
                new RadiusSetting(64, false, 10, -20), new RadiusSetting(5000, true, 0, 0));
    }

    public static WorldTarget target(String name, UUID id, World.Environment environment, Path folder,
                                     WorldSettings settings) {
        return new WorldTarget(name, id, environment, new DimensionFolder(folder), settings, 0, 0,
                new ChunkRules(settings, ProtectionIndex.NONE, Set.of(), 0, 0));
    }

    public static WorldScanResult world(WorldTarget target) {
        return new WorldScanResult(target);
    }

    public static void regionFiles(WorldScanResult world, int files, long bytes) {
        world.regionFiles(files, bytes);
    }

    public static void problem(WorldScanResult world, String description) {
        world.problem(description);
    }

    public static void error(WorldScanResult world, String description) {
        world.error(description);
    }

    /** Adds an empty region result to the world. */
    public static RegionResult region(WorldScanResult world, int regionX, int regionZ) {
        RegionResult region = new RegionResult(new RegionPos(regionX, regionZ));
        world.addRegion(region);
        return region;
    }

    /** Records one chunk in both the region details and the world totals. */
    public static void chunk(WorldScanResult world, RegionResult region, int index, Verdict verdict,
                             long inhabitedTicks, String source, long bytes) {
        region.set(index, verdict, inhabitedTicks);
        world.count(verdict, source, bytes);
    }
}
