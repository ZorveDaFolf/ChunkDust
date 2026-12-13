package dev.zorve.chunkdust.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ChunkRectTest {

    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("66666666-7777-8888-9999-000000000000");

    @ParameterizedTest
    @CsvSource({
            "0, 0", "15, 0", "16, 1", "31, 1", "32, 2",
            "-1, -1", "-15, -1", "-16, -1", "-17, -2", "-32, -2", "-33, -3",
            "29999999, 1874999", "-30000000, -1875000"})
    void blockToChunkRoundsTowardNegativeInfinity(int block, int chunk) {
        ChunkRect rect = ChunkRect.ofBlocks(WORLD, "world", block, block, block, block, "test", null);
        assertEquals(chunk, rect.minChunkX());
        assertEquals(chunk, rect.maxChunkZ());
    }

    @Test
    void cornersAreInclusive() {
        // A claim from block 0 to block 16 touches chunk 1 with its last block column.
        ChunkRect rect = ChunkRect.ofBlocks(WORLD, "world", 0, 0, 16, 15, "test", null);
        assertEquals(0, rect.minChunkX());
        assertEquals(1, rect.maxChunkX());
        assertEquals(0, rect.maxChunkZ());
        assertTrue(rect.contains(1, 0));
        assertFalse(rect.contains(2, 0));
        assertFalse(rect.contains(1, 1));
        assertEquals(2, rect.chunkCount());
    }

    @Test
    void negativeClaimAcrossTheOrigin() {
        ChunkRect rect = ChunkRect.ofBlocks(WORLD, "world", -20, -1, 5, 40, "test", null);
        assertEquals(-2, rect.minChunkX());
        assertEquals(-1, rect.minChunkZ());
        assertEquals(0, rect.maxChunkX());
        assertEquals(2, rect.maxChunkZ());
        assertEquals(3 * 4, rect.chunkCount());
    }

    @Test
    void cornersInAnyOrder() {
        ChunkRect swapped = ChunkRect.ofBlocks(WORLD, "world", 100, -100, -100, 100, "test", "x");
        ChunkRect sorted = ChunkRect.ofBlocks(WORLD, "world", -100, -100, 100, 100, "test", "x");
        assertEquals(sorted, swapped);
        assertEquals(-7, swapped.minChunkX());
        assertEquals(6, swapped.maxChunkX());
    }

    @Test
    void padding() {
        ChunkRect rect = new ChunkRect(WORLD, "world", -1, 2, 3, 2, "test", null);
        assertSame(rect, rect.padded(0));
        assertSame(rect, rect.padded(-3));
        ChunkRect padded = rect.padded(2);
        assertEquals(-3, padded.minChunkX());
        assertEquals(0, padded.minChunkZ());
        assertEquals(5, padded.maxChunkX());
        assertEquals(4, padded.maxChunkZ());
        assertEquals(9 * 5, padded.chunkCount());
        assertTrue(padded.contains(-3, 0));
        assertFalse(padded.contains(-4, 0));
    }

    @Test
    void paddingDoesNotOverflow() {
        ChunkRect rect = new ChunkRect(WORLD, null, Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0, "test", null);
        ChunkRect padded = rect.padded(10);
        assertEquals(Integer.MIN_VALUE, padded.minChunkX());
        assertEquals(Integer.MAX_VALUE, padded.maxChunkX());
        assertEquals(-10, padded.minChunkZ());
    }

    @Test
    void around() {
        ChunkRect rect = ChunkRect.around(WORLD, "world", -5, 7, 2, "players", "Steve logout point");
        assertEquals(-7, rect.minChunkX());
        assertEquals(-3, rect.maxChunkX());
        assertEquals(5, rect.minChunkZ());
        assertEquals(9, rect.maxChunkZ());
        assertEquals(25, rect.chunkCount());
        assertEquals(1, ChunkRect.around(WORLD, "world", 0, 0, 0, "x", null).chunkCount());
        assertThrows(IllegalArgumentException.class, () -> ChunkRect.around(WORLD, "world", 0, 0, -1, "x", null));
    }

    @Test
    void worldMatching() {
        ChunkRect withId = new ChunkRect(WORLD, "world", 0, 0, 0, 0, "test", null);
        assertTrue(withId.inWorld(WORLD, "renamed"));
        assertFalse(withId.inWorld(OTHER, "world"), "a recreated world with the same name is another world");
        assertTrue(withId.inWorld(null, "world"));

        ChunkRect nameOnly = new ChunkRect(null, "world", 0, 0, 0, 0, "test", null);
        assertTrue(nameOnly.inWorld(OTHER, "world"));
        assertFalse(nameOnly.inWorld(WORLD, "world_nether"));
        assertTrue(nameOnly.inWorld(OTHER, "WORLD"), "names are compared ignoring case, like Bukkit does");

        assertThrows(IllegalArgumentException.class, () -> new ChunkRect(null, null, 0, 0, 0, 0, "test", null));
        assertThrows(NullPointerException.class, () -> new ChunkRect(WORLD, null, 0, 0, 0, 0, null, null));
    }

    @ParameterizedTest
    @CsvSource({
            "0.0, 0.0, 0, 0",
            "15.99, 15.99, 0, 0",
            "16.0, -0.01, 1, -1",
            "-0.5, -16.0, -1, -1",
            "-16.01, 100.7, -2, 6"})
    void playerPointUsesTheBlockThePlayerStandsIn(double x, double z, int chunkX, int chunkZ) {
        ChunkRect rect = PlayerPoints.area(WORLD, "world", x, z, 0, "Alex respawn point");
        assertEquals(chunkX, rect.minChunkX());
        assertEquals(chunkZ, rect.minChunkZ());
        assertEquals(SourceSnapshot.PLAYERS, rect.source());
        assertEquals(9, PlayerPoints.area(WORLD, "world", x, z, 1, null).chunkCount());
    }
}
