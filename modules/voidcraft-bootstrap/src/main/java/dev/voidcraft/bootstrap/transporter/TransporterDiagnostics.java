package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.transporter.TransportStage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plan section 13.5: with {@code -Dvoidcraft.bridgeDiagnostics=true}, every transporter command the pipeline decided
 * and every stage change of every installation's operation is logged at INFO on {@code voidcraft/transporter}; without
 * it they are DEBUG, and the stage walk runs only when DEBUG is on, so a server with the flag off pays nothing for it.
 */
public final class TransporterDiagnostics {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final String VERBOSE_PROPERTY = "voidcraft.bridgeDiagnostics";

    private record Installation(ShipKey ship, ComponentKey core) {
    }

    private final Map<Installation, TransportStage> stages = new HashMap<>();
    /** When each session's last RATE_LIMITED was logged: one line a window (plan section 4.5). */
    private final Map<Long, Long> limitedAt = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return size() > 256;
        }
    };

    /**
     * @param acknowledgement a command the pipeline decided
     * @return whether it is a transporter command: of the TRANSPORTER domain, or a window, inhibitor or transporter
     *     switch sent from another console
     */
    static boolean transporterCommand(CommandAcknowledgement acknowledgement) {
        String path = acknowledgement.kind().path();
        return acknowledgement.kind().domain() == CommandDomain.TRANSPORTER || path.contains("transport")
                || path.contains("inhibitor");
    }

    /**
     * Logs every transporter command in one tick's drain, applied or not.
     *
     * @param acknowledgements what the drain decided this tick
     */
    public void commands(List<CommandAcknowledgement> acknowledgements) {
        Objects.requireNonNull(acknowledgements, "acknowledgements");
        if (!enabled()) {
            return;
        }
        for (CommandAcknowledgement acknowledgement : acknowledgements) {
            if (transporterCommand(acknowledgement) && acknowledgement.reason()
                    .filter(code -> code == dev.voidcraft.model.station.StationFaultCode.RATE_LIMITED).isPresent()) {
                Long last = limitedAt.get(acknowledgement.session().session());
                if (last != null && acknowledgement.tick() - last
                        < dev.voidcraft.domain.transporter.TransportRequestLimits.REQUEST_WINDOW_TICKS) {
                    continue;
                }
                limitedAt.put(acknowledgement.session().session(), acknowledgement.tick());
            }
            if (transporterCommand(acknowledgement)) {
                log("transporter command {} (sequence {}) from session {}: {}{}", acknowledgement.kind().id(),
                        acknowledgement.sequence(), acknowledgement.session().session(), acknowledgement.status(),
                        acknowledgement.reason().map(code -> " " + code.name()).orElse(""));
            }
        }
    }

    /**
     * Logs each installation whose operation's stage changed since the last call; after P8.
     *
     * @param operations the transport operations
     * @param ships the active ships
     * @param tick the tick now
     */
    public void stages(TransportOperations operations, Iterable<ShipHandle> ships, long tick) {
        if (!enabled()) {
            return;
        }
        Map<Installation, TransportStage> seen = new HashMap<>();
        for (ShipHandle ship : ships) {
            for (TransportOperations.OperationView view : operations.viewsOf(ship.ship())) {
                Installation key = new Installation(ship.ship(), view.core());
                TransportStage stage = view.stage().orElse(null);
                seen.put(key, stage);
                TransportStage before = stages.get(key);
                if (stage != before) {
                    log("transporter {} core {}: {} -> {} at tick {}{}", ship.ship(), view.core().value(), before,
                            stage, tick, view.lastFault().map(fault -> " (last fault " + fault + ")").orElse(""));
                }
            }
        }
        stages.clear();
        stages.putAll(seen);
    }

    private static boolean enabled() {
        return Boolean.getBoolean(VERBOSE_PROPERTY) || LOG.isDebugEnabled();
    }

    private static void log(String message, Object... arguments) {
        if (Boolean.getBoolean(VERBOSE_PROPERTY)) {
            LOG.info(message, arguments);
        } else {
            LOG.debug(message, arguments);
        }
    }
}
