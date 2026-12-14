package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.config.WorldSettings;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * {@code ChunkDust > Settings}: options for every world. Toggles in row 2, numbers in row 3. Changes are
 * written to config.yml and apply right away, like {@code /dust reload}.
 */
public final class SettingsMenu extends SettingsBase {

    private final Runnable back;

    public SettingsMenu(Gui gui, Player player, Runnable back) {
        super(gui, player);
        this.back = back;
    }

    @Override
    protected int rows() {
        return 4;
    }

    @Override
    protected Component title() {
        return gui.crumbs("settings");
    }

    @Override
    protected void reopen() {
        new SettingsMenu(gui, player, back).open();
    }

    @Override
    protected void draw() {
        accent(Material.WHITE_STAINED_GLASS_PANE);
        bottom(back);
        PluginConfig config = gui.plugin().pluginConfig();
        WorldSettings defaults = config.defaults();

        toggleSetting(10, "keep-unreadable-chunks", "defaults.keep-unreadable-chunks", defaults.keepUnreadableChunks(), null);
        toggleSetting(12, "delete-unfinished-chunks", "defaults.delete-unfinished-chunks",
                defaults.deleteUnfinishedChunks(), null);
        toggleSetting(14, "restart-after-queue", "execution.restart-after-queue", config.restartAfterQueue(), null);
        toggleSetting(16, "gui-sounds", "gui.sounds", config.guiSounds(), null);

        numberSetting(19, Material.SHIELD, "default-padding", "protection.default-padding",
                config.protection().defaultPadding(), plain(0, 64), null, value -> (int) value);
        numberSetting(21, Material.RED_BED, "default-spawn-radius", "defaults.keep-spawn-radius",
                defaults.keepSpawnRadius(), BLOCKS, null, value -> (int) value);
        numberSetting(23, Material.LECTERN, "reports-keep", "reports.keep", config.reportsToKeep(), plain(1, 1000), null,
                value -> (int) value);
        numberSetting(25, Material.HOPPER, "scan-threads", "scan.threads", config.scanThreads(), plain(1, 16), null,
                value -> (int) value);

        set(bottomRow() + 8, Items.of(Material.PAPER).name(text("gui.setting.more"))
                .lore(lore().desc("gui.setting.more-desc")).build());
    }
}
