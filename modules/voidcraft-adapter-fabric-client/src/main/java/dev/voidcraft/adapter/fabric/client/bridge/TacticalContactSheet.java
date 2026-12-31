package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.HullArea;
import java.util.List;
import java.util.OptionalLong;

/** The INFO sheet stores only its opening time and contact. Every row comes from this frame's report. */
final class TacticalContactSheet {
    private long token, opened;

    void open(long contact, long now) {
        token = contact;
        opened = now;
    }

    void close() {
        token = 0;
    }

    boolean visible(long contact, boolean current) {
        if (!current || contact != token) {
            close();
        }
        return token > 0;
    }

    double arrival(long now, boolean still) {
        return still ? 1 : BridgeGlass.out((now - opened) / 240.);
    }

    static boolean moved(double zoom, double cut, double pitch, double pan) {
        return Math.abs(zoom - 1) > .05 || cut < 1 || Math.abs(pitch - .36) > .35 || Math.abs(pan) > 4;
    }

    static int area(double along, double up) {
        return HullArea.of(along < -1. / 3 ? 0 : along < 1. / 3 ? 1 : 2, up >= 0).ordinal();
    }

    /** Only claim sightings in regions containing currently disclosed positions. */
    static int regions(HullSilhouetteProjection hull, List<TargetDesk.Part> parts) {
        if (hull == null) {
            return 0;
        }
        int mask = 0;
        boolean across = hull.sizeX() >= hull.sizeZ();
        double scale = (double) hull.resolution() / Math.max(hull.sizeX(), hull.sizeZ());
        for (var part : parts) {
            var point = part.detail();
            if (point == null && part.cell() != null) {
                var cell = part.cell();
                point = hull.marker(cell.x(), cell.y(), cell.z()).orElse(null);
            }
            if (point != null) {
                mask |= 1 << area((across ? point.x() : point.z()) * scale, point.y());
            }
        }
        return mask;
    }

    static OptionalLong exact(ContactProjection report, KnowledgeField field) {
        if (report != null) {
            var rows = report.entriesOf(field);
            if (rows.size() == 1 && rows.get(0).value() instanceof DisclosedValue.Exact value) {
                return OptionalLong.of(value.value());
            }
        }
        return OptionalLong.empty();
    }

    record Plants(int online, int total, boolean known) {
        static Plants read(List<TargetDesk.Part> parts) {
            int total = 0, online = 0;
            boolean known = true;
            for (var part : parts) {
                if (part.type() == SubsystemClass.POWER_PLANT) {
                    total++;
                    known &= part.hp() >= 0;
                    if (part.hp() > 45) {
                        online++;
                    }
                }
            }
            return new Plants(online, total, known && total > 0);
        }
    }
}
