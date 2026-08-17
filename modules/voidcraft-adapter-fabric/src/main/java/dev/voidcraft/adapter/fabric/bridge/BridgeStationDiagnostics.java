package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Why a physical console is not working, said out loud.
 *
 * <p>A console that fails to bind is invisible: the block renders, it ticks, and right-clicking it
 * does nothing whatsoever. The Helm console's first live run on a real Valkyrien Skies ship had
 * exactly that shape, and finding the cause needed a code read rather than a log line, because
 * every failure path in the block entity was an early {@code return}. This class is the difference
 * — every distinct cause is reported once, named, with the console's role and position.
 *
 * <p><b>Once, not every tick.</b> A console re-derives its binding on every server tick, so an
 * unbound console would otherwise produce twenty identical lines a second. Each console's last
 * reported cause is remembered and a repeat is dropped, which means a log line here always marks a
 * <i>change</i>: a console that starts failing, or one that recovers.
 *
 * <p><b>Two levels, on purpose.</b> {@code DEBUG} always carries everything. Setting
 * {@code -Dvoidcraft.bridgeDiagnostics=true} raises the same messages to {@code INFO} so a
 * developer chasing a dead console does not have to reconfigure log levels on a running server.
 * Nothing here logs at {@code WARN} or above: a console block placed in the ordinary world
 * legitimately owns no ship, and a decorative console is not a fault.
 */
@CalledOn(ThreadRole.GAME)
final class BridgeStationDiagnostics {

    private static final Logger LOGGER = LoggerFactory.getLogger(BridgeStationDiagnostics.class);

    /** Raises every message here from {@code DEBUG} to {@code INFO}. */
    private static final String VERBOSE_PROPERTY = "voidcraft.bridgeDiagnostics";

    /**
     * How many consoles' last-reported causes are remembered.
     *
     * <p>A bound rather than a growing map: the entries exist only to suppress repeats, so evicting
     * the least recently reported console costs one extra log line and nothing else. A thousand is
     * far more consoles than a ship has and far fewer than a memory concern.
     */
    private static final int REMEMBERED_CONSOLES = 1024;

    private static final Map<String, String> LAST_REPORTED =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > REMEMBERED_CONSOLES;
                }
            };

    private BridgeStationDiagnostics() {
    }

    /**
     * Reports the outcome of one console's binding attempt, if it differs from its last.
     *
     * @param role what the console is for
     * @param level the console's level
     * @param pos the console's stored position
     * @param binding what the binding attempt produced
     */
    static void reportBinding(
            StationRole role, ServerLevel level, BlockPos pos, StationBinding binding) {
        Objects.requireNonNull(binding, "binding");
        StationBindingDiagnosis diagnosis = binding.diagnosis();
        if (!changed(pos, "bind", diagnosis.name())) {
            return;
        }
        switch (diagnosis) {
            case BOUND, ALREADY_BOUND -> log(
                    "{} console at {} in {} is bound: {} on ship#{} at {}",
                    describe(role), pos, dimensionOf(level), diagnosis,
                    binding.station().orElseThrow().ship().value(),
                    binding.station().orElseThrow().cell());
            case NO_OWNING_SHIP -> log(
                    "{} console at {} in {} bound nothing: no ACTIVE ship owns the block stored at"
                            + " that position. On a Valkyrien Skies ship a console's stored position"
                            + " is a ship-local cell, so this means the ship is not assembled, not"
                            + " yet promoted to ACTIVE, or the console is standing in the ordinary"
                            + " world.",
                    describe(role), pos, dimensionOf(level));
            case SHIP_FRAME_UNAVAILABLE -> log(
                    "{} console at {} in {} bound nothing: ship#{} owns the block but its frame"
                            + " could not be read this tick (unloaded, quiescing, or refused scale).",
                    describe(role), pos, dimensionOf(level),
                    binding.ship().orElseThrow().ship().value());
            case STATION_CELL_CONFLICT -> log(
                    "{} console at {} in {} bound nothing: cell {} on ship#{} already carries a"
                            + " station of a different role. Break and replace the console, or"
                            + " remove the conflicting binding.",
                    describe(role), pos, dimensionOf(level), binding.cell().orElseThrow(),
                    binding.ship().orElseThrow().ship().value());
            default -> log(
                    "{} console at {} in {} reported an unhandled binding diagnosis {}",
                    describe(role), pos, dimensionOf(level), diagnosis);
        }
    }

    /**
     * Reports the outcome of one attempt to seat an operator, if it differs from its last.
     *
     * @param role what the console is for
     * @param level the console's level
     * @param pos the console's stored position
     * @param seat what the seating attempt produced
     */
    static void reportSeat(StationRole role, ServerLevel level, BlockPos pos, StationSeat seat) {
        Objects.requireNonNull(seat, "seat");
        String detail = seat.disposition().name() + seat.refusal().map(code -> "/" + code).orElse("");
        if (!changed(pos, "seat", detail)) {
            return;
        }
        switch (seat.disposition()) {
            case SEATED -> log(
                    "{} console at {} in {} seated an operator and holds its control lease",
                    describe(role), pos, dimensionOf(level));
            case NOT_BOUND -> log(
                    "{} console at {} in {} refused an interaction: it is bound to no station."
                            + " The preceding bind diagnosis says why.",
                    describe(role), pos, dimensionOf(level));
            case NO_OWNING_SHIP -> log(
                    "{} console at {} in {} refused an interaction: no ACTIVE ship owns its block"
                            + " any more, or the block now belongs to a different ship.",
                    describe(role), pos, dimensionOf(level));
            case SESSION_REFUSED -> log(
                    "{} console at {} in {} refused an interaction: the station protocol refused"
                            + " the session with {}",
                    describe(role), pos, dimensionOf(level), seat.refusal().orElseThrow());
            case LEASE_REFUSED -> log(
                    "{} console at {} in {} refused an interaction: the session opened but the"
                            + " control lease was refused with {}",
                    describe(role), pos, dimensionOf(level), seat.refusal().orElseThrow());
            default -> log(
                    "{} console at {} in {} reported an unhandled seat disposition {}",
                    describe(role), pos, dimensionOf(level), seat.disposition());
        }
    }

    /**
     * Reports an interaction that arrived while no station gateway was installed.
     *
     * @param role what the console is for
     * @param pos the console's stored position
     */
    static void reportNoGateway(StationRole role, BlockPos pos) {
        if (!changed(pos, "gateway", "absent")) {
            return;
        }
        log("{} console at {} refused an interaction: no station gateway is installed on this"
                + " server run", describe(role), pos);
    }

    /**
     * Forgets every remembered cause. Called when the runtime is torn down so the next server run
     * in the same JVM reports its own first outcome rather than suppressing it as a repeat.
     */
    static void reset() {
        LAST_REPORTED.clear();
    }

    private static boolean changed(BlockPos pos, String channel, String detail) {
        String key = channel + '@' + pos.getX() + ',' + pos.getY() + ',' + pos.getZ();
        return !detail.equals(LAST_REPORTED.put(key, detail));
    }

    private static void log(String message, Object... arguments) {
        if (Boolean.getBoolean(VERBOSE_PROPERTY)) {
            LOGGER.info(message, arguments);
        } else {
            LOGGER.debug(message, arguments);
        }
    }

    private static String describe(StationRole role) {
        return role.id();
    }

    private static String dimensionOf(ServerLevel level) {
        return level.dimension().location().toString();
    }
}
