package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.warp.WarpRuntime;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Seen live (2026-12-28, bugs8.log): at every WARP scenario start her drive was armed, refused a tick later ("Warp
 * drive cannot arm: a reactor is overheating"), and armed again three seconds after. The first look was not blind: it
 * read her cores, and one stood just under its warning line. Her engineer's cap had been ordered but not yet taken
 * hold, and a core starts at its whole rating and ramps down to its cap, so that core was still heating and crossed
 * the line on the next tick, at the drive's own check.
 *
 * <p>This runs the scenario's own build in process (her real cores, power and thermal simulation, her engineer's cap)
 * with a drive that judges an arm from her cores as {@code WarpRuntime} does, through its own reading of them: on the
 * next tick, refused when a core is not producing, is overheated (at its warning heat or over) or has failed cooling,
 * or when her condition is critical. A normal start is armed once and
 * never refused, and her checklist never holds her, whichever way she goes ({@code scenario warp}, {@code transwarp}
 * and {@code riptide} share her build and her leg).
 */
class WarpScenarioStartTest {

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Her cores as the drive reads them: {@code WarpRuntime}'s own reading (final review 2, finding 9). */
    private static WarpFacts.CoreFacts cores(ScenarioHarness harness, ShipKey ship) {
        return WarpRuntime.coreOf(harness.reactors.last(ship));
    }

    /** The core half of her checklist's CORE check. */
    private static boolean ready(WarpFacts.CoreFacts cores) {
        return cores.producing() && !cores.overheated() && !cores.coolingFailed();
    }

    /**
     * What of her the drive refuses an arm for at VALIDATING ({@code WarpMachine.shipRefusal}) that a scenario start
     * could meet: her cores, and her condition.
     */
    private static Optional<String> refusal(ScenarioHarness harness, ShipKey ship) {
        WarpFacts.CoreFacts cores = cores(harness, ship);
        if (!cores.producing() || cores.scrammed() || cores.overheated() || cores.coolingFailed()) {
            return Optional.of(cores.toString());
        }
        if (WarpRuntime.unsafe(harness.shipConditions.current(ship))) {
            return Optional.of("UNSAFE_CONDITION " + harness.shipConditions.current(ship).causes());
        }
        return Optional.empty();
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aNormalStartIsArmedOnceAndNeverRefused(Warp.Kind kind) {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        List<Long> arms = new ArrayList<>();
        List<String> refusals = new ArrayList<>();
        List<String> held = new ArrayList<>();
        long[] tick = {0};
        boolean[] pending = {false};
        Warp.State[] state = {Warp.State.IDLE};
        ShipKey[] her = {null};
        Warp.Kind[] way = {Warp.Kind.NORMAL};
        WarpScenario.Orders drive = new WarpScenario.Orders() {
            @Override
            public List<String> navigation(String request) {
                return List.of("route confirmed");
            }

            @Override
            public List<String> drive(String request) {
                for (Warp.Kind each : Warp.Kind.values()) {
                    if (request.endsWith(" " + each.name().toLowerCase(java.util.Locale.ROOT))) {
                        way[0] = each;
                    }
                }
                if (request.endsWith(" arm")) {
                    arms.add(tick[0]);
                    pending[0] = true;
                }
                return List.of("ACCEPTED");
            }

            @Override
            public Warp.Progress progress(ShipKey ship) {
                her[0] = ship;
                return progress(state[0], List.of());
            }

            @Override
            public Warp.Progress readiness(ShipKey ship) {
                WarpFacts.CoreFacts cores = cores(harness, ship);
                if (!ready(cores)) {
                    held.add(tick[0] + " " + cores);
                }
                // ADR-0185: a shaped drive's core, read by the drive's own reading of her registry.
                boolean core = WarpRuntime.driveCores(harness.systems.registry(), ship).available(way[0]);
                if (!core) {
                    held.add(tick[0] + " no " + way[0] + " core");
                }
                return progress(Warp.State.IDLE, List.of(new Warp.Check(Warp.Refusal.CORE_OFFLINE, ready(cores)),
                        new Warp.Check(Warp.Refusal.NO_DRIVE_CORE, core)));
            }

            private Warp.Progress progress(Warp.State now, List<Warp.Check> checks) {
                return new Warp.Progress(0, now, Warp.Refusal.NONE, Warp.DropCause.NONE, "", "", 0, 0, 0, 0, false,
                        0f, 0f, checks, false, 0, 0, Warp.Refusal.NONE, List.of(), 0, way[0]);
            }

            @Override
            public Optional<WorldPoint> arrival(ShipKey ship) {
                return Optional.empty();
            }
        };
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new WarpScenario(false, kind, drive)), harness.systems, stage);
        harness.step(null);
        String id = new WarpScenario(false, kind, drive).id();
        manager.start(id, new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(UUID.randomUUID())));
        ScenarioRun run = manager.active().orElseThrow();
        for (int i = 0; i < 600 && state[0] == Warp.State.IDLE; i++) {
            tick[0] = i;
            harness.step(manager);
            assertTrue(!run.lifecycle().ended(), () -> "the scenario ended: " + run.failure());
            if (pending[0] && her[0] != null) {
                // The drive judges the arm on the next tick, at VALIDATING: that tick is counted as one.
                pending[0] = false;
                tick[0] = ++i;
                harness.step(manager);
                Optional<String> refused = refusal(harness, her[0]);
                if (refused.isPresent()) {
                    refusals.add(tick[0] + " " + refused.get());
                } else {
                    state[0] = Warp.State.CHARGING;
                }
            }
        }
        assertEquals(List.of(), refusals, () -> "armed at " + arms);
        assertEquals(1, arms.size(), arms::toString);
        assertEquals(Warp.State.CHARGING, state[0]);
        assertEquals(List.of(), held, "a normal start is never held by her checklist either");
    }
}
