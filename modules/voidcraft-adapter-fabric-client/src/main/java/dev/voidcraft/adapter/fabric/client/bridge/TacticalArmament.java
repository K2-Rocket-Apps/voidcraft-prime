package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.sensor.TacticalWeaponClass;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Join the four family bands to mount cells from the same DEEP report, never to inventory order. */
final class TacticalArmament {
    enum Row {
        BEAMS, PHASERS, SPINAL_GUNS, TORPEDO_TUBES, NULLSTARS, FLAK_GUNS, GUN_MOUNTS, DEFENSE_GUNS
    }

    record Count(int known, int live) {
    }

    private TacticalArmament() {
    }

    static Map<Row, Count> count(ContactProjection report, List<TargetDesk.Part> parts) {
        Map<Row, Count> rows = new EnumMap<>(Row.class);
        if (report == null || report.tier() != ScanTier.DEEP) {
            return rows;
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
        for (var part : parts) {
            if (part.hp() < 0) {
                continue;
            }
            Row row;
            if (part.type() == SubsystemClass.LAUNCHER) {
                if (!cells.contains(part.cell())) {
                    continue;
                }
                row = Row.TORPEDO_TUBES;
            } else if (part.type() == SubsystemClass.POINT_DEFENSE) {
                row = Row.DEFENSE_GUNS;
            } else if (part.type() == SubsystemClass.WEAPON) {
                int i = cells.indexOf(part.cell());
                row = i < 0 || i >= classes.size() || i != cells.lastIndexOf(part.cell())
                        ? Row.GUN_MOUNTS : TacticalWeaponClass.family(classes.get(i)).map(kind -> switch (kind) {
                            case BEAM -> Row.BEAMS;
                            case PHASER_ARRAY -> Row.PHASERS;
                            case SPINAL -> Row.SPINAL_GUNS;
                            case NULLSTAR -> Row.NULLSTARS;
                            case FLAK -> Row.FLAK_GUNS;
                        }).orElse(Row.GUN_MOUNTS);
            } else {
                continue;
            }
            Count count = rows.getOrDefault(row, new Count(0, 0));
            rows.put(row, new Count(count.known + 1, count.live + (part.hp() > 0 ? 1 : 0)));
        }
        return rows;
    }
}
