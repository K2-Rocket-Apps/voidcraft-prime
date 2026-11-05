package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.transporter.TransportFaultPoint;
import dev.voidcraft.domain.transporter.TransportOperations;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The live crash-recovery rig's pause (plan section 19.6): with {@code -Dvoidcraft.devCommands=true} and
 * {@code -Dvoidcraft.transporter.faultPause=<point>}, the server logs {@code TRANSPORTER_FAULT_POINT <point>} and
 * sleeps
 * five seconds when an operation reaches that point, so {@code scripts/transporter-crash-recovery-smoke.sh} can kill it
 * there. Without both properties nothing is installed.
 */
public final class TransportFaultPause {

    /** How long the server sleeps at the point, in milliseconds. */
    public static final long PAUSE_MILLIS = 5_000;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");

    private TransportFaultPause() {
    }

    /**
     * Installs the pause when both properties ask for it.
     *
     * @param operations the transport operations
     */
    public static void install(TransportOperations operations) {
        Objects.requireNonNull(operations, "operations");
        String wanted = System.getProperty("voidcraft.transporter.faultPause", "").trim();
        if (wanted.isEmpty()) {
            return;
        }
        if (!Boolean.getBoolean("voidcraft.devCommands")) {
            LOG.warn("voidcraft.transporter.faultPause is ignored without -Dvoidcraft.devCommands=true");
            return;
        }
        TransportFaultPoint point;
        try {
            point = TransportFaultPoint.valueOf(wanted.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            LOG.warn("voidcraft.transporter.faultPause names no fault point: {}", wanted);
            return;
        }
        LOG.warn("Transporter fault pause armed at {}: a developer rig, never a production setting", point);
        operations.useFaultHook(reached -> {
            if (reached == point) {
                LOG.warn("TRANSPORTER_FAULT_POINT {}", reached);
                try {
                    Thread.sleep(PAUSE_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }
}
