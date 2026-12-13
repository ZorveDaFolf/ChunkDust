package dev.zorve.chunkdust.world;

import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.World;

/**
 * The folder of one dimension that holds its {@code region}, {@code entities} and {@code poi} folders.
 *
 * <p>Up to 1.21.x each Bukkit world has its own folder and the dimension data sits in the root
 * (overworld), {@code DIM-1} (nether) or {@code DIM1} (end). From 26.x {@link World#getWorldFolder()}
 * already points at {@code <level>/dimensions/<namespace>/<name>}, which holds {@code region} directly.
 * Rather than trusting a version number, this looks at what's on disk.
 */
public record DimensionFolder(Path path) {

    public static final String REGION = "region";
    public static final String ENTITIES = "entities";
    public static final String POI = "poi";

    /** Finds the dimension folder of a loaded world. Call on the main thread. */
    public static DimensionFolder of(World world) {
        Path root = world.getWorldFolder().toPath().toAbsolutePath().normalize();
        return of(root, world.getEnvironment());
    }

    /** Same as {@link #of(World)} but from a plain folder, for tests and for code that has no World. */
    public static DimensionFolder of(Path worldFolder, World.Environment environment) {
        String legacySubfolder = switch (environment) {
            case NETHER -> "DIM-1";
            case THE_END -> "DIM1";
            default -> null;
        };
        if (legacySubfolder != null) {
            Path legacy = worldFolder.resolve(legacySubfolder);
            if (Files.isDirectory(legacy.resolve(REGION))) {
                return new DimensionFolder(legacy);
            }
        }
        return new DimensionFolder(worldFolder);
    }

    public Path regionDir() {
        return path.resolve(REGION);
    }

    public Path entitiesDir() {
        return path.resolve(ENTITIES);
    }

    public Path poiDir() {
        return path.resolve(POI);
    }
}
