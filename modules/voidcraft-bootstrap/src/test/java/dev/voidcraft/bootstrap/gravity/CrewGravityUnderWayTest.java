package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.application.gravity.CrewGravityService.PoseVerdict;
import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Issue #513: crew walking a ship's deck while she flies were let go by her field.
 *
 * <p>The mechanism, reproduced deterministically. A held player's client places them in the world through its own
 * view of her transform, which lags the server's by the round trip; the server read that world position back into her
 * frame through its <i>current</i> transform, so it found the feet her speed times the lag aft of where they stood.
 * The owner saw it on the Endeavour at about 50 m/s and on the Tempest and the Cosco at about 200. The fix judges the
 * feet the client reports in her frame, believed only within her motion over a lag allowance of the world position it
 * sent.
 *
 * <p>Her deck here is the Endeavour's bridge in size: 21 wide and 16 long, a field over all of it.
 */
class CrewGravityUnderWayTest {

    private static final double EYE = 1.62;
    private static final double DECK_TOP = 11.0;
    private static final WorldPoint START = new WorldPoint(-8000, 120, -9000);

    private FakeShipWorld world;
    private ShipKey ship;
    private CrewGravityService service;

    @BeforeEach
    void buildBridge() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 21; x++) {
            for (int z = 0; z < 16; z++) {
                deck.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(10, 10, 8), START,
                Rotation.IDENTITY, 1.0), new MassProperties(2_492_800.0, new ModelPoint(10, 10, 8)), deck);
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        GravityGeneratorTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        registry.register(ship, GravityGeneratorTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(10, 11, 8), GravityGeneratorDiscoveryRules.UP),
                GravityGeneratorDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
        service = new CrewGravityService(world.state(), world.blocks(),
                new ArtificialGravity(registry, (owner, generator) -> true));
    }

    /** She flies along her own +z (her bow) at a speed; returns her frame after {@code ticks} ticks. */
    private void flyTo(double metresPerSecond, int ticks) {
        world.reposition(ship, new WorldPoint(START.x(), START.y(), START.z() + metresPerSecond * ticks / 20.0),
                Rotation.IDENTITY);
        world.setVelocities(ship, new WorldVector(0, 0, metresPerSecond), WorldVector.ZERO);
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    /** Where a client whose view of her is {@code lagTicks} behind put a player whose feet are at {@code feet}. */
    private WorldPoint clientPlaced(double metresPerSecond, int nowTicks, int lagTicks, ModelPoint feet) {
        flyTo(metresPerSecond, nowTicks - lagTicks);
        WorldPoint placed = service.positionAt(handle(), feet, EYE).orElseThrow();
        flyTo(metresPerSecond, nowTicks);
        return placed;
    }

    @ParameterizedTest(name = "{0} m/s, client view {1} ticks behind")
    @CsvSource({"50, 4", "100, 3", "200, 3", "250, 2"})
    void theWorldPositionAClientSendsUnderWayReadsBackOffHerDeckButItsReportedFeetAreHeld(double speed, int lag) {
        // Mid-bridge, at the after edge of where a walker paces: 3 m from her stern.
        ModelPoint feet = new ModelPoint(10.5, DECK_TOP, 3.0);
        WorldPoint placed = clientPlaced(speed, 400, lag, feet);
        WorldPoint eye = new WorldPoint(placed.x(), placed.y() + EYE, placed.z());

        // The rule before the fix: the world point read through her current transform.
        ModelPoint readBack = service.feetFromEye(handle(), eye, EYE).orElseThrow();
        assertEquals(speed * lag / 20.0, feet.z() - readBack.z(), 1e-6,
                "the server finds the feet her speed times the lag aft of where they stand");
        Verdict before = service.judge(handle(), eye, EYE);
        assertNotEquals(Verdict.HELD, before, "the walker is let go: " + before);

        // The fix: the feet the client reports in her frame, and the world position it sent agrees with them.
        assertEquals(Verdict.HELD, service.judgeAt(handle(), feet));
        CrewGravityService.PoseCheck check = service.poseAgrees(handle(), feet, EYE, placed);
        assertEquals(PoseVerdict.AGREES, check.verdict(), () -> "distance " + check.distanceMetres() + " allowed "
                + check.allowedMetres());
    }

    @Test
    void atRestTheTwoRulesAgreeAndThePlacedPositionReadsBackToTheSameFeet() {
        flyTo(0, 0);
        ModelPoint feet = new ModelPoint(4.25, DECK_TOP, 12.75);
        WorldPoint placed = service.positionAt(handle(), feet, EYE).orElseThrow();
        WorldPoint eye = new WorldPoint(placed.x(), placed.y() + EYE, placed.z());

        ModelPoint readBack = service.feetFromEye(handle(), eye, EYE).orElseThrow();
        assertEquals(feet.x(), readBack.x(), 1e-9);
        assertEquals(feet.y(), readBack.y(), 1e-9);
        assertEquals(feet.z(), readBack.z(), 1e-9);
        assertEquals(Verdict.HELD, service.judge(handle(), eye, EYE));
    }

    @Test
    void aReportFarFromTheWorldPositionSentIsNotBelieved() {
        flyTo(0, 0);
        ModelPoint feet = new ModelPoint(10.5, DECK_TOP, 8.5);
        WorldPoint farAway = new WorldPoint(START.x() + 200, START.y(), START.z());

        CrewGravityService.PoseCheck check = service.poseAgrees(handle(), feet, EYE, farAway);
        assertEquals(PoseVerdict.DISAGREES, check.verdict());
        assertEquals(CrewGravityService.POSE_SLACK_METRES, check.allowedMetres(), 1e-9, "at rest only the slack");
    }

    @Test
    void theAllowanceGrowsWithHerSpeedAndHerTurnAtTheFeet() {
        flyTo(200, 0);
        ModelPoint feet = new ModelPoint(10.5, DECK_TOP, 8.5);
        WorldPoint placed = service.positionAt(handle(), feet, EYE).orElseThrow();
        CrewGravityService.PoseCheck straight = service.poseAgrees(handle(), feet, EYE, placed);
        assertEquals(CrewGravityService.POSE_SLACK_METRES + 200 * CrewGravityService.POSE_LAG_SECONDS,
                straight.allowedMetres(), 1e-6);

        // Turning in place at half a radian a second: 7.5 m aft of her centre the deck swings at about 3.75 m/s.
        world.setVelocities(ship, WorldVector.ZERO, new WorldVector(0, 0.5, 0));
        ModelPoint farAft = new ModelPoint(10.5, DECK_TOP, 0.5);
        WorldPoint farAftPlaced = service.positionAt(handle(), farAft, EYE).orElseThrow();
        double turning = service.poseAgrees(handle(), farAft, EYE, farAftPlaced).allowedMetres();
        assertTrue(turning > CrewGravityService.POSE_SLACK_METRES + 3.0 * CrewGravityService.POSE_LAG_SECONDS,
                "a turn adds her swing at the feet: " + turning);
    }

    @Test
    void feetReportedOutsideHerExtentAreNotBelievedHoweverFastSheTurns() {
        flyTo(0, 0);
        world.setVelocities(ship, WorldVector.ZERO, new WorldVector(0, 3.0, 0));
        ModelPoint farOut = new ModelPoint(10.5 + 400, DECK_TOP, 8.5);
        WorldPoint farPlaced = service.positionAt(handle(), farOut, EYE).orElseThrow();

        assertEquals(PoseVerdict.DISAGREES, service.poseAgrees(handle(), farOut, EYE, farPlaced).verdict(),
                "the lever is her own size, so a far report cannot buy itself a larger allowance");
    }

    @Test
    void aReportWhoseMotionCannotBeReadIsUnknownNotBelieved() {
        flyTo(0, 0);
        world.withholdPhysicsView(ship, true);
        ModelPoint feet = new ModelPoint(10.5, DECK_TOP, 8.5);
        WorldPoint placed = service.positionAt(handle(), feet, EYE).orElseThrow();

        assertEquals(PoseVerdict.UNKNOWN, service.poseAgrees(handle(), feet, EYE, placed).verdict());
    }

    @Test
    void walkingOffHerDeckOrOutOfTheFieldIsStillARelease() {
        flyTo(200, 100);
        assertEquals(Verdict.NO_DECK, service.judgeAt(handle(), new ModelPoint(10.5, DECK_TOP, 17.5)),
                "past her bow, over nothing");
        assertEquals(Verdict.NO_FIELD, service.judgeAt(handle(), new ModelPoint(10.5 + 300, DECK_TOP, 8.5)));
    }

    @Test
    void aDeckThatCannotBeReadIsNotKnownRatherThanEmpty() {
        flyTo(200, 100);
        world.markRegionNotResident(ship, true);

        Verdict verdict = service.judgeAt(handle(), new ModelPoint(10.5, DECK_TOP, 8.5));
        assertEquals(Verdict.DECK_UNREADABLE, verdict);
        assertTrue(verdict.transientUnknown());
    }
}
