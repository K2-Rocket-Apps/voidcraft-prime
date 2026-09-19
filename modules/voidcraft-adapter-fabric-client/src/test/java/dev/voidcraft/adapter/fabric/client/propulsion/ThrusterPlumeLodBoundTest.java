package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The two numbers the model and the transport each hold a copy of, pinned against one another.
 *
 * <p>{@code ThrusterPlumeStyle} may not name a transport module, so it carries its own copy of the
 * interest radius; this is the module that can see both, which makes it the module where a drift
 * between them has to fail. The same argument {@code WeaponBeamLodBoundTest} makes for the beam
 * renderer, and for the same reason: a model copy that crept past the broadcast radius would draw
 * plumes for burns no server ever announced.
 */
class ThrusterPlumeLodBoundTest {

    @Test
    @DisplayName("the model's draw bound is the radius the server broadcasts inside")
    void drawBoundIsTheInterestRadius() {
        assertEquals(
                ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES,
                ThrusterPlumeStyle.MAX_DRAW_METRES,
                0.0);
    }

    @Test
    @DisplayName("every style collapses to glows well inside the radius it may draw at all")
    void everyStyleCollapsesInsideTheRadius() {
        for (ActuatorClass actuatorClass : ActuatorClass.values()) {
            ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(actuatorClass);
            assertTrue(
                    style.lodAggregateMetres() < ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES,
                    actuatorClass.name());
        }
    }

    @Test
    @DisplayName("a ship past the interest radius contributes nothing to the frame")
    void pastTheRadiusNothingIsDrawn() {
        ThrusterPlumeDetail detail = ThrusterPlumeDetail.select(
                ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES,
                ThrusterPlumeStyle.mainEngineDefaults().lodAggregateMetres(),
                ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES);

        assertEquals(ThrusterPlumeDetail.CULLED, detail);
    }

    @Test
    @DisplayName("the worst frame is the global cap's worth of quads, whatever the fleet is doing")
    void worstFrameIsTheDerivedCeiling() {
        int shipCount = ThrusterPlumeStyle.MAX_PLUMES_TOTAL
                / ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        int quads = 0;
        for (int ship = 0; ship < shipCount; ship++) {
            List<ThrusterPlumeGeometry.Emission> bank = new ArrayList<>();
            for (int index = 0; index < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; index++) {
                bank.add(new ThrusterPlumeGeometry.Emission(
                        ActuatorPlumeSample.of(
                                new ModelPoint(index, 0.0, -8.0),
                                new ModelVector(0.0, 0.0, 1.0),
                                ActuatorClass.MAIN_ENGINE,
                                1.0,
                                false),
                        1.0));
            }
            quads += ThrusterPlumeGeometry.buildShip(
                    new Matrix4d(), bank, ThrusterPlumeDetail.FULL,
                    ThrusterPlumeGeometry.ORIGIN).size();
        }

        assertEquals(ThrusterPlumeStyle.MAX_QUADS_PER_FRAME, quads);
    }

    @Test
    @DisplayName("a frame assembled by the store cannot exceed the ceiling either")
    void aStoreAssembledFrameHoldsTheCeiling() {
        // The arithmetic above builds emissions by hand. This drives the real store the way a
        // fleet fight does — every hull rotating its whole bank, so live and fading plumes exist
        // together — and counts what the renderer would actually be handed.
        ThrusterPlumeEffects effects = new ThrusterPlumeEffects();
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        int hulls = ThrusterPlumeStyle.MAX_PLUMES_TOTAL / cap + 4;
        for (int hull = 0; hull < hulls; hull++) {
            effects.accept(hull, bank(cap, hull * 100.0), 100L + hull);
            effects.accept(hull, bank(cap, hull * 100.0 + 50.0), 101L + hull);
        }

        long frame = 101L + hulls;
        int quads = 0;
        for (ThrusterPlumeEffects.ShipExhaust ship : effects.exhaust(frame, 0.0)) {
            quads += ship.plumes().size() * ThrusterPlumeStyle.QUADS_PER_PLUME;
        }

        assertTrue(
                quads <= ThrusterPlumeStyle.MAX_QUADS_PER_FRAME,
                "a fleet frame wanted " + quads + " quads");
        assertTrue(quads > 0);
    }

    private static List<ActuatorPlumeSample> bank(int count, double firstX) {
        List<ActuatorPlumeSample> plumes = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            plumes.add(ActuatorPlumeSample.of(
                    new ModelPoint(firstX + index, 0.0, -8.0),
                    new ModelVector(0.0, 0.0, 1.0),
                    ActuatorClass.MAIN_ENGINE,
                    0.9,
                    false));
        }
        return plumes;
    }

    @Test
    @DisplayName("the same fleet seen from far away costs a fraction of that")
    void distanceCostsFarLessThanTheCeiling() {
        int shipCount = ThrusterPlumeStyle.MAX_PLUMES_TOTAL
                / ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        int quads = 0;
        for (int ship = 0; ship < shipCount; ship++) {
            List<ThrusterPlumeGeometry.Emission> bank = new ArrayList<>();
            for (int index = 0; index < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; index++) {
                bank.add(new ThrusterPlumeGeometry.Emission(
                        ActuatorPlumeSample.of(
                                new ModelPoint(index, 0.0, -8.0),
                                new ModelVector(0.0, 0.0, 1.0),
                                ActuatorClass.MAIN_ENGINE,
                                1.0,
                                false),
                        1.0));
            }
            quads += ThrusterPlumeGeometry.buildShip(
                    new Matrix4d(), bank, ThrusterPlumeDetail.AGGREGATE,
                    ThrusterPlumeGeometry.ORIGIN).size();
        }

        assertEquals(shipCount * ThrusterPlumeStyle.AGGREGATE_GLOWS_PER_SHIP, quads);
        assertTrue(quads < ThrusterPlumeStyle.MAX_QUADS_PER_FRAME / 4);
    }
}
