package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.command.ProtectionCommands;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.Zone;
import dev.zorve.chunkdust.util.Format;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * {@code ChunkDust > Protections > Add zone}: picks how many chunks around a center chunk to protect, then
 * asks for a name in chat and adds the zone the same way {@code /dust protect here} does.
 * <pre>
 * = = = = = = = = =    accent strip
 * . . W . R . N . .    where, radius dial, name and save
 * &lt; . . . X . . . .    Back, Close
 * </pre>
 */
public final class ZoneAddMenu extends Menu {

    /** Largest radius the dial goes to, in chunks. */
    public static final int MAX_RADIUS = 1024;

    private final World world;
    private final int centerX;
    private final int centerZ;
    private int radius;
    private final Runnable back;
    private final Runnable done;

    /**
     * @param centerChunkX the chunk in the middle of the zone
     * @param radius       radius the dial starts at, in chunks
     * @param back         reopens the menu this came from (Back, and after a failed or cancelled add)
     * @param done         runs after the zone was added (usually reopens a fresh parent menu)
     */
    public ZoneAddMenu(Gui gui, Player player, World world, int centerChunkX, int centerChunkZ, int radius,
                       Runnable back, Runnable done) {
        super(gui, player);
        this.world = world;
        this.centerX = centerChunkX;
        this.centerZ = centerChunkZ;
        this.radius = Math.clamp(radius, 0, MAX_RADIUS);
        this.back = back;
        this.done = done;
    }

    /** Opens the picker centered on the chunk the player stands in. Call on the player's own thread. */
    public static void here(Gui gui, Player player, int radius, Runnable back, Runnable done) {
        org.bukkit.Location location = player.getLocation();
        new ZoneAddMenu(gui, player, location.getWorld(), location.getBlockX() >> 4, location.getBlockZ() >> 4,
                radius, back, done).open();
    }

    @Override
    protected int rows() {
        return 3;
    }

    @Override
    protected Component title() {
        return gui.crumbs("protections", "add-zone");
    }

    /** A new picker with the same settings (the old one is gone once the chat prompt closes it). */
    private void reopen() {
        new ZoneAddMenu(gui, player, world, centerX, centerZ, radius, back, done).open();
    }

    @Override
    protected void draw() {
        accent(Material.BLUE_STAINED_GLASS_PANE);
        ChunkRect area = ProtectionCommands.zoneAround(world, centerX, centerZ, radius, "new");

        set(11, Items.of(Icons.world(world.getEnvironment())).name(text("gui.zone-add.where"))
                .lore(lore().desc("gui.zone-add.where-desc")
                        .value("world", world.getName())
                        .value("center-chunk", centerX + ", " + centerZ)
                        .value("blocks", text("gui.zone-add.blocks-value",
                                Placeholder.unparsed("x1", String.valueOf((long) area.minChunkX() << 4)),
                                Placeholder.unparsed("z1", String.valueOf((long) area.minChunkZ() << 4)),
                                Placeholder.unparsed("x2", String.valueOf(((long) area.maxChunkX() << 4) + 15)),
                                Placeholder.unparsed("z2", String.valueOf(((long) area.maxChunkZ() << 4) + 15)))))
                .build());

        long side = 2L * radius + 1;
        Lore dial = lore().desc("gui.zone-add.radius-desc")
                .value("size", sizeText(text(), side, side))
                .value("corners", cornersText(text(), area.minChunkX(), area.minChunkZ(), area.maxChunkX(),
                        area.maxChunkZ()))
                .hint("number-left", Placeholder.unparsed("step", "1"))
                .hint("number-right", Placeholder.unparsed("step", "1"))
                .hint("number-shift", Placeholder.unparsed("step", "10"));
        button(13, Items.of(Material.TARGET).amount(radius)
                .name(text("gui.zone-add.radius", Placeholder.unparsed("radius", String.valueOf(radius))))
                .lore(dial).build(), click -> {
                    long delta = click.delta(1, 10);
                    int next = Math.clamp(radius + delta, 0, MAX_RADIUS);
                    if (delta == 0 || next == radius) {
                        gui.deny(player);
                        return;
                    }
                    radius = next;
                    redraw();
                });

        guarded(15, DustCommand.PERM_PROTECT_ADD, Items.of(Material.NAME_TAG).name(text("gui.zone-add.save"))
                .lore(lore().desc("gui.zone-add.save-desc").hint("type-name")).build(), this::askName);

        bottom(back);
    }

    private void askName() {
        gui.prompt().ask(player, "gui.zone-add.ask-name", answer -> {
            if (!Zone.isValidName(answer)) {
                gui.deny(player);
                gui.plugin().messages().send(player, "protect.invalid-name");
                reopen();
                return;
            }
            ChunkRect area = ProtectionCommands.zoneAround(world, centerX, centerZ, radius, answer);
            if (gui.commands().protections().add(player, answer, world, area)) {
                gui.success(player);
                done.run();
            } else {
                gui.deny(player);
                reopen();
            }
        }, this::reopen);
    }

    /** "5 x 5 chunks (25)". */
    static Component sizeText(GuiText text, long width, long length) {
        return text.get("gui.zone-add.size-value",
                Placeholder.unparsed("width", Format.number(width)),
                Placeholder.unparsed("length", Format.number(length)),
                Placeholder.unparsed("chunks", Format.number(width * length)));
    }

    /** "x1, z1 to x2, z2" in chunk coordinates. */
    static Component cornersText(GuiText text, int x1, int z1, int x2, int z2) {
        TagResolver tags = TagResolver.resolver(
                Placeholder.unparsed("x1", String.valueOf(x1)),
                Placeholder.unparsed("z1", String.valueOf(z1)),
                Placeholder.unparsed("x2", String.valueOf(x2)),
                Placeholder.unparsed("z2", String.valueOf(z2)));
        return text.get("gui.zone-add.corners-value", tags);
    }
}
