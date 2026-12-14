package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.protection.ProviderSpec;
import dev.zorve.chunkdust.scan.Verdict;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.World;

/** Which item stands for what, so the same thing looks the same in every menu. */
public final class Icons {

    private Icons() {
    }

    /** World cards: overworld, nether, end, anything else. */
    public static Material world(World.Environment environment) {
        if (environment == null) {
            return Material.LODESTONE;
        }
        return switch (environment) {
            case NORMAL -> Material.MOSS_BLOCK;
            case NETHER -> Material.CRIMSON_NYLIUM;
            case THE_END -> Material.END_STONE;
            default -> Material.LODESTONE;
        };
    }

    /** A world card from a report, where the environment is stored as text. */
    public static Material world(String environment) {
        if (environment == null) {
            return Material.LODESTONE;
        }
        try {
            return world(World.Environment.valueOf(environment));
        } catch (IllegalArgumentException e) {
            return Material.LODESTONE;
        }
    }

    /** A claim plugin. */
    public static Material provider(String id) {
        return switch (id) {
            case "griefdefender" -> Material.GOLDEN_SHOVEL;
            case "griefprevention" -> Material.IRON_SHOVEL;
            case "worldguard" -> Material.WOODEN_AXE;
            case "lands" -> Material.GRASS_BLOCK;
            case "towny" -> Material.BELL;
            case "huskclaims" -> Material.STONE_SHOVEL;
            case "residence" -> Material.BRICKS;
            case "plotsquared" -> Material.OAK_FENCE;
            default -> Material.SHIELD;
        };
    }

    /**
     * What kept chunks in a report: a protection source as it's named in reports ("GriefDefender",
     * "zone spawn", "spawn radius", ...).
     */
    public static Material keptBy(String source) {
        String lower = source.toLowerCase(Locale.ROOT);
        for (ProviderSpec spec : ProviderSpec.KNOWN) {
            if (spec.name().equalsIgnoreCase(source)) {
                return provider(spec.id());
            }
        }
        if (lower.equals("zone") || lower.startsWith("zone ")) {
            return Material.SHIELD;
        }
        return switch (lower) {
            case "spawn radius" -> Material.RED_BED;
            case "keep radius" -> Material.TARGET;
            case "force-loaded" -> Material.BEACON;
            case "player points" -> Material.PLAYER_HEAD;
            default -> Material.SHIELD;
        };
    }

    /** Keep reasons that aren't a protection source. */
    public static Material verdict(Verdict verdict) {
        return switch (verdict) {
            case KEEP_INHABITED -> Material.CLOCK;
            case KEEP_UNREADABLE, DELETE_UNREADABLE -> Material.STRUCTURE_VOID;
            case KEEP_BLOCK_ENTITY -> Material.CHEST;
            case KEEP_MANUAL_ZONE -> Material.SHIELD;
            case KEEP_SPAWN_RADIUS -> Material.RED_BED;
            case KEEP_KEEP_RADIUS -> Material.TARGET;
            case KEEP_FORCE_LOADED -> Material.BEACON;
            case KEEP_CLAIM -> Material.GOLDEN_SHOVEL;
            case KEEP_PLAYER_POINT -> Material.PLAYER_HEAD;
            case DELETE_OUTSIDE_MAX_RADIUS -> Material.BARRIER;
            case DELETE_UNFINISHED -> Material.SCAFFOLDING;
            case DELETE_BELOW_THRESHOLD -> Material.DEAD_BUSH;
        };
    }
}
