package dev.zorve.chunkdust.trim;

import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.region.RegionRewriter;
import dev.zorve.chunkdust.scan.RegionResult;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.Scanner;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.world.DimensionFolder;
import dev.zorve.chunkdust.world.RegionFolderListing;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs a trim job on the region files. Uses no Bukkit API, only file paths, so it can run in
 * {@code onLoad} before any world is loaded (and in tests).
 *
 * <ol>
 *   <li>Checks every world folder: it must exist, and region, entities and poi may only hold
 *       {@code .mca} files. Otherwise nothing at all is done.</li>
 *   <li>Finishes every region the journal started but didn't finish, with the delete set from the
 *       journal (the rules are never applied again to such a region: its region file may already be
 *       rewritten).</li>
 *   <li>Unless the job was cancelled: reads every region not in the journal yet, applies the rules with
 *       the protection snapshot, and for each region with chunks to delete writes the delete set to the
 *       journal, rewrites its region, entities and poi files, and marks it done.</li>
 * </ol>
 *
 * A region whose files can't be rewritten (damaged header, broken chunk location) is left alone and
 * reported. A region that fails halfway stays open in the journal and is finished on the next start.
 */
public final class TrimExecutor {

    public enum State {
        /** Everything was done. The job can be archived. */
        DONE,
        /** Some started regions couldn't be finished. They're retried on the next start. */
        INCOMPLETE,
        /** Nothing was touched because a check failed. */
        REFUSED
    }

    /**
     * @param refusal        why nothing was done, only for {@link State#REFUSED}
     * @param chunksDeleted  chunks removed from region files (journaled regions finished now included)
     * @param bytesFreed     space freed in region, entities and poi folders and external chunk files
     * @param regions        regions rewritten during this start
     * @param rolledForward  regions from an earlier, interrupted start that were finished now
     * @param errors         regions left alone or that failed, one line each
     * @param report         per-world counts in the same shape as a scan, or null if the run was refused
     */
    public record Outcome(State state, String refusal, long chunksDeleted, long bytesFreed, int regions,
                          int rolledForward, List<String> errors, ScanResult report) {
        public Outcome {
            errors = List.copyOf(errors);
        }

        static Outcome refused(String why) {
            return new Outcome(State.REFUSED, why, 0, 0, 0, 0, List.of(), null);
        }
    }

    private final TrimJob job;
    private final ProtectionSnapshot protections;
    private final Path journalFile;
    private final Logger log;

    private long chunksDeleted;
    private long bytesFreed;
    private int regionsDone;
    private int rolledForward;
    private boolean incomplete;
    private final List<String> errors = new ArrayList<>();

    public TrimExecutor(TrimJob job, ProtectionSnapshot protections, Path journalFile, Logger log) {
        this.job = job;
        this.protections = protections;
        this.journalFile = journalFile;
        this.log = log;
    }

    /**
     * Runs the job. Never throws for problems with the files; those end up in the outcome.
     *
     * @param reportId id for the run's report
     */
    public Outcome run(String reportId) {
        Instant started = Instant.now();
        String problem = checkFolders();
        if (problem != null) {
            return Outcome.refused(problem);
        }
        for (TrimJob.WorldEntry world : job.worlds()) {
            removeTempFiles(world.folder());
        }

        TrimJournal journal;
        try {
            journal = TrimJournal.open(journalFile, job.id());
        } catch (IOException | RuntimeException e) {
            return Outcome.refused("the journal " + journalFile.getFileName() + " can't be used: " + e.getMessage());
        }
        try (journal) {
            for (TrimJournal.RegionKey key : journal.unfinished().keySet()) {
                if (key.world() >= job.worlds().size()) {
                    return Outcome.refused("the journal names world #" + key.world() + ", but the job only has "
                            + job.worlds().size() + " world(s)");
                }
            }
            List<WorldScanResult> results = new ArrayList<>();
            if (!journal.jobDone()) {
                rollForward(journal);
                if (!job.cancelled()) {
                    for (int i = 0; i < job.worlds().size(); i++) {
                        results.add(trimWorld(journal, i));
                    }
                }
                if (!incomplete) {
                    journal.finishJob();
                }
            }
            ScanResult report = new ScanResult(reportId, job.createdBy(), started, Instant.now(),
                    ScanResult.State.COMPLETED, results, protections.summaries(), List.of());
            return new Outcome(incomplete ? State.INCOMPLETE : State.DONE, null, chunksDeleted, bytesFreed,
                    regionsDone, rolledForward, errors, report);
        } catch (IOException e) {
            // Only the journal itself throws here. Regions it marked as started are finished next time.
            log.log(Level.SEVERE, "The trim journal couldn't be written", e);
            errors.add("the journal couldn't be written: " + e.getMessage());
            return new Outcome(State.INCOMPLETE, null, chunksDeleted, bytesFreed, regionsDone, rolledForward,
                    errors, null);
        }
    }

    /** Every world folder exists and holds only region files ChunkDust understands. */
    private String checkFolders() {
        for (TrimJob.WorldEntry world : job.worlds()) {
            Path folder = world.folder();
            if (!Files.isDirectory(folder)) {
                return "the folder of " + world.name() + " (" + folder + ") doesn't exist. If the world was moved,"
                        + " renamed or upgraded to a new folder layout, cancel this trim and queue it again";
            }
            DimensionFolder dimension = new DimensionFolder(folder);
            for (Path dir : List.of(dimension.regionDir(), dimension.entitiesDir(), dimension.poiDir())) {
                try {
                    RegionFolderListing listing = RegionFolderListing.list(dir);
                    if (!listing.unsupportedFiles().isEmpty()) {
                        return dir + " has files in a region format ChunkDust can't read (e.g. "
                                + listing.unsupportedFiles().getFirst().getFileName() + ")";
                    }
                } catch (IOException e) {
                    return dir + " can't be listed: " + e.getMessage();
                }
            }
        }
        return null;
    }

    /** Finishes regions an earlier start began, with the delete sets from the journal. */
    private void rollForward(TrimJournal journal) throws IOException {
        Map<TrimJournal.RegionKey, TrimJournal.Entry> open = journal.unfinished();
        if (!open.isEmpty()) {
            log.info("Finishing " + open.size() + " region(s) left over from the last start");
        }
        for (Map.Entry<TrimJournal.RegionKey, TrimJournal.Entry> entry : open.entrySet()) {
            TrimJournal.RegionKey key = entry.getKey();
            TrimJob.WorldEntry world = job.worlds().get(key.world());
            if (rewrite(journal, key, world, new RegionPos(key.x(), key.z()), entry.getValue())) {
                rolledForward++;
            }
        }
    }

    private WorldScanResult trimWorld(TrimJournal journal, int worldIndex) throws IOException {
        TrimJob.WorldEntry world = job.worlds().get(worldIndex);
        WorldTarget target = new WorldTarget.Capture(world.name(), world.uuid(), world.environment(),
                new DimensionFolder(world.folder()), world.settings(), world.spawnX(), world.spawnZ())
                .withProtections(protections, job.blockEntityIds());
        WorldScanResult result = new WorldScanResult(target);
        RegionFolderListing listing;
        try {
            listing = RegionFolderListing.list(target.folder().regionDir());
        } catch (IOException e) {
            error(result, "the region folder of " + world.name() + " can't be listed: " + e.getMessage());
            return result;
        }
        result.regionFiles(listing.regionFiles().size(), listing.totalBytes());
        log.info("Trimming " + world.name() + ": " + listing.regionFiles().size() + " region file(s)");

        int total = listing.regionFiles().size();
        int done = 0;
        int lastTenth = 0;
        for (Path file : listing.regionFiles()) {
            done++;
            int tenth = (int) (done * 10L / Math.max(1, total));
            if (tenth > lastTenth) {
                lastTenth = tenth;
                log.info(world.name() + ": " + (tenth * 10) + "% (" + done + "/" + total + " region files)");
            }
            RegionPos pos = RegionPos.parseFileName(file.getFileName().toString()).orElseThrow();
            TrimJournal.RegionKey key = new TrimJournal.RegionKey(worldIndex, pos.x(), pos.z());
            if (journal.contains(key)) {
                continue; // done during an earlier start of this job
            }
            RegionResult region = Scanner.scanRegion(file, result);
            if (region.problem() != null) {
                // The scan already added the error to the world's result; list the same line here.
                List<String> worldErrors = result.errors();
                errors.add(worldErrors.isEmpty() ? file.getFileName() + ": " + region.problem() : worldErrors.getLast());
                continue;
            }
            BitSet delete = new BitSet(RegionFile.CHUNKS);
            for (int i = 0; i < RegionFile.CHUNKS; i++) {
                Verdict verdict = region.verdict(i);
                if (verdict != null && verdict.delete()) {
                    delete.set(i);
                }
            }
            if (delete.isEmpty()) {
                continue;
            }
            long now = Instant.now().getEpochSecond();
            String problem = checkFiles(world, pos, delete, now);
            if (problem != null) {
                error(result, world.name() + " " + pos.fileName() + ": " + problem);
                continue;
            }
            TrimJournal.Entry entry = journal.begin(key, delete, now);
            if (rewrite(journal, key, world, pos, entry)) {
                regionsDone++;
            }
        }
        return result;
    }

    /** Checks all three files of a region before anything is written. */
    private static String checkFiles(TrimJob.WorldEntry world, RegionPos pos, BitSet delete, long savedUpTo) {
        DimensionFolder dimension = new DimensionFolder(world.folder());
        for (Path dir : List.of(dimension.regionDir(), dimension.entitiesDir(), dimension.poiDir())) {
            String problem = RegionRewriter.check(dir.resolve(pos.fileName()), delete, savedUpTo);
            if (problem != null) {
                return dir.getFileName() + "/" + problem + ". Nothing in this region was deleted";
            }
        }
        return null;
    }

    /**
     * Rewrites region, entities and poi of a journaled region, then marks it done. On failure the region
     * stays open in the journal for the next start.
     */
    private boolean rewrite(TrimJournal journal, TrimJournal.RegionKey key, TrimJob.WorldEntry world, RegionPos pos,
                            TrimJournal.Entry entry) throws IOException {
        DimensionFolder dimension = new DimensionFolder(world.folder());
        BitSet delete = entry.delete();
        long savedUpTo = entry.savedUpTo();
        try {
            // A chunk saved after the region was journaled (the world was played in before this start) is
            // kept in all three files, even if only one of them is newer, so terrain, entities and POIs
            // never end up split.
            BitSet newer = new BitSet(RegionFile.CHUNKS);
            for (Path dir : List.of(dimension.regionDir(), dimension.entitiesDir(), dimension.poiDir())) {
                newer.or(RegionRewriter.newer(dir.resolve(pos.fileName()), delete, savedUpTo));
            }
            if (!newer.isEmpty()) {
                delete.andNot(newer);
                log.info(world.name() + " " + pos.fileName() + ": kept " + newer.cardinality() + " chunk(s) that"
                        + " were saved after this region was started");
            }
            RegionRewriter.Outcome region =
                    RegionRewriter.apply(dimension.regionDir().resolve(pos.fileName()), delete, savedUpTo);
            RegionRewriter.Outcome entities =
                    RegionRewriter.apply(dimension.entitiesDir().resolve(pos.fileName()), delete, savedUpTo);
            RegionRewriter.Outcome poi =
                    RegionRewriter.apply(dimension.poiDir().resolve(pos.fileName()), delete, savedUpTo);
            chunksDeleted += region.removed();
            bytesFreed += region.bytesFreed() + entities.bytesFreed() + poi.bytesFreed();
        } catch (IOException | RuntimeException e) {
            incomplete = true;
            String line = world.name() + " " + pos.fileName() + ": " + e.getMessage()
                    + ". It will be finished on the next start";
            errors.add(line);
            log.log(Level.SEVERE, "Couldn't trim " + line, e);
            return false;
        }
        journal.finish(key);
        return true;
    }

    private void error(WorldScanResult result, String line) {
        result.error(line);
        errors.add(line);
        log.warning(line);
    }

    /** Removes temp files a rewrite left behind when the server stopped in the middle of it. */
    private void removeTempFiles(Path folder) {
        DimensionFolder dimension = new DimensionFolder(folder);
        for (Path dir : List.of(dimension.regionDir(), dimension.entitiesDir(), dimension.poiDir())) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, ".r.*" + RegionRewriter.TEMP_SUFFIX)) {
                for (Path temp : stream) {
                    Files.deleteIfExists(temp);
                }
            } catch (IOException e) {
                log.warning("Couldn't remove old temp files in " + dir + ": " + e.getMessage());
            }
        }
    }
}
