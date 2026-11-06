package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The alerts the Master Systems Display pins to the ship itself: a label beside the hologram with a
 * line to the place it is about — the breach, the destroyed mount, the scrammed core, the room that is
 * venting, the shield face that is down.
 *
 * <p>Which alerts a mode shows is the mode's business: the overview shows only what threatens the
 * ship, the shields mode every face that is down, low or lowered, the power mode every reactor and
 * every system short of power, and so on. They are ranked worst first, and alerts of the same kind
 * within {@link #CLUSTER_BLOCKS} of each other are one callout with a count, so seven breaches in
 * one compartment are one label counting seven rather than seven labels fighting for the margin.
 *
 * <p>Everything is read from the projection. A shield face is anchored by its region rather than a
 * cell, since where a face lies on the display depends on the bubble the display draws.
 */
public final class SystemsDisplayCallouts {

    /** Alerts of one kind closer than this, in blocks along every axis, are one callout. */
    public static final int CLUSTER_BLOCKS = 4;

    /** The most callouts the overview pins, and the most any other mode pins. */
    public static final int OVERVIEW_LIMIT = 5;
    public static final int MODE_LIMIT = 6;

    /** Below this integrity a hit hull block is called out in the damage mode, in permille. */
    public static final int FAILING_PERMILLE = 250;

    private SystemsDisplayCallouts() {
    }

    /** What a callout is about. */
    public enum Kind {
        BREACH,
        REACTOR_SCRAM,
        FACE_DOWN,
        REACTOR_HOT,
        COMPONENT,
        ROOM,
        FACE_LOW,
        FACE_OFF,
        HULL_FAILING,
        /** A section of polarized plating with nothing left (ADR-0158); anchored by its region. */
        PLATING_DEPLETED,
        /** A section of plating failing; anchored by its region. */
        PLATING_FAILING,
        /** A hull field emitter shut off to cool. */
        EMITTER_TRIPPED,
        /** A hull field emitter not working. */
        EMITTER_OFFLINE,
        /** A breach field shot down: the hole behind it is open. */
        FIELD_DOWN,
        /** A breach field about to fail. */
        FIELD_UNSTABLE,
        /** The stealth field losing its stability. */
        STEALTH_UNSTABLE
    }

    /**
     * Whether a kind is about one section of the plating rather than a shield face, though both are anchored by a
     * region.
     *
     * @param kind the kind
     * @return true for the plating's kinds
     */
    public static boolean isPlating(Kind kind) {
        return kind == Kind.PLATING_DEPLETED || kind == Kind.PLATING_FAILING;
    }

    /**
     * One pinned alert.
     *
     * @param kind what it is about
     * @param x where on the ship, ship-local, when it is about a place: x
     * @param y y
     * @param z z
     * @param face the shield face it is about, instead of a place
     * @param text what it says
     * @param state how bad it is
     * @param rank its place in the ranking, higher first
     * @param count how many alerts it stands for
     */
    public record Callout(Kind kind, double x, double y, double z, Optional<ShieldRegion> face, ConsoleText text,
            ConsoleState state, int rank, int count) {

        public Callout {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
        }
    }

    /** An alert before clustering: its anchor, its kind, and what it needs to be worded. */
    private record Candidate(Kind kind, double x, double y, double z, Optional<ShieldRegion> face, ConsoleState state,
            int rank, String type, Object detail) {
    }

    /**
     * The callouts a mode pins, worst first.
     *
     * @param projection the hull
     * @param mode the display's mode
     * @param limit the most to return
     * @return the callouts
     */
    public static List<Callout> of(ShipSystemsProjection projection, SystemsDisplayMode mode, int limit) {
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(mode, "mode");
        List<Candidate> candidates = new ArrayList<>();
        if (shows(mode, Kind.BREACH)) {
            for (BlockCell cell : projection.breaches()) {
                candidates.add(at(Kind.BREACH, cell, ConsoleState.CRITICAL, 100, "", null));
            }
        }
        for (SystemsReactorRow reactor : projection.reactors()) {
            if (reactor.mode() == ReactorMode.SCRAMMED && shows(mode, Kind.REACTOR_SCRAM)) {
                candidates.add(at(Kind.REACTOR_SCRAM, reactor.cell(), ConsoleState.CRITICAL, 95, "", null));
            } else if (reactor.mode() == ReactorMode.RUNNING && reactor.heatPermille() >= 650) {
                boolean critical = reactor.heatPermille() >= 900;
                if (shows(mode, Kind.REACTOR_HOT) && (critical || mode != SystemsDisplayMode.OVERVIEW)) {
                    candidates.add(at(Kind.REACTOR_HOT, reactor.cell(),
                            critical ? ConsoleState.CRITICAL : ConsoleState.WARNING, critical ? 85 : 55, "",
                            Math.min(999, reactor.heatPermille() / 10)));
                }
            }
        }
        faces(projection, mode, candidates);
        defense(projection, mode, candidates);
        components(projection, mode, candidates);
        rooms(projection, mode, candidates);
        if (shows(mode, Kind.HULL_FAILING)) {
            for (SystemsHullDamage hit : projection.damage()) {
                if (hit.integrityPermille() < FAILING_PERMILLE) {
                    candidates.add(at(Kind.HULL_FAILING, hit.cell(), ConsoleState.WARNING, 35, "",
                            hit.integrityPermille() / 10));
                }
            }
        }
        // Stable: equal ranks keep the projection's own order, so the same hull always reads the same.
        candidates.sort((a, b) -> Integer.compare(b.rank(), a.rank()));
        List<Candidate> heads = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (Candidate candidate : candidates) {
            int joined = -1;
            for (int index = 0; index < heads.size(); index++) {
                if (joins(heads.get(index), candidate)) {
                    joined = index;
                    break;
                }
            }
            if (joined >= 0) {
                counts.set(joined, counts.get(joined) + 1);
            } else {
                heads.add(candidate);
                counts.add(1);
            }
        }
        List<Callout> callouts = new ArrayList<>();
        for (int index = 0; index < heads.size() && callouts.size() < Math.max(0, limit); index++) {
            Candidate head = heads.get(index);
            int count = counts.get(index);
            callouts.add(new Callout(head.kind(), head.x(), head.y(), head.z(), head.face(), textOf(head, count),
                    head.state(), head.rank(), count));
        }
        return List.copyOf(callouts);
    }

    /**
     * Whether a mode pins a kind of alert at all. Components are further sifted by system and
     * condition ({@link #showsComponent}).
     *
     * @param mode the display's mode
     * @param kind the kind
     * @return whether the mode can show it
     */
    public static boolean shows(SystemsDisplayMode mode, Kind kind) {
        return switch (mode) {
            case OVERVIEW -> kind == Kind.BREACH || kind == Kind.REACTOR_SCRAM || kind == Kind.FACE_DOWN
                    || kind == Kind.FACE_LOW || kind == Kind.REACTOR_HOT || kind == Kind.COMPONENT || kind == Kind.ROOM
                    || kind == Kind.PLATING_DEPLETED || kind == Kind.FIELD_DOWN || kind == Kind.STEALTH_UNSTABLE;
            case SHIELDS -> kind == Kind.FACE_DOWN || kind == Kind.FACE_LOW || kind == Kind.FACE_OFF
                    || kind == Kind.COMPONENT;
            case POWER -> kind == Kind.REACTOR_SCRAM || kind == Kind.REACTOR_HOT || kind == Kind.COMPONENT;
            case WEAPONS, SENSORS -> kind == Kind.COMPONENT;
            case DAMAGE -> kind == Kind.BREACH || kind == Kind.REACTOR_SCRAM || kind == Kind.COMPONENT
                    || kind == Kind.HULL_FAILING || kind == Kind.ROOM || kind == Kind.FIELD_DOWN
                    || kind == Kind.FIELD_UNSTABLE;
            case ATMOSPHERE -> kind == Kind.BREACH || kind == Kind.ROOM || kind == Kind.COMPONENT;
            case DEFENSE -> kind == Kind.PLATING_DEPLETED || kind == Kind.PLATING_FAILING
                    || kind == Kind.EMITTER_TRIPPED || kind == Kind.EMITTER_OFFLINE || kind == Kind.FIELD_DOWN
                    || kind == Kind.FIELD_UNSTABLE || kind == Kind.STEALTH_UNSTABLE || kind == Kind.BREACH
                    || kind == Kind.COMPONENT;
        };
    }

    /**
     * Whether a mode pins a component in a given condition.
     *
     * @param mode the display's mode
     * @param family the component's system
     * @param condition its condition
     * @return whether it is called out
     */
    public static boolean showsComponent(SystemsDisplayMode mode, SchematicPalette.Family family, Condition condition) {
        if (condition == Condition.NOMINAL) {
            return false;
        }
        return switch (mode) {
            // ADR-0068: the Overview is where a crippled ship must not look fine, so a worn or starved
            // system is pinned too; the ranking keeps destroyed and offline ones first.
            case OVERVIEW -> true;
            case DAMAGE -> condition != Condition.UNFED;
            case POWER -> family == SchematicPalette.Family.POWER || condition == Condition.UNFED;
            case SHIELDS -> family == SchematicPalette.Family.SHIELDS;
            case WEAPONS -> family == SchematicPalette.Family.WEAPONS;
            case SENSORS -> family == SchematicPalette.Family.SENSORS;
            case ATMOSPHERE -> family == SchematicPalette.Family.LIFE_SUPPORT;
            // Sifted to the defense equipment itself by type in components(); the family alone is the shields'.
            case DEFENSE -> family == SchematicPalette.Family.SHIELDS;
        };
    }

    /** ADR-0158: the plating's sections, the emitters, the breach fields and the stealth field. */
    private static void defense(ShipSystemsProjection projection, SystemsDisplayMode mode, List<Candidate> out) {
        if (projection.defense().isEmpty()) {
            return;
        }
        SystemsHullDefense defense = projection.defense().get();
        for (SystemsHullDefense.Section section : defense.sections()) {
            Optional<ShieldRegion> region = Optional.of(section.region());
            if (section.state() == SectionState.DEPLETED && shows(mode, Kind.PLATING_DEPLETED)) {
                out.add(new Candidate(Kind.PLATING_DEPLETED, Double.NaN, Double.NaN, Double.NaN, region,
                        ConsoleState.CRITICAL, 76, "", null));
            } else if (section.state() == SectionState.FAILING && shows(mode, Kind.PLATING_FAILING)) {
                out.add(new Candidate(Kind.PLATING_FAILING, Double.NaN, Double.NaN, Double.NaN, region,
                        ConsoleState.WARNING, 44, "", null));
            }
        }
        for (SystemsHullDefense.Emitter emitter : defense.emitters()) {
            if (emitter.tripped() && shows(mode, Kind.EMITTER_TRIPPED)) {
                out.add(at(Kind.EMITTER_TRIPPED, emitter.cell(), ConsoleState.CRITICAL, 62, "",
                        Math.min(999, emitter.heatPermille() / 10)));
            } else if (!emitter.online() && !emitter.tripped() && shows(mode, Kind.EMITTER_OFFLINE)) {
                out.add(at(Kind.EMITTER_OFFLINE, emitter.cell(), ConsoleState.WARNING, 46, "", null));
            }
        }
        for (SystemsHullDefense.Field field : defense.fields()) {
            if (field.bounds().isEmpty()) {
                continue;
            }
            BlockRegion box = field.bounds().get();
            double x = (box.min().x() + box.max().x() + 1) / 2.0;
            double y = (box.min().y() + box.max().y() + 1) / 2.0;
            double z = (box.min().z() + box.max().z() + 1) / 2.0;
            if (field.phase() == BreachFieldPhase.COLLAPSED && shows(mode, Kind.FIELD_DOWN)) {
                out.add(new Candidate(Kind.FIELD_DOWN, x, y, z, Optional.empty(), ConsoleState.CRITICAL, 88, "",
                        field.recoverSeconds()));
            } else if (field.phase() == BreachFieldPhase.UNSTABLE && shows(mode, Kind.FIELD_UNSTABLE)) {
                out.add(new Candidate(Kind.FIELD_UNSTABLE, x, y, z, Optional.empty(), ConsoleState.WARNING, 58, "",
                        field.integrityPermille() / 10));
            }
        }
        SystemsHullDefense.Stealth stealth = defense.stealth();
        if (stealth.engaged() && stealth.stabilityPermille() < HullDefensePresentation.STRAINED_PERMILLE
                && !defense.devices().isEmpty() && shows(mode, Kind.STEALTH_UNSTABLE)) {
            ConsoleState state = HullDefensePresentation.stabilityState(stealth.stabilityPermille());
            if (state == ConsoleState.CRITICAL || mode != SystemsDisplayMode.OVERVIEW) {
                out.add(at(Kind.STEALTH_UNSTABLE, defense.devices().get(0).cell(), state,
                        state == ConsoleState.CRITICAL ? 84 : 50, "", stealth.stabilityPermille() / 10));
            }
        }
    }

    private static void faces(ShipSystemsProjection projection, SystemsDisplayMode mode, List<Candidate> out) {
        for (SystemsShieldFace face : projection.shields()) {
            Optional<ShieldRegion> region = Optional.of(face.region());
            if (face.collapsed()) {
                if (shows(mode, Kind.FACE_DOWN)) {
                    out.add(new Candidate(Kind.FACE_DOWN, Double.NaN, Double.NaN, Double.NaN, region,
                            ConsoleState.CRITICAL, 90, "", null));
                }
            } else if (!face.enabled()) {
                if (shows(mode, Kind.FACE_OFF)) {
                    out.add(new Candidate(Kind.FACE_OFF, Double.NaN, Double.NaN, Double.NaN, region,
                            ConsoleState.DISABLED, 20, "", null));
                }
            } else if (face.chargePermille() < 500 && shows(mode, Kind.FACE_LOW)
                    && (mode != SystemsDisplayMode.OVERVIEW
                            || SystemsDisplayPresentation.chargeState(face.chargePermille())
                                    == ConsoleState.CRITICAL)) {
                ConsoleState state = SystemsDisplayPresentation.chargeState(face.chargePermille());
                out.add(new Candidate(Kind.FACE_LOW, Double.NaN, Double.NaN, Double.NaN, region, state,
                        state == ConsoleState.CRITICAL ? 65 : 45, "", face.chargePermille() / 10));
            }
        }
    }

    private static void components(ShipSystemsProjection projection, SystemsDisplayMode mode, List<Candidate> out) {
        if (!shows(mode, Kind.COMPONENT)) {
            return;
        }
        for (SystemsComponentRow row : projection.components()) {
            String type = projection.typeOf(row);
            if (mode == SystemsDisplayMode.DEFENSE && !SystemsDisplayPresentation.isDefense(type)) {
                continue;
            }
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (!showsComponent(mode, SystemsDisplayPresentation.familyOfType(type), condition)) {
                continue;
            }
            int rank = switch (condition) {
                case DESTROYED -> 80;
                case OFFLINE -> 60;
                case DEGRADED -> 50;
                case UNFED -> 40;
                case NOMINAL -> 0;
            };
            ConsoleState state = condition == Condition.OFFLINE ? ConsoleState.WARNING : condition.state();
            out.add(at(Kind.COMPONENT, row.cell(), state, rank, type, condition));
        }
    }

    private static void rooms(ShipSystemsProjection projection, SystemsDisplayMode mode, List<Candidate> out) {
        if (!shows(mode, Kind.ROOM)) {
            return;
        }
        for (SystemsCompartmentRow room : projection.compartments()) {
            if (room.bounds().isEmpty()) {
                continue;
            }
            Air air = SystemsDisplayPresentation.airOf(room);
            boolean pinned = air == Air.VACUUM || air == Air.VENTING
                    || air == Air.THIN && mode == SystemsDisplayMode.ATMOSPHERE;
            if (!pinned) {
                continue;
            }
            BlockRegion box = room.bounds().get();
            int rank = air == Air.THIN ? 45 : 70;
            out.add(new Candidate(Kind.ROOM, (box.min().x() + box.max().x() + 1) / 2.0,
                    (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0,
                    Optional.empty(), SystemsDisplayPresentation.airState(air), rank, "", room));
        }
    }

    private static Candidate at(Kind kind, BlockCell cell, ConsoleState state, int rank, String type, Object detail) {
        return new Candidate(kind, cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5, Optional.empty(), state, rank,
                type, detail);
    }

    private static boolean joins(Candidate head, Candidate next) {
        if (head.kind() != next.kind() || head.state() != next.state() || !head.type().equals(next.type())
                || head.face().isPresent() || next.face().isPresent() || head.kind() == Kind.ROOM) {
            return false;
        }
        if (head.kind() == Kind.COMPONENT && head.detail() != next.detail()) {
            return false;
        }
        return Math.abs(head.x() - next.x()) <= CLUSTER_BLOCKS && Math.abs(head.y() - next.y()) <= CLUSTER_BLOCKS
                && Math.abs(head.z() - next.z()) <= CLUSTER_BLOCKS;
    }

    private static ConsoleText textOf(Candidate head, int count) {
        return switch (head.kind()) {
            case BREACH -> count == 1 ? ConsoleText.of("voidcraft.systems.callout.breach")
                    : ConsoleText.of("voidcraft.systems.callout.breaches", count);
            case REACTOR_SCRAM -> count == 1 ? ConsoleText.of("voidcraft.systems.callout.scram")
                    : ConsoleText.of("voidcraft.systems.callout.scram_many", count);
            case REACTOR_HOT -> ConsoleText.of("voidcraft.systems.callout.reactor_hot", head.detail());
            case FACE_DOWN -> ConsoleText.of("voidcraft.systems.callout.face_down", regionOf(head));
            case FACE_LOW -> ConsoleText.of("voidcraft.systems.callout.face_low", regionOf(head), head.detail());
            case FACE_OFF -> ConsoleText.of("voidcraft.systems.callout.face_off", regionOf(head));
            case COMPONENT -> {
                ConsoleText name = ConsoleText.of(SystemsDisplayPresentation.typeKey(head.type()));
                ConsoleText condition = ConsoleText.of(((Condition) head.detail()).key());
                yield count == 1 ? ConsoleText.of("voidcraft.systems.callout.component", name, condition)
                        : ConsoleText.of("voidcraft.systems.callout.components", name, condition, count);
            }
            case ROOM -> {
                SystemsCompartmentRow room = (SystemsCompartmentRow) head.detail();
                yield ConsoleText.of("voidcraft.systems.callout.room",
                        ConsoleText.of(SystemsDisplayPresentation.keyOf("voidcraft.systems.air",
                                SystemsDisplayPresentation.airOf(room))),
                        Math.round(room.pressurePascals() / 100.0) / 10.0);
            }
            case HULL_FAILING -> count == 1 ? ConsoleText.of("voidcraft.systems.callout.failing", head.detail())
                    : ConsoleText.of("voidcraft.systems.callout.failing_many", count);
            case PLATING_DEPLETED -> ConsoleText.of("voidcraft.systems.callout.plating_depleted",
                    HullDefensePresentation.sectionName(head.face().orElseThrow()));
            case PLATING_FAILING -> ConsoleText.of("voidcraft.systems.callout.plating_failing",
                    HullDefensePresentation.sectionName(head.face().orElseThrow()));
            case EMITTER_TRIPPED -> count == 1
                    ? ConsoleText.of("voidcraft.systems.callout.emitter_tripped", head.detail())
                    : ConsoleText.of("voidcraft.systems.callout.emitters_tripped", count);
            case EMITTER_OFFLINE -> count == 1 ? ConsoleText.of("voidcraft.systems.callout.emitter_offline")
                    : ConsoleText.of("voidcraft.systems.callout.emitters_offline", count);
            case FIELD_DOWN -> ((Integer) head.detail()) > 0
                    ? ConsoleText.of("voidcraft.systems.callout.field_down_back", head.detail())
                    : ConsoleText.of("voidcraft.systems.callout.field_down");
            case FIELD_UNSTABLE -> ConsoleText.of("voidcraft.systems.callout.field_unstable", head.detail());
            case STEALTH_UNSTABLE -> ConsoleText.of("voidcraft.systems.callout.stealth_unstable", head.detail());
        };
    }

    private static ConsoleText regionOf(Candidate head) {
        return ConsoleText.of(SystemsDisplayPresentation.regionKey(head.face().orElseThrow()));
    }
}
