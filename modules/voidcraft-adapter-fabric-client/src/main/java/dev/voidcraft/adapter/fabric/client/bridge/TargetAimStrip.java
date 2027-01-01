package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The Target page's aim strip (plan 3.1, ADR-0191): which aim keys it offers, which one is lit, and what its read-out
 * says, from the seat's own solution report and nothing else.
 *
 * <p>The first row aims at the hull's centre, at one of its systems, or at the part Science marked; the second at one
 * of six sixths of the hull, or steps through the parts this seat was told of. The lit key is the aim the server says
 * it solved, never the last key pressed: a refused press leaves the old aim lit.
 *
 * @param rows the two rows of keys
 * @param readoutKey the translation key of the read-out naming the aim
 * @param readoutArgument its one argument, for a part aim (the part's number, from one)
 */
record TargetAimStrip(List<List<Key>> rows, String readoutKey, Optional<String> readoutArgument) {

    /** The read-out with nothing designated. */
    static final String NO_TARGET = "voidcraft.tactical.aim.readout.none";

    /**
     * One key.
     *
     * @param buttonId what it sends
     * @param labelKey its label's translation key
     * @param tooltipKey its tooltip's translation key
     * @param enabled whether it can be pressed
     * @param lit whether it is the aim the server solved
     */
    record Key(int buttonId, String labelKey, String tooltipKey, boolean enabled, boolean lit) {
        Key {
            Objects.requireNonNull(labelKey, "labelKey");
            Objects.requireNonNull(tooltipKey, "tooltipKey");
        }
    }

    TargetAimStrip {
        rows = rows.stream().map(List::copyOf).toList();
        Objects.requireNonNull(readoutKey, "readoutKey");
        Objects.requireNonNull(readoutArgument, "readoutArgument");
    }

    /**
     * @param designates whether this seat designates a contact of its own
     * @param solution its solution report, empty before the server has solved one
     * @return the strip
     */
    static TargetAimStrip of(boolean designates, Optional<TargetSolutionProjection> solution) {
        Objects.requireNonNull(solution, "solution");
        AimSpec aim = solution.map(TargetSolutionProjection::aim).orElseGet(AimSpec::centre);
        boolean live = designates;
        List<Key> first = new ArrayList<>();
        first.add(key(TacticalAimButtons.CENTRE, "centre", live, live && aim instanceof AimSpec.Centre));
        for (TargetSystem system : TargetSystem.values()) {
            first.add(key(TacticalAimButtons.system(system), "system." + lower(system), live,
                    live && aim instanceof AimSpec.SystemClass chosen && chosen.system() == system));
        }
        first.add(key(TacticalAimButtons.MARK, "mark", live, live && aim instanceof AimSpec.ScienceMark));
        List<Key> second = new ArrayList<>();
        for (HullArea area : HullArea.values()) {
            second.add(key(TacticalAimButtons.area(area), "area." + lower(area), live,
                    live && aim instanceof AimSpec.Area chosen && chosen.area() == area));
        }
        second.add(key(TacticalAimButtons.PART_PREVIOUS, "part_previous", live, false));
        second.add(key(TacticalAimButtons.PART_NEXT, "part_next", live, false));
        String readout;
        Optional<String> argument = Optional.empty();
        if (!designates) {
            readout = NO_TARGET;
        } else if (aim instanceof AimSpec.SystemClass chosen) {
            readout = "voidcraft.tactical.aim.readout.system." + lower(chosen.system());
        } else if (aim instanceof AimSpec.Area chosen) {
            readout = "voidcraft.tactical.aim.readout.area." + lower(chosen.area());
        } else if (aim instanceof AimSpec.Subsystem chosen) {
            readout = "voidcraft.tactical.aim.readout.part";
            argument = Optional.of(Integer.toString(chosen.index() + 1));
        } else if (aim instanceof AimSpec.Salvo order) {
            readout = order.whole() ? "voidcraft.tactical.desk.ship" : "voidcraft.tactical.desk.selection";
        } else if (aim instanceof AimSpec.ScienceMark) {
            readout = "voidcraft.tactical.aim.readout.mark";
        } else {
            readout = "voidcraft.tactical.aim.readout.centre";
        }
        return new TargetAimStrip(List.of(first, second), readout, argument);
    }

    private static Key key(int id, String name, boolean enabled, boolean lit) {
        return new Key(id, "voidcraft.tactical.aim.key." + name, "voidcraft.tactical.aim.key." + name + ".tooltip",
                enabled, lit);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
