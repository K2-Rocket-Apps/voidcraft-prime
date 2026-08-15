package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #15: engineering commands are validated, rate-limited, authoritative, and causally
 * logged. Unauthorized and stale commands are refused before they reach the graph.
 */
class PowerCommandsTest {

    private static final ActorKey ENGINEER = new ActorKey(11L);
    private static final ActorKey INTRUDER = new ActorKey(66L);

    private ComponentRegistry registry;
    private PowerTopologyScheduler scheduler;
    private PowerNetworkSystem system;
    private BoundedCausalJournal journal;
    private PowerCommands commands;
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        system = new PowerNetworkSystem(registry, scheduler, Optional.of(journal));
        registry.addListener(system);
        commands = new PowerCommands(system, (actor, target) -> actor.equals(ENGINEER));
        ship = admit(1);
    }

    @Test
    @DisplayName("an unauthorized actor is refused before any session state exists")
    void unauthorizedActorRefused() {
        ComponentRecord breaker = breaker(cell(0));
        PowerResult<Integer> refused = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), INTRUDER, breaker.key(), false, 1L, stamp());
        assertEquals(PowerFaultCode.UNAUTHORIZED_ORIGIN, refused.fault().orElseThrow().code());
        assertTrue(closedOf(breaker.key()), "the breaker did not move");
    }

    @Test
    @DisplayName("an authorized client toggles the breaker and the toggle reaches the graph")
    void authorizedClientToggles() {
        register(PowerTypes.CONDUIT, cell(0));
        ComponentRecord breaker = breaker(cell(1));
        register(PowerTypes.CONDUIT, cell(2));
        drain();
        PowerResult<Integer> result = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), false, 1L, stamp());
        assertEquals(2, result.orElseThrow());
        assertFalse(closedOf(breaker.key()));
    }

    @Test
    @DisplayName("a server origin needs no client entitlement")
    void serverOriginBypassesAuthority() {
        ComponentRecord breaker = breaker(cell(0));
        PowerResult<Integer> result = commands.setBreaker(
                PowerCommandOrigin.SERVER, handle(), INTRUDER, breaker.key(), false, 1L, stamp());
        assertTrue(result.isAvailable());
        assertFalse(closedOf(breaker.key()));
    }

    @Test
    @DisplayName("stale and replayed sequences fail closed; they do not re-toggle")
    void staleSequenceRefused() {
        ComponentRecord breaker = breaker(cell(0));
        assertTrue(commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), false, 5L, stamp())
                .isAvailable());
        PowerResult<Integer> replay = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), true, 5L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, replay.fault().orElseThrow().code());
        PowerResult<Integer> older = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), true, 4L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, older.fault().orElseThrow().code());
        assertFalse(closedOf(breaker.key()), "the refused replays did not re-toggle");
        PowerResult<Integer> zero = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), true, 0L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, zero.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("the ninth distinct command in one tick is rate limited")
    void ninthCommandRateLimited() {
        ComponentRecord breaker = breaker(cell(0));
        TickStamp sameTick = stamp();
        for (int i = 0; i < PowerCommands.MAX_COMMANDS_PER_TICK; i++) {
            assertTrue(commands.setBreaker(
                    PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(),
                    i % 2 == 0, i + 1L, sameTick).isAvailable());
        }
        PowerResult<Integer> ninth = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), true, 9L, sameTick);
        assertEquals(PowerFaultCode.RATE_LIMITED, ninth.fault().orElseThrow().code());
        PowerResult<Integer> nextTick = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), true, 10L, stamp());
        assertTrue(nextTick.isAvailable(), "a later tick resets the budget");
    }

    @Test
    @DisplayName("failing commands consume the same per-tick budget as successful ones")
    void failingCommandsConsumeBudget() {
        breaker(cell(0));
        TickStamp sameTick = stamp();
        for (int i = 0; i < PowerCommands.MAX_COMMANDS_PER_TICK; i++) {
            PowerResult<Integer> refused = commands.setBreaker(
                    PowerCommandOrigin.CLIENT, handle(), ENGINEER, new ComponentKey(555L),
                    false, i + 1L, sameTick);
            assertEquals(PowerFaultCode.COMPONENT_UNKNOWN, refused.fault().orElseThrow().code());
        }
        PowerResult<Integer> ninth = commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, new ComponentKey(555L), false, 9L,
                sameTick);
        assertEquals(PowerFaultCode.RATE_LIMITED, ninth.fault().orElseThrow().code(),
                "an actor cannot spend unbounded validation work on doomed commands");
    }

    @Test
    @DisplayName("unknown components, non-breakers, wrong epochs, and unknown ships are refused")
    void validationRefusals() {
        ComponentRecord conduit = register(PowerTypes.CONDUIT, cell(0));
        assertEquals(PowerFaultCode.COMPONENT_UNKNOWN, commands.setBreaker(
                PowerCommandOrigin.SERVER, handle(), ENGINEER, new ComponentKey(999L), false, 1L,
                stamp()).fault().orElseThrow().code());
        assertEquals(PowerFaultCode.NOT_A_BREAKER, commands.setBreaker(
                PowerCommandOrigin.SERVER, handle(), ENGINEER, conduit.key(), false, 2L,
                stamp()).fault().orElseThrow().code());
        ShipHandle stale = new ShipHandle(ship, ShipEpoch.INITIAL);
        assertEquals(PowerFaultCode.EPOCH_SUPERSEDED, commands.setBreaker(
                PowerCommandOrigin.SERVER, stale, ENGINEER, conduit.key(), false, 3L,
                stamp()).fault().orElseThrow().code());
        ShipHandle unknown = new ShipHandle(new ShipKey(404L), ShipEpoch.INITIAL);
        assertEquals(PowerFaultCode.SHIP_UNKNOWN, commands.setBreaker(
                PowerCommandOrigin.SERVER, unknown, ENGINEER, conduit.key(), false, 4L,
                stamp()).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an admitted switch command is causally journaled with its toggle count")
    void switchIsCausallyJournaled() {
        register(PowerTypes.CONDUIT, cell(0));
        ComponentRecord breaker = breaker(cell(1));
        drain();
        commands.setBreaker(
                PowerCommandOrigin.CLIENT, handle(), ENGINEER, breaker.key(), false, 1L, stamp())
                .orElseThrow();
        List<CausalEntry> entries = journal.explain(breaker.key(), ship, 8);
        CausalEntry switched = entries.stream()
                .filter(entry -> entry.kind() == CausalKind.POWER_SWITCH)
                .findFirst()
                .orElseThrow();
        CausalOutcome.PowerSwitch outcome = (CausalOutcome.PowerSwitch) switched.outcome();
        assertFalse(outcome.closed());
        assertEquals(1, outcome.edgesToggled());
    }

    private ShipKey admit(long key) {
        ShipKey target = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(target, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(target, untracked.epoch().next());
        ShipHandle active = new ShipHandle(target, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return target;
    }

    private ComponentRecord breaker(BlockCell cell) {
        return register(PowerTypes.BREAKER, cell);
    }

    private ComponentRecord register(ComponentTypeId type, BlockCell cell) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, 0, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private boolean closedOf(ComponentKey key) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        return ((PowerLinkExtension) record.extension().orElseThrow()).closed();
    }

    private void drain() {
        for (int i = 0; i < 1_000 && (scheduler.dirty(ship)
                || system.published(ship).map(view -> view.dirty()).orElse(true)); i++) {
            system.pumpTopology();
        }
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, scheduler.epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}
