package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.targeting.TargetGroup.Function;
import java.util.List;
import java.util.Set;

/** The reduced part of the current survey beyond the sixteen entries on the contact report. */
public record SurveyDetail(List<Cell> cells, int version, int offset, long generation) {
    public static final int MAX_EXTRA = 128;

    public SurveyDetail(List<Cell> cells, int version) {
        this(cells, version, 0, 0);
    }

    static boolean expired(long observed, long now) {
        return now < observed || now - observed > TargetSolutionTuning.DEFAULT.analysisFreshTicks();
    }

    /** Only this observer's accepted passes, in contiguous index order. No shared ship truth cache. */
    SurveyDetail appendTo(SurveyDetail previous, long now) {
        if (generation == 0) {
            return this;
        }
        var result = new java.util.ArrayList<Cell>();
        if (previous.generation == generation) {
            for (var old : previous.cells) {
                if (expired(old.observed, now)) {
                    break;
                }
                result.add(old);
            }
        }
        if (offset <= result.size()) {
            for (int i = 0; i < cells.size(); i++) {
                Cell sample = cells.get(i);
                Cell fresh = new Cell(sample.identity, sample.percent, sample.function, now);
                if (offset + i == result.size()) {
                    result.add(fresh);
                } else {
                    result.set(offset + i, fresh);
                }
            }
        }
        return result.isEmpty() ? EMPTY : new SurveyDetail(result, 0, 0, generation);
    }

    public SurveyDetail(List<Cell> cells) {
        this(cells, 0);
    }

    /** Only a change to the mapping invalidates an aim. Taking damage does not reorder the map. */
    boolean sameMapping(SurveyDetail old) {
        if (old.cells.size() > cells.size() || old.generation != generation) {
            return false;
        }
        for (int i = 0; i < old.cells.size(); i++) {
            var a = cells.get(i).identity();
            var b = old.cells.get(i).identity();
            if (!a.component().equals(b.component()) || !a.cell().equals(b.cell())
                    || a.subsystemClass() != b.subsystemClass()) {
                return false;
            }
        }
        return true;
    }

    public static final SurveyDetail EMPTY = new SurveyDetail(List.of());

    public SurveyDetail {
        cells = List.copyOf(cells);
        if (offset < 0 || offset > MAX_EXTRA || cells.size() > MAX_EXTRA - offset) {
            throw new IllegalArgumentException("survey exceeds tactical map");
        }
    }

    /** This channel supplements the designated Tactical picture only. No identity or type id travels. */
    public static boolean admits(ScanTier tier, Set<CommandDomain> grants) {
        var matrix = DisclosureMatrix.INSTANCE;
        return tier == ScanTier.DEEP && grants.contains(CommandDomain.WEAPONS)
                && matrix.row(KnowledgeField.SUBSYSTEM_INVENTORY).disclosedTo(tier, grants)
                && matrix.row(KnowledgeField.SUBSYSTEM_CELLS).disclosedTo(tier, grants)
                && matrix.row(KnowledgeField.SUBSYSTEM_HEALTH).disclosedTo(tier, grants);
    }

    /** Percent of working health from the scan, never recomputed while sending. */
    public record Cell(SubsystemIdentity identity, int percent, Function function, long observed) {
        Cell(SubsystemIdentity identity, int percent, Function function) {
            this(identity, percent, function, -1);
        }

        Cell(SubsystemIdentity identity, int percent) {
            this(identity, percent, Function.STANDARD);
        }

        static Cell of(int index, ComponentRecord record, SubsystemClass type) {
            var hp = record.health();
            int percent = (int) Math.round(100. * hp.current() / Math.max(1, hp.maximum()));
            var typeId = record.typeId();
            var function = typeId.equals(PowerTypes.BREAKER) ? Function.BREAKER
                    : typeId.equals(ThrusterTypes.MANEUVERING_THRUSTER) || typeId.equals(ThrusterTypes.LIFT_ENGINE)
                    ? Function.THRUST : Function.STANDARD;
            return new Cell(new SubsystemIdentity(index, record.key(), record.revision(), type,
                    record.placement().cell(), false, false), Math.min(100, Math.max(0, percent)), function);
        }
    }
}
