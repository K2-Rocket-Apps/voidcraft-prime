package dev.voidcraft.model.fighter;

/** What there is to do in the fighter scenario, chosen by the pilot in flight. */
public enum FighterActivity {
    /** The ring course, and three slow drones to shoot at. */
    RINGS("RINGS + TARGETS"),
    /** One drone that dodges late and shoots wide. */
    ROOKIE("DUEL: ROOKIE"),
    /** One drone that leads its shots and breaks when it is aimed at. */
    VETERAN("DUEL: VETERAN"),
    /** One drone that flies nearly as well as the Halcyon can. */
    ACE("DUEL: ACE"),
    /** Drones in growing numbers until the pilot is shot down. */
    WAVES("WAVES");

    private final String label;

    FighterActivity(String label) {
        this.label = label;
    }

    /** @return its name on the HUD */
    public String label() {
        return label;
    }

    /** @return the next one, round again after the last */
    public FighterActivity next() {
        return values()[(ordinal() + 1) % values().length];
    }

    /** @return the one with an ordinal; RINGS for one that is not known */
    public static FighterActivity of(int ordinal) {
        return ordinal >= 0 && ordinal < values().length ? values()[ordinal] : RINGS;
    }
}
