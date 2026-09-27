package dev.voidcraft.client.tactical;

import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Per-observer projections shaped the way a Tactical seat actually receives them. */
final class TacticalFixtures {

    /** What a Tactical seat's role holds: SHIELDS and WEAPONS, never SENSORS. */
    static final Set<CommandDomain> TACTICAL = Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS);

    /** What a Science seat's role holds. */
    static final Set<CommandDomain> SCIENCE = Set.of(CommandDomain.SENSORS);

    static final long TARGET = 7L;

    private TacticalFixtures() {
    }

    /** A contact at BASIC depth: presence, coarse bearing, range, size and motion, nothing more. */
    static ContactProjection basic(long token, Set<CommandDomain> grants) {
        return new ContactProjection(new ContactToken(token), ContactState.TRACKED, ScanTier.BASIC,
                new Confidence(800), 40, Provenance.OWN_SENSORS, grants, List.of(
                        new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                        new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(1, 4)),
                        new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(2, 4)),
                        new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(3, 4)),
                        new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(1, 2))));
    }

    /** A contact at BETTER depth, with or without shields raised. */
    static ContactProjection better(long token, Set<CommandDomain> grants, boolean shielded) {
        List<DisclosedField> fields = new ArrayList<>(List.of(
                new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(4, 16)),
                new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(5, 16)),
                new DisclosedField(KnowledgeField.SIZE_BAND, new DisclosedValue.Bucket(6, 16)),
                new DisclosedField(KnowledgeField.MOTION_STATE, new DisclosedValue.Bucket(0, 2)),
                new DisclosedField(KnowledgeField.IFF_RELATION, new DisclosedValue.Bucket(3, 4))));
        if (shielded) {
            fields.add(new DisclosedField(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT));
            fields.add(new DisclosedField(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(9, 16)));
        }
        return new ContactProjection(new ContactToken(token), ContactState.TRACKED, ScanTier.BETTER,
                new Confidence(900), 20, Provenance.OWN_SENSORS, grants, fields);
    }

    /** A contact at DEEP depth; the SENSORS-gated shield fields are carried only for a Science seat. */
    static ContactProjection deep(long token, Set<CommandDomain> grants) {
        List<DisclosedField> fields = new ArrayList<>(better(token, grants, true).fields());
        if (grants.contains(CommandDomain.SENSORS)) {
            fields.add(new DisclosedField(KnowledgeField.SHIELD_FREQUENCY_EXACT, new DisclosedValue.Exact(125)));
            for (long charge : new long[] {900, 850, 400, 1000, 1000, 700}) {
                fields.add(new DisclosedField(KnowledgeField.SHIELD_REGION_CHARGE, new DisclosedValue.Exact(charge)));
            }
        }
        return new ContactProjection(new ContactToken(token), ContactState.TRACKED, ScanTier.DEEP,
                new Confidence(950), 10, Provenance.OWN_SENSORS, grants, fields);
    }

    static ScanProgressProjection progress(ContactProjection contact) {
        return new ScanProgressProjection(contact.token(), contact.tier(), ScanTier.DEEP,
                contact.tier() == ScanTier.DEEP ? 1000 : 450,
                ScanProgressProjection.uncertaintyBandOf(contact.tier(), contact.confidence(), 5), 5);
    }

    static TargetSolutionProjection solution(ContactProjection contact) {
        return new TargetSolutionProjection(contact.token(), contact.tier(), 620, 30,
                OptionalInt.empty(), Optional.empty(), false);
    }

    static TargetSolutionProjection subsystemSolution(ContactProjection contact) {
        return new TargetSolutionProjection(contact.token(), contact.tier(), 810, 30,
                OptionalInt.of(2), Optional.of(SubsystemClass.SHIELD_EMITTER), true);
    }

    /** A report holding {@code contacts}, designating {@code solution}, with the given locks. */
    static ScienceProjection report(
            List<ContactProjection> contacts,
            Optional<TargetSolutionProjection> solution,
            List<LockProjection> locks,
            InterferenceBand band,
            Optional<PointDefenseProjection> pointDefense) {
        return new ScienceProjection(new KnowledgeProjection(3L, contacts),
                contacts.stream().map(TacticalFixtures::progress).toList(), solution, locks, band, pointDefense);
    }

    static ScienceProjection designated(ContactProjection contact) {
        return report(List.of(contact), Optional.of(solution(contact)), List.of(), InterferenceBand.NONE,
                Optional.empty());
    }

    static Readout lock(long token, LockState state, LockCause cause, int quality, InterferenceBand band) {
        return LockIndicatorPresentation.readoutOf(
                new LockRow(new ContactToken(token), state, cause, quality, state == LockState.ACQUIRING ? 400 : 1000,
                        band),
                Optional.empty());
    }

    static BridgeReadoutProjection readout(
            TacticalStationProjection tactical, AlertLevel level, List<BridgeAlert> alerts) {
        return new BridgeReadoutProjection(true, 1L, new BridgeAlertProjection(true, level, alerts),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), List.of(), 0,
                ControlLeaseProjection.omitted(), tactical, ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
    }

    static TacticalStationProjection shields(TacticalStationProjection.ShieldRegionRow... overrides) {
        List<TacticalStationProjection.ShieldRegionRow> rows = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            TacticalStationProjection.ShieldRegionRow row = new TacticalStationProjection.ShieldRegionRow(
                    region, 1000, true, false, 1000, 125, 0, PowerFeed.IDLE, 0);
            for (TacticalStationProjection.ShieldRegionRow override : overrides) {
                if (override.region() == region) {
                    row = override;
                }
            }
            rows.add(row);
        }
        return TacticalStationProjection.of(rows, ShieldColour.BLUE);
    }

    static BridgeAlert shieldAlert(ShieldRegion region, AlertLevel level, String cause) {
        return new BridgeAlert(level, dev.voidcraft.model.bridge.AlertSource.SHIELDS, Optional.empty(),
                Optional.empty(), Optional.of(region), "voidcraft:shields." + cause);
    }
}
