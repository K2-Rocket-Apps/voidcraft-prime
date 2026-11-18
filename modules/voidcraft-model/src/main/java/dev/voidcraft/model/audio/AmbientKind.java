package dev.voidcraft.model.audio;

/**
 * What kind of machine a placed block is, for the sound it makes while it stands there.
 *
 * <p>It is a presentation category only: nothing in the simulation reads it.
 */
public enum AmbientKind {

    /** A reactor core. */
    REACTOR(CombatCue.REACTOR_HUM),

    /** Working machinery: life support, a gravity generator, a power plant. */
    MACHINERY(CombatCue.MACHINERY_LOOP),

    /** An atmosphere vent. */
    VENT(CombatCue.VENT_LOOP),

    /** A bridge console. */
    CONSOLE(CombatCue.CONSOLE_LOOP);

    private final CombatCue loop;

    AmbientKind(CombatCue loop) {
        this.loop = loop;
    }

    /**
     * The loop a machine of this kind sounds.
     *
     * @return a looping cue
     */
    public CombatCue loop() {
        return loop;
    }
}
