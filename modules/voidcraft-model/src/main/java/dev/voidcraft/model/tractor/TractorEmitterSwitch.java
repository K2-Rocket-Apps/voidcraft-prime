package dev.voidcraft.model.tractor;

/**
 * The crew's switches on one tractor emitter (tractor v2), set by {@code voidcraft:tractor.set_switch}.
 */
public enum TractorEmitterSwitch {
    /** Arm: open and wait READY, so an engage needs only the charge. Off folds an emitter with nothing to do. */
    ARM,
    /** Stay armed: after a charge is lost or a warm window runs out, wait READY instead of folding. */
    STAY_ARMED,
    /** Automatic re-latch on this emitter, whatever the mode's default; off turns it off for every mode. */
    AUTO_RELATCH,
    /** The emitter's power: off is OFFLINE, ending any beam it holds as {@code EMITTER_OFFLINE}. */
    POWER
}
