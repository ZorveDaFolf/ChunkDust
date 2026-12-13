package dev.zorve.chunkdust.trim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.trim.TrimJournal.Entry;
import dev.zorve.chunkdust.trim.TrimJournal.RegionKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrimJournalTest {

    private static final String JOB = "job-1";
    private static final String HEADER = "CHUNKDUST-JOURNAL 1 " + JOB;
    private static final String ZEROS = "0".repeat(256);

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve("journal").resolve(JOB + ".log");
    }

    private void writeJournal(String text) throws IOException {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), text, StandardCharsets.US_ASCII);
    }

    private static BitSet set(int... indexes) {
        BitSet set = new BitSet(RegionFile.CHUNKS);
        for (int i : indexes) {
            set.set(i);
        }
        return set;
    }

    /** Time stored with every region in these tests. */
    private static final long T = 1_750_000_000L;

    private static String region(String key, BitSet set) {
        return line(key, set) + "\n";
    }

    /** A REGION line without the line break. */
    private static String line(String key, BitSet set) {
        return line(key, T, set);
    }

    private static String line(String key, long savedUpTo, BitSet set) {
        return "REGION " + key + " " + savedUpTo + " " + TrimJournal.encode(set);
    }

    private static Entry entry(BitSet set) {
        return new Entry(set, T);
    }

    // ---- encoding ----

    @Test
    void emptySetIsAllZeros() throws IOException {
        assertEquals(ZEROS, TrimJournal.encode(new BitSet()));
        assertEquals(new BitSet(), TrimJournal.decode(ZEROS));
    }

    @Test
    void fullSetIsAllF() throws IOException {
        BitSet full = new BitSet();
        full.set(0, RegionFile.CHUNKS);
        assertEquals("f".repeat(256), TrimJournal.encode(full));
        assertEquals(full, TrimJournal.decode("f".repeat(256)));
    }

    @Test
    void firstAndLastSlotsSitAtBothEnds() throws IOException {
        String first = TrimJournal.encode(set(0));
        assertEquals("1" + "0".repeat(255), first);
        String second = TrimJournal.encode(set(1));
        assertEquals("2" + "0".repeat(255), second);
        String last = TrimJournal.encode(set(1023));
        assertEquals("0".repeat(255) + "8", last);
        assertEquals(set(0), TrimJournal.decode(first));
        assertEquals(set(1), TrimJournal.decode(second));
        assertEquals(set(1023), TrimJournal.decode(last));
        assertEquals(set(0, 1023), TrimJournal.decode(TrimJournal.encode(set(0, 1023))));
    }

    @Test
    void randomSetsRoundTrip() throws IOException {
        SplittableRandom random = new SplittableRandom(42);
        for (int round = 0; round < 200; round++) {
            BitSet set = new BitSet();
            int bits = random.nextInt(0, 1025);
            for (int n = 0; n < bits; n++) {
                set.set(random.nextInt(RegionFile.CHUNKS));
            }
            String text = TrimJournal.encode(set);
            assertEquals(256, text.length());
            assertTrue(text.matches("[0-9a-f]{256}"), text);
            assertEquals(set, TrimJournal.decode(text));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"F", "A", "g", "-", " "})
    void decodeRejectsCharactersThatArentLowercaseHex(String bad) {
        assertThrows(IOException.class, () -> TrimJournal.decode("0".repeat(255) + bad));
        assertThrows(IOException.class, () -> TrimJournal.decode(bad + "0".repeat(255)));
    }

    @Test
    void decodeRejectsWrongLength() {
        assertThrows(IOException.class, () -> TrimJournal.decode("0".repeat(255)));
        assertThrows(IOException.class, () -> TrimJournal.decode("0".repeat(257)));
    }

    // ---- writing and reopening ----

    @Test
    void newJournalStartsWithTheHeader() throws IOException {
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(List.of(HEADER), journal.lines());
            assertEquals(JOB, journal.jobId());
            assertFalse(journal.jobDone());
            assertTrue(journal.unfinished().isEmpty());
            assertEquals(0, journal.finishedCount());
        }
    }

    @Test
    void reopeningKeepsTheState() throws IOException {
        RegionKey a = new RegionKey(0, 0, 0);
        RegionKey b = new RegionKey(0, -1, 5);
        RegionKey c = new RegionKey(1, 3, -3);
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(entry(set(1, 2)), journal.begin(a, set(1, 2), T));
            journal.finish(a);
            journal.begin(b, set(0, 1023), 0);
            journal.begin(c, set(), Long.MAX_VALUE);
        }
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertTrue(journal.contains(a));
            assertTrue(journal.contains(b));
            assertTrue(journal.contains(c));
            assertFalse(journal.contains(new RegionKey(2, 0, 0)));
            assertEquals(1, journal.finishedCount());
            Map<RegionKey, Entry> open = journal.unfinished();
            assertEquals(List.of(b, c), List.copyOf(open.keySet()));
            assertEquals(new Entry(set(0, 1023), 0), open.get(b));
            assertEquals(new Entry(set(), Long.MAX_VALUE), open.get(c));
            assertFalse(journal.jobDone());

            journal.finish(b);
            journal.finish(c);
            journal.finishJob();
            assertTrue(journal.jobDone());
        }
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertTrue(journal.jobDone());
            assertEquals(3, journal.finishedCount());
            assertTrue(journal.unfinished().isEmpty());
            assertEquals(List.of(
                    HEADER,
                    "REGION 0 0 0 " + T + " " + TrimJournal.encode(set(1, 2)),
                    "DONE 0 0 0",
                    "REGION 0 -1 5 0 " + TrimJournal.encode(set(0, 1023)),
                    "REGION 1 3 -3 " + Long.MAX_VALUE + " " + ZEROS,
                    "DONE 0 -1 5",
                    "DONE 1 3 -3",
                    "JOB DONE"), journal.lines());
        }
    }

    @Test
    void entriesAreCopies() throws IOException {
        RegionKey a = new RegionKey(0, 0, 0);
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            BitSet delete = set(4);
            Entry returned = journal.begin(a, delete, T);
            delete.set(5); // changing the caller's set afterwards doesn't change the journal
            returned.delete().set(6);
            journal.unfinished().get(a).delete().set(7);
            assertEquals(set(4), journal.unfinished().get(a).delete());
            assertEquals(T, journal.unfinished().get(a).savedUpTo());
            assertThrows(UnsupportedOperationException.class, () -> journal.unfinished().clear());
        }
    }

    @Test
    void unfinishedKeepsJournalOrder() throws IOException {
        List<RegionKey> keys = List.of(new RegionKey(0, 9, 9), new RegionKey(0, -5, 0), new RegionKey(0, 0, 1),
                new RegionKey(1, 0, 0), new RegionKey(0, 1, 1));
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            for (int i = 0; i < keys.size(); i++) {
                journal.begin(keys.get(i), set(i), T + i);
            }
            journal.finish(keys.get(2));
        }
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            Map<RegionKey, Entry> open = journal.unfinished();
            assertEquals(List.of(keys.get(0), keys.get(1), keys.get(3), keys.get(4)), List.copyOf(open.keySet()));
            assertEquals(new Entry(set(3), T + 3), open.get(keys.get(3)));
        }
    }

    @Test
    void misuseIsRejected() throws IOException {
        RegionKey a = new RegionKey(0, 0, 0);
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertThrows(IllegalStateException.class, () -> journal.finish(a));
            journal.begin(a, set(1), T);
            assertThrows(IllegalStateException.class, () -> journal.begin(a, set(2), T));
            BitSet tooBig = set(RegionFile.CHUNKS);
            assertThrows(IllegalArgumentException.class, () -> journal.begin(new RegionKey(0, 1, 0), tooBig, T));
            assertThrows(IllegalArgumentException.class, () -> journal.begin(new RegionKey(0, 1, 0), set(1), -1));
            assertFalse(journal.contains(new RegionKey(0, 1, 0)));
            journal.finish(a);
            journal.finish(a); // finishing twice only writes one DONE
            journal.finishJob();
            journal.finishJob();
            assertThrows(IllegalStateException.class, () -> journal.begin(new RegionKey(0, 2, 0), set(1), T));
            assertEquals(List.of(HEADER, line("0 0 0", set(1)), "DONE 0 0 0", "JOB DONE"), journal.lines());
        }
    }

    @Test
    void finishThatCanNotBeWrittenLeavesTheRegionOpen() throws IOException {
        RegionKey a = new RegionKey(0, 0, 0);
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            journal.begin(a, set(1), T);
            journal.finishJob(); // nothing can be appended any more
            assertThrows(IllegalStateException.class, () -> journal.finish(a));
            assertEquals(0, journal.finishedCount());
            assertTrue(journal.unfinished().containsKey(a));
        }
    }

    @Test
    void negativeWorldIndexIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RegionKey(-1, 0, 0));
        assertEquals("0 -4 7", new RegionKey(0, -4, 7).toString());
    }

    @Test
    void badJobIdIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> TrimJournal.open(file(), ""));
        assertThrows(IllegalArgumentException.class, () -> TrimJournal.open(file(), "a b"));
        assertThrows(NullPointerException.class, () -> TrimJournal.open(file(), null));
    }

    // ---- torn and broken files ----

    @Test
    void tornLastLineIsDroppedAndTheNextAppendIsClean() throws IOException {
        RegionKey a = new RegionKey(0, 0, 0);
        String good = HEADER + "\n" + region("0 0 0", set(7));
        writeJournal(good + "REGION 0 1 0 " + T + " 00f0");
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(good, Files.readString(file(), StandardCharsets.US_ASCII), "the torn line is cut off");
            assertEquals(Map.of(a, entry(set(7))), journal.unfinished());
            assertFalse(journal.contains(new RegionKey(0, 1, 0)));
            journal.begin(new RegionKey(0, 1, 0), set(9), T);
        }
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(List.of(HEADER, line("0 0 0", set(7)), line("0 1 0", set(9))), journal.lines());
            assertEquals(entry(set(9)), journal.unfinished().get(new RegionKey(0, 1, 0)));
        }
    }

    @Test
    void tornDoneLineLeavesTheRegionOpen() throws IOException {
        // DONE was being written when the server stopped: the region is finished again, which is harmless.
        writeJournal(HEADER + "\n" + region("0 0 0", set(1)) + "DONE 0 0 0");
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(Map.of(new RegionKey(0, 0, 0), entry(set(1))), journal.unfinished());
        }
    }

    @Test
    void tornHeaderStartsAFreshJournal() throws IOException {
        writeJournal("CHUNKDUST-JOUR");
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(List.of(HEADER), journal.lines());
        }
    }

    @Test
    void emptyFileStartsAFreshJournal() throws IOException {
        writeJournal("");
        try (TrimJournal journal = TrimJournal.open(file(), JOB)) {
            assertEquals(List.of(HEADER), journal.lines());
        }
    }

    private void assertBroken(String text) throws IOException {
        writeJournal(text);
        byte[] before = Files.readAllBytes(file());
        assertThrows(IOException.class, () -> TrimJournal.open(file(), JOB), text);
        assertEquals(new String(before, StandardCharsets.US_ASCII),
                Files.readString(file(), StandardCharsets.US_ASCII), "a rejected journal is not changed");
    }

    @Test
    void rejectedJournalKeepsItsTornLastLine() throws IOException {
        assertBroken("CHUNKDUST-JOURNAL 1 other-job\n" + region("0 0 0", set(1)) + "REGION 0 1 0 " + T + " 0f");
        assertBroken(HEADER + "\nHELLO\n" + "DONE 0 0");
    }

    @Test
    void brokenMiddleLineIsRejected() throws IOException {
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "REGION 0 1 0 " + T + " xyz\n" + "DONE 0 0 0\n");
    }

    @Test
    void oldRegionLineWithoutTimeIsRejected() throws IOException {
        assertBroken(HEADER + "\nREGION 0 0 0 " + TrimJournal.encode(set(1)) + "\n");
    }

    @Test
    void badTimesAreRejected() throws IOException {
        assertBroken(HEADER + "\n" + line("0 0 0", -1, set(1)) + "\n");
        assertBroken(HEADER + "\nREGION 0 0 0 soon " + TrimJournal.encode(set(1)) + "\n");
        assertBroken(HEADER + "\nREGION 0 0 0 99999999999999999999 " + TrimJournal.encode(set(1)) + "\n");
    }

    @Test
    void unknownLineIsRejected() throws IOException {
        assertBroken(HEADER + "\nHELLO\n");
    }

    @Test
    void blankLineInTheMiddleIsRejected() throws IOException {
        assertBroken(HEADER + "\n\n" + region("0 0 0", set(1)));
    }

    @Test
    void wrongMagicIsRejected() throws IOException {
        assertBroken("SOMETHING-ELSE 1 " + JOB + "\n");
    }

    @Test
    void wrongVersionIsRejected() throws IOException {
        assertBroken("CHUNKDUST-JOURNAL 2 " + JOB + "\n");
    }

    @Test
    void wrongJobIdIsRejected() throws IOException {
        assertBroken("CHUNKDUST-JOURNAL 1 other-job\n" + region("0 0 0", set(1)));
    }

    @Test
    void doneWithoutRegionIsRejected() throws IOException {
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "DONE 0 1 0\n");
    }

    @Test
    void duplicateRegionIsRejected() throws IOException {
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "DONE 0 0 0\n" + region("0 0 0", set(2)));
    }

    @Test
    void lineAfterJobDoneIsRejected() throws IOException {
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "DONE 0 0 0\nJOB DONE\n" + region("0 1 0", set(1)));
    }

    @Test
    void badNumbersAreRejected() throws IOException {
        assertBroken(HEADER + "\n" + region("x 0 0", set(1)));
        assertBroken(HEADER + "\n" + region("-1 0 0", set(1)));
        assertBroken(HEADER + "\n" + region("0 0", set(1)));
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "DONE 0 0\n");
        assertBroken(HEADER + "\n" + region("0 0 0", set(1)) + "DONE -1 0 0\n");
        assertBroken(HEADER + "\nJOB FINISHED\n");
        assertBroken(HEADER + "\nREGION 0 0 0 " + T + " " + "F".repeat(256) + "\n");
    }
}
