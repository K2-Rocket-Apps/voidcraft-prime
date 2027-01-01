package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage.PlateTicket;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The drydock clamps of Issue #340, through the sandbox's real let-go step: a capital hull the clamps hold is not let
 * go after her build and is freed by the first push published for her, a hull they do not hold (the Cosco, or the
 * Tempest with the clamps switched off) is let go as she always was, and a tilt is reported either way.
 *
 * <p>The ship is a plate in the fake world, so nothing here says what the engine's contact solver does; that is
 * {@code scripts/capital-rest-pose.sh}'s, on a real dedicated server. What is held here is the decision: who is
 * held, when she is let go, and what the beat says.
 */
class DrydockClampTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000340");

    private ScenarioHarness harness;
    private FakeScenarioStage stage;
    private ScenarioManager manager;
    private final Map<ShipKey, Wrench> published = new HashMap<>();
    private DrydockClamp clamp;
    private ShipKey ship;

    @BeforeEach
    void setUp() {
        harness = new ScenarioHarness();
        stage = new FakeScenarioStage(harness.world);
        published.clear();
    }

    /**
     * A run of a plate held still as her streamed build leaves her, the real let-go step, and a step that keeps the
     * run alive to be pushed.
     */
    private ScenarioRun run(HullProfile profile, boolean clamped, Rotation attitude) {
        clamp = new DrydockClamp(profile.shipKey(), key -> Optional.ofNullable(published.get(key)));
        manager = new ScenarioManager(new ScenarioRegistry().register(new ScenarioDefinition() {
            @Override
            public String id() {
                return "clamp";
            }

            @Override
            public String title() {
                return "CLAMP";
            }

            @Override
            public String summary() {
                return "a drydock clamp test";
            }

            @Override
            public ArenaPlan arena() {
                return new ArenaPlan(-8, 8, -8, 8, 16);
            }

            @Override
            public List<ScenarioStep> script(ScenarioRun run) {
                run.monitor(clamp::observe);
                run.beforeActuatorFrame(frame -> clamp.beforeActuatorFrame(run, frame));
                PlateTicket[] ticket = new PlateTicket[1];
                return List.of(
                        ScenarioStep.of(ScenarioLifecycle.SETUP, "ship", "a ship held still, as her build leaves her",
                                100, r -> ticket[0] = r.context().stage().spawnPlate(FakeShipWorld.OVERWORLD, 0, 70, 0),
                                r -> {
                                    Optional<ShipKey> made = r.context().stage().shipOf(ticket[0]);
                                    if (made.isEmpty()) {
                                        return StepOutcome.CONTINUE;
                                    }
                                    ship = made.get();
                                    harness.world.reposition(ship, harness.world.frameOf(ship).worldAnchor(), attitude);
                                    r.context().addShip(
                                            new ScenarioShip(profile.shipKey(), ship, new BlockCell(0, 0, 0)));
                                    r.context().stage().holdStill(ship, HoldOwner.BUILD, true);
                                    return StepOutcome.DONE;
                                }, r -> "the plate was never assembled"),
                        CoscoSandbox.letGo(profile, clamp, clamped, () -> 0L),
                        ScenarioStep.await(ScenarioLifecycle.RUNNING, "yours", "you to fly her",
                                ScenarioStep.MAX_TIMEOUT_TICKS, r -> false, r -> ""));
            }
        }), harness.systems, stage);
        manager.start("clamp", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty()));
        return manager.active().orElseThrow();
    }

    /**
     * Ticks until setup is over. A hull that is let go is waited for by the rest watch, and the fake plate never
     * moves, so she is waited for until the step's own bound.
     */
    private void untilSetupIsOver(ScenarioRun run) {
        int ticks = harness.runUntil(manager, CoscoSandbox.REST_LIMIT_TICKS + 400,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + " after " + ticks + " ticks");
    }

    @Test
    void aClampedHullIsNeverLetGoAndStaysHeldWhileNothingPushesHer() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        int ticks = harness.runUntil(manager, 100,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        assertTrue(ticks < 60, "no rest is waited for: " + ticks + " ticks, against a bound of "
                + CoscoSandbox.REST_LIMIT_TICKS);
        assertTrue(stage.heldStill().contains(ship), "held, as her build left her");
        assertTrue(stage.announcements().stream().anyMatch(line -> line.contains("held level on her drydock clamps")),
                "and the player is told: " + stage.announcements());

        harness.runUntil(manager, 400, () -> false);
        assertTrue(stage.heldStill().contains(ship), "nothing has pushed her in twenty seconds");
        published.put(ship, Wrench.ZERO);
        harness.runUntil(manager, 40, () -> false);
        assertTrue(stage.heldStill().contains(ship), "a frame that carries no force and no torque is not a push");
    }

    @Test
    void theFirstPushPublishedForHerLetsHerGoOnceAndSaysSo() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        assertTrue(stage.heldStill().contains(ship));

        published.put(ship, new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));
        harness.runUntil(manager, 3, () -> false);

        assertFalse(stage.heldStill().contains(ship), "the Helm's first push frees her");
        long beats = run.beats().stream().filter(beat -> beat.contains("let go by her drydock clamps")).count();
        assertEquals(1L, beats, run.beats().toString());
        harness.runUntil(manager, 40, () -> false);
        assertFalse(stage.heldStill().contains(ship), "and she is not taken again");
    }

    @Test
    void freeingTheDrydockCannotOverrideTheCrewWaitingForATransfer() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        assertTrue(stage.holdStill(ship, HoldOwner.CREW, true));
        published.put(ship, new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));
        harness.runUntil(manager, 3, () -> false);
        assertTrue(stage.heldStill().contains(ship));
        assertTrue(stage.holdStill(ship, HoldOwner.CREW, false));
        assertFalse(stage.heldStill().contains(ship));
    }

    @Test
    void aTorqueAloneIsAPushToo() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        published.put(ship, new Wrench(ModelVector.ZERO, new ModelVector(0, 3e8, 0)));
        harness.runUntil(manager, 3, () -> false);
        assertFalse(stage.heldStill().contains(ship), "a yaw key frees her");
    }

    @Test
    void aHullThatCameOutOfHerBuildTiltedIsStillHeldAndSaysSo() {
        // The -7 degrees of pitch Issue #340 recorded on the Cosco's arrangement of pylons.
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(7.18)));
        untilSetupIsOver(run);

        assertTrue(stage.heldStill().contains(ship), "held, so the places the briefing names stay true");
        assertTrue(stage.announcements().stream().anyMatch(line -> line.contains("TILTED by 7.18 deg")),
                "and nobody is told she is level: " + stage.announcements());
    }

    @Test
    void anUnavailablePoseIsNotReportedAsLevel() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);

        String beat = clamp.engage(run, run.context().ships().get(0), Optional.empty());

        assertTrue(beat.contains("pose unavailable"), beat);
        assertFalse(beat.contains("held level"), beat);
    }

    @Test
    void oneTickActuatorFrameReleasesBeforeTheFrameIsPublished() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        ShipHandle handle = harness.world.directory().activeShips().stream()
                .filter(active -> active.ship().equals(ship)).findFirst().orElseThrow();
        ActuatorFrame frame = new ActuatorFrame(handle, 1L, run.context().now(), ActuatorGeneration.INITIAL,
                new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));

        manager.beforeActuatorFrame(frame);

        assertFalse(stage.heldStill().contains(ship), "the first frame frees the hull before a physics port sees it");
        assertEquals(1L, run.beats().stream().filter(beat -> beat.contains("let go by her drydock clamps")).count());
    }

    @Test
    void physicsPortReceivesTheOneTickFrameOnlyAfterTheHullIsFreed() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        ShipHandle handle = harness.world.directory().activeShips().stream()
                .filter(active -> active.ship().equals(ship)).findFirst().orElseThrow();
        ActuatorFrame frame = new ActuatorFrame(handle, 1L, run.context().now(), ActuatorGeneration.INITIAL,
                new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));
        boolean[] delivered = {false};
        ShipPhysicsPort delegate = new ShipPhysicsPort() {
            @Override
            public void publish(ActuatorFrame received) {
                assertFalse(stage.heldStill().contains(ship), "release must precede the physics mailbox write");
                assertEquals(frame, received);
                delivered[0] = true;
            }

            @Override
            public PhysicsDrainSummary drainResults(ShipHandle ignored, PhysicsResultConsumer consumer) {
                return PhysicsDrainSummary.EMPTY;
            }
        };

        new ScenarioPhysicsPort(delegate, manager::beforeActuatorFrame).publish(frame);

        assertTrue(delivered[0], "a one-tick frame reaches the physics port");
    }

    @Test
    void firstPushStillReleasesAfterTheScenarioEndsButLeavesItsBattlefield() {
        ScenarioRun run = run(HullProfile.TEMPEST, true, Rotation.IDENTITY);
        untilSetupIsOver(run);
        run.cancel("the battlefield is standing for inspection");
        assertTrue(stage.heldStill().contains(ship));
        ShipHandle handle = harness.world.directory().activeShips().stream()
                .filter(active -> active.ship().equals(ship)).findFirst().orElseThrow();
        ActuatorFrame frame = new ActuatorFrame(handle, 1L, run.context().now(), ActuatorGeneration.INITIAL,
                new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));

        manager.beforeActuatorFrame(frame);

        assertFalse(stage.heldStill().contains(ship), "an ended run keeps its hull and it must still answer a push");
    }

    @Test
    void theCoscoIsLetGoAndLeftAloneHoweverLevelSheRests() {
        ScenarioRun run = run(HullProfile.COSCO, false, Rotation.IDENTITY);
        untilSetupIsOver(run);

        assertFalse(stage.heldStill().contains(ship), "her pylons hold her level; she is let go and left alone");
        assertTrue(run.beats().stream().noneMatch(beat -> beat.contains("drydock clamps")), run.beats().toString());
        published.put(ship, new Wrench(new ModelVector(0, 2.5e9, 0), ModelVector.ZERO));
        harness.runUntil(manager, 3, () -> false);
        assertTrue(run.beats().stream().noneMatch(beat -> beat.contains("let go by her drydock clamps")),
                "there is nothing for a push to free");
    }

    @Test
    void theTempestWithTheClampsSwitchedOffIsLetGoAsTheCoscoIs() {
        ScenarioRun run = run(HullProfile.TEMPEST, false, Rotation.IDENTITY);
        untilSetupIsOver(run);
        assertFalse(stage.heldStill().contains(ship), "the free rest, which scripts/capital-rest-pose.sh measures");
    }

    @Test
    void aReleasedCoscoThatRestsTiltedIsReported() {
        ScenarioRun run = run(HullProfile.COSCO, false, Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(3.0)));
        untilSetupIsOver(run);

        assertFalse(stage.heldStill().contains(ship));
        assertTrue(stage.announcements().stream().anyMatch(line -> line.contains("rests tilted by 3.00 deg")),
                "the Cosco's behaviour is unchanged, but a tilt is no longer silent: " + stage.announcements());
    }

    @Test
    void whatCountsAsAPush() {
        assertFalse(DrydockClamp.pushes(Wrench.ZERO));
        assertFalse(DrydockClamp.pushes(new Wrench(new ModelVector(0.5, 0, 0), new ModelVector(0, 0.5, 0))),
                "less than a newton is nothing to a 250,000-tonne hull");
        assertTrue(DrydockClamp.pushes(new Wrench(new ModelVector(0, 1.0, 0), ModelVector.ZERO)));
        assertTrue(DrydockClamp.pushes(new Wrench(ModelVector.ZERO, new ModelVector(0, 0, -1.0))));
    }

    @Test
    void anObserverWithNothingHeldDoesNothing() {
        DrydockClamp idle = new DrydockClamp("USS Test", key -> {
            throw new AssertionError("an idle clamp reads nothing");
        });
        assertFalse(idle.isHeld());
        // No run is needed to know it: observe returns before it touches one.
        idle.observe(null);
    }

    @Test
    void theClampsAreOnUnlessTheServerWasStartedWithThemOff() {
        String was = System.getProperty(DrydockClamp.PROPERTY);
        try {
            System.clearProperty(DrydockClamp.PROPERTY);
            assertTrue(DrydockClamp.enabled());
            System.setProperty(DrydockClamp.PROPERTY, "off");
            assertFalse(DrydockClamp.enabled());
            System.setProperty(DrydockClamp.PROPERTY, "OFF");
            assertFalse(DrydockClamp.enabled());
            System.setProperty(DrydockClamp.PROPERTY, "true");
            assertTrue(DrydockClamp.enabled());
        } finally {
            if (was == null) {
                System.clearProperty(DrydockClamp.PROPERTY);
            } else {
                System.setProperty(DrydockClamp.PROPERTY, was);
            }
        }
    }

    @Test
    void aHeldHullsPylonsStopShortOfHerPlatingAndAFreeHullsReachIt() {
        int clearance = CoscoSandbox.CLAMP_CLEARANCE_BLOCKS;
        assertEquals(150, CoscoSandbox.pylonTop(100, 50, 0), "a hull that is let go stands on her pylons");
        assertEquals(150 - clearance, CoscoSandbox.pylonTop(100, 50, clearance));
        // Two blocks left a Tempest that sagged as she came free on her pylons, rolled 2 degrees and 36 m aside
        // (Issue #340); the clearance is the one that was measured clean, and no less.
        assertTrue(clearance >= 4, "the measured clearance is 4 blocks or more, not " + clearance);
        // Every pylon of the one hull that is held is still raised: none is shorter than the clearance, so none is
        // dropped for standing below the pad it would stand on.
        for (CoscoHull.SupportColumn column : new CoscoHull(HullProfile.TEMPEST).supportColumns()) {
            assertTrue(CoscoSandbox.pylonTop(0, column.top().y(), clearance) >= 0,
                    column.bearing() + " pylon at " + column.top() + " is shorter than the clearance");
        }
    }

    /**
     * The Cosco crash (2026-12-30): in {@code voidcraft:space}, where a hull has no weight, her six pylons (two of them
     * 108 blocks tall under her saucer) carried nothing, and her warp turn swung her 135 degrees through them. The
     * engine pushed her off them at up to 23 m/s a step with nothing applied, she left them at 16 m/s, pitched 14 and
     * rolled 20 degrees, and her ENGAGE was refused as TOO_FAST. A warp only turns her in space.
     */
    @Test
    void aHullWithNoWeightIsRaisedNoPylonsToBeTurnedThrough() {
        assertFalse(CoscoSandbox.raisesPylons(dev.voidcraft.model.helm.DimensionGravity.SPACE),
                "space carries no weight: her pylons would only stand in her way");
        assertTrue(CoscoSandbox.raisesPylons(new dev.voidcraft.model.space.DimensionKey("minecraft", "overworld")),
                "under weight she stands on them, as before");
    }

    @Test
    void onlyTheTempestAsksForClamps() {
        assertTrue(HullProfile.TEMPEST.clampedOnDrydock());
        assertFalse(HullProfile.COSCO.clampedOnDrydock(), "the Cosco's rest is pinned unchanged (Issue #340)");
    }
}
