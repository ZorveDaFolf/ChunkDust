package dev.zorve.chunkdust.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.scan.ChunkRules;
import dev.zorve.chunkdust.scan.ProtectionIndex;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.region.ChunkData;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class RadiusSettingTest {

    @ParameterizedTest
    @ValueSource(strings = {"spawn", "SPAWN", " Spawn ", ""})
    void spawnCenter(String text) {
        RadiusSetting r = RadiusSetting.parseCenter(100, text);
        assertTrue(r.centerAtSpawn());
        assertEquals(40, r.resolveX(40));
        assertEquals(-7, r.resolveZ(-7));
        assertEquals("spawn", r.centerText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"100, -250", "100,-250", "100 -250", " 100 ,  -250 "})
    void fixedCenter(String text) {
        RadiusSetting r = RadiusSetting.parseCenter(5, text);
        assertFalse(r.centerAtSpawn());
        assertEquals(100, r.resolveX(9999));
        assertEquals(-250, r.resolveZ(9999));
        assertEquals("100, -250", r.centerText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"100", "1, 2, 3", "a, b", "spawnn", "1.5, 2"})
    void badCenter(String text) {
        assertThrows(IllegalArgumentException.class, () -> RadiusSetting.parseCenter(5, text));
    }

    @Test
    void offWhenRadiusIsZero() {
        assertFalse(RadiusSetting.OFF.enabled());
        assertTrue(new RadiusSetting(1, true, 0, 0).enabled());
    }

    @Test
    void maxRadiusUsesSpawnCenter() {
        // 100 block circle around spawn at x=10000: a chunk near spawn is kept, one at 0,0 is deleted.
        WorldSettings settings = new WorldSettings(true, 0L, false, true, 0,
                RadiusSetting.OFF, new RadiusSetting(100, true, 0, 0));
        ChunkRules rules = new ChunkRules(settings, ProtectionIndex.NONE, Set.of(), 10_000, 0);
        assertEquals(Verdict.KEEP_INHABITED, rules.decide(10_000 >> 4, 0, chunk(10_000 >> 4, 0)).verdict());
        assertEquals(Verdict.DELETE_OUTSIDE_MAX_RADIUS, rules.decide(0, 0, chunk(0, 0)).verdict());
    }

    @Test
    void maxRadiusUsesFixedCenter() {
        WorldSettings settings = new WorldSettings(true, 0L, false, true, 0,
                RadiusSetting.OFF, new RadiusSetting(100, false, -5000, 5000));
        ChunkRules rules = new ChunkRules(settings, ProtectionIndex.NONE, Set.of(), 0, 0);
        assertEquals(Verdict.KEEP_INHABITED, rules.decide(-5000 >> 4, 5000 >> 4, chunk(-5000 >> 4, 5000 >> 4)).verdict());
        assertEquals(Verdict.DELETE_OUTSIDE_MAX_RADIUS, rules.decide(0, 0, chunk(0, 0)).verdict());
    }

    private static ChunkData chunk(int x, int z) {
        return new ChunkData(4671, true, x, z, true, 1_000_000L, "minecraft:full", false, List.of());
    }
}
