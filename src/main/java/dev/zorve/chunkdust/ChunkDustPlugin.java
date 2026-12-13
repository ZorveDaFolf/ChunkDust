package dev.zorve.chunkdust;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.message.Messages;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class ChunkDustPlugin extends JavaPlugin {

    private Messages messages;

    @Override
    public void onLoad() {
        // Pending jobs will run here (phase 3), before any world is loaded.
        // Only file paths may be used here, never world APIs. Reading the world list size is
        // only a sanity check that the startup order is what we rely on.
        int loadedWorlds = Bukkit.getWorlds().size();
        if (loadedWorlds > 0) {
            getLogger().warning("onLoad ran with " + loadedWorlds
                    + " world(s) already loaded. Startup trims will refuse to run on this server.");
        } else {
            getLogger().info("onLoad: no worlds loaded yet, startup order looks right.");
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();

        DustCommand command = new DustCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> command.register(event.registrar()));
    }

    @Override
    public void onDisable() {
        // Phase 3: refresh the protection snapshot of a pending job here.
    }

    /** Reloads config.yml and messages.yml. */
    public void reloadAll() {
        reloadConfig();
        messages.load();
    }

    public Messages messages() {
        return messages;
    }
}
