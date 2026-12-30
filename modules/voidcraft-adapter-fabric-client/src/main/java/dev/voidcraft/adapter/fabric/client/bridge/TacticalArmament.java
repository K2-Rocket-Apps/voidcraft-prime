package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.sensor.TacticalWeaponClass;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Join the four family bands to mount cells from the same DEEP report, never to inventory order. */
record TacticalArmament(List<DisclosedValue.Vector> cells, List<DisclosedValue> classes) {
    static final TacticalArmament EMPTY = new TacticalArmament(List.of(), List.of());

    enum Row {
        BEAMS, PHASERS, SPINAL_GUNS, TORPEDO_TUBES, NULLSTARS, FLAK_GUNS, GUN_MOUNTS, DEFENSE_GUNS
    }

    record Count(int known, int live) {
    }

    static TacticalArmament from(ContactProjection report) {
        if (report == null || report.tier() != ScanTier.DEEP) {
            return EMPTY;
        }
        List<DisclosedValue.Vector> cells = new ArrayList<>();
        List<DisclosedValue> classes = new ArrayList<>();
        for (var field : report.fields()) {
            if (field.field() == KnowledgeField.WEAPON_MOUNT_CELLS
                    && field.value() instanceof DisclosedValue.Vector cell) {
                cells.add(cell);
            } else if (field.field() == KnowledgeField.WEAPON_CLASS) {
                classes.add(field.value());
            }
        }
        return new TacticalArmament(List.copyOf(cells), List.copyOf(classes));
    }

    // The subsystem class includes magazines. Only a disclosed mount gets the idle tube glow.
    boolean illuminated(TargetDesk.Part part) {
        return part.type() != SubsystemClass.LAUNCHER || part.cell() != null && cells.contains(part.cell());
    }

    int size(TargetDesk.Part part) {
        return switch (part.type()) {
            case POWER_PLANT -> 150;
            case PROPULSION -> part.function() == TargetGroup.Function.THRUST ? 118 : 150;
            case WEAPON -> gun(part) == Row.SPINAL_GUNS ? 150 : 118;
            default -> 118;
        };
    }

    private Row gun(TargetDesk.Part part) {
        int i = part.cell() == null ? -1 : cells.indexOf(part.cell());
        return i < 0 || i >= classes.size() || i != cells.lastIndexOf(part.cell())
                ? Row.GUN_MOUNTS : TacticalWeaponClass.family(classes.get(i)).map(kind -> switch (kind) {
                    case BEAM -> Row.BEAMS;
                    case PHASER_ARRAY -> Row.PHASERS;
                    case SPINAL -> Row.SPINAL_GUNS;
                    case NULLSTAR -> Row.NULLSTARS;
                    case FLAK -> Row.FLAK_GUNS;
                }).orElse(Row.GUN_MOUNTS);
    }

    static Map<Row, Count> count(ContactProjection report, List<TargetDesk.Part> parts) {
        Map<Row, Count> rows = new EnumMap<>(Row.class);
        var mounts = from(report);
        if (mounts == EMPTY) {
            return rows;
        }
        for (var part : parts) {
            if (part.hp() < 0) {
                continue;
            }
            Row row;
            if (part.type() == SubsystemClass.LAUNCHER) {
                if (!mounts.illuminated(part)) {
                    continue;
                }
                row = Row.TORPEDO_TUBES;
            } else if (part.type() == SubsystemClass.POINT_DEFENSE) {
                row = Row.DEFENSE_GUNS;
            } else if (part.type() == SubsystemClass.WEAPON) {
                row = mounts.gun(part);
            } else {
                continue;
            }
            Count count = rows.getOrDefault(row, new Count(0, 0));
            rows.put(row, new Count(count.known + 1, count.live + (part.hp() > 0 ? 1 : 0)));
        }
        return rows;
    }
}
