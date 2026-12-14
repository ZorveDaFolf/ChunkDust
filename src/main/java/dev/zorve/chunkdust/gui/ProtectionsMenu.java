package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.command.ProtectionCommands;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ProtectionSettings;
import dev.zorve.chunkdust.protection.Zone;
import dev.zorve.chunkdust.protection.ZoneStore;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * {@code ChunkDust > Protections}: the zones protected by hand, or (with the toggle) the protections
 * ChunkDust adds by itself.
 * <pre>
 * = = = = = = = = =    accent strip
 * Z Z Z Z Z Z Z Z Z    zones, paged (4 rows)
 * ...
 * &lt; . A . X B &lt; . &gt;    Back, Add zone here, Close, Built-in toggle, paging
 * </pre>
 * With the toggle on, row 2 shows force-loaded chunks, player points and block entities, and rows 3 to 5
 * one card per loaded world with its spawn radius and keep radius. All of those are read-only.
 */
public final class ProtectionsMenu extends Menu {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");
    private static final int ZONES_PER_PAGE = 36;
    private static final int WORLDS_PER_PAGE = 27;

    private final Runnable back;
    private boolean builtIn;

    public ProtectionsMenu(Gui gui, Player player, Runnable back) {
        this(gui, player, back, false, 0);
    }

    private ProtectionsMenu(Gui gui, Player player, Runnable back, boolean builtIn, int page) {
        super(gui, player);
        this.back = back;
        this.builtIn = builtIn;
        this.page = page;
    }

    @Override
    protected int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.crumbs("protections");
    }

    /** A fresh copy on the same page (zones may have changed). */
    private void reopen() {
        new ProtectionsMenu(gui, player, back, builtIn, page).open();
    }

    @Override
    protected void draw() {
        accent(Material.BLUE_STAINED_GLASS_PANE);
        bottom(back);

        Lore addLore = lore().desc("gui.protections.add-desc");
        if (gui.plugin().protectionService().zones().loadError() != null) {
            addLore.warn("gui.protections.store-broken-short");
        }
        addLore.hint("open");
        guarded(bottomRow() + 2, DustCommand.PERM_PROTECT_ADD,
                Items.of(Material.BLUE_BANNER).name(text("gui.protections.add")).lore(addLore).build(),
                () -> ZoneAddMenu.here(gui, player, ProtectionCommands.DEFAULT_HERE_RADIUS, this::reopen,
                        () -> new ProtectionsMenu(gui, player, back, false, page).open()));

        button(bottomRow() + 5, toggle("gui.protections.built-in", builtIn)
                .lore(lore().desc("gui.protections.built-in-desc").hint("switch-list")).build(), () -> {
                    builtIn = !builtIn;
                    page = 0;
                    redraw();
                });

        if (builtIn) {
            drawBuiltIn();
        } else {
            drawZones();
        }
    }

    // ---- zones ----

    private void drawZones() {
        ZoneStore store = gui.plugin().protectionService().zones();
        String error = store.loadError();
        if (error != null) {
            set(22, Items.of(Material.BARRIER).name(text("gui.protections.store-broken"))
                    .lore(lore().desc("gui.protections.store-broken-desc").warnText(error)).build());
            return;
        }
        List<Zone> zones = store.zones();
        if (zones.isEmpty()) {
            set(22, Items.of(Material.LIGHT_GRAY_BANNER).name(text("gui.protections.empty"))
                    .lore(lore().desc("gui.protections.empty-desc")).build());
            return;
        }
        int slot = 9;
        for (Zone zone : paged(zones, ZONES_PER_PAGE)) {
            ItemStack item = zoneItem(zone);
            button(slot++, item, click -> zoneClicked(zone, item, click));
        }
    }

    private ItemStack zoneItem(Zone zone) {
        String worldName = zone.worldName() != null ? zone.worldName() : String.valueOf(zone.worldId());
        Lore lore = lore().desc("gui.protections.zone-desc")
                .value("world", worldName)
                .value("corners", ZoneAddMenu.cornersText(text(), zone.minChunkX(), zone.minChunkZ(),
                        zone.maxChunkX(), zone.maxChunkZ()))
                .value("size", ZoneAddMenu.sizeText(text(), (long) zone.maxChunkX() - zone.minChunkX() + 1,
                        (long) zone.maxChunkZ() - zone.minChunkZ() + 1))
                .value("created-by", zone.createdBy() == null ? "?" : zone.createdBy())
                .value("created-at", zone.createdAt() == null ? "?"
                        : WHEN.format(zone.createdAt().atZone(gui.plugin().pluginConfig().timezone())));
        if (ZoneTeleport.world(zone) == null) {
            lore.warn("gui.protections.zone-world-missing");
        }
        if (player.hasPermission(DustCommand.PERM_PROTECT_TELEPORT)) {
            lore.hint("teleport");
        }
        if (player.hasPermission(DustCommand.PERM_PROTECT_REMOVE)) {
            lore.hint("shift-right-delete");
        }
        return Items.of(Material.WHITE_BANNER)
                .name(text("gui.protections.zone-name", Placeholder.unparsed("name", zone.name())))
                .lore(lore).build();
    }

    private void zoneClicked(Zone zone, ItemStack item, Click click) {
        if (click.type() == ClickType.SHIFT_RIGHT) {
            if (!player.hasPermission(DustCommand.PERM_PROTECT_REMOVE)) {
                gui.deny(player);
                return;
            }
            new ConfirmMenu(gui, player,
                    gui.title(text("gui.title.protections"), Component.text(zone.name()), text("gui.title.delete")),
                    item, () -> {
                        if (gui.commands().protections().remove(player, zone.name())) {
                            gui.success(player);
                        } else {
                            gui.deny(player);
                        }
                        reopen();
                    }, this::reopen).open();
            return;
        }
        if (click.type() == ClickType.LEFT) {
            if (!player.hasPermission(DustCommand.PERM_PROTECT_TELEPORT)) {
                gui.deny(player);
                return;
            }
            ZoneTeleport.teleport(gui, player, zone);
        }
    }

    // ---- built-in protections ----

    private void drawBuiltIn() {
        PluginConfig config = gui.plugin().pluginConfig();
        ProtectionSettings settings = config.protection();

        set(10, Items.of(Material.BEACON).name(text("gui.protections.force-loaded"))
                .lore(lore().desc("gui.protections.force-loaded-desc")
                        .value("state", onOff(settings.forceLoadedChunks()))
                        .line("gui.protections.where-to-change"))
                .build());

        set(12, Items.of(Material.PLAYER_HEAD).name(text("gui.protections.players"))
                .lore(lore().desc("gui.protections.players-desc")
                        .value("logout-points", onOff(settings.playerLastLogout()))
                        .value("respawn-points", onOff(settings.playerRespawnPoints()))
                        .value("radius", text("gui.protections.chunks-value",
                                Placeholder.unparsed("value", String.valueOf(settings.playerRadius()))))
                        .line("gui.protections.where-to-change"))
                .build());

        Lore blockLore = lore().desc("gui.protections.block-entities-desc")
                .value("state", onOff(config.blockEntitiesEnabled()));
        if (config.blockEntitiesEnabled()) {
            List<String> ids = new ArrayList<>(config.blockEntityIds());
            ids.sort(null);
            int listed = Math.min(ids.size(), 8);
            for (int i = 0; i < listed; i++) {
                blockLore.line("gui.protections.block-entity", Placeholder.unparsed("id", ids.get(i)));
            }
            if (ids.size() > listed) {
                blockLore.line("gui.protections.block-entity-more",
                        Placeholder.unparsed("count", String.valueOf(ids.size() - listed)));
            }
            blockLore.warn("gui.protections.block-entities-structures");
        }
        blockLore.line("gui.protections.where-to-change");
        set(14, Items.of(Material.CHEST).name(text("gui.protections.block-entities")).lore(blockLore).build());

        int slot = 18;
        for (World world : paged(Bukkit.getWorlds(), WORLDS_PER_PAGE)) {
            set(slot++, worldItem(config, world));
        }
    }

    private ItemStack worldItem(PluginConfig config, World world) {
        WorldSettings settings = config.world(world.getName());
        Lore lore = lore().desc("gui.protections.world-desc");
        int spawn = settings.keepSpawnRadius();
        lore.value("spawn-radius", spawn > 0
                ? text("gui.protections.blocks-value", Placeholder.unparsed("value", String.valueOf(spawn)))
                : text("gui.common.state-off"));
        RadiusSetting keep = settings.keepRadius();
        lore.value("keep-radius", keep.enabled()
                ? text("gui.protections.circle-value",
                        Placeholder.unparsed("radius", String.valueOf(keep.radius())),
                        Placeholder.component("center", keep.centerAtSpawn()
                                ? text("gui.protections.center-spawn")
                                : Component.text(keep.centerX() + ", " + keep.centerZ())))
                : text("gui.common.state-off"));
        if (!settings.enabled()) {
            lore.warn("gui.protections.world-disabled");
        }
        return Items.of(Icons.world(world.getEnvironment()))
                .name(text("gui.protections.world-name", Placeholder.unparsed("world", world.getName())))
                .lore(lore).build();
    }

    private Component onOff(boolean on) {
        return text(on ? "gui.common.state-on" : "gui.common.state-off");
    }
}
