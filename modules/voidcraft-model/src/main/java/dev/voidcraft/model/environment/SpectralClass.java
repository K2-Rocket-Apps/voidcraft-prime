package dev.voidcraft.model.environment;

/**
 * A star's spectral class for the environmental engine.
 *
 * <p>The letter is presentation and catalog data. Flux uses the profile's luminosity and radiation
 * index, not this enum, so two G stars can differ. Persisted profiles store the name, never the
 * ordinal.
 */
public enum SpectralClass {

    /** Hottest, strongest ionizing output in the built-in set. */
    O,

    /** Hot blue stars. Vael uses this class. */
    B,

    /** White stars. */
    A,

    /** Yellow-white stars. */
    F,

    /** Yellow stars. Sol uses this class. */
    G,

    /** Orange stars. Centauri uses this class. */
    K,

    /** Cool red stars. Barnard uses this class. */
    M;

    /**
     * The catalog letter.
     *
     * @return {@code O} through {@code M}
     */
    public String letter() {
        return name();
    }

    /**
     * Parses a catalog letter.
     *
     * @param letter one spectral letter, case-insensitive
     * @return the class
     * @throws IllegalArgumentException when the letter is not a class
     */
    public static SpectralClass parse(String letter) {
        if (letter == null || letter.length() != 1) {
            throw new IllegalArgumentException("spectral class must be one letter, got " + letter);
        }
        return switch (Character.toUpperCase(letter.charAt(0))) {
            case 'O' -> O;
            case 'B' -> B;
            case 'A' -> A;
            case 'F' -> F;
            case 'G' -> G;
            case 'K' -> K;
            case 'M' -> M;
            default -> throw new IllegalArgumentException("unknown spectral class '" + letter + "'");
        };
    }
}
