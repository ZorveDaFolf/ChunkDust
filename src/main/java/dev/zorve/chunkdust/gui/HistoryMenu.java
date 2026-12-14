package dev.zorve.chunkdust.gui;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.scan.ScanResult;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * {@code ChunkDust > History}: every saved report, newest first, 36 per page. Scans show as a filled map,
 * trims that ran at startup as a written book. Only the reports on the current page are read, and each
 * one only once (saved reports never change).
 *
 * <p>Left-click opens the report, right-click exports it. Per-chunk details only exist for the latest scan
 * since the last restart, so only that one can be exported.
 */
public final class HistoryMenu extends Menu {

    private static final int FIRST_SLOT = 9;
    private static final int PER_PAGE = 36;

    /** A report as it was read: the JSON, or why it couldn't be read. */
    private record Loaded(JsonObject json, String error) {
    }

    private final Runnable back;
    private final Map<String, Loaded> cache = new HashMap<>();

    public HistoryMenu(Gui gui, Player player, Runnable back) {
        super(gui, player);
        this.back = back;
    }

    @Override
    protected int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.crumbs("history");
    }

    @Override
    protected void draw() {
        accent(Material.PURPLE_STAINED_GLASS_PANE);
        bottom(back);
        List<String> ids;
        try {
            ids = gui.plugin().reportStore().listIds();
        } catch (IOException | RuntimeException e) {
            gui.plugin().getLogger().log(Level.WARNING, "Couldn't list the reports", e);
            set(22, Items.of(Material.BARRIER).name(text("gui.history.list-failed"))
                    .lore(lore().warnText(String.valueOf(e.getMessage()))).build());
            return;
        }
        if (ids.isEmpty()) {
            set(22, Items.of(Material.MAP).name(text("gui.history.empty"))
                    .lore(lore().desc("gui.history.empty-desc")).build());
            return;
        }
        cache.keySet().retainAll(ids);
        ScanResult last = gui.plugin().scanService().lastResult();
        String exportable = last == null ? null : last.id();
        ReportView view = new ReportView(gui.text(), gui.plugin().pluginConfig().timezone());
        List<String> shown = paged(ids, PER_PAGE);
        for (int i = 0; i < shown.size(); i++) {
            drawEntry(FIRST_SLOT + i, shown.get(i), view, exportable);
        }
    }

    private void drawEntry(int slot, String id, ReportView view, String exportable) {
        Loaded loaded = cache.computeIfAbsent(id, this::load);
        if (loaded.json() != null) {
            try {
                boolean trim = ReportView.isTrim(loaded.json());
                boolean canExport = !trim && id.equals(exportable);
                boolean exportPermission = player.hasPermission(DustCommand.PERM_REPORT_EXPORT);
                ItemStack item = view.summary(loaded.json(), lore -> {
                    if (!trim) {
                        if (!canExport) {
                            lore.warn("gui.report.export-unavailable");
                        } else if (!exportPermission) {
                            lore.warn("gui.common.need-permission",
                                    Placeholder.unparsed("permission", DustCommand.PERM_REPORT_EXPORT));
                        }
                    }
                    lore.hint("open");
                    if (canExport && exportPermission) {
                        lore.hint("history-export");
                    }
                });
                button(slot, item, click -> {
                    if (click.right()) {
                        if (canExport && exportPermission) {
                            gui.click(player);
                            gui.commands().scans().export(player, id, null);
                        } else {
                            gui.deny(player);
                        }
                        return;
                    }
                    if (click.left()) {
                        gui.click(player);
                        new ReportMenu(gui, player, id, this::open).open();
                    }
                });
                return;
            } catch (RuntimeException e) {
                // A report with unexpected contents: show it as broken below instead of breaking the menu.
                gui.plugin().getLogger().log(Level.WARNING, "Couldn't show report " + id, e);
                loaded = new Loaded(null, String.valueOf(e.getMessage()));
                cache.put(id, loaded);
            }
        }
        Lore lore = lore().desc("gui.history.broken-desc");
        if (loaded.error() != null) {
            lore.warnText(loaded.error());
        }
        button(slot, Items.of(Material.BARRIER).name(text("gui.history.broken", Placeholder.unparsed("id", id)))
                .lore(lore).build(), click -> gui.deny(player));
    }

    private Loaded load(String id) {
        try {
            JsonObject json = gui.plugin().reportStore().load(id).orElse(null);
            return json != null ? new Loaded(json, null) : new Loaded(null, null);
        } catch (IOException | RuntimeException e) {
            gui.plugin().getLogger().log(Level.WARNING, "Couldn't read report " + id, e);
            return new Loaded(null, String.valueOf(e.getMessage()));
        }
    }
}
