package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * A capital hull the generator makes (Issue #337): one silhouette and plan, drawn at a design length
 * and carrying a name. The Cosco is the large one; the Tempest is the same ship at about a fifth of
 * the blocks.
 *
 * <p>A profile is identity, size and the {@link ScaleTuning} that keeps a smaller hull's rooms human-sized.
 * The layout is otherwise derived from the length alone ({@link CoscoShape}, {@link CoscoLayout}), so a
 * test can build the Cosco at a shorter length and still have her lettering and her unchanged plan.
 */
public enum HullProfile {

    /** The flagship: about a million blocks. */
    COSCO("cosco", "USS Cosco", CoscoSpec.NAME, CoscoSpec.REGISTRY, CoscoSpec.LENGTH, ScaleTuning.NONE, false),

    /** Her smaller sister: the same shape and systems at 200,000 to 250,000 blocks. */
    TEMPEST("tempest", "USS Tempest", "USS TEMPEST", "NCC-1803", 256, ScaleTuning.TEMPEST, true);

    private final String id;
    private final String shipKey;
    private final String lettering;
    private final String registry;
    private final int length;
    private final ScaleTuning tuning;
    private final boolean clampedOnDrydock;

    HullProfile(String id, String shipKey, String lettering, String registry, int length, ScaleTuning tuning,
            boolean clampedOnDrydock) {
        this.id = id;
        this.shipKey = shipKey;
        this.lettering = lettering;
        this.registry = registry;
        this.length = length;
        this.tuning = tuning;
        this.clampedOnDrydock = clampedOnDrydock;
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

    /** @return the human-scale floors her plan keeps below the Cosco's size */
    public ScaleTuning tuning() {
        return tuning;
    }

    /**
     * Whether a scenario keeps her held on her drydock, where her build left her, until something pushes her
     * (Issue #340, ADR-0110 D9). The Tempest's fifth of the Cosco's mass on the same six columns of packed ice does
     * not rest the same way twice once she is let go; the Cosco's pylons hold her level without any clamp, and her
     * rest is pinned unchanged.
     *
     * @return true when a scenario does not let her go after her build, until she is pushed
     */
    public boolean clampedOnDrydock() {
        return clampedOnDrydock;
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
