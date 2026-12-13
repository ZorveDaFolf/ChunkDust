package dev.zorve.chunkdust.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.region.ChunkData;
import dev.zorve.chunkdust.world.DimensionFolder;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

/** The rule order from the dev notes, with protections coming from a snapshot. */
class ChunkRulesProtectionTest {

    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final long THRESHOLD = 6000;

    /**
     * Layout (chunk coordinates), spawn at block 0,0 with a 32 block spawn radius (chunks -2..1):
     * <ul>
     *   <li>zone "base": chunks 100..101, 100..101</li>
     *   <li>GriefDefender claim, padding 1: blocks 1600..1631 = chunks 100..101, so 99..102 with padding</li>
     *   <li>WorldGuard region, padding 0: chunks 0..0 (inside the spawn radius)</li>
     *   <li>force-loaded: chunk 1,1 (also inside spawn radius) and chunk 200,200</li>
     *   <li>player point, radius 1: around chunk -50, -50</li>
     * </ul>
     */
    private static ProtectionSnapshot snapshot() {
        return new ProtectionSnapshot(Instant.EPOCH, List.of(
                new SourceSnapshot("griefdefender", "GriefDefender", Verdict.KEEP_CLAIM, 1, false, List.of(
                        ChunkRect.ofBlocks(WORLD, "world", 1600, 1600, 1631, 1631, "griefdefender", "Steve's claim"))),
                new SourceSnapshot("worldguard", "WorldGuard", Verdict.KEEP_CLAIM, 0, false, List.of(
                        new ChunkRect(WORLD, "world", 0, 0, 0, 0, "worldguard", "region spawn"))),
                new SourceSnapshot(SourceSnapshot.PLAYERS, "player points", Verdict.KEEP_PLAYER_POINT, 0, false,
                        List.of(ChunkRect.around(WORLD, "world", -50, -50, 1, SourceSnapshot.PLAYERS,
                                "Alex logout point"))),
                new SourceSnapshot(SourceSnapshot.FORCE_LOADED, "force-loaded", Verdict.KEEP_FORCE_LOADED, 0, false,
                        List.of(new ChunkRect(WORLD, "world", 1, 1, 1, 1, SourceSnapshot.FORCE_LOADED, null),
                                new ChunkRect(WORLD, "world", 200, 200, 200, 200, SourceSnapshot.FORCE_LOADED, null))),
                new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true, List.of(
                        new ChunkRect(WORLD, "world", 100, 100, 101, 101, SourceSnapshot.ZONES, "base")))));
    }

    private static ChunkRules rules(boolean keepUnreadable, int maxRadius, Set<String> blockEntities) {
        WorldSettings settings = new WorldSettings(true, THRESHOLD, true, keepUnreadable, 32,
                RadiusSetting.OFF, new RadiusSetting(maxRadius, true, 0, 0));
        WorldTarget.Capture capture = new WorldTarget.Capture("world", WORLD, World.Environment.NORMAL,
                new DimensionFolder(Path.of("world")), settings, 0, 0);
        return capture.withProtections(snapshot(), blockEntities).rules();
    }

    private static ChunkRules rules() {
        return rules(true, 0, Set.of());
    }

    /** A fully generated chunk with (almost) no InhabitedTime: deleted unless something keeps it. */
    private static ChunkData unused(int x, int z) {
        return new ChunkData(4671, true, x, z, true, 5, "minecraft:full", false, List.of("minecraft:chest"));
    }

    @Test
    void claimsKeepUnusedChunksIncludingPadding() {
        ChunkRules rules = rules();
        ChunkRules.Decision inside = rules.decide(102, 99, unused(102, 99));
        assertEquals(Verdict.KEEP_CLAIM, inside.verdict());
        assertEquals("GriefDefender", inside.source());
        assertEquals("Steve's claim", inside.detail());
        assertEquals(Verdict.DELETE_BELOW_THRESHOLD, rules.decide(103, 99, unused(103, 99)).verdict());
    }

    @Test
    void zoneBeatsClaimWhereTheyOverlap() {
        ChunkRules.Decision decision = rules().decide(100, 100, unused(100, 100));
        assertEquals(Verdict.KEEP_MANUAL_ZONE, decision.verdict());
        assertEquals("zone base", decision.source());
    }

    @Test
    void spawnRadiusBeatsForceLoadedAndClaims() {
        ChunkRules rules = rules();
        assertEquals(Verdict.KEEP_SPAWN_RADIUS, rules.decide(0, 0, unused(0, 0)).verdict(), "WorldGuard region too");
        assertEquals(Verdict.KEEP_SPAWN_RADIUS, rules.decide(1, 1, unused(1, 1)).verdict(), "force-loaded too");
        ChunkRules.Decision forced = rules.decide(200, 200, unused(200, 200));
        assertEquals(Verdict.KEEP_FORCE_LOADED, forced.verdict());
        assertEquals("force-loaded", forced.source());
        assertNull(forced.detail());
    }

    @Test
    void playerPointsKeepTheirRadius() {
        ChunkRules rules = rules();
        ChunkRules.Decision point = rules.decide(-49, -51, unused(-49, -51));
        assertEquals(Verdict.KEEP_PLAYER_POINT, point.verdict());
        assertEquals("player points", point.source());
        assertEquals("Alex logout point", point.detail());
        assertEquals(Verdict.DELETE_BELOW_THRESHOLD, rules.decide(-48, -50, unused(-48, -50)).verdict());
    }

    @Test
    void unreadableChunksAreKeptBeforeProtectionsAreLookedAt() {
        assertEquals(Verdict.KEEP_UNREADABLE, rules().decide(100, 100, null).verdict());
        // With keep-unreadable-chunks off, a protection still keeps the unreadable chunk...
        assertEquals(Verdict.KEEP_CLAIM, rules(false, 0, Set.of()).decide(99, 99, null).verdict());
        // ...and an unprotected unreadable chunk is deleted.
        assertEquals(Verdict.DELETE_UNREADABLE, rules(false, 0, Set.of()).decide(500, 500, null).verdict());
    }

    @Test
    void protectionsWinOverMaxRadius() {
        // Max radius 64 blocks around spawn: the claim far outside is still kept.
        ChunkRules rules = rules(true, 64, Set.of());
        assertEquals(Verdict.KEEP_CLAIM, rules.decide(99, 99, unused(99, 99)).verdict());
        assertEquals(Verdict.KEEP_PLAYER_POINT, rules.decide(-50, -50, unused(-50, -50)).verdict());
        assertEquals(Verdict.DELETE_OUTSIDE_MAX_RADIUS, rules.decide(300, 300, unused(300, 300)).verdict());
    }

    @Test
    void protectionsComeBeforeBlockEntities() {
        ChunkRules rules = rules(true, 0, Set.of("minecraft:chest"));
        assertEquals(Verdict.KEEP_CLAIM, rules.decide(99, 99, unused(99, 99)).verdict());
        assertEquals(Verdict.KEEP_BLOCK_ENTITY, rules.decide(400, 400, unused(400, 400)).verdict());
    }

    @Test
    void otherWorldsAreNotProtected() {
        WorldSettings settings = new WorldSettings(true, THRESHOLD, true, true, 0, RadiusSetting.OFF, RadiusSetting.OFF);
        WorldTarget.Capture nether = new WorldTarget.Capture("world_nether", UUID.randomUUID(),
                World.Environment.NETHER, new DimensionFolder(Path.of("world_nether")), settings, 0, 0);
        ChunkRules rules = nether.withProtections(snapshot(), Set.of()).rules();
        assertEquals(Verdict.DELETE_BELOW_THRESHOLD, rules.decide(100, 100, unused(100, 100)).verdict());
    }

    @Test
    void combinePicksTheEarliestVerdict() {
        ProtectionIndex claims = (x, z) -> new ProtectionIndex.Match(Verdict.KEEP_CLAIM, "Claims");
        ProtectionIndex spawn = (x, z) -> x == 0 ? new ProtectionIndex.Match(Verdict.KEEP_SPAWN_RADIUS, "spawn") : null;
        ProtectionIndex both = ProtectionIndex.combine(claims, spawn);
        assertEquals("spawn", both.find(0, 0).source());
        assertEquals("Claims", both.find(1, 0).source());
        assertNull(ProtectionIndex.combine(ProtectionIndex.NONE).find(0, 0));
    }
}
