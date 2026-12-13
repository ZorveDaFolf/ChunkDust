package dev.zorve.chunkdust.trim;

import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The write-ahead journal of a trim, {@code jobs/journal/<jobId>.log}.
 *
 * <pre>
 * CHUNKDUST-JOURNAL 1 &lt;jobId&gt;
 * REGION &lt;world&gt; &lt;x&gt; &lt;z&gt; &lt;written at, epoch seconds&gt; &lt;delete set as 256 hex digits&gt;
 * DONE &lt;world&gt; &lt;x&gt; &lt;z&gt;
 * JOB DONE
 * </pre>
 *
 * {@code world} is the index of the world in the job. Before any file of a region is touched, its delete
 * set is appended and flushed to disk; once all three files ({@code region}, {@code entities},
 * {@code poi}) are rewritten, {@code DONE} follows. A {@code REGION} without {@code DONE} is finished on
 * the next start with exactly the same delete set, and only for chunks last saved at or before the
 * moment the line was written: if the world was played in before that, chunks saved since are kept.
 *
 * <p>A crash can cut off the last line. That line was never flushed, so no file was touched for it, and
 * it's dropped when the journal is opened. A broken line anywhere else means the journal can't be
 * trusted, and opening fails.
 */
public final class TrimJournal implements Closeable {

    static final String MAGIC = "CHUNKDUST-JOURNAL";
    static final int VERSION = 1;
    private static final int HEX_DIGITS = RegionFile.CHUNKS / 4;

    /** One region of one world in the job. */
    public record RegionKey(int world, int x, int z) {
        public RegionKey {
            if (world < 0) {
                throw new IllegalArgumentException("World index can't be negative: " + world);
            }
        }

        @Override
        public String toString() {
            return world + " " + x + " " + z;
        }
    }

    private final Path file;
    private final String jobId;
    private final FileChannel channel;
    /**
     * A started region.
     *
     * @param delete    header indexes to remove from region, entities and poi
     * @param savedUpTo only chunks last saved at or before this (epoch seconds) are removed
     */
    public record Entry(BitSet delete, long savedUpTo) {
        public Entry {
            delete = (BitSet) delete.clone();
        }

        @Override
        public BitSet delete() {
            return (BitSet) delete.clone();
        }
    }

    /** Every REGION entry in journal order. */
    private final Map<RegionKey, Entry> regions = new LinkedHashMap<>();
    private final Set<RegionKey> done = new HashSet<>();
    private boolean jobDone;

    private TrimJournal(Path file, String jobId, FileChannel channel) {
        this.file = file;
        this.jobId = jobId;
        this.channel = channel;
    }

    /**
     * Opens the journal of a job, creating it if needed.
     *
     * @throws IOException if the journal belongs to another job or has a broken line
     */
    public static TrimJournal open(Path file, String jobId) throws IOException {
        Objects.requireNonNull(jobId, "jobId");
        if (jobId.isBlank() || jobId.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Bad job id: " + jobId);
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        boolean existed = Files.exists(file);
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        TrimJournal journal = new TrimJournal(file, jobId, channel);
        try {
            journal.load();
            if (!existed) {
                AtomicFiles.syncDirectory(file.toAbsolutePath().getParent());
            }
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
        return journal;
    }

    private void load() throws IOException {
        long size = channel.size();
        if (size > Integer.MAX_VALUE) {
            throw new IOException(file.getFileName() + " is too big to be a journal");
        }
        ByteBuffer buffer = ByteBuffer.allocate((int) size);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, buffer.position()) < 0) {
                break;
            }
        }
        String text = new String(buffer.array(), 0, buffer.position(), StandardCharsets.US_ASCII);
        int complete = text.lastIndexOf('\n') + 1;
        String completeText = text.substring(0, complete);
        // The text ends with a line break here, so split() gives exactly the complete lines.
        List<String> lines = completeText.isEmpty() ? List.of() : List.of(completeText.split("\n"));
        if (!lines.isEmpty()) {
            checkHeader(lines.getFirst());
            for (int n = 1; n < lines.size(); n++) {
                parse(lines.get(n), n + 1);
            }
        }
        if (complete < text.length()) {
            // A line that was being written when the server stopped. It was never flushed, so nothing was
            // done for it. Cut it off (only now that the rest checked out) so new lines start cleanly.
            channel.truncate(complete);
            channel.force(true);
        }
        if (lines.isEmpty()) {
            append(MAGIC + " " + VERSION + " " + jobId);
        }
    }

    private void checkHeader(String line) throws IOException {
        String[] head = line.split(" ");
        if (head.length != 3 || !head[0].equals(MAGIC)) {
            throw new IOException(file.getFileName() + " isn't a ChunkDust journal");
        }
        if (!head[1].equals(String.valueOf(VERSION))) {
            throw new IOException(file.getFileName() + " has journal version " + head[1] + ", expected " + VERSION);
        }
        if (!head[2].equals(jobId)) {
            throw new IOException(file.getFileName() + " belongs to job " + head[2] + ", not " + jobId);
        }
    }

    private void parse(String line, int lineNumber) throws IOException {
        String[] parts = line.split(" ");
        try {
            if (jobDone) {
                throw new IOException("there's a line after JOB DONE");
            }
            switch (parts[0]) {
                case "REGION" -> {
                    if (parts.length != 6) {
                        throw new IOException("REGION needs 5 values");
                    }
                    RegionKey key = key(parts);
                    if (regions.containsKey(key)) {
                        throw new IOException("region " + key + " is listed twice");
                    }
                    long savedUpTo = Long.parseLong(parts[4]);
                    if (savedUpTo < 0) {
                        throw new NumberFormatException("negative time");
                    }
                    regions.put(key, new Entry(decode(parts[5]), savedUpTo));
                }
                case "DONE" -> {
                    if (parts.length != 4) {
                        throw new IOException("DONE needs 3 values");
                    }
                    RegionKey key = key(parts);
                    if (!regions.containsKey(key)) {
                        throw new IOException("DONE for region " + key + " without a REGION line");
                    }
                    done.add(key);
                }
                case "JOB" -> {
                    if (parts.length != 2 || !parts[1].equals("DONE")) {
                        throw new IOException("unknown JOB line");
                    }
                    jobDone = true;
                }
                default -> throw new IOException("unknown line");
            }
        } catch (NumberFormatException e) {
            throw new IOException(file.getFileName() + " line " + lineNumber + ": bad number in \"" + line + "\"");
        } catch (IOException e) {
            throw new IOException(file.getFileName() + " line " + lineNumber + ": " + e.getMessage()
                    + " (\"" + line + "\")");
        }
    }

    private static RegionKey key(String[] parts) {
        int world = Integer.parseInt(parts[1]);
        if (world < 0) {
            throw new NumberFormatException("negative world index");
        }
        return new RegionKey(world, Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
    }

    public String jobId() {
        return jobId;
    }

    public Path file() {
        return file;
    }

    /** Whether the journal has a REGION line for this region (finished or not). */
    public boolean contains(RegionKey key) {
        return regions.containsKey(key);
    }

    /** Regions that were started but not finished, in journal order. */
    public Map<RegionKey, Entry> unfinished() {
        Map<RegionKey, Entry> open = new LinkedHashMap<>();
        regions.forEach((key, entry) -> {
            if (!done.contains(key)) {
                open.put(key, entry);
            }
        });
        return Collections.unmodifiableMap(open);
    }

    /** How many regions were finished. */
    public int finishedCount() {
        return done.size();
    }

    public boolean jobDone() {
        return jobDone;
    }

    /**
     * Records a region's delete set and flushes it to disk. Call before touching any of its files.
     *
     * @param savedUpTo the current time in epoch seconds: only chunks saved at or before it are removed,
     *                  now and when an unfinished region is finished on a later start
     */
    public Entry begin(RegionKey key, BitSet delete, long savedUpTo) throws IOException {
        if (regions.containsKey(key)) {
            throw new IllegalStateException("Region " + key + " is already in the journal");
        }
        if (delete.length() > RegionFile.CHUNKS) {
            throw new IllegalArgumentException("Delete set is bigger than a region");
        }
        if (savedUpTo < 0) {
            throw new IllegalArgumentException("Time can't be negative");
        }
        append("REGION " + key + " " + savedUpTo + " " + encode(delete));
        Entry entry = new Entry(delete, savedUpTo);
        regions.put(key, entry);
        return entry;
    }

    /** Marks a region as finished: all three of its files were rewritten. */
    public void finish(RegionKey key) throws IOException {
        if (!regions.containsKey(key)) {
            throw new IllegalStateException("Region " + key + " was never started");
        }
        if (!done.contains(key)) {
            append("DONE " + key);
            done.add(key);
        }
    }

    /** Marks the whole job as done. */
    public void finishJob() throws IOException {
        if (!jobDone) {
            append("JOB DONE");
            jobDone = true;
        }
    }

    private void append(String line) throws IOException {
        if (jobDone) {
            throw new IllegalStateException("The job is already done");
        }
        ByteBuffer bytes = ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.US_ASCII));
        long position = channel.size();
        while (bytes.hasRemaining()) {
            position += channel.write(bytes, position);
        }
        channel.force(true);
    }

    /** 1024 bits as 256 hex digits, slot 0 first (lowest bit of the first digit). */
    static String encode(BitSet set) {
        StringBuilder text = new StringBuilder(HEX_DIGITS);
        for (int digit = 0; digit < HEX_DIGITS; digit++) {
            int value = 0;
            for (int bit = 0; bit < 4; bit++) {
                if (set.get(digit * 4 + bit)) {
                    value |= 1 << bit;
                }
            }
            text.append(Character.forDigit(value, 16));
        }
        return text.toString();
    }

    static BitSet decode(String text) throws IOException {
        if (text.length() != HEX_DIGITS) {
            throw new IOException("the delete set must have " + HEX_DIGITS + " hex digits, not " + text.length());
        }
        BitSet set = new BitSet(RegionFile.CHUNKS);
        for (int digit = 0; digit < HEX_DIGITS; digit++) {
            int value = Character.digit(text.charAt(digit), 16);
            if (value < 0 || Character.isUpperCase(text.charAt(digit))) {
                throw new IOException("the delete set has a character that isn't a hex digit");
            }
            for (int bit = 0; bit < 4; bit++) {
                if ((value & (1 << bit)) != 0) {
                    set.set(digit * 4 + bit);
                }
            }
        }
        return set;
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }

    /** Lines of the journal, for tests. */
    List<String> lines() throws IOException {
        return new ArrayList<>(Files.readAllLines(file, StandardCharsets.US_ASCII));
    }
}
