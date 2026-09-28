package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.LeadSolution;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.Objects;

/**
 * The main viewer's header strip (ADR-0078 D7): what the picture is — which camera, how far zoomed,
 * whether it is tracking and whether the track holds — and whether anybody is at Tactical, before the
 * target line. The Endeavour's first screen read only {@code TACTICAL UNMANNED}, which told the bridge
 * nothing about the picture under it.
 *
 * <p>Also where the tracking view finds its target: the designated contact's believed position, carried
 * forward exactly as the overlay's bracket is ({@link TacticalOverlay#carryTicks}), so the camera turns to
 * where the bracket is drawn and never to anything the seat was not told.
 */
public final class ViewerHeader {

    /** What tracking is doing. */
    public enum Track {

        /** Not tracking: the camera looks along its own axis. */
        OFF,

        /** Tracking, and the designated contact is inside the camera's reach. */
        CENTRED,

        /** Tracking, but the designated contact is beyond the camera's reach. */
        OUT_OF_ARC,

        /** Tracking, but nothing with a believed position is designated. */
        NO_TARGET
    }

    private ViewerHeader() {
    }

    /**
     * The header's left half.
     *
     * @param view what the screen shows
     * @param zoom its magnification
     * @param track what tracking is doing
     * @return the line
     */
    public static ConsoleText left(ViewerView view, int zoom, Track track) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(track, "track");
        ConsoleText camera = ConsoleText.of(ViewerKeys.cameraKey(view));
        ConsoleText zoomed = zoom > 1 ? ConsoleText.of(ViewerKeys.ZOOM, zoom) : ConsoleText.of(ViewerKeys.EMPTY);
        ConsoleText mode = switch (track) {
            case OFF -> ConsoleText.of(ViewerKeys.EMPTY);
            case CENTRED -> ConsoleText.of(ViewerKeys.TRACK);
            case OUT_OF_ARC -> ConsoleText.of(ViewerKeys.TRACK_OUT_OF_ARC);
            case NO_TARGET -> ConsoleText.of(ViewerKeys.TRACK_NO_TARGET);
        };
        return ConsoleText.of(ViewerKeys.HEADER, camera, zoomed, mode);
    }

    /**
     * The header's right half: the Tactical officer's state, from the picture the screen carries.
     *
     * @param source where the picture comes from
     * @return the line
     */
    public static ConsoleText tactical(TargetStatus.Source source) {
        Objects.requireNonNull(source, "source");
        return switch (source) {
            case NO_PICTURE -> ConsoleText.of(ViewerKeys.TACTICAL_UNKNOWN);
            case UNMANNED -> ConsoleText.of(ViewerKeys.TACTICAL_UNMANNED);
            case PICTURE -> ConsoleText.of(ViewerKeys.TACTICAL_MANNED);
        };
    }

    /**
     * Where the designated contact is believed to be now, for the tracking view.
     *
     * @param contacts the picture, decoded
     * @param reportHeldTicks client ticks since the picture arrived
     * @param out receives metres east, up and south
     * @return whether a designated contact with a believed position was found
     */
    public static boolean designatedPosition(OverlayContacts contacts, int reportHeldTicks, double[] out) {
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(out, "out");
        for (OverlayContact contact : contacts.contacts()) {
            if (!contact.selected() || !contact.positioned() || !contact.drawable()) {
                continue;
            }
            int carry = TacticalOverlay.carryTicks(contact, Math.max(0, reportHeldTicks));
            out[0] = LeadSolution.extrapolated(contact.positionX(), contact.velocityX(), carry);
            out[1] = LeadSolution.extrapolated(contact.positionY(), contact.velocityY(), carry);
            out[2] = LeadSolution.extrapolated(contact.positionZ(), contact.velocityZ(), carry);
            return true;
        }
        return false;
    }
}
