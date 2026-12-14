package dev.zorve.chunkdust.gui;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** {@code ChunkDust > Worlds}: one card per loaded world; clicking one opens its settings. */
public final class WorldListMenu extends Menu {

    private final Runnable back;

    public WorldListMenu(Gui gui, Player player, Runnable back) {
        super(gui, player);
        this.back = back;
    }

    @Override
    protected int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.crumbs("worlds");
    }

    @Override
    protected boolean live() {
        return true; // region file counts arrive from an async read
    }

    @Override
    protected void draw() {
        accent(Material.WHITE_STAINED_GLASS_PANE);
        List<World> shown = paged(Bukkit.getWorlds(), 36);
        int currentPage = page;
        for (int i = 0; i < shown.size(); i++) {
            World world = shown.get(i);
            boolean enabled = gui.plugin().pluginConfig().world(world.getName()).enabled();
            Lore lore = gui.worldCards().lore(this, world).hint("open-settings");
            button(9 + i, Items.of(enabled ? Icons.world(world.getEnvironment()) : Material.GRAY_DYE)
                    .name(gui.worldCards().name(this, world, false)).lore(lore).build(), () ->
                    new WorldSettingsMenu(gui, player, world.getName(), () -> {
                        WorldListMenu list = new WorldListMenu(gui, player, back);
                        list.page = currentPage;
                        list.open();
                    }).open());
        }
        bottom(back);
    }
}
