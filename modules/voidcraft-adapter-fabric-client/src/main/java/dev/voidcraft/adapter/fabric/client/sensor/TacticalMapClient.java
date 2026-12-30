package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** One immutable page. The active Tactical report must still authorize it on every draw. */
public final class TacticalMapClient {
    private static SubsystemMapProjection page;
    private static TacticalWirePage lastWire;
    private static final java.util.ArrayList<TacticalWirePage.Run> staging = new java.util.ArrayList<>();
    private static List<TacticalWirePage.Run> wiring = List.of();

    private static void clearWires() {
        lastWire = null;
        staging.clear();
        wiring = List.of();
    }

    static void acceptWires(TacticalWirePage next) {
        if (next.part() == 0) {
            clearWires();
        } else if (lastWire == null || !lastWire.token().equals(next.token())
                || next.revision() != lastWire.revision() || lastWire.count() != next.count()
                || next.part() != lastWire.part() + 1) {
            clearWires();
            return;
        }
        lastWire = next;
        staging.addAll(next.runs());
        if (next.part() + 1 == next.count()) {
            wiring = List.copyOf(staging);
            staging.clear();
        }
    }

    public static List<TacticalWirePage.Run> wires(ScienceProjection report, long token) {
        if (lastWire == null || lastWire.token().value() != token || !authorized(report)) {
            return List.of();
        }
        return wiring;
    }

    private static boolean authorized(ScienceProjection report) {
        return report.solution().filter(s -> s.tier() == ScanTier.DEEP && s.contact().equals(lastWire.token()))
                .isPresent() && report.knowledge().contacts().stream()
                .filter(c -> c.token().equals(lastWire.token()) && c.tier() == ScanTier.DEEP
                        && c.carries(KnowledgeField.HULL_SILHOUETTE) && c.carries(KnowledgeField.SUBSYSTEM_CELLS))
                .flatMap(c -> c.entriesOf(KnowledgeField.POWER_TOPOLOGY).stream())
                .flatMap(field -> PowerNetworkReading.decode(field.value()).stream())
                .anyMatch(bus -> bus.version() == lastWire.revision());
    }


    private TacticalMapClient() {
    }

    static void reset() {
        clearWires();
        page = null;
    }

    static void accept(SubsystemMapProjection frame) {
        page = frame;
    }

    static void retain(ScienceProjection report) {
        if (page != null && !visible(report)) {
            page = null;
        }
        if (lastWire != null && !authorized(report)) {
            clearWires();
        }
    }

    private static boolean visible(ScienceProjection report) {
        return report.solution().filter(s -> s.tier() == ScanTier.DEEP && s.contact().equals(page.token())).isPresent()
                && report.knowledge().contacts().stream().anyMatch(c -> c.token().equals(page.token())
                        && c.tier() == ScanTier.DEEP && c.carries(KnowledgeField.SUBSYSTEM_INVENTORY)
                        && c.carries(KnowledgeField.SUBSYSTEM_CELLS) && c.carries(KnowledgeField.SUBSYSTEM_HEALTH));
    }

    public static AimSpec expand(ScienceProjection report, AimSpec aim) {
        if (aim instanceof AimSpec.Salvo order && order.mixed() && page != null && visible(report)
                && order.mapVersion() == page.version() && (page.picks() | page.upper() | page.tail()) != 0) {
            var set = java.util.BitSet.valueOf(new long[] {page.picks(), page.upper(), page.tail()});
            var expanded = AimSpec.Salvo.selection(page.version(), set, order);
            if (expanded.argument() == order.argument()) {
                return expanded;
            }
        }
        return aim;
    }

    public static int version(ScienceProjection report, long token) {
        return parts(report, token).isEmpty() ? 0 : page.version();
    }

    public static List<SubsystemMapProjection.Part> parts(ScienceProjection report, long token) {
        return page == null || page.token().value() != token || !visible(report) ? List.of() : page.parts();
    }
}
