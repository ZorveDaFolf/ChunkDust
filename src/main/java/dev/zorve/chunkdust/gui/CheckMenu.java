package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.CheckCommand;
import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.protection.ProviderSpec;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.scan.ChunkRules;
import dev.zorve.chunkdust.util.TimeParser;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * {@code ChunkDust > Check}: what a scan would do with the chunk the player stands in, and every
 * protection that covers it.
 * <pre>
 * = = = = = = = = =    accent strip
 * . C T . V P P P P    chunk, InhabitedTime, verdict, protections (the last slot says "and N more")
 * &lt; . R . X . A . .    Back, Refresh, Close, Protect this chunk
 * </pre>
 * Players can't walk around with a menu open, so it isn't live: it checks when it opens and on Refresh.
 */
public final class CheckMenu extends Menu {

    private static final int CHUNK_SLOT = 10;
    private static final int TIME_SLOT = 11;
    private static final int VERDICT_SLOT = 13;
    private static final int[] COVER_SLOTS = {14, 15, 16, 17};

    private final Runnable back;
    private CheckCommand.Result result;
    private Throwable error;
    private boolean checking;
    /** Bumped on every check, so a slow old answer can't overwrite a newer one. */
    private int generation;

    public CheckMenu(Gui gui, Player player, Runnable back) {
        super(gui, player);
        this.back = back;
    }

    @Override
    protected int rows() {
        return 3;
    }

    @Override
    protected Component title() {
        return gui.crumbs("check");
    }

    private void reopen() {
        new CheckMenu(gui, player, back).open();
    }

    @Override
    protected void draw() {
        if (!checking && result == null && error == null) {
            startCheck();
        }
        accent(Material.WHITE_STAINED_GLASS_PANE);
        bottom(back);

        button(bottomRow() + 2, Items.of(Material.RECOVERY_COMPASS).name(text("gui.check.refresh"))
                .lore(lore().desc("gui.check.refresh-desc").hint("refresh")).build(), () -> {
                    if (checking) {
                        gui.deny(player);
                        return;
                    }
                    startCheck();
                    redraw();
                });

        Lore protectLore = lore().desc("gui.check.protect-desc");
        if (result != null) {
            protectLore.hint("open");
        }
        guarded(bottomRow() + 6, DustCommand.PERM_PROTECT_ADD,
                Items.of(Material.BLUE_BANNER).name(text("gui.check.protect")).lore(protectLore).build(),
                this::protect);

        if (checking) {
            set(VERDICT_SLOT, Items.of(Material.YELLOW_CONCRETE).name(text("gui.check.checking"))
                    .lore(lore().desc("gui.check.checking-desc")).build());
            return;
        }
        if (error != null) {
            drawError();
            return;
        }
        drawChunk();
        drawVerdict();
        drawCovers();
    }

    /** Checks the chunk the player stands in right now. */
    private void startCheck() {
        int id = ++generation;
        checking = true;
        gui.commands().check().run(player, done -> {
            if (id != generation) {
                return;
            }
            checking = false;
            result = done;
            error = null;
            if (isOpen()) {
                redraw();
            }
        }, failed -> {
            if (id != generation) {
                return;
            }
            checking = false;
            result = null;
            error = failed;
            if (isOpen()) {
                redraw();
            }
        });
    }

    private void protect() {
        if (result == null) {
            gui.deny(player);
            return;
        }
        World world = Bukkit.getWorld(result.worldId());
        if (world == null) {
            gui.deny(player);
            return;
        }
        // Back returns to this check; after adding, a fresh check shows the new zone.
        new ZoneAddMenu(gui, player, world, result.chunkX(), result.chunkZ(), 0, this::reopen, this::reopen).open();
    }

    private void drawError() {
        Lore lore = lore();
        if (error instanceof ProtectionException protection) {
            lore.desc("gui.check.error-protection-desc");
            for (String problem : protection.problems()) {
                lore.warnText(problem);
            }
        } else {
            lore.desc("gui.check.error-desc");
        }
        lore.hint("refresh");
        set(VERDICT_SLOT, Items.of(Material.BARRIER).name(text("gui.check.error")).lore(lore).build());
    }

    private void drawChunk() {
        CheckCommand.Result r = result;
        set(CHUNK_SLOT, Items.of(Icons.world(r.environment()))
                .name(text("gui.check.chunk", Placeholder.unparsed("x", String.valueOf(r.chunkX())),
                        Placeholder.unparsed("z", String.valueOf(r.chunkZ()))))
                .lore(lore().desc("gui.check.chunk-desc")
                        .value("world", r.worldName())
                        .value("chunk", r.chunkX() + ", " + r.chunkZ())
                        .value("region-file", r.regionFile()))
                .build());

        long threshold = r.settings().thresholdTicks();
        Lore time = lore().desc("gui.check.time-desc")
                .value("inhabited-time", ticks(r.inhabitedTime()))
                .value("threshold", ticks(threshold));
        time.line(r.inhabitedTime() < threshold ? "gui.check.time-below" : "gui.check.time-above");
        set(TIME_SLOT, Items.of(Material.CLOCK).name(text("gui.check.time")).lore(time).build());
    }

    private Component ticks(long ticks) {
        return text("gui.check.ticks-value",
                Placeholder.unparsed("time", TimeParser.formatHuman(ticks)),
                Placeholder.unparsed("ticks", String.valueOf(ticks)));
    }

    private void drawVerdict() {
        CheckCommand.Result r = result;
        ChunkRules.Decision decision = r.decision();
        boolean delete = decision.verdict().delete();
        Component reason = Component.text(gui.plugin().messages().raw("verdict." + decision.verdict().name()));
        Lore lore = lore().desc(delete ? "gui.check.delete-desc" : "gui.check.keep-desc")
                .value("reason", reason);
        if (decision.source() != null) {
            String source = decision.source();
            if (decision.detail() != null && !source.endsWith(decision.detail())) {
                source = source + " (" + decision.detail() + ")";
            }
            lore.value("protected-by", source);
        }
        if (!r.settings().enabled()) {
            lore.warn("gui.check.world-disabled");
        }
        for (String warning : r.warnings()) {
            lore.warnText(warning);
        }
        if (gui.plugin().pluginConfig().blockEntitiesEnabled()) {
            lore.line("gui.check.block-entities-note");
        }
        set(VERDICT_SLOT, Items.of(delete ? Material.RED_CONCRETE : Material.LIME_CONCRETE)
                .name(text(delete ? "gui.check.delete" : "gui.check.keep"))
                .lore(lore).build());
    }

    private void drawCovers() {
        List<CheckCommand.Cover> covers = result.covers();
        if (covers.isEmpty()) {
            set(COVER_SLOTS[1], Items.of(Material.GRAY_DYE).name(text("gui.check.unprotected"))
                    .lore(lore().desc("gui.check.unprotected-desc")).build());
            return;
        }
        boolean overflow = covers.size() > COVER_SLOTS.length;
        int shown = overflow ? COVER_SLOTS.length - 1 : covers.size();
        for (int i = 0; i < shown; i++) {
            set(COVER_SLOTS[i], coverItem(covers.get(i)));
        }
        if (overflow) {
            Lore lore = lore().desc("gui.check.more-desc");
            List<CheckCommand.Cover> rest = covers.subList(shown, covers.size());
            int listed = Math.min(rest.size(), 10);
            for (int i = 0; i < listed; i++) {
                lore.line("gui.check.more-entry", Placeholder.component("source", describe(rest.get(i))));
            }
            if (rest.size() > listed) {
                lore.line("gui.check.more-others",
                        Placeholder.unparsed("count", String.valueOf(rest.size() - listed)));
            }
            set(COVER_SLOTS[COVER_SLOTS.length - 1], Items.of(Material.BOOK).amount(rest.size())
                    .name(text("gui.check.more", Placeholder.unparsed("count", String.valueOf(rest.size()))))
                    .lore(lore).build());
        }
    }

    private ItemStack coverItem(CheckCommand.Cover cover) {
        Lore lore = lore().desc(coverDesc(cover));
        if (cover.circle()) {
            lore.value("center", cover.centerX() + ", " + cover.centerZ())
                    .value("radius", text("gui.check.blocks-value",
                            Placeholder.unparsed("value", String.valueOf(cover.radius()))));
        } else {
            ChunkRect area = cover.area();
            if (cover.label() != null) {
                lore.value("area", cover.label());
            }
            lore.value("corners", ZoneAddMenu.cornersText(text(), area.minChunkX(), area.minChunkZ(),
                    area.maxChunkX(), area.maxChunkZ()));
            if (cover.padding() > 0) {
                lore.value("padding", text("gui.check.chunks-value",
                        Placeholder.unparsed("value", String.valueOf(cover.padding()))));
            }
            if (cover.paddingOnly()) {
                lore.line("gui.check.padding-only");
            }
        }
        return Items.of(coverIcon(cover)).name(text("gui.check.cover-name",
                Placeholder.component("source", coverName(cover)))).lore(lore).build();
    }

    private static Material coverIcon(CheckCommand.Cover cover) {
        for (ProviderSpec spec : ProviderSpec.KNOWN) {
            if (spec.id().equals(cover.sourceId())) {
                return Icons.provider(spec.id());
            }
        }
        return Icons.verdict(cover.verdict());
    }

    private static String coverDesc(CheckCommand.Cover cover) {
        return switch (cover.sourceId()) {
            case CheckCommand.Cover.SPAWN_RADIUS -> "gui.check.cover-spawn-desc";
            case CheckCommand.Cover.KEEP_RADIUS -> "gui.check.cover-keep-desc";
            case SourceSnapshot.ZONES -> "gui.check.cover-zone-desc";
            case SourceSnapshot.FORCE_LOADED -> "gui.check.cover-force-loaded-desc";
            case SourceSnapshot.PLAYERS -> "gui.check.cover-player-desc";
            default -> "gui.check.cover-claim-desc";
        };
    }

    /** What covers the chunk: a zone by its name, a claim plugin by its name, built-ins in words. */
    private Component coverName(CheckCommand.Cover cover) {
        return switch (cover.sourceId()) {
            case SourceSnapshot.ZONES -> text("gui.check.name-zone",
                    Placeholder.unparsed("name", cover.label() == null ? "?" : cover.label()));
            case CheckCommand.Cover.SPAWN_RADIUS -> text("gui.check.name-spawn");
            case CheckCommand.Cover.KEEP_RADIUS -> text("gui.check.name-keep");
            case SourceSnapshot.FORCE_LOADED -> text("gui.check.name-force-loaded");
            case SourceSnapshot.PLAYERS -> text("gui.check.name-player");
            default -> Component.text(cover.source());
        };
    }

    /** One line for the "and N more" item. */
    private Component describe(CheckCommand.Cover cover) {
        Component name = coverName(cover);
        if (cover.label() != null && !SourceSnapshot.ZONES.equals(cover.sourceId())) {
            return text("gui.check.name-with-label", Placeholder.component("name", name),
                    Placeholder.unparsed("label", cover.label()));
        }
        return name;
    }
}
