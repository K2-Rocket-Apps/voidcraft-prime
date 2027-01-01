package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.contract.warp.WarpScanProjection;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0186: the warp scanner picture her crew were last sent on {@code voidcraft:warp_scan}, for the Helm's scanner
 * view and its INTERCEPT key to draw. It holds exactly what the server decided this crew's scanner class may read and
 * nothing it worked out itself: the picture is replaced whole by each one received and dropped on a new connection.
 *
 * <p>What it offers to draw ({@link WarpScanProjection}):
 * <ul>
 *   <li>{@code status()}: NO_SCANNER, READING, or why it is blind (DESTROYED, DAMAGED, UNPOWERED, HOT), and
 *       {@code grade()}, the class that reads.</li>
 *   <li>{@code rows()}, nearest first, at most 16: each field's {@code handle} (what INTERCEPT sends), bearing
 *       (0 north, 90 east) and elevation in whole degrees, range to 100 m; from standard up {@code band} and
 *       {@code chargePermille} and {@code spinningUp}; from capital up {@code coilClass}, {@code coils},
 *       {@code fromName}, {@code toName} and {@code kind}; at strategic {@code etaTicks}. A number not read is
 *       {@code WarpFieldReading.UNKNOWN}, a name not read is blank.</li>
 *   <li>{@code wakes()}, from supercapital up, at most 16: handle, bearing, elevation, range, {@code end} (DEPARTED or
 *       ARRIVED), {@code otherName} (where she went, or came from), {@code ageTicks} and {@code kind}.</li>
 *   <li>{@code intercept()}, for a minute after a press: the handle it named, {@code refusal} ({@code NONE} when a
 *       course was planned and her warp armed; otherwise {@code text()} and {@code fix()} are the words to show),
 *       {@code toName}, {@code yourArrivalTicks}, {@code herArrivalTicks}, {@code marginTicks} (positive: you arrive at
 *       least that much sooner) and {@code exact} (her time read exactly, not her earliest).</li>
 * </ul>
 * INTERCEPT is sent as {@code /warp intercept <handle>} from a seated Helm or Captain's console, as the panel's other
 * warp keys are.
 */
public final class WarpScanView {

    private static volatile WarpScanProjection current = WarpScanProjection.none();

    private WarpScanView() {
    }

    /** @return the picture last received, or no scanner before any */
    public static WarpScanProjection current() {
        return current;
    }

    /**
     * @param handle a field's handle
     * @return the row it names in the current picture
     */
    public static Optional<WarpScanProjection.Row> field(int handle) {
        return current.rows().stream().filter(row -> row.handle() == handle).findFirst();
    }

    /** @param picture the picture just received */
    static void received(WarpScanProjection picture) {
        current = Objects.requireNonNull(picture, "picture");
    }

    /** A new connection, or none. */
    static void forget() {
        current = WarpScanProjection.none();
    }
}
