package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** One immutable page. The active Tactical report must still authorize it on every draw. */
public final class TacticalMapClient {
    private static SubsystemMapProjection page;
    private static final TacticalWireAssembly WIRES = new TacticalWireAssembly();

    static void acceptWires(TacticalWirePage next) {
        WIRES.accept(next);
    }

    public static List<TacticalWirePage.Run> wires(ScienceProjection report, long token) {
        if (WIRES.last() == null || WIRES.last().token().value() != token || !authorized(report)) {
            return List.of();
        }
        return WIRES.runs();
    }

    private static boolean authorized(ScienceProjection report) {
        int allowed = TacticalWirePage.authorizedLabels(report, WIRES.last().token(), WIRES.last().revision());
        return allowed != 0 && (WIRES.labels() & ~allowed) == 0;
    }

    private TacticalMapClient() {
    }

    static void reset() {
        WIRES.clear();
        page = null;
    }

    static void accept(SubsystemMapProjection frame) {
        page = frame;
    }

    static void retain(ScienceProjection report) {
        if (page != null && !page.visible(report)) {
            page = null;
        }
        if (WIRES.last() != null && !authorized(report)) {
            WIRES.clear();
        }
    }

    public static AimSpec expand(ScienceProjection report, AimSpec aim) {
        if (aim instanceof AimSpec.Salvo order && order.mixed() && page != null && page.visible(report)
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
        return page == null || page.token().value() != token || !page.visible(report) ? List.of() : page.parts();
    }
}
