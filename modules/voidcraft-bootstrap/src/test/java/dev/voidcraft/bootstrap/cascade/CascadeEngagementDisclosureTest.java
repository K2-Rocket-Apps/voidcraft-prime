package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.alert.ShipAlertEntitlements;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.sensor.ContactProjector;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #171's disclosure test: neither side learned anything it did not earn.
 *
 * <p>Two ways a crew could learn too much in a fight, and a case for each. Through its sensors, by
 * being told a field of the enemy its scan had not reached — so every seat's whole picture is
 * projected through the shipped {@link ContactProjector} on every tick of the engagement, and the
 * disclosure matrix inside {@code ContactProjection}'s constructor refuses any field the seat's tier
 * does not grant. And through the ship-state channels, by being sent the other ship's interior — so
 * each channel's shipped entitlement rule is asked who may hear about each ship, and the wire ledger
 * is checked for bytes that reached anyone else.
 */
class CascadeEngagementDisclosureTest {

    private static final ContactProjector PROJECTOR = new ContactProjector(DecayPolicy.DEFAULT);

    private static CascadeEngagement fight;
    private static CascadeEngagementWire wire;
    private static int projectionsChecked;

    /** For each observer actor and target, the fields disclosed at each tier they reached. */
    private static final Map<String, Map<ScanTier, Set<KnowledgeField>>> FIELDS_BY_TIER = new LinkedHashMap<>();

    /** Every ship any seat was ever told about, per observer actor. */
    private static final Map<Long, Set<ShipKey>> TOLD_ABOUT = new LinkedHashMap<>();

    /** Per channel and ship, every actor that channel's shipped entitlement rule named on any tick. */
    private static final Map<String, Set<Long>> ENTITLED = new LinkedHashMap<>();
    private static int entitlementTicks;

    @BeforeAll
    static void fightWhileProjectingEveryTick() {
        CascadeEngagementWire[] attached = new CascadeEngagementWire[1];
        fight = CascadeEngagement.fought(null, harness -> {
            attached[0] = new CascadeEngagementWire(harness);
            harness.observeEachTick(tick -> {
                for (ObserverKnowledge knowledge : harness.knowledge.all()) {
                    // Constructing each projection is the check: ContactProjection refuses any field
                    // the seat's tier and grants do not allow, so a leak on any tick fails here.
                    KnowledgeProjection projection = PROJECTOR.project(knowledge, tick);
                    long actor = knowledge.context().actor().value();
                    for (ContactProjection contact : projection.contacts()) {
                        projectionsChecked++;
                        ShipKey target = knowledge.byToken(contact.token()).orElseThrow().target();
                        TOLD_ABOUT.computeIfAbsent(actor, ignored -> new java.util.LinkedHashSet<>()).add(target);
                        FIELDS_BY_TIER
                                .computeIfAbsent(actor + "->" + target.value(),
                                        ignored -> new EnumMap<>(ScanTier.class))
                                .computeIfAbsent(contact.tier(), ignored -> EnumSet.noneOf(KnowledgeField.class))
                                .addAll(contact.fields().stream().map(DisclosedField::field).toList());
                    }
                }
                recordEntitlements(harness);
            });
        });
        wire = attached[0];
    }

    /** Asks each channel's shipped entitlement rule who may hear about each ship, this tick. */
    private static void recordEntitlements(CascadeHarness harness) {
        CascadeCombat combat = harness.combat;
        java.util.function.LongPredicate online = actor -> true;
        List<ShipKey> ships = new java.util.ArrayList<>();
        harness.world.directory().activeShips().forEach(handle -> ships.add(handle.ship()));
        entitlementTicks++;
        for (ShipKey ship : ships) {
            DecompressionEntitlements.observersOf(combat.protocol, ship, online).forEach(observer ->
                    ENTITLED.computeIfAbsent("decompression:" + ship.value(), key -> new java.util.TreeSet<>())
                            .add(observer.id()));
            BridgeReadoutEntitlements.observersOf(combat.protocol, ship, online).forEach(observer ->
                    ENTITLED.computeIfAbsent("bridge:" + ship.value(), key -> new java.util.TreeSet<>())
                            .add(observer.id()));
        }
        ShipAlertEntitlements.frame(combat.protocol, ships, combat.aboard(), online).forEach((ship, observers) ->
                observers.forEach(observer ->
                        ENTITLED.computeIfAbsent("alerts:" + ship.value(), key -> new java.util.TreeSet<>())
                                .add(observer.id())));
    }

    @Test
    @DisplayName("every contact every seat was told about passed the disclosure matrix, on every tick of the fight")
    void everyProjectionPassedTheMatrix() {
        assertTrue(projectionsChecked > 1_000, "the whole fight was projected: " + projectionsChecked);
    }

    @Test
    @DisplayName("each crew is told about the other ship only — never its own hull through its sensors")
    void eachCrewIsToldOnlyAboutTheEnemy() {
        for (Map.Entry<Long, Set<ShipKey>> told : TOLD_ABOUT.entrySet()) {
            boolean raiderCrew = told.getKey() == CascadeCombat.RAIDER_GUNNER.value();
            ShipKey enemy = raiderCrew ? fight.harness.ship : fight.harness.attacker;
            assertEquals(Set.of(enemy), told.getValue(),
                    "actor " + told.getKey() + " was told about " + told.getValue());
        }
        assertTrue(TOLD_ABOUT.containsKey(CascadeCombat.GUNNER.value()));
        assertTrue(TOLD_ABOUT.containsKey(CascadeCombat.RAIDER_GUNNER.value()));
    }

    @Test
    @DisplayName("what a seat is told of the enemy grows with the scan it has earned, and not before")
    void fieldsGrowWithTheScan() {
        Map<ScanTier, Set<KnowledgeField>> gunner =
                FIELDS_BY_TIER.get(CascadeCombat.GUNNER.value() + "->" + fight.harness.attacker.value());
        assertTrue(gunner.containsKey(ScanTier.BASIC) && gunner.containsKey(ScanTier.DEEP), gunner.keySet().toString());
        Set<KnowledgeField> basic = gunner.get(ScanTier.BASIC);
        Set<KnowledgeField> deep = gunner.get(ScanTier.DEEP);
        assertTrue(deep.containsAll(basic), "a deeper scan never forgets what a shallower one told");
        assertTrue(deep.size() > basic.size(), "and tells more: " + basic + " -> " + deep);
        assertFalse(basic.contains(KnowledgeField.SUBSYSTEM_CELLS),
                "a first contact does not say where the enemy's systems are");
        assertFalse(basic.contains(KnowledgeField.SHIELD_FREQUENCY_EXACT),
                "nor what frequency its shields are on");
    }

    @Test
    @DisplayName("each ship's interior reaches only its own crew, by every channel's entitlement rule, every tick")
    void interiorReachesOnlyItsOwnCrew() {
        long raider = CascadeCombat.RAIDER_GUNNER.value();
        long resolute = fight.harness.ship.value();
        long raiderShip = fight.harness.attacker.value();
        assertTrue(entitlementTicks > 1_000, "asked on every tick of the fight: " + entitlementTicks);
        assertEquals(Set.of(CascadeCombat.DAMAGE_CONTROLLER.value()), ENTITLED.get("decompression:" + resolute),
                "only the Resolute's Damage Control seat was ever entitled to its breaches");
        Set<Long> resoluteCrew = Set.of(CascadeCombat.PILOT.value(), CascadeCombat.GUNNER.value(),
                CascadeCombat.ENGINEER.value(), CascadeCombat.DAMAGE_CONTROLLER.value());
        assertTrue(resoluteCrew.containsAll(ENTITLED.get("bridge:" + resolute)),
                "only the Resolute's crew was ever sent its readouts: " + ENTITLED.get("bridge:" + resolute));
        assertEquals(Set.of(raider), ENTITLED.get("bridge:" + raiderShip),
                "and only the raider's crew the raider's");
        assertFalse(ENTITLED.getOrDefault("alerts:" + resolute, Set.of()).isEmpty(), "alerts had observers");
        assertTrue(resoluteCrew.containsAll(ENTITLED.get("alerts:" + resolute)),
                "nor were the Resolute's alerts ever the raider's: " + ENTITLED.get("alerts:" + resolute));
        assertEquals(Set.of(raider), ENTITLED.get("alerts:" + raiderShip));
        assertEquals(null, ENTITLED.get("decompression:" + raiderShip),
                "the raider seats no Damage Control, so nobody is entitled to its breaches");
    }

    @Test
    @DisplayName("and on the wire: only Damage Control was sent decompression state, and nobody the systems display")
    void theWireAgrees() {
        wire.totals().forEach((actor, channels) -> {
            boolean damageControl = actor == CascadeCombat.DAMAGE_CONTROLLER.value();
            assertEquals(damageControl, channels.containsKey(CascadeEngagementWire.Channel.DECOMPRESSION),
                    "actor " + actor + " channels " + channels.keySet());
            // ADR-0061: neither ship seats a Captain, and nothing but COMMAND entitles a seat to the
            // whole-ship systems display, so no seat in this fight is ever sent one.
            assertFalse(channels.containsKey(CascadeEngagementWire.Channel.SHIP_SYSTEMS),
                    "actor " + actor + " holds no COMMAND seat yet was sent " + channels.keySet());
        });
    }
}
