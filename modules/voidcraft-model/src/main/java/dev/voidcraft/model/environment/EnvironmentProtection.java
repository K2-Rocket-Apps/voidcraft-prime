package dev.voidcraft.model.environment;

/**
 * How much of the stellar flux a ship's protection is stopping, in permille.
 *
 * <p>Zero is a bare hull. The shield adapter fills this from raised faces and served power.
 * Thermal and radiation are separate because a shield can be a better sunshade than an ionizing
 * barrier, and a later material can flip that.
 *
 * @param thermalBlockPermille fraction of bolometric flux stopped, 0 to 1000
 * @param radiationBlockPermille fraction of ionizing flux stopped, 0 to 1000
 */
public record EnvironmentProtection(int thermalBlockPermille, int radiationBlockPermille) {

    /** Nothing stopped. */
    public static final EnvironmentProtection NONE = new EnvironmentProtection(0, 0);

    public EnvironmentProtection {
        requirePermille(thermalBlockPermille, "thermalBlockPermille");
        requirePermille(radiationBlockPermille, "radiationBlockPermille");
    }

    static void requirePermille(int permille, String name) {
        if (permille < 0 || permille > 1_000) {
            throw new IllegalArgumentException(name + " must be in [0, 1000], got " + permille);
        }
    }
}
