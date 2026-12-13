package dev.zorve.chunkdust.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.scan.Verdict;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProtectionRegistryTest {

    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final Instant NOW = Instant.parse("2026-12-13T13:55:03Z");

    private static final ProviderSpec ALPHA = new ProviderSpec("alpha", "Alpha", "AlphaClaims", "test.Alpha");
    private static final ProviderSpec BETA = new ProviderSpec("beta", "Beta", "BetaRegions", "test.Beta");
    private static final ProviderSpec GAMMA = new ProviderSpec("gamma", "Gamma", "GammaLand", null);

    /** Plugins that are installed and enabled, with their versions. */
    private static ProtectionRegistry.PluginLookup installed(Map<String, String> plugins) {
        return lookup(plugins, Set.of(), Set.of());
    }

    /**
     * A fake server.
     *
     * @param plugins     plugins the server knows, with their versions
     * @param notEnabled  known plugins that aren't enabled
     * @param dataFolders folders that exist under plugins/
     */
    private static ProtectionRegistry.PluginLookup lookup(Map<String, String> plugins, Set<String> notEnabled,
                                                          Set<String> dataFolders) {
        return new ProtectionRegistry.PluginLookup() {
            @Override
            public boolean isEnabled(String pluginName) {
                return plugins.containsKey(pluginName) && !notEnabled.contains(pluginName);
            }

            @Override
            public boolean isInstalled(String pluginName) {
                return plugins.containsKey(pluginName);
            }

            @Override
            public boolean hasDataFolder(String folderName) {
                return dataFolders.contains(folderName);
            }

            @Override
            public String version(String pluginName) {
                return plugins.get(pluginName);
            }
        };
    }

    private static ProtectionProvider areas(ChunkRect... rects) {
        return (worlds, id) -> List.of(rects);
    }

    private static ProtectionSettings settings(boolean abort, Map<String, ProtectionSettings.Provider> providers) {
        return new ProtectionSettings(1, providers, abort, true, true, true, 2);
    }

    @Test
    void statesAndAreas() {
        Map<String, String> plugins = Map.of("AlphaClaims", "2.0", "BetaRegions", "7.1");
        ChunkRect claim = ChunkRect.ofBlocks(WORLD, "world", 0, 0, 40, 40, "alpha", "Steve's claim");
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA, BETA, GAMMA), installed(plugins),
                spec -> spec == ALPHA ? areas(claim) : areas());
        ProtectionSettings config = settings(true, Map.of(
                "alpha", new ProtectionSettings.Provider(true, 3),
                "beta", new ProtectionSettings.Provider(false, 0)));

        assertEquals(List.of(), registry.statuses(), "nothing known before the first snapshot");
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), config, NOW, true);

        assertEquals(List.of(), result.failures());
        assertEquals(1, result.sources().size());
        SourceSnapshot alpha = result.sources().getFirst();
        assertEquals("alpha", alpha.id());
        assertEquals("Alpha", alpha.name());
        assertEquals(Verdict.KEEP_CLAIM, alpha.verdict());
        assertEquals(3, alpha.padding(), "own padding from config");
        assertEquals(List.of(claim), alpha.areas());

        List<ProviderStatus> statuses = result.statuses();
        assertEquals(statuses, registry.statuses());
        assertEquals(new ProviderStatus(ALPHA, ProviderStatus.State.ACTIVE, "2.0", 1, 3, NOW, null), statuses.get(0));
        assertEquals(new ProviderStatus(BETA, ProviderStatus.State.DISABLED, "7.1", 0, 0, null, null), statuses.get(1));
        assertEquals(new ProviderStatus(GAMMA, ProviderStatus.State.NOT_INSTALLED, null, 0, 1, null, null),
                statuses.get(2), "default padding when the config has no section");
    }

    @Test
    void providerClassIsOnlyCreatedWhenThePluginIsEnabled() {
        AtomicInteger created = new AtomicInteger();
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA, BETA), installed(Map.of("BetaRegions", "1")),
                spec -> {
                    created.incrementAndGet();
                    assertEquals(BETA, spec, "only the installed plugin's provider may be loaded");
                    return areas();
                });
        ProtectionSettings config = settings(true, Map.of());
        registry.snapshot(List.of(), config, NOW, true);
        registry.snapshot(List.of(), config, NOW, true);
        assertEquals(1, created.get(), "provider instances are reused");
    }

    @Test
    void unsupportedButInstalledPluginIsAnError() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(GAMMA), installed(Map.of("GammaLand", "5")),
                spec -> {
                    throw new AssertionError("there is no provider class to load");
                });
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);
        assertEquals(1, result.failures().size());
        assertNull(result.failures().getFirst().cause());
        assertTrue(result.failures().getFirst().describe().startsWith("Gamma: "));
        assertEquals(ProviderStatus.State.ERROR, result.statuses().getFirst().state());
        assertTrue(result.sources().isEmpty());

        // Turned off in config, it's simply skipped.
        ProtectionRegistry.ClaimSnapshot off = registry.snapshot(List.of(),
                settings(true, Map.of("gamma", new ProtectionSettings.Provider(false, 1))), NOW, true);
        assertTrue(off.failures().isEmpty());
        assertEquals(ProviderStatus.State.DISABLED, off.statuses().getFirst().state());
    }

    @Test
    void everyKindOfFailureIsCaught() {
        List<Throwable> failures = List.of(
                new IllegalStateException("claims not loaded"),
                new NoSuchMethodError("com.example.Claim.getLesserBoundaryCorner()"),
                new NoClassDefFoundError("com/example/Claim"),
                new ExceptionInInitializerError("static init"),
                new Exception("checked"));
        for (Throwable failure : failures) {
            ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA, BETA),
                    installed(Map.of("AlphaClaims", "1", "BetaRegions", "1")),
                    spec -> spec == ALPHA ? (worlds, id) -> {
                        sneakyThrow(failure);
                        return List.of();
                    } : areas());
            ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);
            assertEquals(1, result.failures().size(), failure.toString());
            ProtectionRegistry.Failure f = result.failures().getFirst();
            assertSame(failure, f.cause());
            assertTrue(f.message().startsWith(failure.getClass().getSimpleName()), f.message());
            assertEquals(ProviderStatus.State.ERROR, result.statuses().get(0).state());
            assertEquals(f.message(), result.statuses().get(0).error());
            assertEquals(ProviderStatus.State.ACTIVE, result.statuses().get(1).state(), "others still run");
            assertEquals(List.of("beta"), result.sources().stream().map(SourceSnapshot::id).toList());
        }
    }

    @Test
    void failingToLoadTheProviderClassIsAnError() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA), installed(Map.of("AlphaClaims", "1")),
                ProtectionRegistry.ProviderFactory.reflective(getClass().getClassLoader()));
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);
        assertEquals(1, result.failures().size());
        assertTrue(result.failures().getFirst().message().startsWith("ClassNotFoundException"));
    }

    @Test
    void nullAreaListIsAnError() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA), installed(Map.of("AlphaClaims", "1")),
                spec -> (worlds, id) -> null);
        assertEquals(1, registry.snapshot(List.of(), settings(true, Map.of()), NOW, true).failures().size());
    }

    @Test
    void providerFailureAbortsTheSnapshot() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA), installed(Map.of("AlphaClaims", "1")),
                spec -> (worlds, id) -> {
                    throw new NoSuchMethodError("Claim.getLesserBoundaryCorner()");
                });
        ProtectionSettings abort = settings(true, Map.of());
        ProtectionRegistry.ClaimSnapshot claims = registry.snapshot(List.of(), abort, NOW, true);
        List<String> problems = claims.failures().stream().map(ProtectionRegistry.Failure::describe).toList();

        ProtectionException e = assertThrows(ProtectionException.class,
                () -> ProtectionService.finish(NOW, claims.sources(), problems, List.of(), abort));
        assertEquals(List.of("Alpha: NoSuchMethodError: Claim.getLesserBoundaryCorner()"), e.problems());
    }

    @Test
    void withAbortOffFailuresBecomeWarnings() throws ProtectionException {
        SourceSnapshot zones = new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true,
                List.of());
        ProtectionService.Result result = ProtectionService.finish(NOW, List.of(zones), List.of("Alpha: broken"),
                List.of("Beta is turned off"), settings(false, Map.of()));
        assertEquals(List.of("Beta is turned off", "NOT protected (abort-if-provider-fails is off): Alpha: broken"),
                result.warnings(), "notices first, then the problems that were let through");
        assertEquals(List.of(zones), result.snapshot().sources());

        ProtectionService.Result clean = ProtectionService.finish(NOW, List.of(zones), List.of(), List.of(),
                settings(true, Map.of()));
        assertTrue(clean.warnings().isEmpty());
        assertEquals(NOW, clean.snapshot().takenAt());
    }

    @Test
    void noticesNeverAbort() throws ProtectionException {
        ProtectionService.Result result = ProtectionService.finish(NOW, List.of(), List.of(),
                List.of("Beta is installed but turned off"), settings(true, Map.of()));
        assertEquals(List.of("Beta is installed but turned off"), result.warnings());
    }

    @Test
    void installedButNotEnabledIsAnError() {
        AtomicInteger created = new AtomicInteger();
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA),
                lookup(Map.of("AlphaClaims", "2.0"), Set.of("AlphaClaims"), Set.of("AlphaClaims")),
                spec -> {
                    created.incrementAndGet();
                    return areas();
                });
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);

        assertEquals(0, created.get(), "a disabled plugin's classes are never touched");
        assertEquals(1, result.failures().size());
        assertTrue(result.failures().getFirst().describe().contains("installed but not enabled"),
                result.failures().getFirst().describe());
        ProviderStatus status = result.statuses().getFirst();
        assertEquals(ProviderStatus.State.ERROR, status.state());
        assertEquals("2.0", status.pluginVersion());
        assertTrue(result.sources().isEmpty());

        // Turned off in config: no failure, but a notice that its claims aren't protected.
        ProtectionRegistry.ClaimSnapshot off = registry.snapshot(List.of(),
                settings(true, Map.of("alpha", new ProtectionSettings.Provider(false, 1))), NOW, true);
        assertTrue(off.failures().isEmpty());
        assertEquals(ProviderStatus.State.DISABLED, off.statuses().getFirst().state());
        assertEquals(1, off.notices().size());
        assertTrue(off.notices().getFirst().contains("Alpha is installed but turned off"), off.notices().getFirst());
    }

    @Test
    void leftoverDataFolderWithoutThePluginIsIgnoredWithANotice() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA, BETA),
                lookup(Map.of(), Set.of(), Set.of("AlphaClaims")), spec -> {
                    throw new AssertionError("nothing is loaded");
                });
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);
        assertTrue(result.failures().isEmpty(), "a leftover folder never stops a scan");
        assertTrue(result.sources().isEmpty());
        assertEquals(1, result.notices().size());
        String notice = result.notices().getFirst();
        assertTrue(notice.contains("Alpha was found in the plugin files (plugins/AlphaClaims)"), notice);
        assertTrue(notice.contains("ignored"), notice);
        assertEquals(ProviderStatus.State.FILES_ONLY, result.statuses().get(0).state());
        assertEquals(ProviderStatus.State.NOT_INSTALLED, result.statuses().get(1).state(), "no folder, no plugin");

        ProtectionRegistry.Detected detected = registry.detect(settings(true, Map.of()));
        assertEquals(List.of(), detected.running());
        assertEquals(List.of("Alpha"), detected.ignored());

        // Turned off in config: no notice at all.
        ProtectionSettings off = settings(true, Map.of("alpha", new ProtectionSettings.Provider(false, 1)));
        ProtectionRegistry.ClaimSnapshot offResult = registry.snapshot(List.of(), off, NOW, true);
        assertTrue(offResult.failures().isEmpty());
        assertTrue(offResult.notices().isEmpty());
        assertEquals(ProviderStatus.State.DISABLED, offResult.statuses().getFirst().state());
        assertEquals(List.of(), registry.detect(off).ignored());
    }

    @Test
    void detectListsRunningPluginsTurnedOnInConfig() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA, BETA, GAMMA),
                lookup(Map.of("AlphaClaims", "2.0", "BetaRegions", "7.1"), Set.of("BetaRegions"), Set.of()),
                spec -> {
                    throw new AssertionError("detect never loads providers");
                });
        ProtectionRegistry.Detected detected = registry.detect(settings(true, Map.of()));
        assertEquals(List.of("Alpha"), detected.running(), "Beta is installed but not enabled");
        assertEquals(List.of(), detected.ignored());

        ProtectionRegistry.Detected off = registry.detect(
                settings(true, Map.of("alpha", new ProtectionSettings.Provider(false, 1))));
        assertEquals(List.of(), off.running());
    }

    @Test
    void griefPreventionsDataFolderCounts() {
        ProviderSpec gp = ProviderSpec.byId("griefprevention");
        assertTrue(gp.dataFolders().contains("GriefPreventionData"), gp.dataFolders().toString());
        ProtectionRegistry registry = new ProtectionRegistry(List.of(gp),
                lookup(Map.of(), Set.of(), Set.of("GriefPreventionData")), spec -> {
                    throw new AssertionError("nothing is loaded");
                });
        ProtectionRegistry.ClaimSnapshot result = registry.snapshot(List.of(), settings(true, Map.of()), NOW, true);
        assertTrue(result.failures().isEmpty());
        assertEquals(ProviderStatus.State.FILES_ONLY, result.statuses().getFirst().state());
        assertTrue(result.notices().getFirst().contains("plugins/GriefPreventionData"), result.notices().getFirst());
    }

    @Test
    void snapshotsCanLeaveTheStatusesAlone() {
        ProtectionRegistry registry = new ProtectionRegistry(List.of(ALPHA), installed(Map.of("AlphaClaims", "1")),
                spec -> areas());
        ProtectionSettings config = settings(true, Map.of());
        ProtectionRegistry.ClaimSnapshot first = registry.snapshot(List.of(), config, NOW, true);
        assertEquals(first.statuses(), registry.statuses());

        ProtectionRegistry.ClaimSnapshot check = registry.snapshot(List.of(), config, NOW.plusSeconds(5), false);
        assertEquals(NOW.plusSeconds(5), check.statuses().getFirst().lastSnapshot(), "the result still has them");
        assertEquals(first.statuses(), registry.statuses(), "but the stored statuses didn't change");
    }

    @Test
    void knownProvidersAreConsistent() throws ClassNotFoundException {
        Set<String> ids = new java.util.HashSet<>();
        for (ProviderSpec spec : ProviderSpec.KNOWN) {
            assertTrue(ids.add(spec.id()), "duplicate id " + spec.id());
            assertSame(spec, ProviderSpec.byId(spec.id()));
            assertFalse(spec.id().isBlank());
            if (spec.supported()) {
                // Loading without initializing doesn't touch the claim plugin's classes, which aren't on the
                // test classpath, but proves the class name is right.
                Class<?> type = Class.forName(spec.className(), false, getClass().getClassLoader());
                assertTrue(ProtectionProvider.class.isAssignableFrom(type), spec.className());
            }
        }
        assertNotNull(ProviderSpec.byId("griefdefender"));
        assertNotNull(ProviderSpec.byId("worldguard"));
        assertNotNull(ProviderSpec.byId("griefprevention"));
        assertNull(ProviderSpec.byId("nope"));
    }

    @Test
    void settingsFallBackToDefaultPadding() {
        Map<String, ProtectionSettings.Provider> own = new HashMap<>();
        own.put("alpha", new ProtectionSettings.Provider(false, 4));
        ProtectionSettings config = new ProtectionSettings(2, own, true, true, false, false, 2);
        assertEquals(new ProtectionSettings.Provider(false, 4), config.provider("alpha"));
        assertEquals(new ProtectionSettings.Provider(true, 2), config.provider("beta"));
        assertFalse(config.playerPoints());
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable t) throws T {
        throw (T) t;
    }
}
