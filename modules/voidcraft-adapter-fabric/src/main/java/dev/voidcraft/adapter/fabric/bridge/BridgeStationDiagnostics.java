package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

    /**
     * How long one console must wait before a changed cause is logged again.
     *
     * <p>One second. Long enough that a console whose cause alternates every tick cannot flood the
     * log, short enough that a developer watching a console does not wait for an explanation.
     */
    private static final long COOLDOWN_TICKS = 20L;

    /** One console's last seen cause, its last logged cause, and when that line was written. */
    private record Reported(String seen, String logged, long loggedAtTick) {
    }

    private static final Map<String, Reported> LAST_REPORTED =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Reported> eldest) {
                    return size() > REMEMBERED_CONSOLES;
                }
            };

    /**
     * Consoles that have already reported an absent gateway.
     *
     * <p>A separate set because that report has no {@link ServerLevel} to take a tick from: it is
     * the one path that runs when there is no runtime to ask. Once per console per server run is
     * the right volume for a condition that does not change until the runtime comes back, and
     * {@link #reset} clears it when it does.
     */
    private static final Set<String> NO_GATEWAY_REPORTED = new LinkedHashSet<>();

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
        if (!worthLogging(level, pos, "bind", diagnosis.name())) {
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
                            + " station this console does not own — a different role, or a"
                            + " different sharing mode. Break the console that bound it, or move"
                            + " this one.",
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
        if (!worthLogging(level, pos, "seat", detail)) {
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
     * Reports what the command pipeline did with one button press, if it differs from the last.
     *
     * <p>The gap this closes is the reason a dead Forward button was unfalsifiable from in-game.
     * A console submitted its envelope and threw the {@link CommandAcknowledgement} away, the bus
     * and the protocol are both composed without a journal on a production server, and every stage
     * of the pipeline refuses by returning rather than by throwing. So a command refused for any
     * of a dozen reasons — no lease, a lapsed session, a superseded ship handle, a proximity
     * recheck, a token held by a different seat — produced no acknowledgement, no chat line, no
     * log entry, and no audit row. It looked exactly like a command that had been applied and had
     * simply not moved anything.
     *
     * <p>{@code ACCEPTED} is reported too, and deliberately: "the button did submit something" is
     * the first thing worth knowing, and the change-only filter means a console being flown
     * normally logs it once rather than twenty times a second. Note that {@code ACCEPTED} is
     * stages 0 to 3 only — a command accepted here can still be rejected by
     * {@code StationCommandBus.drain} on the next tick, which is why the rejection path names the
     * stage it came from rather than claiming the submission failed.
     *
     * @param role what the console is for
     * @param level the console's level
     * @param pos the console's stored position
     * @param acknowledgement what the pipeline answered
     */
    static void reportCommand(
            StationRole role, ServerLevel level, BlockPos pos, CommandAcknowledgement acknowledgement) {
        Objects.requireNonNull(acknowledgement, "acknowledgement");
        String detail = acknowledgement.kind().id() + "/" + acknowledgement.status().name()
                + acknowledgement.reason().map(code -> "/" + code.name()).orElse("");
        if (!worthLogging(level, pos, "command", detail)) {
            return;
        }
        switch (acknowledgement.status()) {
            case ACCEPTED -> log(
                    "{} console at {} in {} submitted {} (sequence {}); it is queued and will be"
                            + " validated and applied at the next tick's P3 drain",
                    describe(role), pos, dimensionOf(level),
                    acknowledgement.kind().id(), acknowledgement.sequence());
            case REJECTED -> log(
                    "{} console at {} in {} had {} (sequence {}) refused by the command pipeline:"
                            + " {}. Nothing was applied.",
                    describe(role), pos, dimensionOf(level),
                    acknowledgement.kind().id(), acknowledgement.sequence(),
                    acknowledgement.reason().map(Enum::name).orElse("no reason given"));
            default -> log(
                    "{} console at {} in {} had {} (sequence {}) answered with {}",
                    describe(role), pos, dimensionOf(level),
                    acknowledgement.kind().id(), acknowledgement.sequence(),
                    acknowledgement.status());
        }
    }

    /**
     * Reports a key press the console itself refused before submitting anything (Issue #235).
     *
     * @param role what the console is for
     * @param level the console's level
     * @param pos the console's stored position
     * @param reason the named refusal
     */
    static void reportLocalRefusal(StationRole role, ServerLevel level, BlockPos pos, String reason) {
        Objects.requireNonNull(reason, "reason");
        if (!worthLogging(level, pos, "command", "local/" + reason)) {
            return;
        }
        log("{} console at {} in {} refused a key press before submitting it: {}. Nothing was sent.",
                describe(role), pos, dimensionOf(level), reason);
    }

    /**
     * Reports an interaction that arrived while no station gateway was installed.
     *
     * @param role what the console is for
     * @param pos the console's stored position
     */
    static void reportNoGateway(StationRole role, BlockPos pos) {
        if (!NO_GATEWAY_REPORTED.add(keyOf(null, pos, "gateway"))) {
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
        NO_GATEWAY_REPORTED.clear();
    }

    /**
     * Whether this console's cause is both new and outside its own cooldown.
     *
     * <p>Two conditions, because change detection alone is not rate limiting. A console whose cause
     * genuinely alternates — a ship flickering in and out of {@code ACTIVE} across reconciliations,
     * an intermittently unreadable frame — changes on every tick, and "log every change" is twenty
     * lines a second for as long as the flapping lasts. The cooldown bounds that to one line per
     * console per second while still letting a settled new cause through as soon as the window
     * passes: the last <i>seen</i> cause is recorded every time, the last <i>logged</i> one only
     * when a line is actually written, so a flap that settles still reports the value it settled on.
     */
    private static boolean worthLogging(ServerLevel level, BlockPos pos, String channel, String detail) {
        String key = keyOf(level, pos, channel);
        Reported previous = LAST_REPORTED.get(key);
        long now = level.getServer().getTickCount();
        if (previous != null && detail.equals(previous.logged())) {
            LAST_REPORTED.put(key, new Reported(detail, previous.logged(), previous.loggedAtTick()));
            return false;
        }
        if (previous != null && now - previous.loggedAtTick() < COOLDOWN_TICKS) {
            LAST_REPORTED.put(key, new Reported(detail, previous.logged(), previous.loggedAtTick()));
            return false;
        }
        LAST_REPORTED.put(key, new Reported(detail, detail, now));
        return true;
    }

    /**
     * The suppression key: channel, dimension, and position.
     *
     * <p>The dimension is not decoration. Valkyrien Skies allocates a shipyard chunk claim per
     * level, so an overworld ship and a nether ship can genuinely hold consoles at the same stored
     * coordinate — and a key without the dimension would let one console's success suppress the
     * other's failure, in exactly the situation this class exists to explain.
     */
    private static String keyOf(ServerLevel level, BlockPos pos, String channel) {
        String dimension = level == null ? "?" : dimensionOf(level);
        return channel + '@' + dimension + '@' + pos.getX() + ',' + pos.getY() + ',' + pos.getZ();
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
