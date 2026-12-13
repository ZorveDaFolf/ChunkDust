package dev.zorve.chunkdust.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerPointsTest {

    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("99999999-2222-3333-4444-555555555555");
    private static final UUID STEVE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static PlayerPoints.Point point(UUID player, UUID world, int blockX, int blockZ) {
        return new PlayerPoints.Point(player,
                PlayerPoints.area(world, "w", blockX, blockZ, 1, player + " logout point"));
    }

    @Test
    void selectKeepsOnlyTheWantedWorldsAndCountsUnresolvedPoints() {
        PlayerPoints.Point steveHere = point(STEVE, WORLD, 0, 0);
        PlayerPoints.Point steveThere = point(STEVE, OTHER, 100, 100);
        PlayerPoints.Point steveLost = new PlayerPoints.Point(STEVE, null);
        PlayerPoints.Point alexHere = point(ALEX, WORLD, -40, 17);
        PlayerPoints.Point alexLost = new PlayerPoints.Point(ALEX, null);
        List<PlayerPoints.Point> points = List.of(steveHere, steveThere, steveLost, alexHere, alexLost);

        PlayerPoints.Selection all = PlayerPoints.select(points, Set.of(WORLD), Set.of());
        assertEquals(List.of(steveHere.area(), alexHere.area()), all.areas());
        assertEquals(2, all.unresolved(), "points in worlds that aren't loaded are counted, whatever the filter");

        // Alex is online now, so his saved points are replaced by live ones.
        PlayerPoints.Selection offline = PlayerPoints.select(points, Set.of(WORLD, OTHER), Set.of(ALEX));
        assertEquals(List.of(steveHere.area(), steveThere.area()), offline.areas());
        assertEquals(1, offline.unresolved());
    }

    @Test
    void areaIsAroundTheChunkOfTheBlock() {
        ChunkRect rect = PlayerPoints.area(WORLD, "world", -0.5, 31.9, 2, "Steve logout point");
        assertEquals(new ChunkRect(WORLD, "world", -3, -1, 1, 3, SourceSnapshot.PLAYERS, "Steve logout point"), rect);
    }

    @Test
    void unresolvedNotice() {
        assertNull(ProtectionService.unresolvedNotice(0));
        assertEquals("player points: 1 saved position is in a world that isn't loaded, so it protects nothing",
                ProtectionService.unresolvedNotice(1));
        String many = ProtectionService.unresolvedNotice(12);
        assertTrue(many.startsWith("player points: 12 saved positions are"), many);
        assertTrue(many.endsWith("they protect nothing"), many);
    }
}
