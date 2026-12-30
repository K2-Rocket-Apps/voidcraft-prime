package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** One immutable page. The active Tactical report must still authorize it on every draw. */
public final class TacticalMapClient {
    private static SubsystemMapProjection page;

    private TacticalMapClient() {
    }

    static void reset() {
        page = null;
    }

    static void accept(SubsystemMapProjection frame) {
        page = frame;
    }

    static void retain(ScienceProjection report) {
        if (page != null && !visible(report)) {
            reset();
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
