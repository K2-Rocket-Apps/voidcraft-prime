package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The three emitter classes on the fake world, through the real tractor system's phases (ADR-0081 D1):
 * each pulls with its own force and reaches its own range, and several on one target add.
 *
 * <p>Both hulls are made two thousand tonnes, with inertia to match, so the shared acceleration limit
 * ({@code 20 m/s² × 2,000 t = 40 MN}) is above every class's cap and the pair's effective mass is about a
 * thousand tonnes: what caps a beam here is its class, and nothing else.
 */
class TractorEmitterClassesIntegrationTest {

    private static final double HEAVY_KG = 2_000_000.0;
    private static final double HEAVY_INERTIA = 2.0e9;
    private static final List<TractorTuning> CLASSES =
            List.of(TractorTuning.LIGHT, TractorTuning.STANDARD, TractorTuning.CAPITAL);

    @Test
    @DisplayName("each class pulls with its own force: a hull running from a light, standard or capital beam is"
            + " held at 0.5, 1.5 or 12 MN")
    void eachClassPullsWithItsOwnForce() {
        for (TractorTuning tuning : CLASSES) {
            TractorWorld rig = heavyPair();
            rig.emitter = install(rig, TractorWorld.EMITTER_CELL, tuning);
            assertTrue(rig.press(TractorMode.HOLD).isApplied(), tuning.grade());
            rig.ticks(TractorBehaviour.DEFAULT.latchRampTicks() + 2);
            TractorViews.Link settled = link(rig, rig.emitter).orElseThrow(() -> new AssertionError(
                    tuning.grade() + " never latched: " + rig.events));
            assertEquals(tuning.maxForceNewtons(), settled.forceCap(), 1e-6 * tuning.maxForceNewtons(),
                    tuning.grade() + "'s cap is its class's own");

            // The target runs at about twice what the beam can hold: the spring's damping asks about 2 × cap.
            double speed = tuning.maxForceNewtons() / 1.0e6;
            rig.world.setVelocities(rig.target, new WorldVector(speed, 0, 0), WorldVector.ZERO);
            rig.tick();
            TractorViews.Link held = link(rig, rig.emitter).orElseThrow(() -> new AssertionError(
                    tuning.grade() + " let go of a runner: " + rig.events));
            assertEquals(tuning.maxForceNewtons(), held.force().length(), 1e-6 * tuning.maxForceNewtons(),
                    tuning.grade() + " pulls with its own cap, no more and no less: " + held);
            assertTrue(held.strain() > 0.0, tuning.grade() + " is asked for more than it has: " + held);
        }
    }

    @Test
    @DisplayName("each class reaches its own range: 80 m is past a light beam's 64 m, 130 m past a standard"
            + " beam's 96 m, and both are inside a capital beam's 160 m")
    void eachClassReachesItsOwnRange() {
        record Case(double metres, TractorTuning tuning, boolean latches) {
        }
        for (Case row : List.of(
                new Case(80.0, TractorTuning.LIGHT, false),
                new Case(80.0, TractorTuning.STANDARD, true),
                new Case(80.0, TractorTuning.CAPITAL, true),
                new Case(130.0, TractorTuning.STANDARD, false),
                new Case(130.0, TractorTuning.CAPITAL, true))) {
            TractorWorld rig = heavyPair();
            rig.emitter = install(rig, TractorWorld.EMITTER_CELL, row.tuning());
            // The emitter's cell centre is at world x 4.5: the target's near face stands row.metres() from it.
            rig.world.reposition(rig.target, new WorldPoint(4.5 + row.metres(), 100, 0), Rotation.IDENTITY);
            assertTrue(rig.press(TractorMode.HOLD).isApplied());
            rig.ticks(2);
            String what = row.tuning().grade() + " at " + row.metres() + " m";
            TractorViews.Emitter view = emitter(rig, rig.emitter);
            if (row.latches()) {
                assertTrue(view.link().isPresent(), what + " did not latch: " + view);
                assertTrue(view.link().get().beamLength() > row.metres(), what + ": " + view.link().get());
            } else {
                assertTrue(view.link().isEmpty(), what + " latched past its range: " + view);
                assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), view.lastFault(),
                        what + ": its line ends at its range, short of the hull");
            }
        }
    }

    @Test
    @DisplayName("a light, a standard and a capital beam on one runner each pull within their own cap, each the same"
            + " share of it (plan 3.2: by what each can give, not evenly), and the runner is published their sum")
    void severalClassesOnOneTargetAdd() {
        TractorWorld rig = heavyPair();
        ComponentKey light = install(rig, new BlockCell(4, 1, 1), TractorTuning.LIGHT);
        ComponentKey standard = install(rig, new BlockCell(4, 1, 2), TractorTuning.STANDARD);
        ComponentKey capital = install(rig, new BlockCell(4, 1, 3), TractorTuning.CAPITAL);
        List<ComponentKey> emitters = List.of(light, standard, capital);
        for (ComponentKey emitter : emitters) {
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), emitter,
                    TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                    .isApplied());
        }
        // Tractor v2: each class boots and charges first; the capital one takes longest.
        rig.ticks(TractorTuning.CAPITAL.cycle().coldStartTicks() + TractorBehaviour.DEFAULT.latchRampTicks() + 2);
        // The group's damping asks about 6 MN of a 3 m/s runner: past the light and standard caps, inside the three
        // together. Each beam pulls its share of it, its own cap over the three caps.
        rig.world.setVelocities(rig.target, new WorldVector(3.0, 0, 0), WorldVector.ZERO);
        rig.tick();

        ModelVector sum = ModelVector.ZERO;
        for (int index = 0; index < emitters.size(); index++) {
            TractorTuning tuning = CLASSES.get(index);
            TractorViews.Link link = link(rig, emitters.get(index)).orElseThrow(() -> new AssertionError(
                    tuning.grade() + " is not holding: " + rig.events));
            assertEquals(rig.target, link.target());
            assertEquals(tuning.maxForceNewtons(), link.forceCap(), 1e-6 * tuning.maxForceNewtons(), tuning.grade());
            assertTrue(link.force().length() <= tuning.maxForceNewtons() * (1.0 + 1e-9),
                    tuning.grade() + " pulls past its own cap: " + link);
            sum = sum.plus(link.onTarget().forceNewtons());
        }
        TractorViews.Link lightLink = link(rig, light).orElseThrow();
        TractorViews.Link standardLink = link(rig, standard).orElseThrow();
        TractorViews.Link capitalLink = link(rig, capital).orElseThrow();
        double lightPart = lightLink.force().length() / TractorTuning.LIGHT.maxForceNewtons();
        double standardPart = standardLink.force().length() / TractorTuning.STANDARD.maxForceNewtons();
        double capitalPart = capitalLink.force().length() / TractorTuning.CAPITAL.maxForceNewtons();
        assertTrue(lightPart > 0.05 && lightPart < 1.0, "the light beam pulls part of its cap: " + lightLink);
        assertEquals(lightPart, standardPart, 0.02 * lightPart, "light and standard pull the same share of their caps");
        assertEquals(lightPart, capitalPart, 0.02 * lightPart, "light and capital pull the same share of their caps");
        assertTrue(capitalLink.force().length() > 2.0 * standardLink.force().length(),
                "the capital beam, which can give most, carries most: " + capitalLink);

        Wrench published = rig.propulsion.lastPublishedExternal(rig.target).orElseThrow();
        double total = lightLink.force().length() + standardLink.force().length() + capitalLink.force().length();
        assertEquals(sum.x(), published.forceNewtons().x(), 1e-6 * total);
        assertEquals(sum.y(), published.forceNewtons().y(), 1e-6 * total);
        assertEquals(sum.z(), published.forceNewtons().z(), 1e-6 * total);
        assertEquals(total, published.forceNewtons().length(), 0.01 * total,
                "three beams along one line add: " + published);
    }

    // ------------------------------------------------------------------ helpers

    /** The rig's two hulls, made two thousand tonnes each, with no emitter installed. */
    private static TractorWorld heavyPair() {
        TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
        heavy(rig, rig.source, new ModelPoint(2.5, 0.5, 2.5));
        heavy(rig, rig.target, new ModelPoint(2.5, 1.0, 2.5));
        return rig;
    }

    private static void heavy(TractorWorld rig, ShipKey ship, ModelPoint centre) {
        rig.world.setMass(ship, new MassProperties(HEAVY_KG, centre));
        rig.world.setMomentOfInertia(ship, new InertiaTensor(
                HEAVY_INERTIA, 0, 0, 0, HEAVY_INERTIA, 0, 0, 0, HEAVY_INERTIA));
    }

    /** One emitter of a class, pointing +X, as discovery registers a placed block of that class. */
    private static ComponentKey install(TractorWorld rig, BlockCell cell, TractorTuning tuning) {
        ComponentGrade grade = switch (tuning.grade()) {
            case "light" -> ComponentGrade.LIGHT;
            case "capital" -> ComponentGrade.CAPITAL;
            default -> ComponentGrade.STANDARD;
        };
        return rig.registry.registerGraded(rig.source, TractorTypes.EMITTER, grade,
                        new ComponentPlacement(cell, TractorWorld.PLUS_X), new ComponentHealth(100, 100),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)), ComponentCause.FIXTURE,
                        rig.world.tick())
                .orElseThrow().key();
    }

    private static TractorViews.Emitter emitter(TractorWorld rig, ComponentKey key) {
        return rig.tractors.emittersOf(rig.source).stream().filter(view -> view.emitter().equals(key))
                .findFirst().orElseThrow();
    }

    private static Optional<TractorViews.Link> link(TractorWorld rig, ComponentKey key) {
        return emitter(rig, key).link();
    }
}
