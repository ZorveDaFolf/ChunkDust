package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.region.ChunkData;
import java.util.Set;

/**
 * Decides whether a chunk is kept or deleted, in this order:
 * <ol>
 *   <li>unreadable data: keep (unless keep-unreadable-chunks is off)</li>
 *   <li>zones, spawn radius, keep radius, force-loaded, claims, player points (the protection index,
 *       see {@link ProtectionIndex#combine} for which one is reported when several apply)</li>
 *   <li>configured block entities: keep</li>
 *   <li>outside max-radius: delete</li>
 *   <li>unreadable with keep-unreadable-chunks off: delete</li>
 *   <li>not fully generated and delete-unfinished-chunks on: delete</li>
 *   <li>InhabitedTime below the threshold: delete</li>
 *   <li>otherwise keep</li>
 * </ol>
 * Protections are checked before anything that deletes, so a protected chunk is never deleted.
 */
public final class ChunkRules {

    /**
     * The verdict plus, for protections, what protected the chunk.
     *
     * @param source protection name used for counts, e.g. "GriefDefender" (null if not a protection)
     * @param detail the exact area, e.g. a claim owner or zone name (null if there's nothing to add)
     */
    public record Decision(Verdict verdict, String source, String detail) {
        public Decision(Verdict verdict, String source) {
            this(verdict, source, null);
        }
    }

    private static final Decision UNREADABLE_KEPT = new Decision(Verdict.KEEP_UNREADABLE, null);
    private static final Decision BLOCK_ENTITY = new Decision(Verdict.KEEP_BLOCK_ENTITY, null);
    private static final Decision OUTSIDE_MAX = new Decision(Verdict.DELETE_OUTSIDE_MAX_RADIUS, null);
    private static final Decision UNREADABLE_DELETED = new Decision(Verdict.DELETE_UNREADABLE, null);
    private static final Decision UNFINISHED = new Decision(Verdict.DELETE_UNFINISHED, null);
    private static final Decision BELOW = new Decision(Verdict.DELETE_BELOW_THRESHOLD, null);
    private static final Decision INHABITED = new Decision(Verdict.KEEP_INHABITED, null);

    private final WorldSettings settings;
    private final ProtectionIndex protections;
    private final Set<String> keepBlockEntityIds;
    private final int maxRadius;
    private final int maxCenterX;
    private final int maxCenterZ;

    /**
     * @param keepBlockEntityIds namespaced ids that keep a chunk, or an empty set to skip that check
     * @param spawnBlockX        world spawn, for circles centered on "spawn"
     */
    public ChunkRules(WorldSettings settings, ProtectionIndex protections, Set<String> keepBlockEntityIds,
                      int spawnBlockX, int spawnBlockZ) {
        this.settings = settings;
        this.protections = protections;
        this.keepBlockEntityIds = Set.copyOf(keepBlockEntityIds);
        this.maxRadius = settings.maxRadius().radius();
        this.maxCenterX = settings.maxRadius().resolveX(spawnBlockX);
        this.maxCenterZ = settings.maxRadius().resolveZ(spawnBlockZ);
    }

    /** Whether chunk reads need block entity ids for these rules. */
    public boolean needsBlockEntities() {
        return !keepBlockEntityIds.isEmpty();
    }

    /**
     * @param data the chunk's fields, or null if the chunk couldn't be read
     */
    public Decision decide(int chunkX, int chunkZ, ChunkData data) {
        if (data == null && settings.keepUnreadableChunks()) {
            return UNREADABLE_KEPT;
        }
        ProtectionIndex.Match match = protections.find(chunkX, chunkZ);
        if (match != null) {
            return new Decision(match.verdict(), match.source(), match.detail());
        }
        if (data != null && !keepBlockEntityIds.isEmpty()) {
            for (String id : data.blockEntityIds()) {
                if (keepBlockEntityIds.contains(id)) {
                    return BLOCK_ENTITY;
                }
            }
        }
        if (maxRadius > 0 && !ChunkGeometry.touchesCircle(chunkX, chunkZ, maxCenterX, maxCenterZ, maxRadius)) {
            return OUTSIDE_MAX;
        }
        if (data == null) {
            return UNREADABLE_DELETED;
        }
        if (settings.deleteUnfinishedChunks() && !data.isFullyGenerated()) {
            return UNFINISHED;
        }
        if (data.inhabitedTime() < settings.thresholdTicks()) {
            return BELOW;
        }
        return INHABITED;
    }
}
