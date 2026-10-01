package dev.voidcraft.client.bridge;

import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.DamageControlUnpoweredRow;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.power.PowerShedReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * What the Damage Control console's breach, bulkhead and unpowered-equipment sections say, decided
 * without a game client (ADR-0068).
 *
 * <p>Each section is its rows and a final "+n more" when the server counted more than it sent or the
 * section has room for; an empty section says so in words rather than showing nothing. The unpowered
 * section is the one that answers "why is it dark" for equipment that is itself intact: it names the
 * equipment and the allocation's own reason, and it is never a repair task.
 *
 * <p>Every position is what the server sent: the offset from this seat's own console, which
 * {@link #position} words along the ship's own axes — "12 fwd, 3 port, 1 down" — rather than as a
 * shipyard cell no crew member can use.
 */
public final class DamageControlPresentation {

    private DamageControlPresentation() {
    }

    /**
     * One console line.
     *
     * @param text what it says
     * @param state the state it is drawn in
     */
    public record Line(ConsoleText text, ConsoleState state) {

        public Line {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * The breach section: every durable breach, venting or already vented.
     *
     * @param projection the Damage Control projection
     * @param rows the most lines the section has room for, at least one
     * @return its lines
     */
    public static List<Line> breaches(DamageControlStationProjection projection, int rows) {
        Objects.requireNonNull(projection, "projection");
        List<Line> lines = new ArrayList<>();
        for (DamageControlBreachRow breach : projection.breaches()) {
            lines.add(new Line(ConsoleText.of(breach.venting()
                            ? "voidcraft.damagecontrol.hull_breach_venting"
                            : "voidcraft.damagecontrol.hull_breach_open",
                    position(breach.cellX(), breach.cellY(), breach.cellZ())),
                    breach.venting() ? ConsoleState.CRITICAL : ConsoleState.WARNING));
        }
        return capped(lines, projection.breachTotal(), rows, "voidcraft.damagecontrol.no_hull_breaches");
    }

    /**
     * The bulkhead section: the doors decompression last decided about, each with its state now.
     *
     * @param projection the Damage Control projection
     * @param rows the most lines the section has room for, at least one
     * @return its lines
     */
    public static List<Line> bulkheads(DamageControlStationProjection projection, int rows) {
        Objects.requireNonNull(projection, "projection");
        List<Line> lines = new ArrayList<>();
        for (DamageControlBulkheadRow door : projection.bulkheads()) {
            lines.add(new Line(ConsoleText.of("voidcraft.damagecontrol.door_line",
                    position(door.cellX(), door.cellY(), door.cellZ()), ConsoleText.of(door.open()
                            ? "voidcraft.damagecontrol.bulkhead_open_state"
                            : "voidcraft.damagecontrol.bulkhead_closed_state"),
                    ConsoleText.of(key("voidcraft.damagecontrol.outcome", door.outcome()))),
                    stateOf(door.outcome())));
        }
        return capped(lines, lines.size(), rows, "voidcraft.damagecontrol.no_bulkhead_decisions");
    }

    /**
     * The unpowered section: intact equipment dark because of something upstream.
     *
     * @param projection the Damage Control projection
     * @param rows the most lines the section has room for, at least one
     * @return its lines
     */
    public static List<Line> unpowered(DamageControlStationProjection projection, int rows) {
        Objects.requireNonNull(projection, "projection");
        List<Line> lines = new ArrayList<>();
        for (DamageControlUnpoweredRow row : projection.unpowered()) {
            lines.add(new Line(ConsoleText.of("voidcraft.damagecontrol.unpowered_line",
                    ConsoleText.of(typeKey(row.type())),
                    ConsoleText.of(key("voidcraft.damagecontrol.shed", row.reason()))),
                    row.reason() == PowerShedReason.ISOLATED || row.reason() == PowerShedReason.DEGRADED
                            ? ConsoleState.CRITICAL : ConsoleState.WARNING));
        }
        return capped(lines, projection.unpoweredTotal(), rows, "voidcraft.damagecontrol.no_unpowered");
    }

    /**
     * Words an offset from this console along the ship's own axes (+Z bow, +X port, +Y dorsal; ADR-0062):
     * {@code (3, -1, 12)} is "12 fwd, 3 port, 1 down". A zero axis is left out; no offset at all is "at
     * this console".
     *
     * @param dx blocks toward port (negative: starboard)
     * @param dy blocks up (negative: down)
     * @param dz blocks toward the bow (negative: aft)
     * @return the words
     */
    public static ConsoleText position(int dx, int dy, int dz) {
        List<ConsoleText> parts = new ArrayList<>(3);
        if (dz != 0) {
            parts.add(axis(dz, "fwd", "aft"));
        }
        if (dx != 0) {
            parts.add(axis(dx, "port", "stbd"));
        }
        if (dy != 0) {
            parts.add(axis(dy, "up", "down"));
        }
        return switch (parts.size()) {
            case 0 -> ConsoleText.of("voidcraft.damagecontrol.position.here");
            case 1 -> ConsoleText.of("voidcraft.damagecontrol.position.one", parts.get(0));
            case 2 -> ConsoleText.of("voidcraft.damagecontrol.position.two", parts.get(0), parts.get(1));
            default -> ConsoleText.of("voidcraft.damagecontrol.position.three", parts.get(0), parts.get(1),
                    parts.get(2));
        };
    }

    private static ConsoleText axis(int blocks, String positive, String negative) {
        // Math.abs of Integer.MIN_VALUE is itself; a long keeps the magnitude honest.
        return ConsoleText.of("voidcraft.damagecontrol.axis." + (blocks > 0 ? positive : negative),
                Math.abs((long) blocks));
    }

    /**
     * The translation key naming a component type, as the systems display names it.
     *
     * @param typeId a {@code namespace:path} type id
     * @return the key
     */
    public static String typeKey(String typeId) {
        Objects.requireNonNull(typeId, "typeId");
        int colon = typeId.indexOf(':');
        if (colon >= 0 && !typeId.substring(0, colon).equals("voidcraft")) {
            return "voidcraft.systems.type.unknown";
        }
        String path = colon < 0 ? typeId : typeId.substring(colon + 1);
        return "voidcraft.systems.type." + path.replace('/', '.').toLowerCase(Locale.ROOT);
    }

    private static ConsoleState stateOf(BulkheadOutcome outcome) {
        return switch (outcome) {
            case UNPOWERED, DAMAGED, OBSTRUCTED, COMMIT_CONFLICT, PRESSURE_INTERLOCK -> ConsoleState.WARNING;
            case AUTOMATIC_CLOSED -> ConsoleState.CRITICAL;
            case MANUAL_OPEN, MANUAL_CLOSED, AUTOMATIC_ARMED, NOT_BULKHEAD, PRESENCE_OPENED, PRESENCE_CLOSED ->
                    ConsoleState.NORMAL;
        };
    }

    private static List<Line> capped(List<Line> lines, int total, int rows, String emptyKey) {
        int room = Math.max(1, rows);
        if (lines.isEmpty() && total == 0) {
            return List.of(new Line(ConsoleText.of(emptyKey), ConsoleState.NORMAL));
        }
        int all = Math.max(total, lines.size());
        if (all <= room && lines.size() == all) {
            return List.copyOf(lines);
        }
        List<Line> shown = new ArrayList<>(lines.subList(0, Math.min(lines.size(), room - 1)));
        shown.add(new Line(ConsoleText.of("voidcraft.console.more_rows", all - shown.size()), ConsoleState.NORMAL));
        return List.copyOf(shown);
    }

    private static String key(String prefix, Enum<?> constant) {
        return prefix + '.' + constant.name().toLowerCase(Locale.ROOT);
    }
}
