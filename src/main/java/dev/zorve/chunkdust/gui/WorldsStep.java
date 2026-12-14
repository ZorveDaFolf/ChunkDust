package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.config.PluginConfig;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;

/** Wizard step 1: pick the worlds. One card per world in rows 2 to 5, paged. */
final class WorldsStep extends WizardStep {

    WorldsStep(Wizard wizard) {
        super(wizard, 1);
    }

    @Override
    protected boolean live() {
        return true; // region file counts arrive from an async read
    }

    @Override
    protected void drawStep() {
        PluginConfig config = gui.plugin().pluginConfig();
        List<World> worlds = Bukkit.getWorlds();
        List<World> shown = paged(worlds, 36);
        for (int i = 0; i < shown.size(); i++) {
            World world = shown.get(i);
            String name = world.getName();
            boolean enabled = config.world(name).enabled();
            boolean picked = enabled && wizard.worlds.contains(name);
            Lore lore = gui.worldCards().lore(this, world);
            if (enabled) {
                lore.hint("left-include");
            }
            lore.hint("right-world-settings");
            Items item = Items.of(enabled ? Icons.world(world.getEnvironment()) : Material.GRAY_DYE)
                    .name(gui.worldCards().name(this, world, picked))
                    .glint(picked)
                    .lore(lore);
            button(9 + i, item.build(), click -> {
                if (click.right()) {
                    new WorldSettingsMenu(gui, player, name, () -> wizard.open(1)).open();
                } else if (!enabled) {
                    gui.deny(player);
                } else {
                    if (!wizard.worlds.remove(name)) {
                        wizard.worlds.add(name);
                    }
                    redraw();
                }
            });
        }

        bottom(wizard.home);
        button(bottomRow() + 1, Items.of(Material.LIME_CANDLE).name(text("gui.wizard.pick-all"))
                .lore(lore().desc("gui.wizard.pick-all-desc")).build(), () -> {
                    for (World world : worlds) {
                        if (config.world(world.getName()).enabled()) {
                            wizard.worlds.add(world.getName());
                        }
                    }
                    redraw();
                });
        button(bottomRow() + 2, Items.of(Material.GRAY_CANDLE).name(text("gui.wizard.clear"))
                .lore(lore().desc("gui.wizard.clear-desc")).build(), () -> {
                    wizard.worlds.clear();
                    redraw();
                });
        next(wizard.pickedWorlds().isEmpty() ? "gui.wizard.pick-a-world" : null, () -> wizard.open(2));
    }
}
