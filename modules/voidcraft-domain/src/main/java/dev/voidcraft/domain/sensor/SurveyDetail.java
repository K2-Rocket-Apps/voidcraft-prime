package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Set;

/** The reduced part of the current survey beyond the sixteen entries on the contact report. */
public record SurveyDetail(List<Cell> cells) {
    public static final SurveyDetail EMPTY = new SurveyDetail(List.of());

    public SurveyDetail {
        cells = List.copyOf(cells);
        if (cells.size() > ComponentTruthContributor.DEFAULT_SCAN_LIMIT) {
            throw new IllegalArgumentException("survey exceeds one sweep");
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
    public record Cell(BlockCell cell, SubsystemClass type, int percent) {
        static Cell of(ComponentRecord record, SubsystemClass type) {
            var hp = record.health();
            int percent = (int) Math.round(100. * hp.current() / Math.max(1, hp.maximum()));
            return new Cell(record.placement().cell(), type, Math.min(100, Math.max(0, percent)));
        }
    }
}
