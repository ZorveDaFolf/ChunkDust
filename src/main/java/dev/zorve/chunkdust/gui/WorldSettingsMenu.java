package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.util.TimeParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * {@code ChunkDust > Worlds > <name>}: every option from {@code defaults} / {@code worlds} for one world.
 * Values that come from {@code defaults} say "(default)"; changing one writes it under the world, and
 * shift-right-click (or typing "default") puts it back to the default.
 */
public final class WorldSettingsMenu extends SettingsBase {

    private final String world;
    private final Runnable back;

    public WorldSettingsMenu(Gui gui, Player player, String world, Runnable back) {
        super(gui, player);
        this.world = world;
        this.back = back;
    }

    @Override
    protected int rows() {
        return 4;
    }

    @Override
    protected Component title() {
        return gui.title(gui.plugin().messages().get("gui.title.worlds"), Component.text(world));
    }

    @Override
    protected void reopen() {
        new WorldSettingsMenu(gui, player, world, back).open();
    }

    @Override
    protected void draw() {
        accent(Material.WHITE_STAINED_GLASS_PANE);
        bottom(back);
        if (world.contains(".")) {
            // A dot would split the config path, so this world can't have its own section.
            set(13, Items.of(Material.BARRIER).name(text("gui.world.dotted-name"))
                    .lore(lore().desc("gui.world.dotted-name-desc")).build());
            return;
        }
        WorldSettings s = gui.plugin().pluginConfig().world(world);
        YamlConfiguration file = gui.config().read();
        String base = "worlds." + world + ".";

        toggleSetting(10, "enabled", base + "enabled", s.enabled(), isDefault(file, base + "enabled"));
        numberSetting(11, Material.CLOCK, "threshold", base + "threshold", s.thresholdTicks(), TICKS,
                isDefault(file, base + "threshold"), TimeParser::formatCompact);
        toggleSetting(12, "delete-unfinished-chunks", base + "delete-unfinished-chunks", s.deleteUnfinishedChunks(),
                isDefault(file, base + "delete-unfinished-chunks"));
        toggleSetting(13, "keep-unreadable-chunks", base + "keep-unreadable-chunks", s.keepUnreadableChunks(),
                isDefault(file, base + "keep-unreadable-chunks"));
        numberSetting(14, Material.RED_BED, "keep-spawn-radius", base + "keep-spawn-radius", s.keepSpawnRadius(),
                BLOCKS, isDefault(file, base + "keep-spawn-radius"), value -> (int) value);
        numberSetting(15, Material.TARGET, "keep-radius", base + "keep-radius.radius", s.keepRadius().radius(),
                BLOCKS, isDefault(file, base + "keep-radius"), value -> (int) value);
        numberSetting(16, Material.IRON_BARS, "max-radius", base + "max-radius.radius", s.maxRadius().radius(),
                BLOCKS, isDefault(file, base + "max-radius"), value -> (int) value);
        center(24, "keep-radius", base + "keep-radius", s.keepRadius());
        center(25, "max-radius", base + "max-radius", s.maxRadius());

        if (!s.enabled()) {
            set(22, Items.of(Material.GRAY_DYE).name(text("gui.world.turned-off"))
                    .lore(lore().desc("gui.world.turned-off-desc")).build());
        }
    }

    /** True if the value comes from defaults, false if the world sets it, null if config.yml can't be read. */
    private static Boolean isDefault(YamlConfiguration file, String path) {
        return file == null ? null : !file.contains(path);
    }

    /** Where a circle is centered: left-click sets it to where you stand, right-click to the world spawn. */
    private void center(int slot, String key, String path, RadiusSetting radius) {
        Lore lore = lore().desc("gui.setting." + key + "-center-desc")
                .value("center", radius.centerText());
        boolean here = player.getWorld().getName().equals(world);
        if (!here) {
            lore.warn("gui.world.not-here");
        }
        lore.hint("center-here").hint("center-spawn");
        guarded(slot, DustCommand.PERM_SETTINGS, Items.of(Material.COMPASS)
                .name(text("gui.setting." + key + "-center", Placeholder.unparsed("value", radius.centerText())))
                .lore(lore).build(), click -> {
                    if (click.right()) {
                        save(path + ".center", "spawn");
                    } else if (click.left()) {
                        if (!player.getWorld().getName().equals(world)) {
                            gui.deny(player);
                            return;
                        }
                        Location location = player.getLocation();
                        save(path + ".center", location.getBlockX() + ", " + location.getBlockZ());
                    }
                });
    }
}
