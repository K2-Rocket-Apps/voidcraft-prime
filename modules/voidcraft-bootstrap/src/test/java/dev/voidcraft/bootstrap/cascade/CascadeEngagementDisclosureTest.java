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
import dev.voidcraft.replication.alert.ShipAlertProjector;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.sensor.ContactProjector;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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
            });
        });
        wire = attached[0];
    }

    @Test
    @DisplayName("every seat's picture of the enemy passed the disclosure matrix on every tick of the fight")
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
    @DisplayName("each ship's interior reaches only its own crew, by every channel's shipped entitlement rule")
    void interiorReachesOnlyItsOwnCrew() {
        CascadeCombat combat = fight.combat;
        long raider = CascadeCombat.RAIDER_GUNNER.value();
        java.util.function.LongPredicate online = actor -> true;
        Set<Long> resoluteDecompression = DecompressionEntitlements
                .observersOf(combat.protocol, fight.harness.ship, online)
                .stream().map(observer -> observer.id()).collect(Collectors.toSet());
        assertEquals(Set.of(CascadeCombat.DAMAGE_CONTROLLER.value()), resoluteDecompression,
                "only the Resolute's Damage Control seat may see its breaches");
        Set<Long> resoluteBridge = BridgeReadoutEntitlements.observersOf(combat.protocol, fight.harness.ship, online)
                .stream().map(observer -> observer.id()).collect(Collectors.toSet());
        assertFalse(resoluteBridge.contains(raider), "the raider's crew is sent none of the Resolute's readouts");
        Set<Long> raiderBridge = BridgeReadoutEntitlements.observersOf(combat.protocol, fight.harness.attacker, online)
                .stream().map(observer -> observer.id()).collect(Collectors.toSet());
        assertEquals(Set.of(raider), raiderBridge, "and the Resolute's crew none of the raider's");
        Map<ShipKey, List<ShipAlertProjector.Observer>> alerts = ShipAlertEntitlements.frame(
                combat.protocol, List.of(fight.harness.ship, fight.harness.attacker), Map.of(), online);
        assertTrue(alerts.get(fight.harness.ship).stream().noneMatch(observer -> observer.id() == raider),
                "nor its alerts");
        assertTrue(alerts.get(fight.harness.attacker).stream().allMatch(observer -> observer.id() == raider));
    }

    @Test
    @DisplayName("and on the wire: the only seat sent decompression state was the Resolute's Damage Control")
    void theWireAgrees() {
        wire.totals().forEach((actor, channels) -> {
            boolean damageControl = actor == CascadeCombat.DAMAGE_CONTROLLER.value();
            assertEquals(damageControl, channels.containsKey(CascadeEngagementWire.Channel.DECOMPRESSION),
                    "actor " + actor + " channels " + channels.keySet());
        });
    }
}
