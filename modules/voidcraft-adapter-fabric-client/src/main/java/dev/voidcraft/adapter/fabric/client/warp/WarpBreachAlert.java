package dev.voidcraft.adapter.fabric.client.warp;

import java.util.Objects;

/**
 * The master plan's two warnings on the chased ship's bridge, as a line reads them (ADR-0187 C7): a ship closing on her
 * in her slipstream, told only to a crew whose own warp scanner reads her coming (the owner: a ship without one gets no
 * warning, "Leave it"), and the breach itself once a chaser is in, told to every crew of the bubble. Built by
 * {@link WarpBreachCues#alert} from the server's cues alone; Opus 5.6's screens draw it.
 *
 * @param kind which warning
 * @param vessels how many ships it is about: for CLOSING the ships still to come, for BREACHED those torn in
 * @param contactTicks for CLOSING, ticks until the first of them is in, 0 while her tear waits for its ground; 0 for
 *     BREACHED
 * @param closing for BREACHED, how many more are still closing (and warned of); 0 for CLOSING
 */
public record WarpBreachAlert(Kind kind, int vessels, int contactTicks, int closing) {

    /** Which warning. */
    public enum Kind {
        /** {@code VESSEL CLOSING IN SLIPSTREAM - CONTACT 14 S}, or {@code CONTACT IMMINENT} once she is due. */
        CLOSING,
        /** {@code WARP BUBBLE BREACHED - VESSEL IN SLIPSTREAM}. */
        BREACHED
    }

    public WarpBreachAlert {
        Objects.requireNonNull(kind, "kind");
        if (vessels < 1 || contactTicks < 0 || closing < 0) {
            throw new IllegalArgumentException("a warning is about at least one ship");
        }
    }

    /** @return the seconds to the first contact, rounded up, as the line says them */
    public int contactSeconds() {
        return (contactTicks + 19) / 20;
    }

    /** @return whether the first of them is due and not in yet: there is no time to say, and she is still coming */
    public boolean held() {
        return kind == Kind.CLOSING && contactTicks == 0;
    }

    /** @return the translation key of the line; {@link #args()} fills it */
    public String translationKey() {
        return "voidcraft.warp.alert." + (kind == Kind.BREACHED ? "breached" : held() ? "closing_held" : "closing")
                + (vessels > 1 ? "_many" : "");
    }

    /** @return the line's arguments, in the order the key takes them */
    public Object[] args() {
        if (kind == Kind.CLOSING && !held()) {
            return vessels > 1 ? new Object[] {vessels, contactSeconds()} : new Object[] {contactSeconds()};
        }
        return vessels > 1 ? new Object[] {vessels} : new Object[0];
    }

    /** @return the line in English, the plan's words: what the lang file says for {@link #translationKey()} */
    public String line() {
        if (kind == Kind.CLOSING) {
            return (vessels > 1 ? vessels + " VESSELS" : "VESSEL") + " CLOSING IN SLIPSTREAM - CONTACT "
                    + (held() ? "IMMINENT" : contactSeconds() + " S");
        }
        return "WARP BUBBLE BREACHED - " + (vessels > 1 ? vessels + " VESSELS" : "VESSEL") + " IN SLIPSTREAM";
    }
}
