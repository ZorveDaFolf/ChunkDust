package dev.zorve.chunkdust.command;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.protection.ProtectionSettings;
import dev.zorve.chunkdust.protection.ProviderStatus;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.protection.Zone;
import dev.zorve.chunkdust.protection.ZoneStore;
import dev.zorve.chunkdust.util.Format;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /dust protect ... and /dust providers. */
public final class ProtectionCommands {

    /** Radius of /dust protect here when none is given, in chunks. */
    public static final int DEFAULT_HERE_RADIUS = 2;

    private final ChunkDustPlugin plugin;

    ProtectionCommands(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    private Messages msg() {
        return plugin.messages();
    }

    /**
     * Tells the sender why a scan or check couldn't run. {@code context} is "scan" or "check": a protection
     * failure uses {@code <context>.protection-failed}, anything else {@code <context>.failed}.
     */
    public static void sendFailure(ChunkDustPlugin plugin, CommandSender sender, String context, Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        Messages msg = plugin.messages();
        if (cause instanceof ProtectionException protection) {
            msg.send(sender, context + ".protection-failed");
            for (String problem : protection.problems()) {
                msg.send(sender, "protection.problem", Placeholder.unparsed("problem", problem));
            }
            msg.send(sender, "protection.hint");
        } else {
            msg.send(sender, context + ".failed");
        }
    }

    // ---- /dust protect here <name> [radius] ----

    /** Call on the player's own thread. */
    void here(Player player, String name, int radius) {
        Location location = player.getLocation();
        World world = location.getWorld();
        ChunkRect area = zoneAround(world, location.getBlockX() >> 4, location.getBlockZ() >> 4, radius, name);
        add(player, name, world, area);
    }

    // ---- /dust protect area <name> <x1> <z1> <x2> <z2> [world] ----

    void area(CommandSender sender, String name, int x1, int z1, int x2, int z2, String worldName) {
        World world;
        if (worldName != null) {
            world = Bukkit.getWorld(worldName);
            if (world == null) {
                msg().send(sender, "general.unknown-world", Placeholder.unparsed("world", worldName));
                return;
            }
        } else if (sender instanceof Player player) {
            world = player.getWorld();
        } else {
            msg().send(sender, "protect.console-world");
            return;
        }
        add(sender, name, world,
                ChunkRect.ofBlocks(world.getUID(), world.getName(), x1, z1, x2, z2, SourceSnapshot.ZONES, name));
    }

    /**
     * The square of zone chunks {@code /dust protect here} and the menu's "Add zone here" protect:
     * {@code radius} chunks around a center chunk.
     */
    public static ChunkRect zoneAround(World world, int centerChunkX, int centerChunkZ, int radius, String name) {
        return ChunkRect.around(world.getUID(), world.getName(), centerChunkX, centerChunkZ, radius,
                SourceSnapshot.ZONES, name);
    }

    /**
     * Adds a zone and tells the sender how it went (same messages as the commands).
     *
     * @return whether the zone was added
     */
    public boolean add(CommandSender sender, String name, World world, ChunkRect area) {
        if (!Zone.isValidName(name)) {
            msg().send(sender, "protect.invalid-name");
            return false;
        }
        ZoneStore zones = plugin.protectionService().zones();
        String createdBy = sender instanceof Player p ? p.getName() : "Console";
        Zone zone = new Zone(name, world.getUID(), world.getName(), area.minChunkX(), area.minChunkZ(),
                area.maxChunkX(), area.maxChunkZ(), createdBy, Instant.now());
        try {
            zones.add(zone);
        } catch (IllegalArgumentException e) {
            msg().send(sender, "protect.exists", Placeholder.unparsed("name", name));
            return false;
        } catch (IllegalStateException e) {
            msg().send(sender, "protect.store-broken", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
            return false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't save zones.yml", e);
            msg().send(sender, "protect.save-failed", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
            return false;
        }
        msg().send(sender, "protect.added", zonePlaceholders(zone));
        return true;
    }

    // ---- /dust protect remove <name> ----

    /**
     * Removes a zone and tells the sender how it went (same messages as the command).
     *
     * @return whether a zone was removed
     */
    public boolean remove(CommandSender sender, String name) {
        ZoneStore zones = plugin.protectionService().zones();
        Optional<Zone> removed;
        try {
            removed = zones.remove(name);
        } catch (IllegalStateException e) {
            msg().send(sender, "protect.store-broken", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
            return false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't save zones.yml", e);
            msg().send(sender, "protect.save-failed", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
            return false;
        }
        if (removed.isEmpty()) {
            msg().send(sender, "protect.not-found", Placeholder.unparsed("name", name));
            return false;
        }
        msg().send(sender, "protect.removed", Placeholder.unparsed("name", removed.get().name()));
        return true;
    }

    // ---- /dust protect list ----

    void list(CommandSender sender) {
        ZoneStore zones = plugin.protectionService().zones();
        String error = zones.loadError();
        if (error != null) {
            msg().send(sender, "protect.store-broken", Placeholder.unparsed("error", error));
            return;
        }
        List<Zone> all = zones.zones();
        if (all.isEmpty()) {
            msg().send(sender, "protect.list-empty");
            return;
        }
        msg().send(sender, "protect.list-header", Placeholder.unparsed("count", String.valueOf(all.size())));
        for (Zone zone : all) {
            msg().send(sender, "protect.list-entry", zonePlaceholders(zone));
        }
    }

    /** Zone names for tab completion. */
    List<String> zoneNames() {
        return plugin.protectionService().zones().zones().stream().map(Zone::name).toList();
    }

    private static TagResolver zonePlaceholders(Zone zone) {
        String world = zone.worldName() != null ? zone.worldName() : String.valueOf(zone.worldId());
        return TagResolver.resolver(
                Placeholder.unparsed("name", zone.name()),
                Placeholder.unparsed("world", world),
                Placeholder.unparsed("x1", String.valueOf(zone.minChunkX())),
                Placeholder.unparsed("z1", String.valueOf(zone.minChunkZ())),
                Placeholder.unparsed("x2", String.valueOf(zone.maxChunkX())),
                Placeholder.unparsed("z2", String.valueOf(zone.maxChunkZ())),
                Placeholder.unparsed("chunks", Format.number(zone.chunkCount())),
                Placeholder.unparsed("by", zone.createdBy() == null ? "?" : zone.createdBy()));
    }

    // ---- /dust providers ----

    void providers(CommandSender sender) {
        // Claim plugins may only be read on the global region (the main thread on Paper).
        plugin.tasks().global(() -> {
            List<ProviderStatus> statuses;
            try {
                statuses = plugin.protectionService().refreshProviders();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Couldn't check the claim plugins", e);
                plugin.tasks().forSender(sender, () -> msg().send(sender, "providers.failed"));
                return;
            }
            plugin.tasks().forSender(sender, () -> showProviders(sender, statuses));
        });
    }

    private void showProviders(CommandSender sender, List<ProviderStatus> statuses) {
        Messages msg = msg();
        msg.send(sender, "providers.header");
        for (ProviderStatus status : statuses) {
            String state = status.state().name().toLowerCase(Locale.ROOT).replace('_', '-');
            Component details = switch (status.state()) {
                case ACTIVE -> msg.get("providers.details-active",
                        Placeholder.unparsed("areas", Format.number(status.areas())),
                        Placeholder.unparsed("padding", String.valueOf(status.padding())),
                        Placeholder.unparsed("version", String.valueOf(status.pluginVersion())));
                case DISABLED, ERROR -> msg.get("providers.details-version",
                        Placeholder.unparsed("version", String.valueOf(status.pluginVersion())));
                case NOT_INSTALLED, FILES_ONLY -> Component.empty();
            };
            msg.send(sender, "providers.line",
                    Placeholder.unparsed("name", status.spec().name()),
                    Placeholder.component("state", msg.get("providers.state-" + state)),
                    Placeholder.component("details", details));
            if (status.error() != null) {
                msg.send(sender, "providers.error", Placeholder.unparsed("error", status.error()));
            }
        }

        ZoneStore zones = plugin.protectionService().zones();
        if (zones.loadError() != null) {
            msg.send(sender, "providers.zones-broken", Placeholder.unparsed("error", zones.loadError()));
        } else {
            msg.send(sender, "providers.zones", Placeholder.unparsed("count", String.valueOf(zones.zones().size())));
        }
        ProtectionSettings settings = plugin.pluginConfig().protection();
        msg.send(sender, "providers.force-loaded", Placeholder.component("state", onOff(settings.forceLoadedChunks())));
        msg.send(sender, "providers.players",
                Placeholder.component("logout", onOff(settings.playerLastLogout())),
                Placeholder.component("respawn", onOff(settings.playerRespawnPoints())),
                Placeholder.unparsed("radius", String.valueOf(settings.playerRadius())));
        msg.send(sender, settings.abortIfProviderFails() ? "providers.abort-on" : "providers.abort-off");
    }

    private Component onOff(boolean on) {
        return msg().get(on ? "providers.value-on" : "providers.value-off");
    }
}
