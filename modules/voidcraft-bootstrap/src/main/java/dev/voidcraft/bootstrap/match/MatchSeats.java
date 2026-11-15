package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.ScenarioShip;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The crew seats of each alpha hull (Issue #316, ADR-0120 D2), read from her own blueprint rather than written out a
 * second time: every crew console she places, and the cell in front of it where its operator stands.
 *
 * <p>Every cell here is a <b>blueprint cell</b>: {@code ScenarioShip.local} makes it ship-local, and the ship's frame
 * makes that a world point. Nothing here knows where a ship is.
 */
public final class MatchSeats {

    /**
     * One seat: its role, its console's blueprint cell, and the way the console faces, which is the side its operator
     * stands on.
     */
    public record Seat(MatchRole role, BlockCell console, BlockFacing facing) {
        public Seat {
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(console, "console");
            Objects.requireNonNull(facing, "facing");
        }

        /** @return the blueprint cell the operator's feet stand in: the cell the console faces */
        public BlockCell standing() {
            return facing.neighbourOf(console);
        }
    }

    private static final Map<MatchHull, List<Seat>> SEATS = new EnumMap<>(MatchHull.class);

    private MatchSeats() {
    }

    /**
     * @param hull an alpha hull
     * @return her seats, in {@link MatchRole} order
     */
    public static synchronized List<Seat> of(MatchHull hull) {
        Objects.requireNonNull(hull, "hull");
        return SEATS.computeIfAbsent(hull, MatchSeats::read);
    }

    /**
     * @param hull an alpha hull
     * @param role a seat
     * @return that seat of hers
     */
    public static Seat seat(MatchHull hull, MatchRole role) {
        return of(hull).stream().filter(seat -> seat.role() == role).findFirst()
                .orElseThrow(() -> new IllegalStateException(hull + " carries no " + role + " console"));
    }

    /**
     * Where a seat's operator's feet go in the world now: the middle of the floor of its standing cell, a blueprint
     * cell made ship-local by {@link ScenarioShip#local} and a world point by the ship's frame. This is the one named
     * blueprint → ship-local → world conversion boarding uses, so a moving or turned hull takes the point with her.
     *
     * @param frame the ship's frame this tick
     * @param ship the ship
     * @param seat the seat
     * @return the world point
     */
    public static WorldPoint feet(ShipFrame frame, ScenarioShip ship, Seat seat) {
        BlockCell local = ship.local(seat.standing());
        return frame.toWorld(new ModelPoint(local.x() + 0.5, local.y(), local.z() + 0.5));
    }

    /**
     * @param frame the ship's frame this tick
     * @param ship the ship
     * @param seat the seat
     * @return the world point at the centre of the seat's console, which its operator faces
     */
    public static WorldPoint console(ShipFrame frame, ScenarioShip ship, Seat seat) {
        return frame.toWorld(ship.local(seat.console()).centreInModel());
    }

    private static List<Seat> read(MatchHull hull) {
        Blueprint blueprint = switch (hull) {
            case ENDEAVOUR -> EndeavourHull.blueprint();
            case STRAKE -> StrakeHull.blueprint();
        };
        Map<MatchRole, Seat> seats = new EnumMap<>(MatchRole.class);
        List<Map.Entry<BlockCell, Blueprint.Placement>> engineering = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : blueprint.blocks().entrySet()) {
            Blueprint.Placement placement = block.getValue();
            if (!placement.type().namespace().equals("voidcraft") || placement.facing().isEmpty()) {
                continue;
            }
            MatchRole role = switch (placement.type().path()) {
                case "helm_console" -> MatchRole.HELM;
                case "tactical_console" -> MatchRole.TACTICAL;
                case "captain_console" -> MatchRole.CAPTAIN;
                case "science_console" -> MatchRole.SCIENCE;
                case "damage_control_console" -> MatchRole.DAMAGE_CONTROL;
                case "operations_console" -> MatchRole.OPERATIONS;
                case "engineering_console" -> {
                    engineering.add(block);
                    yield null;
                }
                default -> null;
            };
            if (role != null && seats.put(role, new Seat(role, block.getKey(), placement.facing().orElseThrow()))
                    != null) {
                throw new IllegalStateException(hull + " carries two " + role + " consoles");
            }
        }
        if (engineering.size() != 2) {
            throw new IllegalStateException(hull + " carries " + engineering.size() + " Engineering consoles, not 2");
        }
        // The one nearer her bow (ship-local +Z, ADR-0062) is on her bridge; the other is aft.
        engineering.sort(Comparator.comparingInt(block -> -block.getKey().z()));
        seats.put(MatchRole.ENGINEERING, new Seat(MatchRole.ENGINEERING, engineering.get(0).getKey(),
                engineering.get(0).getValue().facing().orElseThrow()));
        seats.put(MatchRole.ENGINEERING_AFT, new Seat(MatchRole.ENGINEERING_AFT, engineering.get(1).getKey(),
                engineering.get(1).getValue().facing().orElseThrow()));
        return List.copyOf(seats.values());
    }
}
