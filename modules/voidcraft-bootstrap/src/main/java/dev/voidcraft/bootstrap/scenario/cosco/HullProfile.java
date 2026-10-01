package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * A capital hull the generator makes (Issue #337): one silhouette and plan, drawn at a design length
 * and carrying a name. The Cosco is the large one; the Tempest is the same ship at about a fifth of
 * the blocks.
 *
 * <p>A profile is only identity and size: how the hull is laid out is derived from the length alone
 * ({@link CoscoShape}, {@link CoscoLayout}), so a test can build the Cosco at a shorter length and still
 * have her lettering.
 */
public enum HullProfile {

    /** The flagship: about a million blocks. */
    COSCO("cosco", "USS Cosco", CoscoSpec.NAME, CoscoSpec.REGISTRY, CoscoSpec.LENGTH),

    /** Her smaller sister: the same shape and systems at 200,000 to 250,000 blocks. */
    TEMPEST("tempest", "USS Tempest", "USS TEMPEST", "NCC-1803", 266);

    private final String id;
    private final String shipKey;
    private final String lettering;
    private final String registry;
    private final int length;

    HullProfile(String id, String shipKey, String lettering, String registry, int length) {
        this.id = id;
        this.shipKey = shipKey;
        this.lettering = lettering;
        this.registry = registry;
        this.length = length;
    }

    /** @return the id a player types and the picker sends: {@code cosco}, {@code tempest} */
    public String id() {
        return id;
    }

    /** @return the name her ship is registered under, and the scenario's briefings call her */
    public String shipKey() {
        return shipKey;
    }

    /** @return the name painted on her hull, in capitals the hull font has */
    public String lettering() {
        return lettering;
    }

    /** @return the registry painted on her hull */
    public String registry() {
        return registry;
    }

    /** @return her design length, bow to stern, in blocks */
    public int length() {
        return length;
    }

    /**
     * The profile a ship id names.
     *
     * @param id a ship id, such as {@code tempest}; case is ignored
     * @return the profile, or empty when no capital hull has that id
     */
    public static Optional<HullProfile> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        String wanted = id.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(profile -> profile.id.equals(wanted)).findFirst();
    }
}
