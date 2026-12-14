package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.protection.ProtectionSettings;
import dev.zorve.chunkdust.protection.ProviderSpec;
import dev.zorve.chunkdust.protection.ProviderStatus;
import dev.zorve.chunkdust.util.Format;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * {@code ChunkDust > Providers}: one item per claim plugin with a glass pane under it that shows its state
 * (lime active, yellow installed but turned off, gray not installed, red error).
 * <pre>
 * = = = = = = = = =    accent strip
 * . A . B . C . D .    claim plugins 1 to 4
 * . a . b . c . d .    their state panes
 * . E . F . G . H .    claim plugins 5 to 8
 * . e . f . g . h .    their state panes
 * &lt; . S . X . I . .    Back, Take snapshot now, Close, What if one fails
 * </pre>
 * Left-click turns a plugin on or off in config.yml, right-click adds padding, shift-right-click removes
 * padding. Claim plugins are read on the global region; the result comes back on the player's thread.
 */
public final class ProvidersMenu extends Menu {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private static final int[] ITEM_SLOTS = {10, 12, 14, 16, 28, 30, 32, 34};
    private static final int MAX_PADDING = 64;

    private final Runnable back;
    /** A refresh is running on the global region. */
    private boolean checking;
    /** The last refresh threw (details are in the console). */
    private boolean failed;

    public ProvidersMenu(Gui gui, Player player, Runnable back) {
        super(gui, player);
        this.back = back;
    }

    @Override
    protected int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.crumbs("providers");
    }

    @Override
    protected void draw() {
        accent(Material.BLUE_STAINED_GLASS_PANE);
        List<ProviderStatus> statuses = gui.plugin().protectionService().registry().statuses();
        if (statuses.isEmpty() && !checking && !failed) {
            refresh(false);
        }
        Map<String, ProviderStatus> byId = new LinkedHashMap<>();
        for (ProviderStatus status : statuses) {
            byId.put(status.spec().id(), status);
        }
        ProtectionSettings settings = gui.plugin().pluginConfig().protection();
        List<ProviderSpec> specs = ProviderSpec.KNOWN;
        for (int i = 0; i < specs.size() && i < ITEM_SLOTS.length; i++) {
            ProviderSpec spec = specs.get(i);
            drawProvider(ITEM_SLOTS[i], spec, byId.get(spec.id()), settings);
        }
        bottom(back);
        drawSnapshotButton(statuses);
        drawAbortInfo(settings);
    }

    // ---- one claim plugin ----

    private void drawProvider(int slot, ProviderSpec spec, ProviderStatus status, ProtectionSettings settings) {
        ProtectionSettings.Provider config = settings.provider(spec.id());
        TagResolver name = Placeholder.unparsed("name", spec.name());
        Component state = stateText(status);

        Lore lore = lore().desc(spec.supported() ? "gui.providers.desc" : "gui.providers.desc-unsupported", name)
                .value("state", state)
                .value("provider-enabled", text(config.enabled() ? "gui.common.state-on" : "gui.common.state-off"))
                .value("padding", text("gui.providers.padding-value",
                        Placeholder.unparsed("padding", String.valueOf(config.padding()))));
        if (status != null && status.pluginVersion() != null) {
            lore.value("plugin-version", status.pluginVersion());
        }
        if (status != null && status.state() == ProviderStatus.State.ACTIVE) {
            lore.value("protected-areas", status.areas());
        }
        if (status != null && status.lastSnapshot() != null) {
            lore.value("last-snapshot", when(status.lastSnapshot()));
        }
        addWarnings(lore, spec, status, settings);
        lore.hint("provider-toggle").hint("padding-up").hint("padding-down");

        Items item = Items.of(Icons.provider(spec.id()))
                .name(text("gui.providers.name", name))
                .glint(status != null && status.state() == ProviderStatus.State.ACTIVE)
                .lore(lore);
        guarded(slot, DustCommand.PERM_SETTINGS, item.build(), click -> clicked(spec, click));

        // State pane right under the item.
        Lore paneLore = lore();
        if (status != null && status.state() == ProviderStatus.State.ERROR && status.error() != null) {
            paneLore.warnText(status.error());
        }
        set(slot + 9, Items.of(paneColor(status)).name(state).lore(paneLore).build());
    }

    private void addWarnings(Lore lore, ProviderSpec spec, ProviderStatus status, ProtectionSettings settings) {
        if (failed) {
            lore.warn("gui.providers.refresh-failed");
        }
        if (status == null) {
            return;
        }
        TagResolver name = Placeholder.unparsed("name", spec.name());
        switch (status.state()) {
            case ERROR -> {
                if (status.error() != null) {
                    lore.warnText(status.error());
                }
                lore.warn(settings.abortIfProviderFails() ? "gui.providers.error-blocks" : "gui.providers.error-skipped",
                        name);
            }
            case FILES_ONLY -> lore.warn("gui.providers.files-only", name);
            case DISABLED -> {
                if (status.pluginVersion() != null) {
                    lore.warn("gui.providers.disabled-installed", name);
                }
            }
            default -> {
            }
        }
    }

    private Component stateText(ProviderStatus status) {
        if (status == null) {
            return text(failed ? "gui.providers.state-unknown" : "gui.providers.state-checking");
        }
        return text(switch (status.state()) {
            case ACTIVE -> "gui.providers.state-active";
            case DISABLED -> status.pluginVersion() != null
                    ? "gui.providers.state-disabled"
                    : "gui.providers.state-disabled-missing";
            case NOT_INSTALLED -> "gui.providers.state-not-installed";
            case FILES_ONLY -> "gui.providers.state-files-only";
            case ERROR -> "gui.providers.state-error";
        });
    }

    private static Material paneColor(ProviderStatus status) {
        if (status == null) {
            return Material.WHITE_STAINED_GLASS_PANE;
        }
        return switch (status.state()) {
            case ACTIVE -> Material.LIME_STAINED_GLASS_PANE;
            case DISABLED -> status.pluginVersion() != null
                    ? Material.YELLOW_STAINED_GLASS_PANE
                    : Material.GRAY_STAINED_GLASS_PANE;
            case NOT_INSTALLED, FILES_ONLY -> Material.GRAY_STAINED_GLASS_PANE;
            case ERROR -> Material.RED_STAINED_GLASS_PANE;
        };
    }

    private void clicked(ProviderSpec spec, Click click) {
        // Read the config again: every change reloads it, and two quick clicks must not both start from
        // the value that was drawn.
        ProtectionSettings.Provider config = gui.plugin().pluginConfig().protection().provider(spec.id());
        boolean enabled = config.enabled();
        int padding = config.padding();
        if (click.type() == ClickType.LEFT) {
            enabled = !enabled;
        } else if (click.type() == ClickType.RIGHT) {
            padding++;
        } else if (click.type() == ClickType.SHIFT_RIGHT) {
            padding--;
        } else {
            return;
        }
        if (padding < 0 || padding > MAX_PADDING) {
            gui.deny(player);
            return;
        }
        // Write both keys so the section is complete (the config needs a section, not a single value).
        Map<String, Object> changes = new LinkedHashMap<>();
        String path = "protection.providers." + spec.id();
        changes.put(path + ".enabled", enabled);
        changes.put(path + ".padding", padding);
        String error = gui.config().set(changes);
        if (error != null) {
            gui.deny(player);
            gui.plugin().messages().send(player, "gui.common.save-failed", Placeholder.unparsed("error", error));
            redraw();
            return;
        }
        gui.click(player);
        refresh(false);
    }

    // ---- bottom row ----

    private void drawSnapshotButton(List<ProviderStatus> statuses) {
        int active = 0;
        int errors = 0;
        long areas = 0;
        Instant last = null;
        for (ProviderStatus status : statuses) {
            if (status.state() == ProviderStatus.State.ACTIVE) {
                active++;
                areas += status.areas();
            } else if (status.state() == ProviderStatus.State.ERROR) {
                errors++;
            }
            if (status.lastSnapshot() != null && (last == null || status.lastSnapshot().isAfter(last))) {
                last = status.lastSnapshot();
            }
        }
        Lore lore = lore().desc("gui.providers.snapshot-desc");
        if (!statuses.isEmpty()) {
            lore.value("active-providers", active)
                    .value("protected-areas", areas)
                    .value("provider-errors", errors == 0
                            ? Component.text("0")
                            : text("gui.report.red-number", Placeholder.unparsed("value", String.valueOf(errors))));
            if (last != null) {
                lore.value("last-snapshot", when(last));
            }
        }
        if (checking) {
            lore.warn("gui.providers.snapshot-running");
        } else {
            lore.hint("snapshot");
        }
        guarded(bottomRow() + 2, DustCommand.PERM_PROVIDERS, Items.of(Material.SPYGLASS)
                .name(text("gui.providers.snapshot")).lore(lore).build(), () -> {
                    if (checking) {
                        gui.deny(player);
                        return;
                    }
                    gui.click(player);
                    refresh(true);
                });
    }

    private void drawAbortInfo(ProtectionSettings settings) {
        boolean abort = settings.abortIfProviderFails();
        Lore lore = lore().desc("gui.providers.abort-desc")
                .value("on-failure", text(abort ? "gui.providers.abort-on" : "gui.providers.abort-off"));
        if (!abort) {
            lore.warn("gui.providers.abort-off-warning");
        }
        lore.line("gui.providers.abort-where");
        set(bottomRow() + 6, Items.of(abort ? Material.REDSTONE_TORCH : Material.LEVER)
                .name(text("gui.providers.abort")).lore(lore).build());
    }

    // ---- reading the claim plugins ----

    /**
     * Reads every claim plugin again on the global region, then redraws on the player's thread if the menu
     * is still open.
     *
     * @param announce whether to tell the player the counts in chat when it's done
     */
    private void refresh(boolean announce) {
        if (checking) {
            return;
        }
        checking = true;
        failed = false;
        redrawLater();
        gui.tasks().global(() -> {
            List<ProviderStatus> result;
            try {
                result = gui.plugin().protectionService().refreshProviders();
            } catch (RuntimeException e) {
                gui.plugin().getLogger().log(Level.SEVERE, "Couldn't check the claim plugins", e);
                result = null;
            }
            List<ProviderStatus> statuses = result;
            gui.tasks().forPlayer(player, () -> {
                checking = false;
                failed = statuses == null;
                if (announce) {
                    announce(statuses);
                }
                if (isOpen()) {
                    redraw();
                }
            });
        });
    }

    /** Shows the "checking" state without redrawing inside {@link #draw()} itself. */
    private void redrawLater() {
        gui.tasks().forPlayer(player, () -> {
            if (checking && isOpen()) {
                redraw();
            }
        });
    }

    private void announce(List<ProviderStatus> statuses) {
        if (statuses == null) {
            gui.deny(player);
            gui.plugin().messages().send(player, "providers.failed");
            return;
        }
        int active = 0;
        int errors = 0;
        long areas = 0;
        for (ProviderStatus status : statuses) {
            if (status.state() == ProviderStatus.State.ACTIVE) {
                active++;
                areas += status.areas();
            } else if (status.state() == ProviderStatus.State.ERROR) {
                errors++;
            }
        }
        if (errors == 0) {
            gui.success(player);
        } else {
            gui.deny(player);
        }
        gui.plugin().messages().send(player, errors == 0 ? "gui.providers.snapshot-done" : "gui.providers.snapshot-errors",
                Placeholder.unparsed("active", String.valueOf(active)),
                Placeholder.unparsed("areas", Format.number(areas)),
                Placeholder.unparsed("errors", String.valueOf(errors)));
    }

    private String when(Instant instant) {
        return WHEN.format(instant.atZone(gui.plugin().pluginConfig().timezone()));
    }
}
