package dev.voidcraft.model.targeting;

import dev.voidcraft.model.sensor.PowerNetworkReading;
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

    /**
     * One atomic order over the current disclosed inventory. Bits 0..15 name explicit entries,
     * 16..23 select up to four live filters, 24..26 carry goal, distribution and whole-ship mode.
     * Every explicit entry must still be visible at execution. Group filters include later scans.
     */
    record Salvo(int argument, long picks, long upper, long tail) implements AimSpec {
        public Salvo(int argument, long picks) {
            this(argument, picks, 0, 0);
        }

        public Salvo(int argument) {
            this(argument, 0);
        }

        public static final int DESTROY = 1 << 24;
        public static final int SPREAD = 1 << 25;
        public static final int SHIP = 1 << 26;
        private static final int NETWORK = 1 << 27;
        private static final int MAP = 1 << 28;
        private static final int PANEL = 1 << 29;

        public Salvo {
            int members = argument & 0xffffff;
            boolean whole = (argument & SHIP) != 0;
            if (tail >>> 16 != 0 || (picks | upper | tail) != 0
                    && (!mixed(argument) || (argument & 65535) != tag(picks, upper, tail))) {
                throw new IllegalArgumentException("selection does not match survey tag");
            }
            if ((argument & MAP) != 0) {
                if (argument < 0 || (argument & 0xffff) == 0 || (argument >>> 16 & 255) == 0 && argument >>> 29 == 0) {
                    throw new IllegalArgumentException("invalid survey page");
                }
            } else if ((argument & PANEL) != 0) {
                if ((argument & ~(PANEL | DESTROY | SPREAD | 0xff0000)) != 0
                        || Integer.bitCount(members) != 1) {
                    throw new IllegalArgumentException("invalid bridge group");
                }
            } else if ((argument & NETWORK) != 0) {
                if ((argument >>> 28) != 0 || whole || (members & 15) < 1
                        || (members & 15) > PowerNetworkReading.MAX_INDEX || (members >>> 4) == 0) {
                    throw new IllegalArgumentException("invalid network selection");
                }
            } else if ((argument >>> 27) != 0 || whole != (members == 0)
                    || Integer.bitCount(members >>> 16) > 4) {
                throw new IllegalArgumentException("invalid salvo selection");
            }
        }

        @Override
        public int kind() {
            return 5;
        }

        public boolean whole() {
            return (argument & MAP) == 0 && (argument & SHIP) != 0;
        }

        public boolean spread() {
            return (argument & SPREAD) != 0;
        }

        public boolean destroy() {
            return (argument & DESTROY) != 0;
        }

        /** Network orders use the low 24 bits for the local label and the observed membership version. */
        public static Salvo network(int index, int version, boolean destroy, boolean spread) {
            if (index < 1 || index > PowerNetworkReading.MAX_INDEX
                    || version < 1 || version > PowerNetworkReading.MAX_VERSION) {
                throw new IllegalArgumentException("invalid network selection");
            }
            return new Salvo(NETWORK | index | (version << 4) | (destroy ? DESTROY : 0) | (spread ? SPREAD : 0));
        }

        public int networkIndex() {
            return (argument & MAP) != 0 || (argument & NETWORK) == 0 ? 0 : argument & 15;
        }

        public int networkVersion() {
            return networkIndex() == 0 ? 0 : (argument >>> 4) & PowerNetworkReading.MAX_VERSION;
        }

        /** An observed page is independent of the contact's primary mask and of any power bus. */
        public static Salvo mapped(int page, int version, int mask, boolean destroy, boolean spread) {
            if (page < 1 || page > 3 || version < 1 || version > 1023 || mask < 1 || mask > 65535) {
                throw new IllegalArgumentException("invalid map selection");
            }
            return new Salvo(MAP | page << 26 | (version & 255) << 16 | (version >>> 8) << 29 | mask
                    | (destroy ? DESTROY : 0) | (spread ? SPREAD : 0));
        }

        // Only the compact tag is echoed on the ordinary report. The full mask travels
        // on the separately paced Tactical map. A tag alone can never resolve a shot.
        private static boolean mixed(int bits) {
            return (bits & MAP) != 0 && (bits >>> 26 & 3) == 0;
        }

        public boolean mixed() {
            return mixed(argument);
        }

        private static int tag(long picks, long upper, long tail) {
            long folded = picks * 0x9e3779b97f4a7c15L;
            folded ^= upper * 0xc2b2ae3d27d4eb4fL ^ tail * 0x165667b19e3779f9L;
            return 1 + (int) ((folded >>> 32) % 65535);
        }

        public static Salvo selection(int version, long picks, Salvo previous) {
            return selection(version, picks, 0, 0, previous);
        }

        public static Salvo selection(int version, java.util.BitSet selected, Salvo previous) {
            if (selected.length() > 144) {
                throw new IllegalArgumentException("selection exceeds survey");
            }
            long[] words = java.util.Arrays.copyOf(selected.toLongArray(), 3);
            return selection(version, words[0], words[1], words[2], previous);
        }

        private static Salvo selection(int version, long picks, long upper, long tail, Salvo previous) {
            if (version < 1 || version > 1023 || (picks | upper | tail) == 0) {
                throw new IllegalArgumentException("invalid selection");
            }
            int policy = previous == null ? 0 : previous.argument & (DESTROY | SPREAD);
            return new Salvo(MAP | (version & 255) << 16 | (version >>> 8) << 29
                    | tag(picks, upper, tail) | policy, picks, upper, tail);
        }

        public Salvo withPolicy(int flags) {
            int mask = DESTROY | SPREAD;
            return new Salvo((argument & ~mask) | (flags & mask), picks, upper, tail);
        }

        public java.util.BitSet selectedSet() {
            return java.util.BitSet.valueOf(new long[] {selectedBits(), upper, tail});
        }

        public long selectedBits() {
            if (mixed()) {
                return picks;
            }
            return mapPage() == 0 ? parts() : (long) mapMask() << (16 * mapPage());
        }

        public int mapPage() {
            return (argument & MAP) == 0 ? 0 : argument >>> 26 & 3;
        }

        public int mapVersion() {
            return (argument & MAP) == 0 ? 0 : (argument >>> 16 & 255) | (argument >>> 29) << 8;
        }

        public int mapMask() {
            return mapPage() == 0 ? 0 : argument & 65535;
        }

        public int parts() {
            return networkIndex() == 0 && mapVersion() == 0 ? argument & 0xffff : 0;
        }

        public boolean includes(TargetGroup group) {
            return networkIndex() == 0 && mapVersion() == 0 && (argument & group.bit()) != 0;
        }

        public static Salvo panel(TargetGroup group, Salvo previous) {
            int policy = previous == null ? 0 : previous.argument & (DESTROY | SPREAD);
            return new Salvo(PANEL | group.bit() | policy);
        }

        public boolean matches(int index, dev.voidcraft.model.sensor.SubsystemClass type) {
            return matches(index, type, TargetGroup.Function.STANDARD);
        }

        public boolean matches(int index, dev.voidcraft.model.sensor.SubsystemClass type,
                TargetGroup.Function function) {
            if (whole()) {
                return shipPriority(type) < 5;
            }
            if (mixed()) {
                long word = index < 64 ? picks : index < 128 ? upper : tail;
                return index >= 0 && index < 144 && (word & (1L << (index & 63))) != 0;
            }
            if (mapPage() != 0) {
                return index >= 16 && index / 16 == mapPage() && (mapMask() & (1 << (index % 16))) != 0;
            }
            if (index >= 0 && index < 16 && (parts() & (1 << index)) != 0) {
                return true;
            }
            for (TargetGroup group : TargetGroup.values()) {
                if (includes(group) && ((argument & PANEL) == 0 ? group.covers(type)
                        : group.onPanel(type, function))) {
                    return true;
                }
            }
            return false;
        }

        /** Whole ship orders exhaust generation before weapons, other power and propulsion. */
        public int shipPriority(dev.voidcraft.model.sensor.SubsystemClass type) {
            return switch (type) {
                case POWER_PLANT -> 0;
                case WEAPON, LAUNCHER -> 1;
                case POWER_STORAGE -> 2;
                case POWER -> destroy() ? 3 : 5;
                case PROPULSION -> 4;
                default -> 5;
            };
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
            case 5:
                return new Salvo(argument);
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
                new SystemClass(TargetSystem.SHIELDS), scienceMark(), new Salvo(Salvo.SHIP));
    }
}
