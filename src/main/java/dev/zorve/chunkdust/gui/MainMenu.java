package dev.zorve.chunkdust.gui;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.trim.TrimJob;
import dev.zorve.chunkdust.trim.TrimJobStore;
import dev.zorve.chunkdust.util.Format;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * The menu {@code /dust} opens:
 * <pre>
 * = = = = = = = = =    accent strip
 * . S . T . W . C .    Scan, Trim, Worlds, Check this chunk
 * . P . V . R . O .    Protections, Providers, Reload, Settings
 * . . . J L H . . .    Pending job, Last scan, History
 * ? . . . X . . . .    Help, Close
 * </pre>
 * Live: the pending job and scan progress update while it's open.
 */
public final class MainMenu extends Menu {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");

    /** The last report, kept so the file is only read again when a newer one appears. */
    private String lastReportId;
    private JsonObject lastReport;

    public MainMenu(Gui gui, Player player) {
        super(gui, player);
    }

    @Override
    protected int rows() {
        return 5;
    }

    @Override
    protected Component title() {
        return gui.title();
    }

    @Override
    protected boolean live() {
        return true;
    }

    private void reopen() {
        new MainMenu(gui, player).open();
    }

    @Override
    protected void draw() {
        accent(Material.WHITE_STAINED_GLASS_PANE);
        Optional<TrimJob> pending = pendingJob();

        // Scan
        Lore scanLore = lore().desc("gui.main.scan-desc");
        ScanService.Progress progress = gui.plugin().scanService().progress();
        if (progress != null) {
            scanLore.warn("gui.main.scan-running", Placeholder.unparsed("percent", percent(progress)));
        }
        scanLore.hint("open");
        guarded(10, DustCommand.PERM_SCAN, Items.of(Material.SPYGLASS).name(text("gui.main.scan")).lore(scanLore).build(),
                () -> Wizard.start(gui, player, Wizard.Mode.SCAN, this::reopen));

        // Trim
        Lore trimLore = lore().desc("gui.main.trim-desc");
        if (pending.isPresent()) {
            trimLore.warn("gui.main.trim-pending", Placeholder.unparsed("id", pending.get().id()));
        } else {
            trimLore.hint("open");
        }
        guarded(12, DustCommand.PERM_RUN, Items.of(Material.BRUSH).name(text("gui.main.trim")).lore(trimLore).build(),
                () -> {
                    if (gui.plugin().trimService().store().hasPending()) {
                        gui.deny(player);
                        redraw();
                    } else {
                        Wizard.start(gui, player, Wizard.Mode.TRIM, this::reopen);
                    }
                });

        button(14, Items.of(Material.LODESTONE).name(text("gui.main.worlds"))
                        .lore(lore().desc("gui.main.worlds-desc").hint("open")).build(),
                () -> new WorldListMenu(gui, player, this::reopen).open());

        guarded(16, DustCommand.PERM_CHECK, Items.of(Material.COMPASS).name(text("gui.main.check"))
                        .lore(lore().desc("gui.main.check-desc").hint("open")).build(),
                () -> new CheckMenu(gui, player, this::reopen).open());

        guarded(19, DustCommand.PERM_PROTECT_LIST, Items.of(Material.SHIELD).name(text("gui.main.protections"))
                        .lore(lore().desc("gui.main.protections-desc")
                                .value("zones", gui.plugin().protectionService().zones().zones().size())
                                .hint("open")).build(),
                () -> new ProtectionsMenu(gui, player, this::reopen).open());

        guarded(21, DustCommand.PERM_PROVIDERS, Items.of(Material.BOOK).name(text("gui.main.providers"))
                        .lore(lore().desc("gui.main.providers-desc").hint("open")).build(),
                () -> new ProvidersMenu(gui, player, this::reopen).open());

        guarded(23, DustCommand.PERM_RELOAD, Items.of(Material.BOOKSHELF).name(text("gui.main.reload"))
                        .lore(lore().desc("gui.main.reload-desc").hint("reload")).build(),
                () -> {
                    gui.commands().reload(player);
                    redraw();
                });

        guarded(25, DustCommand.PERM_SETTINGS, Items.of(Material.COMPARATOR).name(text("gui.main.settings"))
                        .lore(lore().desc("gui.main.settings-desc").hint("open")).build(),
                () -> new SettingsMenu(gui, player, this::reopen).open());

        drawPending(pending);
        drawLastScan();

        guarded(32, DustCommand.PERM_REPORT, Items.of(Material.LECTERN).name(text("gui.main.history"))
                        .lore(lore().desc("gui.main.history-desc").hint("open")).build(),
                () -> new HistoryMenu(gui, player, this::reopen).open());

        button(36, Items.of(Material.KNOWLEDGE_BOOK).name(text("gui.main.help"))
                        .lore(lore().desc("gui.main.help-desc").hint("help")).build(),
                () -> {
                    player.closeInventory();
                    gui.commands().sendHelp(player);
                });
        bottom(null);
    }

    private Optional<TrimJob> pendingJob() {
        try {
            return gui.plugin().trimService().store().pending();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private void drawPending(Optional<TrimJob> pending) {
        if (!player.hasPermission(DustCommand.PERM_STATUS)) {
            set(30, locked(Items.of(Material.HOPPER).name(text("gui.main.pending")).build(), DustCommand.PERM_STATUS));
            return;
        }
        if (pending.isEmpty()) {
            set(30, Items.of(Material.HOPPER).name(text("gui.main.pending-none"))
                    .lore(lore().desc("gui.main.pending-none-desc")).build());
            return;
        }
        TrimJob job = pending.get();
        TrimJobStore store = gui.plugin().trimService().store();
        Lore lore = lore().desc("gui.main.pending-desc")
                .value("job", job.id())
                .value("worlds", job.worlds().stream().map(TrimJob.WorldEntry::name).collect(Collectors.joining(", ")))
                .value("chunks-to-delete", text("gui.report.red-number",
                        Placeholder.unparsed("value", Format.number(job.expectedChunks()))))
                .value("queued-by", job.createdBy())
                .value("queued-at", WHEN.format(job.createdAt().atZone(gui.plugin().pluginConfig().timezone())));
        if (job.cancelled()) {
            lore.warn("gui.main.pending-cancelled");
        } else if (store.started(job.id())) {
            lore.warn("gui.main.pending-started");
        } else if (player.hasPermission(DustCommand.PERM_CANCEL)) {
            lore.hint("shift-right-cancel");
        }
        ItemStack item = Items.of(Material.HOPPER).name(text("gui.main.pending")).glint(true).lore(lore).build();
        button(30, item, click -> {
            if (click.type() != org.bukkit.event.inventory.ClickType.SHIFT_RIGHT || job.cancelled()) {
                return;
            }
            if (!player.hasPermission(DustCommand.PERM_CANCEL)) {
                gui.deny(player);
                return;
            }
            new ConfirmMenu(gui, player, gui.crumbs("pending", "cancel"), item, () -> {
                gui.commands().trims().cancel(player);
                reopen();
            }, this::reopen).open();
        });
    }

    private void drawLastScan() {
        String latest;
        try {
            latest = gui.plugin().reportStore().latestId().orElse(null);
        } catch (IOException e) {
            latest = null;
        }
        if (latest == null) {
            guarded(31, DustCommand.PERM_REPORT, Items.of(Material.MAP).name(text("gui.main.last-scan"))
                    .lore(lore().desc("gui.main.last-scan-none")).build(), () -> gui.deny(player));
            return;
        }
        if (!latest.equals(lastReportId)) {
            lastReportId = latest;
            try {
                lastReport = gui.plugin().reportStore().load(latest).orElse(null);
            } catch (IOException | RuntimeException e) {
                lastReport = null;
            }
        }
        String id = latest;
        ItemStack item = lastReport == null
                ? Items.of(Material.MAP).name(text("gui.main.last-scan")).build()
                : new ReportView(gui.text(), gui.plugin().pluginConfig().timezone())
                        .summary(lastReport, lore -> lore.hint("open"));
        guarded(31, DustCommand.PERM_REPORT, item, () -> new ReportMenu(gui, player, id, this::reopen).open());
    }

    private static String percent(ScanService.Progress progress) {
        return progress.total() == 0 ? "0" : String.valueOf(progress.done() * 100 / progress.total());
    }
}
