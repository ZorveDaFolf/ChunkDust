package dev.zorve.chunkdust.trim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * The files of trim jobs inside the plugin folder:
 *
 * <pre>
 * jobs/pending.json                    the queued job (at most one)
 * jobs/journal/&lt;id&gt;.log               write-ahead journal while the job runs
 * jobs/done/&lt;id&gt;.json                 finished and cancelled jobs, with what they did
 * snapshots/&lt;id&gt;.protections.json     protected areas captured on the live server
 * </pre>
 */
public final class TrimJobStore {

    /** What {@link #cancel(String)} did. */
    public enum CancelResult {
        /** There was no pending job. */
        NOTHING_PENDING,
        /** The job was removed before it touched anything. */
        CANCELLED,
        /**
         * The job had already started (its journal exists). Regions it started are still finished on the next
         * start so their files agree, but nothing new is deleted.
         */
        FINISH_STARTED
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping()
            .serializeNulls().create();

    private final Path root;

    /** @param root the plugin's data folder */
    public TrimJobStore(Path root) {
        this.root = root;
    }

    public Path pendingFile() {
        return root.resolve("jobs").resolve("pending.json");
    }

    public Path doneDir() {
        return root.resolve("jobs").resolve("done");
    }

    public Path journalDir() {
        return root.resolve("jobs").resolve("journal");
    }

    public Path journalFile(String jobId) {
        requireId(jobId);
        return journalDir().resolve(jobId + ".log");
    }

    public Path snapshotFile(String jobId) {
        requireId(jobId);
        return root.resolve("snapshots").resolve(jobId + ".protections.json");
    }

    public boolean hasPending() {
        return Files.exists(pendingFile());
    }

    /**
     * The queued job.
     *
     * @throws IOException if pending.json exists but can't be read
     */
    public Optional<TrimJob> pending() throws IOException {
        try {
            return Optional.of(TrimJob.load(pendingFile()));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    /** Whether the job has started running at some earlier start (its journal exists). */
    public boolean started(String jobId) {
        return Files.exists(journalFile(jobId));
    }

    /**
     * Saves a new job and its protection snapshot. The snapshot is written first, so a job file never
     * points at a snapshot that isn't there.
     *
     * @throws IllegalStateException if a job is already pending
     */
    public synchronized void queue(TrimJob job, ProtectionSnapshot snapshot) throws IOException {
        if (hasPending()) {
            throw new IllegalStateException("A trim is already queued");
        }
        snapshot.save(snapshotFile(job.id()));
        job.save(pendingFile());
    }

    /** Replaces the protection snapshot of a pending job (used when the server stops). */
    public synchronized void updateSnapshot(String jobId, ProtectionSnapshot snapshot) throws IOException {
        snapshot.save(snapshotFile(jobId));
    }

    public ProtectionSnapshot loadSnapshot(String jobId) throws IOException {
        return ProtectionSnapshot.load(snapshotFile(jobId));
    }

    /**
     * Cancels the pending job.
     *
     * @param cancelledBy who cancelled it, for the archive
     * @throws IOException if pending.json can't be read or the files can't be written
     */
    public synchronized CancelResult cancel(String cancelledBy) throws IOException {
        Optional<TrimJob> pending = pending();
        if (pending.isEmpty()) {
            return CancelResult.NOTHING_PENDING;
        }
        TrimJob job = pending.get();
        if (started(job.id())) {
            if (!job.cancelled()) {
                job.asCancelled().save(pendingFile());
            }
            return CancelResult.FINISH_STARTED;
        }
        JsonObject result = new JsonObject();
        result.addProperty("state", "cancelled");
        result.addProperty("cancelledBy", cancelledBy);
        result.addProperty("finishedAt", Instant.now().toString());
        archive(job, result);
        return CancelResult.CANCELLED;
    }

    /**
     * Moves a finished or cancelled job to {@code jobs/done/<id>.json} together with what it did, then
     * removes its pending file, snapshot and journal (in that order).
     */
    public synchronized void archive(TrimJob job, JsonObject result) throws IOException {
        JsonObject json = new JsonObject();
        json.add("job", job.toJson());
        json.add("result", result);
        AtomicFiles.write(doneDir().resolve(job.id() + ".json"), out -> GSON.toJson(json, out));
        Files.deleteIfExists(pendingFile());
        Files.deleteIfExists(snapshotFile(job.id()));
        Files.deleteIfExists(journalFile(job.id()));
    }

    /** The newest archived job, as written by {@link #archive}. */
    public Optional<JsonObject> lastDone() throws IOException {
        Path dir = doneDir();
        if (!Files.isDirectory(dir)) {
            return Optional.empty();
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
            stream.forEach(files::add);
        }
        files.sort(Comparator.comparing((Path p) -> {
            try {
                return Files.getLastModifiedTime(p).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }).thenComparing(p -> p.getFileName().toString()));
        for (Path file : files.reversed()) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonElement element = JsonParser.parseReader(in);
                if (element.isJsonObject()) {
                    return Optional.of(element.getAsJsonObject());
                }
            } catch (JsonParseException | IOException e) {
                // A damaged archive only hides that entry.
            }
        }
        return Optional.empty();
    }

    /**
     * Journals without a pending job. One that reached {@code JOB DONE} is left over from archiving and is
     * deleted. Any other one is renamed so it's never mistaken for a running job, and reported.
     */
    public void cleanOrphanJournals(Logger log) {
        Path dir = journalDir();
        if (!Files.isDirectory(dir) || hasPending()) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.log")) {
            for (Path file : stream) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.US_ASCII);
                if (!lines.isEmpty() && lines.getLast().equals("JOB DONE")) {
                    Files.deleteIfExists(file);
                } else {
                    Path renamed = file.resolveSibling(file.getFileName() + ".orphaned");
                    for (int n = 2; Files.exists(renamed); n++) {
                        renamed = file.resolveSibling(file.getFileName() + ".orphaned-" + n);
                    }
                    Files.move(file, renamed);
                    log.severe("Found the journal of a trim whose job file is gone (" + renamed + "). Some regions"
                            + " may have been only partly trimmed. Nothing was done with it.");
                }
            }
        } catch (IOException e) {
            log.warning("Couldn't check old trim journals: " + e.getMessage());
        }
    }

    private static void requireId(String id) {
        if (!TrimJob.ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("Bad job id: " + id);
        }
    }
}
