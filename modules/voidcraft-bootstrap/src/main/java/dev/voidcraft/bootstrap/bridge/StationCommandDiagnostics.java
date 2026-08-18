package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Why a station command that was accepted did not do anything.
 *
 * <p><b>The half a console could not see.</b> {@code StationCommandBus.submit} runs stages 0 to 3
 * and answers the caller immediately, so a console can report that. Stages 5 to 10 run a tick
 * later inside {@code drain}, and that is where the interesting refusals live: no control lease, a
 * ship that left {@code ACTIVE} between the click and the drain, a proximity recheck, a token held
 * by a different seat, a stale or replayed sequence, a rate limit. {@code StationTickDriver.ingest}
 * returns every one of them and the composition root threw the list away, so a Forward refused for
 * any of those reasons produced no acknowledgement a player could see, no chat line, no log entry,
 * and — because a production server composes the bus and the protocol without a journal — not even
 * an audit row. It looked exactly like a command that had been applied and had simply not moved
 * anything, which is the defect the whole flight investigation started from.
 *
 * <p><b>Refusals only, and once per cause.</b> An applied command is the normal case and says
 * nothing. A refusal is reported when its {@code (session, kind, status, reason)} differs from that
 * session's last, so a console whose every press is refused for the same reason produces one line
 * rather than twenty a second, and a <i>change</i> of cause is always visible.
 *
 * <p><b>Two levels, the same pair {@code BridgeStationDiagnostics} uses.</b> {@code DEBUG} always;
 * {@code -Dvoidcraft.bridgeDiagnostics=true} raises the same lines to {@code INFO}, so one flag
 * covers a console that will not bind and a console whose commands will not apply.
 */
@CalledOn(ThreadRole.GAME)
public final class StationCommandDiagnostics {

    private static final Logger LOGGER = LoggerFactory.getLogger(StationCommandDiagnostics.class);

    /** Raises every message here from {@code DEBUG} to {@code INFO}. */
    private static final String VERBOSE_PROPERTY = "voidcraft.bridgeDiagnostics";

    /**
     * How many sessions' last-reported causes are remembered.
     *
     * <p>Bounded rather than growing, and evicting the least recently reported session costs one
     * extra log line and nothing else. {@code StationPolicy.standard()} admits sixty-four sessions
     * per ship, so this is generous for any crew and far below a memory concern.
     */
    private static final int REMEMBERED_SESSIONS = 256;

    private final Map<Long, String> lastReported =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                    return size() > REMEMBERED_SESSIONS;
                }
            };

    /**
     * Reports every refusal in one tick's drain, if it differs from that session's last.
     *
     * @param acknowledgements what {@code StationTickDriver.ingest} decided this tick
     */
    public void report(List<CommandAcknowledgement> acknowledgements) {
        Objects.requireNonNull(acknowledgements, "acknowledgements");
        for (CommandAcknowledgement acknowledgement : acknowledgements) {
            if (acknowledgement.status() == CommandStatus.APPLIED) {
                // An applied command is the normal case, and the tick loop is not the place to
                // narrate it: a ship being flown applies one every time the stick changes.
                lastReported.remove(acknowledgement.session().session());
                continue;
            }
            String cause = acknowledgement.kind().id() + "/" + acknowledgement.status().name()
                    + acknowledgement.reason().map(code -> "/" + code.name()).orElse("");
            if (cause.equals(lastReported.put(acknowledgement.session().session(), cause))) {
                continue;
            }
            log("station command {} (sequence {}) from session {} was {} by the command pipeline:"
                            + " {}. Nothing was applied. This is stage 5 to 10 — identity, lease,"
                            + " context, and the subsystem's own refusal — which a console cannot"
                            + " see from its own submit acknowledgement.",
                    acknowledgement.kind().id(),
                    acknowledgement.sequence(),
                    acknowledgement.session().session(),
                    acknowledgement.status(),
                    acknowledgement.reason().map(Enum::name).orElse("no reason given"));
        }
    }

    /** Forgets every remembered cause, so the next server run in this JVM reports its own first. */
    public void reset() {
        lastReported.clear();
    }

    private static void log(String message, Object... arguments) {
        if (Boolean.getBoolean(VERBOSE_PROPERTY)) {
            LOGGER.info(message, arguments);
        } else {
            LOGGER.debug(message, arguments);
        }
    }
}
