package dev.zorve.chunkdust.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TimeParserTest {

    @Test
    void isAFinalUtilityClass() throws Exception {
        assertTrue(Modifier.isFinal(TimeParser.class.getModifiers()));
        Constructor<?>[] constructors = TimeParser.class.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        assertTrue(Modifier.isPrivate(constructors[0].getModifiers()));
    }

    @Nested
    class ParseTicks {

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', textBlock = """
            6000t        | 6000
            0t           | 0
            1t           | 1
            30s          | 600
            1s           | 20
            5m           | 6000
            1m           | 1200
            1h           | 72000
            1d           | 1728000
            2d           | 3456000
            """)
        void singleUnits(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input));
        }

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', textBlock = """
            300   | 6000
            0     | 0
            1     | 20
            60    | 1200
            00010 | 200
            1.5   | 30
            0.05  | 1
            """)
        void plainNumberMeansSeconds(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input));
        }

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', textBlock = """
            5M     | 6000
            1H30M  | 108000
            30S    | 600
            6000T  | 6000
            1D     | 1728000
            1h30M  | 108000
            """)
        void unitsAreCaseInsensitive(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input));
        }

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', textBlock = """
            1h30m          | 108000
            2m30s          | 3000
            30s2m          | 3000
            1d1h1m1s1t     | 1801221
            1t1s1m1h1d     | 1801221
            1s10t          | 30
            10t1s          | 30
            1h15m          | 90000
            1d2m1s10t      | 1730430
            """)
        void combinations(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input));
        }

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, textBlock = """
            1m 30s|1800
            1h  30m|108000
              5m  |6000
            \t5m\t|6000
            1d 2h 3m 4s 5t|1875685
             300 |6000
            """)
        void whitespaceIsTrimmedAndAllowedBetweenParts(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input.replace("\\t", "\t")));
        }

        @ParameterizedTest(name = "\"{0}\" = {1} ticks")
        @CsvSource(delimiter = '|', textBlock = """
            1.5m     | 1800
            0.5s     | 10
            0.05s    | 1
            0.5m     | 600
            1.25h    | 90000
            0.5d     | 864000
            1.5m30s  | 2400
            1.0t     | 1
            2.50m    | 3000
            """)
        void decimalsThatGiveWholeTicks(String input, long expected) {
            assertEquals(expected, TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "0s", "0t", "0m", "0h", "0d", "0m0s", "0.0s", "  0  "})
        void zeroIsAllowed(String input) {
            assertEquals(0L, TimeParser.parseTicks(input));
        }

        @Test
        void largestValueFits() {
            assertEquals(Long.MAX_VALUE, TimeParser.parseTicks("9223372036854775807t"));
            assertEquals(Long.MAX_VALUE,
                TimeParser.parseTicks(TimeParser.formatCompact(Long.MAX_VALUE)));
        }

        @Test
        void nullThrows() {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(null));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "   ", "\t", "\n"})
        void missingInputThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"-1", "-5m", "-0", "1m-30s", " -300 "})
        void negativeThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"5x", "5w", "5y", "5ms", "5sec", "5min", "5mm", "5ss", "1h30x", "5é"})
        void unknownUnitThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @Test
        void unknownUnitMessageIsReadable() {
            IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks("5x"));
            assertEquals("Unknown time unit 'x' in '5x'. Use t, s, m, h or d.", error.getMessage());
        }

        @ParameterizedTest
        @ValueSource(strings = {"1m1m", "5s 5s", "1h30m1h", "1t2t", "1d1d", "1M1m"})
        void repeatedUnitThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "m5", "m", "s", "5 m s", "5 m", "1 30s", "30s 1", "5m 3", "5m,3s", "5m+3s",
            "+5", "+5m", "5..5m", "5.m", ".5m", "5m.", "1e3", "1e3s", "abc", "5 5",
            "5m_", "5m!", "1_000t", "1,5m", "0x10t", "٥s"
        })
        void junkThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"1.5t", "0.5t", "10.01t"})
        void fractionalTicksThrow(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"0.01s", "0.01", "0.001m", "1.03s", "0.00001h", "1s 0.01s"})
        void partialTicksThrow(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "9223372036854775808t",
            "9223372036854775807t 1s",
            "461168601842738791s",
            "99999999999999999999999999999d",
            "5337599558366d",
            "184467440737095517h",
            "9223372036854775807",
            "9223372036854775806t1s"
        })
        void overflowThrows(String input) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
        }

        @Test
        void justBelowOverflowStillParses() {
            assertEquals(Long.MAX_VALUE, TimeParser.parseTicks("9223372036854775787t 1s"));
            assertEquals(5337599558365L * TimeParser.TICKS_PER_DAY, TimeParser.parseTicks("5337599558365d"));
            assertEquals(461168601842738790L * 20L, TimeParser.parseTicks("461168601842738790s"));
        }

        @Test
        void errorMessagesAreShortAndUseNoDashes() {
            String[] bad = {"5x", "-5m", "1m1m", "5 m s", "0.01s", "1.5t", "", "99999999999999999999d", "m5"};
            for (String input : bad) {
                IllegalArgumentException error =
                    assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(input));
                String message = error.getMessage();
                assertFalse(message == null || message.isBlank(), "message for '" + input + "'");
                assertTrue(message.length() < 120, "message too long: " + message);
                assertFalse(message.contains("\u2014"), "em dash in: " + message);
            }
            IllegalArgumentException nullError =
                assertThrows(IllegalArgumentException.class, () -> TimeParser.parseTicks(null));
            assertFalse(nullError.getMessage().isBlank());
        }
    }

    @Nested
    class FormatHuman {

        @ParameterizedTest(name = "{0} ticks = \"{1}\"")
        @CsvSource(delimiter = '|', textBlock = """
            6000     | 5 minutes
            20       | 1 second
            1200     | 1 minute
            72000    | 1 hour
            90000    | 1 hour 15 minutes
            6020     | 5 minutes 1 second
            0        | 0 seconds
            10       | 10 ticks
            1        | 1 tick
            30       | 1 second 10 ticks
            1728000  | 1 day
            3456000  | 2 days
            1730430  | 1 day 2 minutes
            1801221  | 1 day 1 hour
            144000   | 2 hours
            40       | 2 seconds
            21       | 1 second 1 tick
            1220     | 1 minute 1 second
            1201     | 1 minute 1 tick
            72001    | 1 hour 1 tick
            1728001  | 1 day 1 tick
            1729200  | 1 day 1 minute
            73200    | 1 hour 1 minute
            3528000  | 2 days 1 hour
            9223372036854720000 | 5337599558365 days
            """)
        void describes(long ticks, String expected) {
            assertEquals(expected, TimeParser.formatHuman(ticks));
        }

        @Test
        void handlesLongMaxValue() {
            String text = TimeParser.formatHuman(Long.MAX_VALUE);
            assertTrue(text.startsWith((Long.MAX_VALUE / TimeParser.TICKS_PER_DAY) + " days "), text);
            assertEquals(4, text.split(" ").length, text);
        }

        @ParameterizedTest
        @ValueSource(longs = {-1L, -20L, Long.MIN_VALUE})
        void negativeThrows(long ticks) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.formatHuman(ticks));
        }
    }

    @Nested
    class FormatCompact {

        @ParameterizedTest(name = "{0} ticks = \"{1}\"")
        @CsvSource(delimiter = '|', textBlock = """
            6000     | 5m
            90000    | 1h15m
            30       | 1s10t
            0        | 0s
            1728000  | 1d
            1        | 1t
            20       | 1s
            1200     | 1m
            72000    | 1h
            1730430  | 1d2m1s10t
            1801221  | 1d1h1m1s1t
            6020     | 5m1s
            """)
        void formats(long ticks, String expected) {
            assertEquals(expected, TimeParser.formatCompact(ticks));
        }

        @ParameterizedTest
        @ValueSource(longs = {-1L, -6000L, Long.MIN_VALUE})
        void negativeThrows(long ticks) {
            assertThrows(IllegalArgumentException.class, () -> TimeParser.formatCompact(ticks));
        }

        @Test
        void roundTripsSmallValues() {
            LongStream.rangeClosed(0, 100_000).forEach(ticks ->
                assertEquals(ticks, TimeParser.parseTicks(TimeParser.formatCompact(ticks)),
                    () -> "round trip failed for " + ticks));
        }

        @Test
        void roundTripsUnitBoundaries() {
            long[] bases = {
                TimeParser.TICKS_PER_SECOND, TimeParser.TICKS_PER_MINUTE,
                TimeParser.TICKS_PER_HOUR, TimeParser.TICKS_PER_DAY
            };
            for (long base : bases) {
                for (long multiple = 1; multiple <= 1000; multiple++) {
                    for (long offset = -1; offset <= 1; offset++) {
                        long ticks = base * multiple + offset;
                        assertEquals(ticks, TimeParser.parseTicks(TimeParser.formatCompact(ticks)),
                            "round trip failed for " + ticks);
                    }
                }
            }
        }

        @Test
        void roundTripsRandomValues() {
            SplittableRandom random = new SplittableRandom(20261213L);
            for (int i = 0; i < 50_000; i++) {
                long ticks = random.nextLong(0, Long.MAX_VALUE);
                assertEquals(ticks, TimeParser.parseTicks(TimeParser.formatCompact(ticks)),
                    "round trip failed for " + ticks);
            }
        }

        @ParameterizedTest
        @ValueSource(longs = {
            Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE - 19, Long.MAX_VALUE - 20,
            Long.MAX_VALUE / 2, Long.MAX_VALUE / 20 * 20, Long.MAX_VALUE / 1728000 * 1728000,
            Integer.MAX_VALUE, (long) Integer.MAX_VALUE + 1
        })
        void roundTripsNearLongMaxValue(long ticks) {
            assertEquals(ticks, TimeParser.parseTicks(TimeParser.formatCompact(ticks)));
        }

        @Test
        void roundTripsThroughHumanFriendlyInput() {
            // Anything the parser accepts should survive parse, format, parse unchanged.
            String[] inputs = {"5m", "1h30m", "1.5m", "300", "6000t", "1m 30s", "0", "2d 3h"};
            for (String input : inputs) {
                long ticks = TimeParser.parseTicks(input);
                assertEquals(ticks, TimeParser.parseTicks(TimeParser.formatCompact(ticks)), input);
            }
        }
    }
}
