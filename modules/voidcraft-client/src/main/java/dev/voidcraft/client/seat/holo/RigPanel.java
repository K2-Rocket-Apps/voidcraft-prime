package dev.voidcraft.client.seat.holo;

/**
 * The chair-anchored projections of a seat's hologram rig (ADR-0131 D2, plan §5.1): Class A displays, fixed in the
 * seat's own space, so a head turned to look at one leaves the others where they are.
 *
 * <p>Each is a curved glass sheet on a cylinder about the seated eye: {@link #yawDegrees} from straight ahead
 * (positive to the pilot's right), {@link #pitchDegrees} above the eye line, {@link #distanceMetres} from the eye,
 * {@link #widthMetres} along the arc and {@link #heightMetres} tall. {@link #pixelsWide} and {@link #pixelsHigh}
 * are the texture its content is painted into: about 1,200 pixels a metre, which keeps a 7-pixel glyph at least
 * 11 screen pixels tall at 1080p from the seat. The radar globe is a volume, not a sheet; its entry places the
 * sphere's centre and gives its diameter as {@link #widthMetres}.
 *
 * <p>The layout was drawn for a 70 degree field of view at 16:9 and checked by {@code HoloRigLayoutTest}: no two
 * sheets overlap as seen from the eye, the status strip and the two glasses are inside the view looking ahead, and
 * every sheet is in reach of the seat's head-look clamp.
 *
 * @see HoloRigLayout
 */
public enum RigPanel {

    /** L: own ship, shields, hull, power and weapons, on the left glass. */
    OWN_SHIP(-33.0, -4.0, 0.9, 0.50, 0.36, 640, 460, true),
    /** R: the designated target's card and the contact stack, on the right glass. */
    TARGET(33.0, -4.0, 0.9, 0.50, 0.36, 640, 460, true),
    /** T: mode tabs, the ship's bars and the alert ticker, across the top. */
    STATUS(0.0, 24.0, 1.0, 1.00, 0.11, 1280, 140, true),
    /** M1: the focus mode's left display, low on the left. */
    LEFT_MFD(-24.0, -27.0, 0.7, 0.26, 0.18, 360, 250, false),
    /** M2: the focus mode's right display, low on the right. */
    RIGHT_MFD(24.0, -27.0, 0.7, 0.26, 0.18, 360, 250, false),
    /** The occupant's exterior camera in FLIGHT, above the forward sight line. */
    CAMERA(0.0, 10.0, 1.0, 0.46, 0.26, 640, 360, false),
    /** G: the radar globe on the dash. A volume: its centre, and its diameter as its width. */
    GLOBE(0.0, -32.0, 0.75, 0.30, 0.30, 0, 0, true);

    private final double yawDegrees;
    private final double pitchDegrees;
    private final double distanceMetres;
    private final double widthMetres;
    private final double heightMetres;
    private final int pixelsWide;
    private final int pixelsHigh;
    private final boolean shared;

    RigPanel(double yawDegrees, double pitchDegrees, double distanceMetres, double widthMetres, double heightMetres,
            int pixelsWide, int pixelsHigh, boolean shared) {
        this.yawDegrees = yawDegrees;
        this.pitchDegrees = pitchDegrees;
        this.distanceMetres = distanceMetres;
        this.widthMetres = widthMetres;
        this.heightMetres = heightMetres;
        this.pixelsWide = pixelsWide;
        this.pixelsHigh = pixelsHigh;
        this.shared = shared;
    }

    /** @return degrees to the pilot's right of straight ahead */
    public double yawDegrees() {
        return yawDegrees;
    }

    /** @return degrees above the seated eye line */
    public double pitchDegrees() {
        return pitchDegrees;
    }

    /** @return metres from the seated eye to the sheet's middle */
    public double distanceMetres() {
        return distanceMetres;
    }

    /** @return metres along the arc, or the globe's diameter */
    public double widthMetres() {
        return widthMetres;
    }

    /** @return metres tall, or the globe's diameter */
    public double heightMetres() {
        return heightMetres;
    }

    /** @return the content texture's width; zero for the globe, which has none */
    public int pixelsWide() {
        return pixelsWide;
    }

    /** @return the content texture's height; zero for the globe */
    public int pixelsHigh() {
        return pixelsHigh;
    }

    /** @return whether this is a sheet with painted content, rather than the globe's volume */
    public boolean sheet() {
        return pixelsWide > 0;
    }

    /**
     * Whether this projection is SHARED (plan §6.5): another viewer at the chair may be shown its frame. A PRIVATE
     * projection (the focus displays) is never shown with values to anybody but the occupant.
     *
     * @return true for a shared projection
     */
    public boolean shared() {
        return shared;
    }
}
