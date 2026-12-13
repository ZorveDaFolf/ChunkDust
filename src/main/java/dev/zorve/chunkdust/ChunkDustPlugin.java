package dev.zorve.chunkdust;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ProtectionService;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.util.Tasks;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.nio.file.Path;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class ChunkDustPlugin extends JavaPlugin {

    private final Tasks tasks = new Tasks(this);
    private Messages messages;
    private PluginConfig pluginConfig;
    private ReportStore reportStore;
    private ProtectionService protectionService;
    private ScanService scanService;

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
        loadPluginConfig();
        reportStore = new ReportStore(reportsFolder());
        protectionService = new ProtectionService(this);
        scanService = new ScanService(this, reportStore);

        DustCommand command = new DustCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> command.register(event.registrar()));
    }

    @Override
    public void onDisable() {
        if (scanService != null) {
            scanService.shutdown();
        }
        // Phase 3: refresh the protection snapshot of a pending job here.
    }

    /**
     * Reloads config.yml, messages.yml and zones.yml.
     *
     * @return how many config problems were found (each one is logged)
     */
    public int reloadAll() {
        reloadConfig();
        messages.load();
        int warnings = loadPluginConfig();
        protectionService.reload();
        return warnings;
    }

    private int loadPluginConfig() {
        int[] warnings = {0};
        pluginConfig = PluginConfig.load(getConfig(), warning -> {
            warnings[0]++;
            getLogger().warning("config.yml: " + warning);
        });
        return warnings[0];
    }

    public Tasks tasks() {
        return tasks;
    }

    public Messages messages() {
        return messages;
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public ReportStore reportStore() {
        return reportStore;
    }

    public ProtectionService protectionService() {
        return protectionService;
    }

    public ScanService scanService() {
        return scanService;
    }

    public Path reportsFolder() {
        return getDataFolder().toPath().resolve("reports");
    }
}
