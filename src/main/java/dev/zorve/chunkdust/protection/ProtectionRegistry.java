package dev.zorve.chunkdust.protection;

import dev.zorve.chunkdust.scan.Verdict;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/**
 * Knows every supported claim plugin, works out which ones are usable and reads their areas.
 *
 * <p>A provider class is only loaded after its plugin is confirmed enabled, and only by name, so a
 * server without that plugin never sees a {@link NoClassDefFoundError}. Anything that goes wrong while
 * loading or reading a provider (exceptions, {@link LinkageError}s such as {@link NoSuchMethodError} from
 * an incompatible plugin version) turns that provider into {@link ProviderStatus.State#ERROR}.
 *
 * <p>A plugin only counts as {@link ProviderStatus.State#NOT_INSTALLED} when the server has never heard of
 * it and it left no data folder behind. A data folder without the plugin being loaded is
 * {@link ProviderStatus.State#FILES_ONLY}: it's ignored and every scan warns about it. A plugin that's
 * installed but not enabled (it failed to start, couldn't reach its database, was disabled by hand) is an
 * error: its claims are probably real, they just can't be read.
 */
public final class ProtectionRegistry {

    /** Answers questions about installed plugins. The Bukkit version is {@link #bukkit(Path)}. */
    public interface PluginLookup {
        /** Whether the plugin is loaded and enabled. */
        boolean isEnabled(String pluginName);

        /** Whether the server knows the plugin at all, enabled or not. */
        boolean isInstalled(String pluginName);

        /** Whether {@code plugins/<folderName>} exists. */
        boolean hasDataFolder(String folderName);

        /** The plugin's version, or null if it isn't installed. */
        String version(String pluginName);

        static PluginLookup bukkit(Path pluginsFolder) {
            return new PluginLookup() {
                @Override
                public boolean isEnabled(String pluginName) {
                    return Bukkit.getPluginManager().isPluginEnabled(pluginName);
                }

                @Override
                public boolean isInstalled(String pluginName) {
                    return Bukkit.getPluginManager().getPlugin(pluginName) != null;
                }

                @Override
                public boolean hasDataFolder(String folderName) {
                    return Files.isDirectory(pluginsFolder.resolve(folderName));
                }

                @Override
                public String version(String pluginName) {
                    Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
                    return plugin == null ? null : plugin.getPluginMeta().getVersion();
                }
            };
        }
    }

    /** Creates provider instances. The default loads {@link ProviderSpec#className()} by reflection. */
    @FunctionalInterface
    public interface ProviderFactory {
        ProtectionProvider create(ProviderSpec spec) throws ReflectiveOperationException;

        static ProviderFactory reflective(ClassLoader loader) {
            return spec -> {
                Class<?> type = Class.forName(spec.className(), true, loader);
                Constructor<? extends ProtectionProvider> constructor =
                        type.asSubclass(ProtectionProvider.class).getDeclaredConstructor();
                constructor.setAccessible(true);
                return constructor.newInstance();
            };
        }
    }

    /** One provider that couldn't be read. {@code cause} is null for problems without an exception. */
    public record Failure(ProviderSpec spec, String message, Throwable cause) {
        /** "GriefDefender: message", for chat and the console. */
        public String describe() {
            return spec.name() + ": " + message;
        }
    }

    /**
     * Result of reading every claim plugin once.
     *
     * @param sources  one entry per active provider
     * @param failures providers whose areas should be protected but couldn't be read
     * @param notices  things that don't stop a scan but leave areas unprotected on purpose, such as an
     *                 installed plugin turned off in config.yml
     */
    public record ClaimSnapshot(List<SourceSnapshot> sources, List<Failure> failures, List<String> notices,
                                List<ProviderStatus> statuses) {
        public ClaimSnapshot {
            sources = List.copyOf(sources);
            failures = List.copyOf(failures);
            notices = List.copyOf(notices);
            statuses = List.copyOf(statuses);
        }
    }

    private final List<ProviderSpec> specs;
    private final PluginLookup lookup;
    private final ProviderFactory factory;
    private final Map<String, ProtectionProvider> instances = new ConcurrentHashMap<>();
    private volatile List<ProviderStatus> statuses = List.of();

    public ProtectionRegistry(List<ProviderSpec> specs, PluginLookup lookup, ProviderFactory factory) {
        this.specs = List.copyOf(specs);
        this.lookup = lookup;
        this.factory = factory;
    }

    public List<ProviderSpec> specs() {
        return specs;
    }

    /** Statuses from the last snapshot that asked to record them, empty before the first one. */
    public List<ProviderStatus> statuses() {
        return statuses;
    }

    /**
     * Reads every enabled claim plugin. Call on the global region thread (the main thread on Paper).
     * Never throws: failures are reported in the result.
     *
     * @param recordStatuses whether this snapshot updates {@link #statuses()}. Snapshots of only some
     *                       worlds (like {@code /dust check}) pass false so they don't replace the counts.
     */
    public synchronized ClaimSnapshot snapshot(List<World> worlds, ProtectionSettings settings, Instant now,
                                               boolean recordStatuses) {
        List<SourceSnapshot> sources = new ArrayList<>();
        List<Failure> failures = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        List<ProviderStatus> list = new ArrayList<>();
        for (ProviderSpec spec : specs) {
            ProtectionSettings.Provider config = settings.provider(spec.id());
            int padding = config.padding();
            boolean installed = lookup.isInstalled(spec.pluginName());
            String folder = installed ? null : leftoverFolder(spec);
            if (!installed && folder == null) {
                list.add(new ProviderStatus(spec, ProviderStatus.State.NOT_INSTALLED, null, 0, padding, null, null));
                continue;
            }
            if (!installed) {
                if (config.enabled()) {
                    notices.add(filesOnlyNotice(spec, folder));
                    list.add(new ProviderStatus(spec, ProviderStatus.State.FILES_ONLY, null, 0, padding, null, null));
                } else {
                    list.add(new ProviderStatus(spec, ProviderStatus.State.DISABLED, null, 0, padding, null, null));
                }
                continue;
            }
            String version = lookup.version(spec.pluginName());
            if (!config.enabled()) {
                notices.add(spec.name() + " is installed but turned off in config.yml (protection.providers."
                        + spec.id() + "), so its claims are NOT protected");
                list.add(new ProviderStatus(spec, ProviderStatus.State.DISABLED, version, 0, padding, null, null));
                continue;
            }
            Failure failure;
            if (!lookup.isEnabled(spec.pluginName())) {
                failure = new Failure(spec, spec.name() + " is installed but not enabled (it may have failed to"
                        + " start, check the startup log), so its claims can't be read.", null);
            } else if (!spec.supported()) {
                failure = new Failure(spec, "this version of ChunkDust can't read " + spec.name()
                        + " areas yet. Turn it off under protection.providers." + spec.id()
                        + " in config.yml to scan without protecting them.", null);
            } else {
                try {
                    List<ChunkRect> areas = read(spec, worlds);
                    sources.add(new SourceSnapshot(spec.id(), spec.name(), Verdict.KEEP_CLAIM, padding, false, areas));
                    list.add(new ProviderStatus(spec, ProviderStatus.State.ACTIVE, version, areas.size(), padding,
                            now, null));
                    continue;
                } catch (Exception | LinkageError e) {
                    failure = new Failure(spec, describe(e), e);
                }
            }
            failures.add(failure);
            list.add(new ProviderStatus(spec, ProviderStatus.State.ERROR, version, 0, padding, now, failure.message()));
        }
        if (recordStatuses) {
            statuses = List.copyOf(list);
        }
        return new ClaimSnapshot(sources, failures, notices, list);
    }

    static String filesOnlyNotice(ProviderSpec spec, String folder) {
        return spec.name() + " was found in the plugin files (plugins/" + folder + ") but isn't running,"
                + " so it's ignored and its claims are NOT protected. If it should be running, check the"
                + " startup log.";
    }

    /**
     * Which claim plugins a scan would use, without reading any claims. Cheap enough for any thread.
     *
     * @param running plugins that are loaded, enabled and turned on in config.yml
     * @param ignored plugins that only left a data folder behind (see {@link ProviderStatus.State#FILES_ONLY})
     */
    public record Detected(List<String> running, List<String> ignored) {
        public Detected {
            running = List.copyOf(running);
            ignored = List.copyOf(ignored);
        }
    }

    public Detected detect(ProtectionSettings settings) {
        List<String> running = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        for (ProviderSpec spec : specs) {
            if (!settings.provider(spec.id()).enabled()) {
                continue;
            }
            if (lookup.isInstalled(spec.pluginName())) {
                if (lookup.isEnabled(spec.pluginName())) {
                    running.add(spec.name());
                }
            } else if (leftoverFolder(spec) != null) {
                ignored.add(spec.name());
            }
        }
        return new Detected(running, ignored);
    }

    /** A data folder of the plugin that exists although the plugin isn't loaded, or null. */
    private String leftoverFolder(ProviderSpec spec) {
        for (String folder : spec.dataFolders()) {
            if (lookup.hasDataFolder(folder)) {
                return folder;
            }
        }
        return null;
    }

    private List<ChunkRect> read(ProviderSpec spec, List<World> worlds) throws Exception {
        ProtectionProvider provider = instances.get(spec.id());
        if (provider == null) {
            provider = factory.create(spec);
            instances.put(spec.id(), provider);
        }
        List<ChunkRect> areas = provider.snapshot(worlds, spec.id());
        if (areas == null) {
            throw new IllegalStateException("the provider returned no area list");
        }
        return List.copyOf(areas);
    }

    /** Short description of a failure, e.g. "NoSuchMethodError: ...". */
    static String describe(Throwable e) {
        Throwable shown = e;
        // Reflection wraps the interesting exception.
        if (e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null) {
            shown = e.getCause();
        }
        String message = shown.getMessage();
        return shown.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
