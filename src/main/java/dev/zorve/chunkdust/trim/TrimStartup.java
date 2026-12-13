package dev.zorve.chunkdust.trim;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.util.Format;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs the pending trim, if there is one. Called from {@code onLoad}, before any world is loaded, so it
 * only works with files.
 */
public final class TrimStartup {

    /**
     * What happened at this start, for {@code /dust status} and for admins who join later.
     *
     * @param refusal why the job didn't run, for {@link TrimExecutor.State#REFUSED}
     * @param reportId report of the run, or null if none was saved
     */
    public record Run(String jobId, TrimExecutor.State state, String refusal, long chunksDeleted, long bytesFreed,
                      int errors, String reportId, Instant finishedAt) {
    }

    /** Reports are pruned by the next scan, which knows the configured limit. */
    private static final int KEEP_ALL_REPORTS = Integer.MAX_VALUE;

    private TrimStartup() {
    }

    /**
     * @param loadedWorlds worlds the server has loaded already (must be 0)
     * @return what happened, or null if no trim was queued
     */
    public static Run run(TrimJobStore store, ReportStore reports, int loadedWorlds, Logger log) {
        Optional<TrimJob> pending;
        try {
            pending = store.pending();
        } catch (IOException e) {
            String why = "jobs/pending.json can't be read: " + e.getMessage();
            log.severe("The queued trim didn't run, " + why + ". Nothing was deleted. Fix the file, or run"
                    + " /dust cancel to drop it.");
            return new Run(null, TrimExecutor.State.REFUSED, why, 0, 0, 0, null, Instant.now());
        }
        if (pending.isEmpty()) {
            store.cleanOrphanJournals(log);
            return null;
        }
        TrimJob job = pending.get();
        if (loadedWorlds > 0) {
            return refused(job, loadedWorlds + " world(s) were already loaded when ChunkDust started. Trims only"
                    + " run before worlds load. Is ChunkDust loaded by a plugin loader that starts it late?", log);
        }

        ProtectionSnapshot protections;
        try {
            protections = store.loadSnapshot(job.id());
        } catch (NoSuchFileException e) {
            if (!job.cancelled()) {
                return refused(job, "its protection snapshot (snapshots/" + job.id() + ".protections.json) is"
                        + " missing, so protected areas can't be kept", log);
            }
            protections = ProtectionSnapshot.empty(Instant.now());
        } catch (IOException e) {
            return refused(job, "its protection snapshot can't be read: " + e.getMessage(), log);
        }

        log.info((job.cancelled() ? "Finishing the regions a cancelled trim had started (" : "Running the queued"
                + " trim (") + "job " + job.id() + ", queued by " + job.createdBy() + " at " + job.createdAt()
                + ", " + job.worlds().size() + " world(s)). Worlds load once it's done.");
        String reportId = reports.uniqueId(Instant.now(), job.timezone());
        TrimExecutor.Outcome outcome;
        try {
            outcome = new TrimExecutor(job, protections, store.journalFile(job.id()), log).run(reportId);
        } catch (RuntimeException | Error e) {
            log.log(Level.SEVERE, "The trim stopped with an unexpected error. Regions it had started are finished"
                    + " on the next start.", e);
            return new Run(job.id(), TrimExecutor.State.INCOMPLETE, null, 0, 0, 1, null, Instant.now());
        }
        if (outcome.state() == TrimExecutor.State.REFUSED) {
            return refused(job, outcome.refusal(), log);
        }

        JsonObject trim = result(job, outcome);
        String savedReport = null;
        if (outcome.report() != null) {
            try {
                reports.save(outcome.report(), KEEP_ALL_REPORTS, trim);
                savedReport = reportId;
            } catch (IOException | RuntimeException e) {
                log.log(Level.WARNING, "Couldn't save the report of the trim", e);
            }
        }
        String summary = "Deleted " + Format.number(outcome.chunksDeleted()) + " chunk(s) in "
                + outcome.regions() + " region file(s), freed about " + Format.bytes(outcome.bytesFreed())
                + (outcome.rolledForward() > 0 ? ", finished " + outcome.rolledForward() + " region(s) from the last"
                + " start" : "") + ".";
        if (outcome.state() == TrimExecutor.State.DONE) {
            trim.addProperty("reportId", savedReport);
            try {
                store.archive(job, trim);
            } catch (IOException e) {
                log.log(Level.SEVERE, "The trim is done but its job file couldn't be archived. It won't run again:"
                        + " its journal says it's done.", e);
            }
            log.info("Trim done. " + summary + (outcome.errors().isEmpty() ? ""
                    : " " + outcome.errors().size() + " region(s) were left alone, see the report."));
        } else {
            log.severe("The trim is not finished. " + summary + " " + outcome.errors().size() + " region(s) failed"
                    + " and are retried on the next start. Worlds load now; chunks saved before then are kept"
                    + " when those regions are finished.");
        }
        for (String error : outcome.errors()) {
            log.warning("  " + error);
        }
        return new Run(job.id(), outcome.state(), null, outcome.chunksDeleted(), outcome.bytesFreed(),
                outcome.errors().size(), savedReport, Instant.now());
    }

    private static Run refused(TrimJob job, String why, Logger log) {
        log.severe("The queued trim " + job.id() + " didn't run: " + why + ". Nothing was deleted. It stays queued;"
                + " run /dust cancel to drop it.");
        return new Run(job.id(), TrimExecutor.State.REFUSED, why, 0, 0, 0, null, Instant.now());
    }

    /** What the run did, stored in the report and the archived job. */
    static JsonObject result(TrimJob job, TrimExecutor.Outcome outcome) {
        JsonObject json = new JsonObject();
        json.addProperty("state", job.cancelled() ? "cancelled" : outcome.state().name().toLowerCase(Locale.ROOT));
        json.addProperty("jobId", job.id());
        json.addProperty("scanId", job.scanId());
        json.addProperty("finishedAt", Instant.now().toString());
        json.addProperty("chunksDeleted", outcome.chunksDeleted());
        json.addProperty("bytesFreed", outcome.bytesFreed());
        json.addProperty("regions", outcome.regions());
        json.addProperty("rolledForward", outcome.rolledForward());
        // Errors the report already lists per world aren't repeated here.
        Set<String> perWorld = new HashSet<>();
        if (outcome.report() != null) {
            for (WorldScanResult world : outcome.report().worlds()) {
                perWorld.addAll(world.errors());
            }
        }
        JsonArray errors = new JsonArray();
        for (String error : outcome.errors()) {
            if (!perWorld.contains(error)) {
                errors.add(error);
            }
        }
        json.add("errors", errors);
        return json;
    }
}
