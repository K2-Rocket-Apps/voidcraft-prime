package dev.voidcraft.model.targeting;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What a seat lays its guns on, within its designated contact (plan 3.1): a closed set the crew chooses.
 *
 * <p>A standing setting, like the designation it belongs to (ADR-0039 D9). Every index-bearing aim is resolved on the
 * server against the seat's own analysis, so an aim copied from another client names nothing. A mount and a weak point
 * are subsystems of the same discovery, so they are {@link Subsystem} aims too; the plan's separate keys for them step
 * through that one index space.
 *
 * <p>It travels as a kind and one integer argument ({@link #kind()}, {@link #argument()}); the kinds' numbers are a
 * wire
 * format and are only ever appended.
 */
public sealed interface AimSpec {

    /** {@link Centre}'s kind. */
    int KIND_CENTRE = 0;

    /** {@link Area}'s kind. */
    int KIND_AREA = 1;

    /** {@link Subsystem}'s kind. */
    int KIND_SUBSYSTEM = 2;

    /** {@link SystemClass}'s kind. */
    int KIND_SYSTEM = 3;

    /** {@link ScienceMark}'s kind. */
    int KIND_SCIENCE_MARK = 4;

    /** @return the kind, as it travels */
    int kind();

    /** @return the one argument, as it travels; zero for a kind that carries none */
    int argument();

    /** @return the subsystem index an old designation carried, empty for every other aim */
    default OptionalInt legacyIndex() {
        return OptionalInt.empty();
    }

    /** The believed position: today's behaviour, and the default. */
    record Centre() implements AimSpec {
        @Override
        public int kind() {
            return KIND_CENTRE;
        }

        @Override
        public int argument() {
            return 0;
        }
    }

    /**
     * One area of her exterior (plan 3.2).
     *
     * @param area the area
     */
    record Area(HullArea area) implements AimSpec {
        public Area {
            Objects.requireNonNull(area, "area");
        }

        @Override
        public int kind() {
            return KIND_AREA;
        }

        @Override
        public int argument() {
            return area.ordinal();
        }
    }

    /**
     * One disclosed subsystem, by the index the seat was told (a mount, a weak point or any other part).
     *
     * @param index the disclosed index, non-negative
     */
    record Subsystem(int index) implements AimSpec {
        public Subsystem {
            if (index < 0) {
                throw new IllegalArgumentException("subsystem index must not be negative, got " + index);
            }
        }

        @Override
        public int kind() {
            return KIND_SUBSYSTEM;
        }

        @Override
        public int argument() {
            return index;
        }

        @Override
        public OptionalInt legacyIndex() {
            return OptionalInt.of(index);
        }
    }

    /**
     * Every disclosed entry of one core system, the nearest that bears chosen at each press (plan 3.4).
     *
     * @param system the system
     */
    record SystemClass(TargetSystem system) implements AimSpec {
        public SystemClass {
            Objects.requireNonNull(system, "system");
        }

        @Override
        public int kind() {
            return KIND_SYSTEM;
        }

        @Override
        public int argument() {
            return system.ordinal();
        }
    }

    /** Whatever a Science seat on the same ship marked on the same contact (plan 3.4). */
    record ScienceMark() implements AimSpec {
        @Override
        public int kind() {
            return KIND_SCIENCE_MARK;
        }

        @Override
        public int argument() {
            return 0;
        }
    }

    /** @return the centre aim */
    static AimSpec centre() {
        return new Centre();
    }

    /** @return the Science mark aim */
    static AimSpec scienceMark() {
        return new ScienceMark();
    }

    /**
     * The aim an old designation meant: its subsystem index, or the centre.
     *
     * @param index the old designation's index
     * @return the aim
     */
    static AimSpec fromLegacy(OptionalInt index) {
        Objects.requireNonNull(index, "index");
        return index.isPresent() ? new Subsystem(index.getAsInt()) : centre();
    }

    /**
     * An aim from its wire form; a kind or argument this server does not know is refused rather than guessed.
     *
     * @param kind the kind
     * @param argument the argument
     * @return the aim
     */
    static AimSpec decode(int kind, int argument) {
        switch (kind) {
            case KIND_CENTRE:
                requireZero(kind, argument);
                return centre();
            case KIND_AREA:
                if (argument < 0 || argument >= HullArea.values().length) {
                    throw new IllegalArgumentException("no hull area " + argument);
                }
                return new Area(HullArea.values()[argument]);
            case KIND_SUBSYSTEM:
                return new Subsystem(argument);
            case KIND_SYSTEM:
                if (argument < 0 || argument >= TargetSystem.values().length) {
                    throw new IllegalArgumentException("no target system " + argument);
                }
                return new SystemClass(TargetSystem.values()[argument]);
            case KIND_SCIENCE_MARK:
                requireZero(kind, argument);
                return scienceMark();
            default:
                throw new IllegalArgumentException("no aim kind " + kind);
        }
    }

    private static void requireZero(int kind, int argument) {
        if (argument != 0) {
            throw new IllegalArgumentException("aim kind " + kind + " carries no argument, got " + argument);
        }
    }

    /** @return one aim of each kind, for tests and the manual */
    static List<AimSpec> examples() {
        return List.of(centre(), new Area(HullArea.MIDSHIPS_UPPER), new Subsystem(3),
                new SystemClass(TargetSystem.SHIELDS), scienceMark());
    }
}
