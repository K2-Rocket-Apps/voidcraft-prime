package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.HullBoxes;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetSystem;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 3.1 to 3.4: a seat's chosen aim is where every mount is laid, carried from the target's believed pose into the
 * firing ship's model space. The target is SweepFixtures' fitted hull 200 m off: its engine sits at cell (0, 0, 8).
 */
class SeatAimChosenAimTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final WorldPoint THERE = new WorldPoint(0, 64, -200);
    private static final TickStamp NOW = new TickStamp(410L);
    private static final ShipHandle OWN = new ShipHandle(SweepFixtures.OBSERVER_SHIP, ShipEpoch.INITIAL);

    private final SweepFixtures.World fixture = new SweepFixtures.World();
    private final ObserverContext tactical =
            SweepFixtures.observer(2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
    private final StationSession session = new StationSession(new SessionKey(2L, 1L), new ActorKey(2L),
            SweepFixtures.OBSERVER_SHIP, new StationId(2L), StationRoles.TACTICAL, StationAccessMode.PHYSICAL,
            SessionState.OPEN, 0L, 0L);
    private final TargetDesignationRegistry designations = new TargetDesignationRegistry();
    private final ShipFrame ownFrame = SweepFixtures.frameAt(ORIGIN);
    private final ShipFrame theirFrame = SweepFixtures.frameAt(THERE);

    private SeatAim aim() {
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, THERE, EmissionProfile.SILENT));
        fixture.ledger.register(tactical);
        fixture.run(10L, 400);
        TargetSolutionService solutions =
                new TargetSolutionService(fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
        ShipStatePort ships = new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
                return ShipResult.of(ownFrame);
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
                throw new AssertionError("not read");
            }
        };
        HullBoxes hulls = ship -> ship.equals(SweepFixtures.TARGET_SHIP)
                ? Optional.of(HullBox.of(theirFrame, new ModelPoint(0, 0, 0), new ModelVector(6, 4, 12)))
                : Optional.empty();
        return SeatAim.of(observer -> Optional.of(tactical), designations, solutions, ships, hulls);
    }

    private ContactToken token() {
        return fixture.ledger.knowledgeOf(tactical.id()).orElseThrow().of(SweepFixtures.TARGET_SHIP).orElseThrow()
                .token();
    }

    private WorldPoint believedCentre() {
        return fixture.ledger.knowledgeOf(tactical.id()).orElseThrow().of(SweepFixtures.TARGET_SHIP).orElseThrow()
                .estimate().position();
    }

    private static void near(ModelPoint expected, ModelPoint actual) {
        assertEquals(expected.x(), actual.x(), 1e-6, "x of " + actual);
        assertEquals(expected.y(), actual.y(), 1e-6, "y of " + actual);
        assertEquals(expected.z(), actual.z(), 1e-6, "z of " + actual);
    }

    @Test
    @DisplayName("a system aim lays every mount on that system's entry, where the seat believes it")
    void aSystemAimIsLaidOnItsEntry() {
        SeatAim seatAim = aim();
        designations.designate(tactical.id(),
                TargetDesignation.of(token(), new AimSpec.SystemClass(TargetSystem.PROPULSION), NOW));
        SeatAim.Target target = seatAim.designated(session, OWN, NOW).orElseThrow();
        WorldPoint engine = AimPoints.cell(theirFrame, believedCentre().minus(THERE), new BlockCell(0, 0, 8));
        near(ownFrame.toModel(engine), target.believedModel());
        assertEquals(new ModelVector(0.5, 0.5, 8.5), target.guidanceAim().orElseThrow().offset());
        assertTrue(target.box().isEmpty(), "the planner must not move the guns off the chosen point");
        assertEquals(Math.sqrt(3.0) / 2.0, target.reachMetres(), 1e-12, "one cell");
    }

    @Test
    @DisplayName("an area aim lays every mount on the face of that area the gun sees")
    void anAreaAimIsLaidOnItsFace() {
        SeatAim seatAim = aim();
        designations.designate(tactical.id(),
                TargetDesignation.of(token(), new AimSpec.Area(HullArea.STERN_UPPER), NOW));
        SeatAim.Target target = seatAim.designated(session, OWN, NOW).orElseThrow();
        HullBox believed = HullBox.of(theirFrame, new ModelPoint(0, 0, 0), new ModelVector(6, 4, 12))
                .movedBy(believedCentre().minus(THERE));
        WorldPoint area = AimPoints.area(believed, HullArea.STERN_UPPER, ORIGIN);
        near(ownFrame.toModel(area), target.believedModel());
        assertEquals(theirFrame.toModel(area.minus(believedCentre())), target.guidanceAim().orElseThrow().offset());
    }

    @Test
    @DisplayName("a centre aim keeps ADR-0095 D7: the believed centre with her box")
    void aCentreAimKeepsTheBox() {
        SeatAim seatAim = aim();
        designations.designate(tactical.id(), TargetDesignation.ofHull(token(), NOW));
        SeatAim.Target target = seatAim.designated(session, OWN, NOW).orElseThrow();
        near(ownFrame.toModel(believedCentre()), target.believedModel());
        assertTrue(target.box().isPresent());
        assertTrue(target.guidanceAim().isEmpty());
    }
}
