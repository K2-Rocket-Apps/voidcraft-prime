package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.model.fault.ShipResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * A quick, scripted pass over every subsystem the dev command suite exposes: installs a fixture
 * if one is not already present, then drives one real command per subsystem and checks that the
 * authoritative result is what the fixture's known geometry and ratings predict.
 *
 * <p>Every step calls the identical {@code DevFixtureRig} / {@code DevMutations} /
 * {@code DevInspections} paths the standalone commands use — this is not a second implementation
 * that could drift from them, it is a fixed sequence through the same one.
 */
final class DevSmokeTest {

    private DevSmokeTest() {
    }

    static List<SmokeCheck> run(DevCommandContext ctx, ShipHandle handle, ActorKey actor) {
        ShipKey ship = handle.ship();
        List<SmokeCheck> checks = new ArrayList<>();

        boolean fixtureAlreadyPresent = ctx.fixtures().isInstalled(ship);
        checks.add(check("fixture present", () -> {
            if (!fixtureAlreadyPresent) {
                DevFixtureRig.install(ctx, ship);
            }
            return ctx.fixtures().isInstalled(ship);
        }));

        checks.add(check("ship frame resolves", () -> {
            ShipResult<ShipFrame> frame = ctx.shipState().frameOf(handle);
            return frame.isAvailable();
        }));

        checks.add(check("component inspector sees the fixture", () -> {
            ComponentInspector.ShipInspection inspection = ctx.componentInspector().inspectShip(ship);
            return inspection.liveCount() >= 10;
        }));

        checks.add(check("power topology formed a network", () ->
                ctx.powerInspector().inspect(ship)
                        .map(inspection -> inspection.networkCount() >= 1)
                        .orElse(false)));

        // The three checks below are the ones the powered-flight rework added, and each names a
        // link of the chain that was broken: an over-declared rig tripped its own breaker into
        // separate networks, the split starved every thruster, and P6 then had nothing feasible to
        // answer a Helm intent with. They read authoritative state the live tick loop produced, so
        // they need the rig to have lived through at least one tick — the same "wait a couple of
        // ticks" the topology check above already assumes.
        checks.add(check("power trunk is intact: one network, breaker closed", () -> {
            boolean single = ctx.powerInspector().inspect(ship)
                    .map(inspection -> inspection.networkCount() == 1)
                    .orElse(false);
            return single && breakersClosed(ctx, ship);
        }));

        checks.add(check("every thruster is served by the real allocator", () -> {
            List<ComponentRecord> actuators =
                    ctx.registry().byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR);
            if (actuators.isEmpty()) {
                return false;
            }
            for (ComponentRecord actuator : actuators) {
                if (!(actuator.extension().orElse(null) instanceof ThrusterExtension extension)
                        || extension.powerFraction() <= 0.0) {
                    return false;
                }
            }
            return true;
        }));

        checks.add(check("propulsion has a feasible actuator set, nothing power-starved", () ->
                ctx.propulsionInspector().inspect(ship)
                        .map(inspection -> inspection.feasibleCount()
                                == ctx.registry()
                                        .byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR)
                                        .size()
                                && inspection.exclusionLines().stream()
                                        .noneMatch(line -> line.contains("POWER_STARVED")))
                        .orElse(false)));

        checks.add(check("reactor inspector reports the fixture reactor", () ->
                !ctx.reactorInspector().inspect(ship).isEmpty()));

        checks.add(check("shield bank has six regions", () ->
                ctx.shieldInspector().inspect(ship)
                        .map(inspection -> inspection.regionSummaries().size() == 6)
                        .orElse(false)));

        checks.add(check("two fixture stations are bound", () ->
                ctx.stationInspector().inspect(ship, ctx.tick()).stations().size() >= 2));

        Optional<ComponentKey> reactor = ctx.fixtures().get(ship).flatMap(record ->
                record.components().stream().findFirst());
        checks.add(check("reactor scram is admitted and takes effect", () -> {
            if (reactor.isEmpty()) {
                return false;
            }
            PowerResult<ReactorMode> result = ctx.reactorCommands().scram(
                    PowerCommandOrigin.SERVER, handle, actor, reactor.get(), 1L, ctx.tick());
            return result.isAvailable() && result.orElseThrow() == ReactorMode.SCRAMMED;
        }));

        // Put the reactor back. The scram above is a real command with a real consequence — zero
        // generation, and one tick later every actuator starved — so a smoke run that walked away
        // from it would leave the rig unflyable and make its own powered-flight checks fail on the
        // next run. Recovery is not instant (the profile's restart countdown still has to run), and
        // the walkthrough says so.
        checks.add(check("reactor restart is admitted, so the rig recovers", () -> {
            if (reactor.isEmpty()) {
                return false;
            }
            PowerResult<ReactorMode> result = ctx.reactorCommands().restart(
                    PowerCommandOrigin.SERVER, handle, actor, reactor.get(), 2L, ctx.tick());
            return result.isAvailable() && result.orElseThrow() == ReactorMode.RESTARTING;
        }));

        checks.add(check("shield resolves and commits a synthetic impact", () -> {
            Optional<Long> frameVersion = ctx.shields().boundFrameVersion(handle);
            if (frameVersion.isEmpty()) {
                return false;
            }
            ShipResult<ShipFrame> frame = ctx.shipState().frameOf(handle);
            if (!frame.isAvailable()) {
                return false;
            }
            WorldPoint impact = frame.orElseThrow().toWorld(new ModelPoint(0, 1, 0));
            ShieldResult<ShieldHitPlan> resolved = ctx.shieldCommands().resolveImpact(
                    ShieldCommandOrigin.SERVER, handle, frameVersion.get(), impact,
                    Optional.empty(), Optional.empty(), ShieldHitCause.FIXTURE, "smoke");
            if (!resolved.isAvailable()) {
                return false;
            }
            return ctx.shieldCommands()
                    .commit(ShieldCommandOrigin.SERVER, handle, resolved.orElseThrow(), ctx.tick())
                    .isAvailable();
        }));

        return checks;
    }

    /**
     * Whether every breaker on the ship is still closed.
     *
     * <p>A tripped breaker is how the protective path says the rig asked its trunk to carry more
     * than its ADR-0017 rating, and it is what split the old fixture's power line in two.
     */
    private static boolean breakersClosed(DevCommandContext ctx, ShipKey ship) {
        for (ComponentRecord node : ctx.registry().byCapability(ship, PowerTypes.POWER_CONNECTABLE)) {
            if (!node.typeId().equals(PowerTypes.BREAKER)) {
                continue;
            }
            if (!(node.extension().orElse(null) instanceof PowerLinkExtension link) || !link.closed()) {
                return false;
            }
        }
        return true;
    }

    private static SmokeCheck check(String name, BooleanSupplier assertion) {
        try {
            return new SmokeCheck(name, assertion.getAsBoolean(), Optional.empty());
        } catch (RuntimeException failure) {
            return new SmokeCheck(name, false, Optional.of(String.valueOf(failure.getMessage())));
        }
    }

    record SmokeCheck(String name, boolean passed, Optional<String> detail) {

        @Override
        public String toString() {
            String suffix = detail.map(text -> " (" + text + ")").orElse("");
            return (passed ? "[PASS] " : "[FAIL] ") + name + suffix;
        }
    }
}
