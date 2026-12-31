package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.gravity.PlacementBoarding;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.gravity.GravityPowerPort;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.gravity.DeckSupport;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The owner's bug 8, "I fell off because I jumped, then she came out" (live 2026-12-28, bugs8.log): a player her
 * field held, in the air in a hop on her roof as the warp moved her, was let go by the placement and drifted up off
 * her at the jump's own 0.42 m a tick, beyond the {@link DeckSupport#CATCH_REACH} that catches someone it does not
 * hold.
 *
 * <p>Every warp move (into the corridor, and out of it at the drop-out, for every kind of warp) runs her lifecycle
 * fence. That forgets her power allocation, and her power graph is re-admitted before it is published again, so on
 * the tick her crew are put back aboard each gravity generator reads unpowered only because nothing is known yet. The
 * placement judged that as {@code NO_FIELD} and released them without a word on either side.
 *
 * <p>This drives the real pieces of both sides: discovery, the power topology and allocation, the generator's field
 * ({@link ArtificialGravity}, {@link GravityPowerPort#ofAllocation}), {@link CrewGravityService}'s judgement, the
 * hook's own placement ({@link CrewGravityHook#place}), {@link CrewHoldDecision}'s grace and
 * {@link CrewGravityLedger}'s wire on the server, and on the client what the payload tells it,
 * {@link DeckSupport#reach} and the placement it carries ({@link PlacementBoarding.Pending}). Her deck is 32 by 16 at
 * {@code y = 10} (its top at 11), with a cabin roofed at {@code y = 15} over {@code x} 20 to 27: under it is her inner
 * deck, on it her roof (its top at 16).
 */
class WarpHopGravityTest {

    private static final double DECK_TOP = 11.0;
    private static final double ROOF_TOP = 16.0;
    private static final long ENGINE_ID = 9L;
    /** How far the warp put her from where the client still draws her (bugs8.log). */
    private static final double JUMP_METRES = 2_780_147.0;
    /** 300 ms of lag, in the hook's evaluations of every two ticks. */
    private static final int LAG_EVALUATIONS = 3;
    /** The heights of the hop on her roof as the live run measured it (y 74.00 to 75.25). */
    private static final double[] HOP = {0.42, 0.80, 1.07, 1.25};

    private static final BlockCell SUPPLY = new BlockCell(2, 11, 2);
    private static final BlockCell CONDUIT = new BlockCell(3, 11, 2);
    private static final BlockCell GRAVITY = new BlockCell(4, 11, 2);

    /** Where a player stands for the hop. */
    enum Place {
        ROOF(new ModelPoint(23.5, ROOF_TOP, 7.5)),
        OPEN_DECK(new ModelPoint(10.5, DECK_TOP, 7.5)),
        INNER_DECK(new ModelPoint(23.5, DECK_TOP, 7.5));

        final ModelPoint feet;

        Place(ModelPoint feet) {
            this.feet = feet;
        }

        ModelPoint up(double metres) {
            return new ModelPoint(feet.x(), feet.y() + metres, feet.z());
        }
    }

    /** One player's client, as the wire reaches it. */
    private static final class Client implements CrewGravityLedger.Wire {
        final List<CrewGravityPacket.Payload> received = new ArrayList<>();

        @Override
        public boolean send(CrewGravityPacket.Payload payload) {
            received.add(payload);
            return true;
        }

        @Override
        public void announce(boolean held) {
        }

        CrewGravityPacket.Payload last() {
            return received.get(received.size() - 1);
        }
    }

    private final UUID pilot = UUID.randomUUID();
    private final Client client = new Client();
    private final CrewGravityLedger ledger = new CrewGravityLedger();
    private final CrewHoldDecision decision = new CrewHoldDecision();
    private FakeShipWorld world;
    private ShipKey ship;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private ArtificialGravity gravity;
    private CrewGravityService service;
    private long nextPlan = 900L;
    private Optional<CrewHoldDecision.Release> lastRelease = Optional.empty();

    @BeforeEach
    void buildHer() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 16; z++) {
                blocks.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        for (int x = 20; x < 28; x++) {
            for (int z = 4; z < 12; z++) {
                blocks.put(new BlockCell(x, 15, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(16, 10, 8),
                new WorldPoint(1000, 64, 2000), Rotation.IDENTITY, 1.0),
                new MassProperties(1_000_000.0, new ModelPoint(16, 10, 8)), blocks);
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        GravityGeneratorTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        GravityGeneratorDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        gravity = new ArtificialGravity(registry, GravityPowerPort.ofAllocation(allocation));
        service = new CrewGravityService(world.state(), world.blocks(), gravity);
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK));
        drainDiscovery();
        solvePower();
        assertTrue(allocation.knows(ship));
        assertTrue(gravity.sourceAt(ship, Place.ROOF.feet).isPresent(), "her field is on before the warp");
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void aHopAtTheJumpAndAgainAtTheDropOutStaysHersThroughLag(Place place) {
        evaluate(place.feet);
        assertEquals(Optional.of(ENGINE_ID), ledger.told(pilot), "she holds them before the warp");

        hopThroughAWarpMove(place, "the jump into the corridor");
        hopThroughAWarpMove(place, "the drop-out");

        assertTrue(client.received.stream().allMatch(CrewGravityPacket.Payload::held),
                () -> "their client was never told they were let go: " + client.received);
        assertEquals(Optional.empty(), lastRelease);
    }

    private void hopThroughAWarpMove(Place place, String move) {
        for (double height : HOP) {
            evaluate(place.up(height));
            assertTrue(ledger.held(pilot), () -> move + ": rising in the hop at " + height + " they are hers");
        }
        // The warp moves her: her lifecycle fence runs, which forgets her allocation, and in the same call the warp
        // puts her crew back aboard, before any solve.
        world.suspend(ship);
        world.reload(ship);
        assertFalse(allocation.knows(ship), "her allocation is forgotten at the fence");
        assertTrue(gravity.sourceAt(ship, place.feet).isEmpty(), "every generator reads unpowered for now");

        // The warp puts them back aboard where they were, in the air at the top of the hop.
        ModelPoint top = place.up(HOP[HOP.length - 1]);
        Verdict there = service.judge(handle(), top, true, false);
        assertEquals(Verdict.POWER_UNKNOWN, there, move);
        place(top, there);
        CrewGravityPacket.Payload told = client.last();
        assertTrue(told.held(), () -> move + ": the placement must not let them go: " + told);
        assertEquals(Optional.of(top), told.placedAt(), "their client is told where in her frame they are");

        // Their client cannot board them through the transform it still draws her at; it waits for the new one, with
        // the placement it was told kept, and boards there when it arrives.
        PlacementBoarding.Pending boarding = new PlacementBoarding.Pending();
        boarding.onPayload(told.held(), told.shipId(), told.placedAt());
        for (int tick = 0; tick <= LAG_EVALUATIONS * 2; tick++) {
            assertEquals(PlacementBoarding.Step.WAIT, boarding.tick(JUMP_METRES), "held still, tick " + tick);
        }
        assertEquals(Optional.of(top), boarding.on(ENGINE_ID), "the placement is kept through the wait");
        assertEquals(PlacementBoarding.Step.BOARD, boarding.tick(0.05));
        // Held, its own deck search reaches the deck a hop of 1.25 m is over; not held, it would not.
        assertTrue(DeckSupport.reach(true, false, false) >= HOP[HOP.length - 1]);
        assertTrue(DeckSupport.reach(false, false, false) < HOP[HOP.length - 1]);

        // P5 solves before P4 has published a view of her re-admitted graph: it reads the empty placeholder.
        allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
        assertFalse(allocation.knows(ship), "a solve of the placeholder view knows nothing of her loads");
        assertTrue(gravity.sourceAt(ship, place.feet).isEmpty());

        // 300 ms of lag: no fresh report from their client yet, and her power still not known.
        for (int i = 0; i < LAG_EVALUATIONS; i++) {
            Verdict atLastFeet = service.judge(handle(), top, true, false);
            decide(CrewHoldDecision.Evaluation.awaitingPose(ENGINE_ID, atLastFeet));
            assertTrue(ledger.held(pilot), () -> move + ": waited out through lag");
        }

        // Her graph is published and solved again: they come down onto her deck in her field.
        solvePower();
        assertTrue(allocation.knows(ship));
        evaluate(place.up(0.6));
        evaluate(place.feet);
        assertTrue(ledger.held(pilot), () -> move + ": landed, still hers");
        assertTrue(ledger.settled(pilot), () -> move + ": settled on her deck");
    }

    @Test
    void aTransformThatNeverArrivesIsGivenUpOnAfterASecond() {
        assertEquals(PlacementBoarding.Step.WAIT,
                PlacementBoarding.step(JUMP_METRES, PlacementBoarding.WAIT_TICKS - 1));
        assertEquals(PlacementBoarding.Step.GIVE_UP, PlacementBoarding.step(JUMP_METRES, PlacementBoarding.WAIT_TICKS));
        assertEquals(PlacementBoarding.Step.BOARD, PlacementBoarding.step(PlacementBoarding.STALE_METRES, 0),
                "a turbolift's placement on a hull the client already draws in place boards at once");
        assertEquals(PlacementBoarding.Step.BOARD, PlacementBoarding.step(Double.NaN, 0));
    }

    @Test
    void theCatchHeightIsUnchangedForSomeoneSheDoesNotHold() {
        assertEquals(Verdict.HELD, service.judge(handle(), Place.ROOF.up(0.7), false, false));
        assertEquals(Verdict.NO_DECK, service.judge(handle(), Place.ROOF.up(1.25), false, false),
                "a hop of 1.25 m over her open roof is not caught by someone she does not hold");

        // Nor does unknown power catch anybody new.
        warpMoveBeforeHerPowerIsKnown();
        Verdict there = service.judge(handle(), Place.ROOF.up(0.5), false, false);
        assertEquals(Verdict.POWER_UNKNOWN, there);
        place(Place.ROOF.up(0.5), there);
        assertFalse(ledger.held(pilot));
        assertTrue(client.received.isEmpty(), "nothing to tell someone who was never held");
    }

    @Test
    void flyingOffHerAtTheWarpIsStillLettingGo() {
        evaluate(Place.ROOF.feet);
        warpMoveBeforeHerPowerIsKnown();
        ModelPoint flown = Place.ROOF.up(4.0);
        Verdict there = service.judge(handle(), flown, true, true);
        assertEquals(Verdict.NO_DECK, there);
        place(flown, there);
        assertFalse(ledger.held(pilot));
        assertEquals(CrewGravityPacket.Payload.RELEASED, client.last());
        assertEquals(CrewHoldDecision.Release.NO_DECK, CrewHoldDecision.releaseFor(there));
    }

    @Test
    void someoneDugOutOfHerIsNotPulledBack() {
        evaluate(Place.OPEN_DECK.feet);
        List<BlockMutation> dig = new ArrayList<>();
        for (int x = 9; x <= 11; x++) {
            for (int z = 6; z <= 8; z++) {
                dig.add(new BlockMutation.RemoveBlock(new BlockCell(x, 10, z)));
            }
        }
        commit(dig.toArray(BlockMutation[]::new));
        drainDiscovery();
        warpMoveBeforeHerPowerIsKnown();
        ModelPoint below = new ModelPoint(10.5, DECK_TOP - 1.5, 7.5);
        Verdict there = service.judge(handle(), below, true, false);
        assertEquals(Verdict.NO_DECK, there, "nothing of hers is under them");
        place(below, there);
        assertFalse(ledger.held(pilot));
        assertEquals(CrewGravityPacket.Payload.RELEASED, client.last());
    }

    @Test
    void powerThatNeverBecomesKnownLetsGoAfterTheGrace() {
        evaluate(Place.ROOF.feet);
        warpMoveBeforeHerPowerIsKnown();
        place(Place.ROOF.feet, service.judge(handle(), Place.ROOF.feet, true, false));
        assertTrue(ledger.held(pilot));
        for (int i = 0; i < CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS; i++) {
            allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
            evaluate(Place.ROOF.feet);
            assertTrue(ledger.held(pilot), "graced");
        }
        evaluate(Place.ROOF.feet);
        assertFalse(ledger.held(pilot), "a ship whose power never becomes known holds nobody for ever");
        assertEquals(Optional.of(CrewHoldDecision.Release.UNREADABLE), lastRelease);

        // Final review 2, finding 4: that release is said with why her power is not known, from P4's own state.
        String because = gravity.powerUnknownBecause(ship);
        assertTrue(because.startsWith("P4: waiting to be computed, graph "), because);
        assertEquals(Optional.of("her power was still not known after "
                + CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS + " evaluations (" + because + ")"),
                CrewGravityHook.powerPastGrace(lastRelease.orElseThrow(), Optional.of(Verdict.POWER_UNKNOWN),
                        because));
        assertEquals(Optional.empty(), CrewGravityHook.powerPastGrace(CrewHoldDecision.Release.UNREADABLE,
                Optional.of(Verdict.DECK_UNREADABLE), because), "only unknown power is said so");
        assertEquals(Optional.empty(), CrewGravityHook.powerPastGrace(CrewHoldDecision.Release.NO_FIELD,
                Optional.of(Verdict.NO_FIELD), because));
        solvePower();
        assertEquals("known", gravity.powerUnknownBecause(ship));
    }

    @Test
    void aGeneratorThatIsReallyUnpoweredStillLetsGoAtThePlacement() {
        evaluate(Place.ROOF.feet);
        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        solvePower();
        assertTrue(allocation.knows(ship));
        Verdict there = service.judge(handle(), Place.ROOF.up(1.25), true, false);
        assertEquals(Verdict.NO_FIELD, there, "known and unserved is no field");
        place(Place.ROOF.up(1.25), there);
        assertFalse(ledger.held(pilot));
    }

    /**
     * Final review 2, finding 8: what unknown power is waited for is exactly the field her power feeds once it is
     * known, point for point across her generator's radius, in every direction.
     */
    @Test
    void theFieldUnknownPowerAwaitsIsTheFieldHerPowerFeeds() {
        List<ModelPoint> points = new ArrayList<>();
        // Her standard generator reaches 48 blocks.
        for (double d = -60; d <= 60; d += 0.25) {
            points.add(new ModelPoint(GRAVITY.x() + 0.5 + d, GRAVITY.y() + 0.5, GRAVITY.z() + 0.5));
            points.add(new ModelPoint(GRAVITY.x() + 0.5, GRAVITY.y() + 0.5 + d, GRAVITY.z() + 0.5));
            points.add(new ModelPoint(GRAVITY.x() + 0.5 + d * 0.6, GRAVITY.y() + 0.5, GRAVITY.z() + 0.5 + d * 0.8));
        }
        List<Boolean> fed = points.stream().map(point -> gravity.sourceAt(ship, point).isPresent()).toList();
        assertTrue(fed.contains(true) && fed.contains(false), "the points cross the edge of her field");
        warpMoveBeforeHerPowerIsKnown();
        for (int i = 0; i < points.size(); i++) {
            assertEquals(fed.get(i), gravity.awaitingPower(ship, points.get(i)), "at " + points.get(i));
            assertTrue(gravity.sourceAt(ship, points.get(i)).isEmpty(), "nothing is fed while it is not known");
        }
    }

    private void warpMoveBeforeHerPowerIsKnown() {
        world.suspend(ship);
        world.reload(ship);
        allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
        assertFalse(allocation.knows(ship));
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    /** The hook's placement ({@code CrewGravityHook.placed}) of a player, at feet where her field answered there. */
    private void place(ModelPoint feet, Verdict there) {
        // The hook's own placement (CrewGravityHook.placed calls it): a revert of its rule fails these.
        CrewGravityHook.Placement placement = CrewGravityHook.place(ledger, pilot, ENGINE_ID, Optional.of(there), true,
                feet, client);
        placement.release().ifPresent(why -> lastRelease = Optional.of(why));
    }

    /** One of the hook's evaluations from a fresh report of the feet, held or not as the ledger says. */
    private void evaluate(ModelPoint feet) {
        boolean held = ledger.told(pilot).filter(id -> id == ENGINE_ID).isPresent();
        decide(CrewHoldDecision.Evaluation.judged(ENGINE_ID, service.judge(handle(), feet, held, false)));
    }

    private void decide(CrewHoldDecision.Evaluation evaluation) {
        Optional<Long> before = ledger.told(pilot);
        CrewHoldDecision.Outcome outcome = decision.decide(pilot, before, evaluation);
        ledger.evaluated(pilot, outcome.holding(), client);
        if (outcome.release().isPresent() && !ledger.held(pilot)) {
            lastRelease = outcome.release();
        }
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "discovery did not converge");
        }
    }

    private void solvePower() {
        for (int attempts = 0; attempts < 1_000; attempts++) {
            if (power.published(ship).isPresent() && !power.dirty(ship)) {
                allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
                return;
            }
            power.pumpTopology();
        }
        throw new AssertionError("her power topology did not converge");
    }
}
