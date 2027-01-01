package dev.voidcraft.bootstrap.ewar;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.ProductionWiring;
import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36's composition-root wiring, asserted at the one place it exists.
 *
 * <p>This repository's most-repeated review finding is a system wired into tests and not into
 * {@code VoidcraftBootstrap}, and this issue produced three of them before anybody noticed: the
 * power allocator had no branch for emitters, so nothing would ever have radiated on a live server;
 * nothing created a decoy; and the fixture rig — the only path by which a gameplay component
 * reaches a running game — installed neither emitter type. Each was found by a human-style reading
 * of the diff rather than by a failing test, because no test could fail.
 *
 * <p>So these assertions read the composition root's own source text, exactly as
 * {@code GuidedWeaponsBootstrapWiringTest} does and for the same reason: {@code startRuntime} builds
 * a real server-backed adapter and exposes no seam a plain JVM test can drive it through. Deleting
 * any line named here fails this test, and nothing else in the repository would notice.
 */
class LockEwarBootstrapWiringTest {

    @Test
    @DisplayName("both emitter types register alongside every other component type without conflict")
    void emitterTypesRegisterWithoutConflict() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        assertDoesNotThrow(() -> {
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            ThrusterTypes.registerInto(catalog);
            PowerTypes.registerInto(catalog);
            WeaponTypes.registerInto(catalog);
            AtmosphereTypes.registerInto(catalog);
            LauncherTypes.registerInto(catalog);
            PointDefenseTypes.registerInto(catalog);
            SensorTypes.registerInto(catalog);
            EwarTypes.registerInto(catalog);
        });
        assertTrue(catalog.contains(EwarTypes.JAMMER_ARRAY));
        assertTrue(catalog.contains(EwarTypes.DECOY_LAUNCHER));
    }

    @Test
    @DisplayName("the composition root registers the emitter types, or nothing can be installed")
    void emitterTypesAreRegisteredInProduction() {
        // c93293e5d: the types are in the one list the composition root composes from.
        ProductionWiring.assertTheRootComposesFromTheOneList(compositionRootSource());
        for (var type : java.util.List.of(EwarTypes.JAMMER_ARRAY, EwarTypes.DECOY_LAUNCHER)) {
            ProductionWiring.assertRegistered(type, "without " + type + " the catalog refuses an emitter as"
                    + " UNKNOWN_TYPE and the fixture rig cannot install one");
        }
    }

    @Test
    @DisplayName("every tick-phase call this issue adds is present, in a phase that reads it in time")
    void theTickPipelineRunsEveryNewSystem() {
        String source = compositionRootSource();

        assertTrue(source.contains("active.ewar().declareDemand("),
                "emitter demand must be declared in P3 or the allocation solve reads last tick's");
        assertTrue(source.contains("active.ewar().solve("),
                "emitter heat and its thermal trip must advance in P6");
        assertTrue(source.contains("active.decoyLaunchers().launch("),
                "without this nothing ever creates a spoof projection");
        assertTrue(source.contains("active.interference().publish(active.ewar().buildField("),
                "the field every consumer reads must be republished each tick");
        assertTrue(source.contains("active.ewar().installSpoofEffects("),
                "barrage jamming reaches the sweep only through the overlay");
        assertTrue(source.contains("active.locks().tick("),
                "without this no lock ever acquires, degrades or breaks in production");
        // Issue #161 fans the one hook slot out to the alert feed as well, diagnostics first.
        assertTrue(source.contains("locks.useEventHook(HookFanout.locks(new LockChangeDiagnostics(), shipAlertFeed))"),
                "without this the lock causal record has no consumer at all on the server");
        assertTrue(source.contains("active.decoyContacts().merge("),
                "without this a decoy launcher spends power, heat and a cooldown to fill a store "
                        + "nothing reads, which is the gap Issue #36 shipped with");

        int publish = source.indexOf("active.interference().publish(");
        int install = source.indexOf("active.ewar().installSpoofEffects(");
        int sweep = source.indexOf("active.sensorDriver().tick(");
        int locks = source.indexOf("active.locks().tick(");
        int launches = source.indexOf("active.launchers().resolveLaunches(");
        assertTrue(publish < sweep && install < sweep,
                "the field and the spoof effects must be in place before the sweep reads them, or "
                        + "every effect lands a tick late");
        int decoys = source.indexOf("active.decoyContacts().merge(");
        assertTrue(sweep < decoys,
                "a decoy is merged after the sweep, so it is observed against this tick's "
                        + "knowledge and after the share pass the sweep runs");
        assertTrue(decoys < locks,
                "and before locks, so fire control can lock a decoy on the tick it appears");
        assertTrue(sweep < locks,
                "locks must advance on the knowledge this tick's sweep produced");
        assertTrue(locks < launches,
                "a launcher resolving must read a lock this tick's own lock pass already moved");
    }

    @Test
    @DisplayName("every store this issue adds is reclaimed when the thing it is keyed by goes")
    void everyNewStoreIsReclaimed() {
        String source = compositionRootSource();

        assertTrue(source.contains("addRetirementHook(observer -> locks.retire("),
                "a lock outliving its seat is server state a player grows by standing up");
        assertTrue(source.contains("addRetirementHook(spoofProjections::retire)"),
                "so is a decoy outliving the seat that believed it");
        assertTrue(source.contains("locks.targetGone("),
                "a destroyed ship's locks must be released outright rather than decaying out "
                        + "several seconds later under the wrong cause");
        assertTrue(source.contains("ewar.forgetShip("),
                "per-ship emitter heat and cooldown state must go when the hull does");
        assertTrue(source.contains("spoofProjections.forgetEmitter("),
                "a destroyed jammer's decoys must go with it; a merge refreshes a track rather "
                        + "than letting it age, so without this the victim keeps a live plotted "
                        + "contact placed by a ship that no longer exists");
    }

    @Test
    @DisplayName("every consumer of the interference field is actually given it")
    void everyConsumerReadsTheField() {
        String source = compositionRootSource();

        assertTrue(source.contains("locks.useInterference(interference)"),
                "without this a lock is never degraded by anything");
        assertTrue(source.contains("lockQuality.useInterference(interference)"),
                "without this an unlocked shot dodges jamming entirely");
        assertTrue(source.contains("pointDefense.useInterference(interference)"),
                "without this a jammed ship intercepts as well as an unjammed one");
    }

    @Test
    @DisplayName("the two new station commands have handlers, or the command bus refuses to start")
    void bothStationHandlersAreRegistered() {
        String source = compositionRootSource();

        assertTrue(source.contains("stationBus.register(new EwarModeHandler("),
                "Science cannot command an emitter's mode without this");
        assertTrue(source.contains("stationBus.register(new TargetReleaseHandler("),
                "Tactical cannot let go of a designation without this");
    }

    /**
     * The composition root's own source, located from the compiled class rather than from a relative
     * path, so the test does not depend on which directory Gradle happened to fork the JVM in.
     */
    private static String compositionRootSource() {
        Path candidate = classRootOf(VoidcraftBootstrap.class);
        Path relative = Path.of(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException(
                "could not locate " + relative + " above " + classRootOf(VoidcraftBootstrap.class));
    }

    private static Path classRootOf(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled classes for " + type, e);
        }
    }
}
