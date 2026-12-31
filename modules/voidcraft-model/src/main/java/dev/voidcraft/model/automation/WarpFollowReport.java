package dev.voidcraft.model.automation;

import dev.voidcraft.model.warp.Warp;
import java.util.Objects;

/**
 * What a PURSUE or ENGAGE ALL follow through warp is doing, or why it does not (ADR-0187 D18), as the server says it
 * and a Tactical console shows it: the same {@link #words()} from the same five values on both sides. It names no
 * ship, place or route: only what her own drive and scanner did.
 *
 * @param stage where the follow stands
 * @param mode how it goes after her
 * @param why why it was not made, or what it found
 * @param refusal her drive's own answer behind {@code why}, {@link Warp.Refusal#NONE} without one
 * @param flags {@link #ENGINEERING}, {@link #BY_WAKE} and {@link #FOUND}
 */
public record WarpFollowReport(WarpFollowStage stage, WarpFollowMode mode, WarpFollowWhy why, Warp.Refusal refusal,
        int flags) {

    /** Her drive is ready and somebody at Engineering or in the Captain's chair is to confirm it. */
    public static final int ENGINEERING = 1;
    /** She is followed by her departed wake, her field having gone unread. */
    public static final int BY_WAKE = 2;
    /** The follow is over: her sensors hold her again at the end of her lane. */
    public static final int FOUND = 4;
    /** Every flag. */
    public static final int ALL_FLAGS = ENGINEERING | BY_WAKE | FOUND;

    /** Nothing followed, nothing to say. */
    public static final WarpFollowReport NONE = new WarpFollowReport(WarpFollowStage.NONE, WarpFollowMode.NONE,
            WarpFollowWhy.NONE, Warp.Refusal.NONE, 0);

    public WarpFollowReport {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(why, "why");
        Objects.requireNonNull(refusal, "refusal");
        flags &= ALL_FLAGS;
    }

    /**
     * A target not followed before any order, for a reason her own ship gives (her scanner reads nothing).
     *
     * @param why the reason
     * @return the report
     */
    public static WarpFollowReport notFollowed(WarpFollowWhy why) {
        return new WarpFollowReport(WarpFollowStage.ENDED, WarpFollowMode.NONE, why, Warp.Refusal.NONE, 0);
    }

    /** @return whether there is anything to say */
    public boolean said() {
        return !words().isEmpty();
    }

    private boolean has(int flag) {
        return (flags & flag) != 0;
    }

    /** @return what it is doing, or why it does not, in the console's words; empty before anything */
    public String words() {
        String lane = "the end of her lane";
        return switch (stage) {
            case NONE -> has(FOUND) ? "WARP FOLLOW over: her sensors hold her again at the end of her lane" : "";
            case ORDERED -> mode == WarpFollowMode.INTERCEPT
                    ? "WARP FOLLOW: she is going to warp and " + WarpFollowWhy.NOT_FASTER.text()
                            + ": INTERCEPT ordered, charging for " + lane
                    : has(BY_WAKE) && why == WarpFollowWhy.NOT_FASTER
                            ? "WARP FOLLOW: her wake is read and " + WarpFollowWhy.NOT_FASTER.text()
                                    + ": following her wake to " + lane
                            : "WARP FOLLOW: she is going to warp: SLIPSTREAM ordered, charging to follow her";
            case CONFIRMING -> has(ENGINEERING) ? "WARP FOLLOW: drive ready: waiting for Engineering to confirm"
                    : "WARP FOLLOW: drive ready: confirming";
            case READY -> "WARP FOLLOW: drive ready and confirmed: going when she goes";
            case IN_WARP -> why == WarpFollowWhy.CHASE_FAILED
                    ? "WARP FOLLOW: in warp to " + lane + ": " + WarpFollowWhy.CHASE_FAILED.text() + ": "
                            + refusal.text()
                    : mode == WarpFollowMode.SLIPSTREAM && why != WarpFollowWhy.NOT_FASTER
                            ? "WARP FOLLOW: in warp after her: SLIPSTREAM, closing on her bubble"
                            : "WARP FOLLOW: in warp to " + lane;
            case IN_HER_BUBBLE -> "WARP FOLLOW: in her bubble: the fight goes on";
            case ARRIVED -> "WARP FOLLOW: out of warp at " + lane + ": looking for her";
            case ENDED -> "NOT FOLLOWING her through warp: " + why.text()
                    + (refusal == Warp.Refusal.NONE ? "" : ": " + refusal.text());
        };
    }
}
