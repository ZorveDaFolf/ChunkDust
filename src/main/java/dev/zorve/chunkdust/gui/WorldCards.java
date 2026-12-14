package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.util.Format;
import dev.zorve.chunkdust.util.TimeParser;
import dev.zorve.chunkdust.world.DimensionFolder;
import dev.zorve.chunkdust.world.RegionFolderListing;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.World;

/**
 * The world cards of the scan wizard and the Worlds menu. Region file counts and sizes are read on an
 * async thread and cached for a short while; until they're known the card says so, and live menus pick
 * the numbers up on their next redraw.
 */
public final class WorldCards {

    private static final long STATS_TTL_MILLIS = 30_000L;

    private record Stats(int regionFiles, long bytes, long readAt) {
    }

    private final Gui gui;
    private final Map<UUID, Stats> stats = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> reading = new ConcurrentHashMap<>();

    WorldCards(Gui gui) {
        this.gui = gui;
    }

    /** Lore for a world card: dimension, region files, size on disk, threshold and protected areas. */
    public Lore lore(Menu menu, World world) {
        WorldSettings settings = gui.plugin().pluginConfig().world(world.getName());
        Lore lore = menu.lore()
                .value("dimension", menu.text("gui.worlds.dimension-" + dimension(world.getEnvironment())));
        Stats known = stats(world);
        if (known == null) {
            lore.value("region-files", menu.text("gui.worlds.reading"));
        } else {
            lore.value("region-files", known.regionFiles());
            lore.value("size-on-disk", Format.bytes(known.bytes()));
        }
        lore.value("threshold", TimeParser.formatHuman(settings.thresholdTicks()));
        Long areas = protectedAreas(world);
        lore.value("protected-areas", areas == null ? menu.text("gui.worlds.areas-unknown")
                : net.kyori.adventure.text.Component.text(Format.number(areas)));
        if (!settings.enabled()) {
            lore.warn("gui.worlds.disabled");
        }
        return lore;
    }

    /** The world's name in a card, green when picked. */
    public net.kyori.adventure.text.Component name(Menu menu, World world, boolean picked) {
        return menu.text(picked ? "gui.worlds.name-picked" : "gui.worlds.name",
                Placeholder.unparsed("world", world.getName()));
    }

    private static String dimension(World.Environment environment) {
        return switch (environment) {
            case NORMAL -> "overworld";
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "custom";
        };
    }

    /** Areas from the latest scan's protection snapshot in this world, or null before the first scan. */
    private Long protectedAreas(World world) {
        ProtectionSnapshot snapshot = gui.plugin().scanService().lastSnapshot();
        if (snapshot == null) {
            return null;
        }
        long count = 0;
        for (SourceSnapshot source : snapshot.sources()) {
            for (ChunkRect area : source.areas()) {
                if (area.inWorld(world.getUID(), world.getName())) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Cached disk numbers, or null while they're being read. Starts a read when they're missing or old. */
    private Stats stats(World world) {
        UUID id = world.getUID();
        Stats cached = stats.get(id);
        long now = System.currentTimeMillis();
        if ((cached == null || now - cached.readAt() > STATS_TTL_MILLIS) && reading.putIfAbsent(id, true) == null) {
            DimensionFolder folder = DimensionFolder.of(world);
            gui.tasks().async(() -> {
                try {
                    RegionFolderListing listing = RegionFolderListing.list(folder.regionDir());
                    stats.put(id, new Stats(listing.regionFiles().size(), listing.totalBytes(),
                            System.currentTimeMillis()));
                } catch (IOException | RuntimeException e) {
                    stats.put(id, new Stats(0, 0, System.currentTimeMillis()));
                } finally {
                    reading.remove(id);
                }
            });
        }
        return cached;
    }
}
