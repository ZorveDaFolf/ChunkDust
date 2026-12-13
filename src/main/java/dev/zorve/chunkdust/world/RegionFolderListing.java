package dev.zorve.chunkdust.world;

import dev.zorve.chunkdust.region.RegionPos;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * What's in a region folder: the {@code r.X.Z.mca} files ChunkDust understands, and anything that looks
 * like region data in a format it doesn't (Leaf's {@code .b_linear}, older {@code .linear}, ...).
 * If {@link #unsupportedFiles()} isn't empty the folder must not be touched.
 */
public record RegionFolderListing(Path folder, List<Path> regionFiles, List<Path> unsupportedFiles, long totalBytes) {

    /** Lists a region folder. A folder that doesn't exist yet gives an empty listing. */
    public static RegionFolderListing list(Path folder) throws IOException {
        List<Path> regions = new ArrayList<>();
        List<Path> unsupported = new ArrayList<>();
        long bytes = 0;
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
                for (Path file : stream) {
                    if (!Files.isRegularFile(file)) {
                        continue;
                    }
                    String name = file.getFileName().toString();
                    if (RegionPos.parseFileName(name).isPresent()) {
                        regions.add(file);
                        bytes += Files.size(file);
                    } else if (looksLikeOtherRegionFormat(name)) {
                        unsupported.add(file);
                    }
                    // .mcc files belong to their .mca; temp files and anything else are ignored here.
                }
            }
        }
        regions.sort(Comparator.comparing(p -> p.getFileName().toString()));
        unsupported.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return new RegionFolderListing(folder, List.copyOf(regions), List.copyOf(unsupported), bytes);
    }

    /** {@code r.X.Z.<anything but mca>} or a known alternative extension. */
    static boolean looksLikeOtherRegionFormat(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".linear") || lower.endsWith(".b_linear")) {
            return true;
        }
        // .mcr files are leftovers from the 1.2 McRegion conversion. Minecraft ignores them and so do we.
        return lower.matches("r\\.-?\\d+\\.-?\\d+\\.(?!mca$|mcr$)[a-z0-9_]+");
    }
}
