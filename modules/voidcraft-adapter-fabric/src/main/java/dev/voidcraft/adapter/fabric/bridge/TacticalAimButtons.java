package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import dev.voidcraft.model.targeting.TargetSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The aim keys of the Tactical Target page and Science's MARK keys (plan 3.1, ADR-0191).
 *
 * <p>A key names a kind of aim and nothing else. What it selects is worked out on the server from the pressing
 * seat's own designation and analysis ({@link BridgeStatusSource.AimState}, {@link BridgeStatusSource.MarkState}), so
 * a client can only ever ask for an aim at the contact its own seat designates, through a part its own seat was told
 * of. Whether the aim then solves is the {@code targeting.select_target} handler's question, as for every selection.
 */
public final class TacticalAimButtons {

    /**
     * Aim at the believed centre of the hull, as before plan 3.1. The aim keys hold 1 to 15, which no other Tactical
     * key uses: the viewer keys every console reads first hold 110 to 121, and the bank and tractor keys every
     * negative byte.
     */
    public static final int CENTRE = 1;

    /** The first system key: WEAPONS, then SHIELDS, ENGINES, POWER and SENSORS in {@link TargetSystem} order. */
    public static final int SYSTEM_BASE = 2;

    /** The first area key, in {@link HullArea} order: bow, midships, stern; lower, then upper. */
    public static final int AREA_BASE = SYSTEM_BASE + TargetSystem.values().length;

    /** Aim at the part this ship's Science marked. */
    public static final int MARK = AREA_BASE + HullArea.values().length;

    /** The previous part the seat was told of. */
    public static final int PART_PREVIOUS = MARK + 1;

    /** The next part the seat was told of. */
    public static final int PART_NEXT = MARK + 2;

    /** Science: mark the next part of the ship's target that Science was told of. */
    public static final int SCIENCE_MARK_NEXT = 122;

    /** Science: clear its mark on the ship's target. */
    public static final int SCIENCE_MARK_CLEAR = 123;

    /** A selection a key resolved to: the seat's own contact token and the aim. */
    public record Press(long token, AimSpec aim) {
        public Press {
            Objects.requireNonNull(aim, "aim");
        }
    }

    /** A mark a Science key resolved to: Science's own token for the contact, and the part, empty to clear. */
    public record Mark(long token, OptionalInt part) {
        public Mark {
            Objects.requireNonNull(part, "part");
        }
    }

    public static final int GROUP = 56;
    public static final int WHOLE = 64;
    public static final int DISABLE = 65;
    public static final int DESTROY = 66;
    public static final int FOCUS = 67;
    public static final int SPREAD = 68;
    public static final int CONFIRM_DESTROY = 69;
    public static final int PART = 109;

    private static Optional<AimSpec> order(int id, BridgeStatusSource.AimState held) {
        int flags = held.aim() instanceof AimSpec.Salvo salvo ? salvo.argument() : 0;
        int policy = flags & (AimSpec.Salvo.DESTROY | AimSpec.Salvo.SPREAD);
        if (id >= PART) {
            int index = id - PART;
            if (!held.parts().contains(index)) {
                return Optional.empty();
            }
            int mask = (flags & 0xffff) ^ (1 << index);
            return Optional.of(mask == 0 ? AimSpec.centre() : new AimSpec.Salvo(mask | policy));
        }
        if (id < WHOLE) {
            return Optional.of(new AimSpec.Salvo(TargetGroup.values()[id - GROUP].bit() | policy));
        }
        if (id == WHOLE) {
            return Optional.of(new AimSpec.Salvo(AimSpec.Salvo.SHIP));
        }
        if (!(held.aim() instanceof AimSpec.Salvo current)) {
            return Optional.empty();
        }
        return switch (id) {
            case DISABLE -> Optional.of(new AimSpec.Salvo(flags & ~AimSpec.Salvo.DESTROY));
            case DESTROY -> current.whole() ? Optional.empty()
                    : Optional.of(new AimSpec.Salvo(flags | AimSpec.Salvo.DESTROY));
            case CONFIRM_DESTROY -> current.whole() ? Optional.of(new AimSpec.Salvo(flags | AimSpec.Salvo.DESTROY))
                    : Optional.empty();
            case FOCUS -> Optional.of(new AimSpec.Salvo(flags & ~AimSpec.Salvo.SPREAD));
            case SPREAD -> Optional.of(new AimSpec.Salvo(flags | AimSpec.Salvo.SPREAD));
            default -> Optional.empty();
        };
    }

    private TacticalAimButtons() {
    }

    /** @return every Tactical aim key's id */
    public static List<Integer> ids() {
        List<Integer> ids = new ArrayList<>();
        ids.add(CENTRE);
        for (TargetSystem system : TargetSystem.values()) {
            ids.add(system(system));
        }
        for (HullArea area : HullArea.values()) {
            ids.add(area(area));
        }
        ids.add(MARK);
        ids.add(PART_PREVIOUS);
        ids.add(PART_NEXT);
        for (int id = GROUP; id <= CONFIRM_DESTROY; id++) {
            ids.add(id);
        }
        for (int index = 0; index < 16; index++) {
            ids.add(PART + index);
        }
        return List.copyOf(ids);
    }

    /** @return the key that aims at this system */
    public static int system(TargetSystem system) {
        return SYSTEM_BASE + system.ordinal();
    }

    /** @return the key that aims at this area */
    public static int area(HullArea area) {
        return AREA_BASE + area.ordinal();
    }

    /** @return whether this Tactical key is an aim key */
    public static boolean isAimKey(int id) {
        return id >= CENTRE && id <= PART_NEXT || id >= GROUP && id <= CONFIRM_DESTROY
                || id >= PART && id < PART + 16;
    }

    /**
     * The selection a Tactical aim key makes.
     *
     * @param id the key pressed
     * @param state the pressing seat's designation and the parts it was told of, empty with nothing designated
     * @return the selection, empty for no aim key, nothing designated, or a part key with no part told
     */
    public static Optional<Press> press(int id, Optional<BridgeStatusSource.AimState> state) {
        Objects.requireNonNull(state, "state");
        if (!isAimKey(id) || state.isEmpty()) {
            return Optional.empty();
        }
        BridgeStatusSource.AimState held = state.get();
        AimSpec aim;
        if (id >= GROUP) {
            return order(id, held).map(value -> new Press(held.token(), value));
        }
        if (id == CENTRE) {
            aim = AimSpec.centre();
        } else if (id < AREA_BASE) {
            aim = new AimSpec.SystemClass(TargetSystem.values()[id - SYSTEM_BASE]);
        } else if (id < MARK) {
            aim = new AimSpec.Area(HullArea.values()[id - AREA_BASE]);
        } else if (id == MARK) {
            aim = AimSpec.scienceMark();
        } else {
            OptionalInt current = held.aim() instanceof AimSpec.Subsystem part
                    ? OptionalInt.of(part.index()) : OptionalInt.empty();
            OptionalInt next = step(held.parts(), current, id == PART_NEXT ? 1 : -1);
            if (next.isEmpty()) {
                return Optional.empty();
            }
            aim = new AimSpec.Subsystem(next.getAsInt());
        }
        return Optional.of(new Press(held.token(), aim));
    }

    /**
     * The mark a Science key makes.
     *
     * @param id the key pressed
     * @param state Science's own view of the ship's target, empty when the ship designates nothing Science holds
     * @return the mark, empty for no mark key, no target, or no part told
     */
    public static Optional<Mark> mark(int id, Optional<BridgeStatusSource.MarkState> state) {
        Objects.requireNonNull(state, "state");
        if ((id != SCIENCE_MARK_NEXT && id != SCIENCE_MARK_CLEAR) || state.isEmpty()) {
            return Optional.empty();
        }
        BridgeStatusSource.MarkState held = state.get();
        if (id == SCIENCE_MARK_CLEAR) {
            return Optional.of(new Mark(held.token(), OptionalInt.empty()));
        }
        OptionalInt next = step(held.parts(), held.marked(), 1);
        return next.isEmpty() ? Optional.empty() : Optional.of(new Mark(held.token(), next));
    }

    /**
     * One step through the told parts, in index order, wrapping. From no part, or from one no longer told of, the
     * next step is the first part (or, backwards, the last) after where it would sit.
     */
    static OptionalInt step(List<Integer> parts, OptionalInt current, int direction) {
        if (parts.isEmpty()) {
            return OptionalInt.empty();
        }
        List<Integer> sorted = parts.stream().sorted().toList();
        if (current.isEmpty()) {
            return OptionalInt.of(direction > 0 ? sorted.get(0) : sorted.get(sorted.size() - 1));
        }
        int at = current.getAsInt();
        if (direction > 0) {
            for (int part : sorted) {
                if (part > at) {
                    return OptionalInt.of(part);
                }
            }
            return OptionalInt.of(sorted.get(0));
        }
        for (int index = sorted.size() - 1; index >= 0; index--) {
            if (sorted.get(index) < at) {
                return OptionalInt.of(sorted.get(index));
            }
        }
        return OptionalInt.of(sorted.get(sorted.size() - 1));
    }
}
