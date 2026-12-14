package dev.zorve.chunkdust;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.gui.Gui;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ProtectionService;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.trim.StartupRunNotice;
import dev.zorve.chunkdust.trim.TrimJobStore;
import dev.zorve.chunkdust.trim.TrimService;
import dev.zorve.chunkdust.trim.TrimStartup;
import dev.zorve.chunkdust.util.Tasks;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.nio.file.Path;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class ChunkDustPlugin extends JavaPlugin {

    private final Tasks tasks = new Tasks(this);
    private Messages messages;
    private PluginConfig pluginConfig;
    private ReportStore reportStore;
    private ProtectionService protectionService;
    private ScanService scanService;
    private TrimService trimService;
    private TrimStartup.Run startupRun;
    private Gui gui;

    @Override
    public void onLoad() {
        // A queued trim runs here, before any world is loaded. Only file paths may be used, never world
        // APIs; the world count is only checked to make sure the startup order is what this relies on.
        try {
            startupRun = TrimStartup.run(new TrimJobStore(getDataFolder().toPath()), new ReportStore(reportsFolder()),
                    Bukkit.getWorlds().size(), getLogger());
        } catch (RuntimeException | Error e) {
            getLogger().log(Level.SEVERE, "The queued trim couldn't be started. Nothing was deleted.", e);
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
        trimService = new TrimService(this, new TrimJobStore(getDataFolder().toPath()), startupRun);

        DustCommand command = new DustCommand(this);
        if (startupRun != null) {
            command.sendStartupRun(getServer().getConsoleSender(), startupRun);
            getServer().getPluginManager().registerEvents(new StartupRunNotice(this, command::sendStartupRun, startupRun), this);
        }
        gui = new Gui(this, command);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> command.register(event.registrar()));
    }

    @Override
    public void onDisable() {
        if (gui != null) {
            gui.closeAll();
        }
        if (scanService != null) {
            scanService.shutdown();
        }
        if (trimService != null) {
            trimService.onShutdown();
        }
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

    /** The menus, or null before the plugin is enabled. */
    public Gui gui() {
        return gui;
    }

    public TrimService trimService() {
        return trimService;
    }

    public Path reportsFolder() {
        return getDataFolder().toPath().resolve("reports");
    }
}
