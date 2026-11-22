package dev.voidcraft.domain.warp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Issue #43, ADR-0171 D7: the hazards a transit meets, planned before she goes and fired as she crosses them.
 *
 * <p>Data-driven ({@code data/voidcraft/warp/hazards.json} and an operator's overlay): each {@link Spec} names a lane
 * and what happens on it. A transit's plan is a pure function of its request id, its lane and the specs: a hazard with
 * no fixed fraction is placed by a hash of the request and the hazard's id, so a restart replays the same plan. At most
 * {@link #MAX_PER_TRANSIT} fire in one transit. A hazard fires on the tick her lane run crosses its fraction, and the
 * effect is part of the same record, so a hazard fires exactly once against what was saved: progress along the lane
 * never runs backwards (a {@link Kind#DRAG} keeps it continuous), and a crash before the save replays the crossing
 * from the record before it.
 *
 * <p>Pure; no Minecraft or engine type.
 */
public final class WarpHazards {

    /** The most hazards one transit meets. */
    public static final int MAX_PER_TRANSIT = 8;
    /** The earliest and latest fractions a placed hazard may fall at, permille of the lane. */
    public static final int EARLIEST = 100;
    public static final int LATEST = 900;

    /** What a hazard does. <b>Append-only.</b> */
    public enum Kind {
        /** The field shakes: the coils take {@code magnitude} millionths of their limit in heat at once. */
        TURBULENCE,
        /** The lane drags: the rest of the transit lasts {@code magnitude} percent longer. */
        DRAG,
        /** Something pulls her out: a forced drop-out where she is. */
        INTERDICTION,
        /** The crew see the lane as it is: it is raised to surveyed on her charts, its hidden features with it. */
        DISCLOSE
    }

    /**
     * One hazard, as data.
     *
     * @param id its id, unique within its file
     * @param lane the lane it lies on, a navigation lane key {@code namespace:path}
     * @param kind what it does
     * @param magnitude how much: heat millionths for turbulence, percent for drag, zero for the others
     * @param at where on the lane, permille, or empty to be placed from the transit's id
     */
    public record Spec(String id, String lane, Kind kind, int magnitude, OptionalInt at) {
        public Spec {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(at, "at");
            if (id.isBlank() || id.length() > 64) {
                throw new IllegalArgumentException("a hazard id is 1 to 64 characters");
            }
            if (!lane.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                throw new IllegalArgumentException("a hazard's lane is a key, namespace:path, got " + lane);
            }
            int min = switch (kind) {
                case TURBULENCE, DRAG -> 1;
                case INTERDICTION, DISCLOSE -> 0;
            };
            int max = switch (kind) {
                case TURBULENCE -> 1_000_000;
                case DRAG -> 200;
                case INTERDICTION, DISCLOSE -> 0;
            };
            if (magnitude < min || magnitude > max) {
                throw new IllegalArgumentException(kind + " takes a magnitude of " + min + " to " + max + ", got "
                        + magnitude);
            }
            if (at.isPresent() && (at.getAsInt() < EARLIEST || at.getAsInt() > LATEST)) {
                throw new IllegalArgumentException("a hazard falls between " + EARLIEST + " and " + LATEST
                        + " permille, got " + at.getAsInt());
            }
        }
    }

    /**
     * One hazard of one transit's plan.
     *
     * @param spec what it is
     * @param atPermille where on the lane it fires
     */
    public record Planned(Spec spec, int atPermille) {
        public Planned {
            Objects.requireNonNull(spec, "spec");
        }
    }

    private WarpHazards() {
    }

    /**
     * @param request the transit's warp request id
     * @param lane the lane she is on
     * @param startPermille where on the lane she starts (a resumed transit starts part of the way)
     * @param specs every hazard the server knows
     * @return the transit's plan: the hazards on this lane still ahead of her, nearest first, at most
     *     {@link #MAX_PER_TRANSIT}
     */
    public static List<Planned> plan(long request, String lane, int startPermille, List<Spec> specs) {
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(specs, "specs");
        List<Planned> planned = new ArrayList<>();
        for (Spec spec : specs) {
            if (!spec.lane().equals(lane)) {
                continue;
            }
            int at = spec.at().orElseGet(() -> EARLIEST + (int) Math.floorMod(mix(request, spec.id()),
                    (long) (LATEST - EARLIEST + 1)));
            if (at > startPermille) {
                planned.add(new Planned(spec, at));
            }
        }
        planned.sort(Comparator.comparingInt(Planned::atPermille).thenComparing(p -> p.spec().id()));
        return List.copyOf(planned.subList(0, Math.min(MAX_PER_TRANSIT, planned.size())));
    }

    /**
     * @param plan a transit's plan
     * @param before how far she had got, permille
     * @param now how far she has got now
     * @return the hazards she crossed between the two, in order
     */
    public static List<Planned> crossed(List<Planned> plan, int before, int now) {
        List<Planned> crossed = new ArrayList<>();
        for (Planned hazard : plan) {
            if (hazard.atPermille() > before && hazard.atPermille() <= now) {
                crossed.add(hazard);
            }
        }
        return crossed;
    }

    private static long mix(long request, String id) {
        long h = request * 0x9E3779B97F4A7C15L;
        for (int i = 0; i < id.length(); i++) {
            h = (h ^ id.charAt(i)) * 0x100000001B3L;
        }
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }
}
