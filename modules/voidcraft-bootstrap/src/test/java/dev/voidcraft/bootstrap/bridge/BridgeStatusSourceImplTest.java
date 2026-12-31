package dev.voidcraft.bootstrap.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: the Tactical console's "next target" key steps through the seat's own designatable
 * contacts by token, wrapping, and never lands on one the seat cannot be shown.
 *
 * <p>Driven through a real {@link KnowledgeLedger} and {@link TargetDesignationRegistry}; the only
 * records placed by hand are the NONE-tier and non-projectable ones, which the ledger reaches only
 * through decay and eviction timelines this suite has no reason to run.
 */
class BridgeStatusSourceImplTest {

    private static final ShipKey OWN_SHIP = new ShipKey(11L);
    private static final SessionKey SESSION = new SessionKey(31L, 1L);
    private static final ObserverId OBSERVER = new ObserverId(SESSION.session());
    private static final TickStamp NOW = new TickStamp(50L);

    private KnowledgeLedger ledger;
    private TargetDesignationRegistry designations;

    @BeforeEach
    void setUp() {
        ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        designations = new TargetDesignationRegistry();
    }

    @Test
    @DisplayName("a seat the ledger does not know, or that holds no contacts, has nothing to step to")
    void emptyLedgerHasNoNextDesignation() {
        assertEquals(Optional.empty(), next());

        register(OBSERVER);
        assertEquals(Optional.empty(), next());
    }

    @Test
    @DisplayName("with nothing designated, the next target is the lowest token held")
    void firstPressDesignatesLowestToken() {
        register(OBSERVER);
        long first = acquire(new ShipKey(900L));
        acquire(new ShipKey(901L));

        assertEquals(Optional.of(first), next());
    }

    @Test
    @DisplayName("each press advances past the current designation")
    void advancesPastCurrentDesignation() {
        register(OBSERVER);
        long first = acquire(new ShipKey(900L));
        long second = acquire(new ShipKey(901L));
        long third = acquire(new ShipKey(902L));

        designate(first);
        assertEquals(Optional.of(second), next());
        designate(second);
        assertEquals(Optional.of(third), next());
    }

    @Test
    @DisplayName("stepping past the highest token wraps round to the lowest")
    void wrapsRound() {
        register(OBSERVER);
        long first = acquire(new ShipKey(900L));
        acquire(new ShipKey(901L));
        long last = acquire(new ShipKey(902L));

        designate(last);

        assertEquals(Optional.of(first), next());
    }

    @Test
    @DisplayName("NONE-tier and non-projectable contacts are stepped over, never designated")
    void skipsNoneTierAndNonProjectableContacts() {
        register(OBSERVER);
        long first = acquire(new ShipKey(900L));
        long shallow = acquire(new ShipKey(901L));
        long dropped = acquire(new ShipKey(902L));
        long lost = acquire(new ShipKey(904L));
        long fourth = acquire(new ShipKey(905L));
        ObserverKnowledge knowledge = ledger.knowledgeOf(OBSERVER).orElseThrow();
        knowledge.put(held(shallow).shedTo(ScanTier.NONE), NOW);
        knowledge.put(held(dropped).inState(ContactState.DROPPED), NOW);
        // LOST is still projectable but no longer plotted, and TargetSolutionService refuses an
        // unplotted contact, so a LOST contact that kept its tier must be stepped over too.
        knowledge.put(held(lost).inState(ContactState.LOST), NOW);

        designate(first);
        assertEquals(Optional.of(fourth), next(), "every ineligible contact lies between; none is chosen");
        designate(fourth);
        assertEquals(Optional.of(first), next(), "wrapping skips them too");
    }

    @Test
    @DisplayName("a seat holding only ineligible contacts has nothing to step to")
    void onlyIneligibleContactsYieldNothing() {
        register(OBSERVER);
        long shallow = acquire(new ShipKey(900L));
        long undetected = acquire(new ShipKey(901L));
        ObserverKnowledge knowledge = ledger.knowledgeOf(OBSERVER).orElseThrow();
        knowledge.put(held(shallow).shedTo(ScanTier.NONE), NOW);
        knowledge.put(held(undetected).inState(ContactState.UNDETECTED), NOW);

        assertEquals(Optional.empty(), next());
    }

    @Test
    @DisplayName("a designation whose contact is no longer eligible still advances to the next one above it")
    void staleDesignationAdvancesByTokenValue() {
        register(OBSERVER);
        acquire(new ShipKey(900L));
        long gone = acquire(new ShipKey(901L));
        long third = acquire(new ShipKey(902L));
        ledger.knowledgeOf(OBSERVER).orElseThrow().put(held(gone).shedTo(ScanTier.NONE), NOW);

        designate(gone);

        assertEquals(Optional.of(third), next());
    }

    @Test
    @DisplayName("the step is keyed by the pressing seat's session; another seat's contacts do not count")
    void keyedByTheSeatsOwnSession() {
        ObserverId other = new ObserverId(77L);
        register(OBSERVER);
        register(other);
        long mine = acquire(new ShipKey(900L));
        ledger.observe(other, observation(new ShipKey(950L)));
        ledger.observe(other, observation(new ShipKey(951L)));
        designations.designate(other, TargetDesignation.ofHull(new ContactToken(mine), NOW));

        assertEquals(Optional.of(mine), next(), "the other seat's designation must not move this one");
        assertEquals(Optional.of(mine), BridgeStatusSourceImpl.nextDesignation(
                ledger, designations, SESSION.reconnected(), OWN_SHIP, StationRoles.TACTICAL),
                "a reconnect is the same seat");
        assertTrue(BridgeStatusSourceImpl.nextDesignation(
                ledger, designations, new SessionKey(99L, 1L), OWN_SHIP, StationRoles.TACTICAL).isEmpty());
    }

    @Test
    @DisplayName("a console on another ship or at another role does not step through this seat's contacts")
    void keyedByTheConsolesShipAndRole() {
        register(OBSERVER);
        acquire(new ShipKey(900L));
        assertTrue(BridgeStatusSourceImpl.nextDesignation(
                ledger, designations, SESSION, new ShipKey(4242L), StationRoles.TACTICAL).isEmpty());
        assertTrue(BridgeStatusSourceImpl.nextDesignation(
                ledger, designations, SESSION, OWN_SHIP, StationRoles.SCIENCE).isEmpty());
    }

    @Test
    @DisplayName("Issue #235: a launch targets the ship behind the seat's designation")
    void designationResolvesToTheDesignatedShip() {
        register(OBSERVER);
        acquire(new ShipKey(900L));
        long chosen = acquire(new ShipKey(901L));

        assertEquals(Optional.empty(), designatedShip(), "nothing designated, nothing to launch at");
        designate(chosen);
        assertEquals(Optional.of(new ShipKey(901L)), designatedShip());
    }

    @Test
    @DisplayName("Issue #235: a designation whose contact the seat has lost aims at nothing")
    void aLostDesignationAimsAtNothing() {
        register(OBSERVER);
        long chosen = acquire(new ShipKey(901L));
        designate(chosen);
        ledger.knowledgeOf(OBSERVER).orElseThrow().put(held(chosen).inState(ContactState.LOST), NOW);

        assertEquals(Optional.empty(), designatedShip());
    }

    @Test
    @DisplayName("Issue #235: a designation decayed to NONE aims at nothing, as Next Target steps over it")
    void aDecayedDesignationAimsAtNothing() {
        register(OBSERVER);
        long chosen = acquire(new ShipKey(901L));
        designate(chosen);
        assertEquals(Optional.of(new ShipKey(901L)), designatedShip());
        ledger.knowledgeOf(OBSERVER).orElseThrow().put(held(chosen).shedTo(ScanTier.NONE), NOW);

        assertEquals(Optional.empty(), designatedShip(),
                "a contact the seat can no longer cycle to is not one it can launch at");
    }

    @Test
    @DisplayName("Issue #235: another seat's designation, ship, or role is never this console's target")
    void designationIsKeyedByTheSeat() {
        ObserverId other = new ObserverId(77L);
        register(OBSERVER);
        register(other);
        long mine = acquire(new ShipKey(900L));
        ledger.observe(other, observation(new ShipKey(950L)));
        long theirs = ledger.knowledgeOf(other).orElseThrow().of(new ShipKey(950L)).orElseThrow().token().value();
        designations.designate(other, TargetDesignation.ofHull(new ContactToken(theirs), NOW));

        assertEquals(Optional.empty(), designatedShip(), "the other seat's designation is not this seat's");
        designate(mine);
        assertEquals(Optional.of(new ShipKey(900L)), designatedShip());
        assertTrue(BridgeStatusSourceImpl.designatedShip(
                ledger, designations, SESSION, new ShipKey(4242L), StationRoles.TACTICAL).isEmpty());
        assertTrue(BridgeStatusSourceImpl.designatedShip(
                ledger, designations, SESSION, OWN_SHIP, StationRoles.SCIENCE).isEmpty());
    }

    private Optional<ShipKey> designatedShip() {
        return BridgeStatusSourceImpl.designatedShip(
                ledger, designations, SESSION, OWN_SHIP, StationRoles.TACTICAL);
    }

    private Optional<Long> next() {
        return BridgeStatusSourceImpl.nextDesignation(
                ledger, designations, SESSION, OWN_SHIP, StationRoles.TACTICAL);
    }

    @Test
    @DisplayName("the Helm is sent her velocity on her own axes, not the world's")
    void helmVelocityIsShipLocal() {
        // Yawed a quarter turn to port, her bow points along world +X; moving that way is straight ahead.
        KinematicsSample sample = new KinematicsSample(new ShipKey(1L), new TickStamp(1L), 1L, WorldPoint.ORIGIN,
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), new WorldVector(5, 0, 0), WorldVector.ZERO);
        ModelVector local = BridgeStatusSourceImpl.shipLocalVelocity(sample);
        assertEquals(0.0, local.x(), 1e-9);
        assertEquals(5.0, local.z(), 1e-9, "forward, not port");
    }

    @Test
    @DisplayName("the Helm counts her own impaired engines and nothing else: not a damaged conduit, not another ship's")
    void helmCountsHerOwnImpairedEngines() {
        dev.voidcraft.domain.component.ComponentTypeCatalog catalog =
                new dev.voidcraft.domain.component.ComponentTypeCatalog();
        dev.voidcraft.domain.power.PowerTypes.registerInto(catalog);
        dev.voidcraft.domain.propulsion.ThrusterTypes.registerInto(catalog);
        dev.voidcraft.domain.component.ComponentRegistry registry =
                new dev.voidcraft.domain.component.ComponentRegistry(catalog);
        ShipKey other = new ShipKey(12L);
        engine(registry, OWN_SHIP, 0, 100, dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL);
        engine(registry, OWN_SHIP, 1, 100, dev.voidcraft.model.component.ComponentOperatingState.DEGRADED);
        // Hit but still intact (health above zero) and operational: not degraded.
        engine(registry, OWN_SHIP, 2, 40, dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL);
        engine(registry, OWN_SHIP, 3, 0, dev.voidcraft.model.component.ComponentOperatingState.DESTROYED);
        engine(registry, OWN_SHIP, 4, 100, dev.voidcraft.model.component.ComponentOperatingState.INOPERATIVE);
        engine(registry, other, 0, 10, dev.voidcraft.model.component.ComponentOperatingState.DEGRADED);
        registry.register(OWN_SHIP, dev.voidcraft.domain.power.PowerTypes.CONDUIT,
                new dev.voidcraft.model.component.ComponentPlacement(new dev.voidcraft.model.space.BlockCell(12, 0, 0),
                        new ModelVector(0, 1, 0)),
                new dev.voidcraft.model.component.ComponentHealth(5, 100),
                dev.voidcraft.model.component.ComponentOperatingState.DEGRADED,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        dev.voidcraft.domain.power.PowerTypes.CONDUIT, 8, 16, true)),
                dev.voidcraft.model.component.ComponentCause.FIXTURE, NOW);
        assertEquals(3, BridgeStatusSourceImpl.degradedActuatorCount(registry, OWN_SHIP));
        assertEquals(1, BridgeStatusSourceImpl.degradedActuatorCount(registry, other));
    }

    private static void engine(dev.voidcraft.domain.component.ComponentRegistry registry, ShipKey ship, int x,
            int health, dev.voidcraft.model.component.ComponentOperatingState state) {
        var type = dev.voidcraft.domain.propulsion.ThrusterTypes.MANEUVERING_THRUSTER;
        registry.register(ship, type,
                new dev.voidcraft.model.component.ComponentPlacement(new dev.voidcraft.model.space.BlockCell(x, 0, 0),
                        new ModelVector(0, 0, 1)),
                new dev.voidcraft.model.component.ComponentHealth(health, 100), state,
                Optional.of(new dev.voidcraft.domain.propulsion.ThrusterExtension(type, 100.0,
                        dev.voidcraft.model.propulsion.ActuatorControlState.ENABLED, 0.0, 0.0, Optional.empty())),
                dev.voidcraft.model.component.ComponentCause.FIXTURE, NOW).orElseThrow();
    }

    private void register(ObserverId observer) {
        ledger.register(ObserverContext.seated(observer, new ActorKey(observer.value()), OWN_SHIP,
                StationRoles.TACTICAL, 0L, StationPermissions.standard(), SharePolicy.CREW));
    }

    /** Acquires a target through the ledger's real observation path and returns its token. */
    private long acquire(ShipKey target) {
        assertTrue(ledger.observe(OBSERVER, observation(target)).accepted());
        return ledger.knowledgeOf(OBSERVER).orElseThrow().of(target).orElseThrow().token().value();
    }

    private ContactRecord held(long token) {
        return ledger.knowledgeOf(OBSERVER).orElseThrow().byToken(new ContactToken(token)).orElseThrow();
    }

    private void designate(long token) {
        designations.designate(OBSERVER, TargetDesignation.ofHull(new ContactToken(token), NOW));
    }

    private static Observation observation(ShipKey target) {
        ContactEstimate estimate = new ContactEstimate(
                new WorldPoint(100.0, 0.0, 0.0), new WorldVector(0.0, 0.0, 0.0), 4.0, 0.5, 40.0);
        return Observation.genuine(
                target, ScanTier.BASIC, Confidence.FULL, estimate, Provenance.OWN_SENSORS, List.of(), NOW);
    }
}
