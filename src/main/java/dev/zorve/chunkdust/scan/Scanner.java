package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.region.ChunkData;
import dev.zorve.chunkdust.region.ChunkReadResult;
import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.world.RegionFolderListing;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reads region files and applies {@link ChunkRules} to every chunk. Read-only: never writes anything.
 * Doesn't use the Bukkit API, so it can run on any thread (and in tests).
 */
public final class Scanner {

    /** Gets progress updates from scan threads. Implementations must be thread-safe. */
    @FunctionalInterface
    public interface Listener {
        void progress(int regionsDone, int regionsTotal);
    }

    private Scanner() {
    }

    /**
     * Scans the given worlds and blocks until done or cancelled.
     *
     * @param threads   region files read in parallel
     * @param cancelled set to true from another thread to stop early
     */
    public static ScanResult run(String id, String startedBy, List<WorldTarget> targets, int threads,
                                 Listener listener, AtomicBoolean cancelled) {
        return run(id, startedBy, targets, threads, WorldScanResult.DEFAULT_PROBLEM_SAMPLES, listener, cancelled);
    }

    /**
     * Same as {@link #run(String, String, List, int, Listener, AtomicBoolean)} with a custom number of
     * unreadable chunks listed by name per world.
     */
    public static ScanResult run(String id, String startedBy, List<WorldTarget> targets, int threads,
                                 int problemSamples, Listener listener, AtomicBoolean cancelled) {
        Instant started = Instant.now();
        List<WorldScanResult> results = new ArrayList<>();
        List<Runnable> tasks = new ArrayList<>();
        AtomicInteger done = new AtomicInteger();
        int[] total = {0};

        for (WorldTarget target : targets) {
            WorldScanResult world = new WorldScanResult(target, problemSamples);
            results.add(world);
            RegionFolderListing listing;
            try {
                listing = RegionFolderListing.list(target.folder().regionDir());
            } catch (IOException e) {
                world.error("Couldn't list " + target.folder().regionDir() + ": " + e.getMessage());
                continue;
            }
            if (!listing.unsupportedFiles().isEmpty()) {
                List<Path> bad = listing.unsupportedFiles();
                world.error("The region folder has " + bad.size() + " file(s) in a format ChunkDust can't read (e.g. "
                        + bad.getFirst().getFileName() + "). This world was skipped and won't be touched.");
                continue;
            }
            world.regionFiles(listing.regionFiles().size(), listing.totalBytes());
            for (Path file : listing.regionFiles()) {
                tasks.add(() -> {
                    if (!cancelled.get()) {
                        scanRegion(file, world);
                    }
                    listener.progress(done.incrementAndGet(), total[0]);
                });
            }
        }
        total[0] = tasks.size();

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads), daemonThreads());
        try {
            tasks.forEach(pool::execute);
            pool.shutdown();
            while (!pool.awaitTermination(1, TimeUnit.SECONDS)) {
                // keep waiting; cancellation makes the remaining tasks return right away
            }
        } catch (InterruptedException e) {
            cancelled.set(true);
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }

        ScanResult.State state = cancelled.get() ? ScanResult.State.CANCELLED : ScanResult.State.COMPLETED;
        return new ScanResult(id, startedBy, started, Instant.now(), state, results);
    }

    /**
     * Scans one region file into the world's result and returns its per-chunk verdicts. Never throws: if the
     * region can't be read, {@link RegionResult#problem()} says why and the world result has an error.
     */
    public static RegionResult scanRegion(Path file, WorldScanResult world) {
        RegionPos pos = RegionPos.parseFileName(file.getFileName().toString()).orElseThrow();
        RegionResult region = new RegionResult(pos);
        ChunkRules rules = world.target().rules();
        boolean readBlockEntities = rules.needsBlockEntities();
        try (RegionFile rf = RegionFile.open(file)) {
            if (rf.headerTruncated()) {
                region.problem("header is truncated");
                world.error(file.getFileName() + ": the header is cut off. This region won't be touched.");
            } else {
                for (int i = 0; i < RegionFile.CHUNKS; i++) {
                    if (!rf.hasChunk(i)) {
                        continue;
                    }
                    int chunkX = pos.chunkX(i);
                    int chunkZ = pos.chunkZ(i);
                    ChunkReadResult read = rf.readChunk(i, readBlockEntities);
                    ChunkData data = read.data();
                    if (!read.readable()) {
                        world.problem(file.getFileName() + " chunk " + chunkX + "," + chunkZ + ": " + read.problem());
                    }
                    ChunkRules.Decision decision = rules.decide(chunkX, chunkZ, data);
                    long bytes = 0;
                    if (decision.verdict().delete()) {
                        bytes = (long) rf.sectorCount(i) * RegionFile.SECTOR_BYTES;
                        if (read.external()) {
                            bytes += sizeOrZero(rf.externalFile(i));
                        }
                    }
                    region.set(i, decision.verdict(), data == null ? 0 : data.inhabitedTime());
                    world.count(decision.verdict(), decision.source(), bytes);
                }
            }
        } catch (IOException | RuntimeException e) {
            region.problem(String.valueOf(e.getMessage()));
            world.error(file.getFileName() + ": couldn't be read (" + e.getMessage() + "). This region won't be touched.");
        }
        world.addRegion(region);
        return region;
    }

    private static long sizeOrZero(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0;
        }
    }

    private static ThreadFactory daemonThreads() {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "ChunkDust Scan #" + counter.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        };
    }
}
