package dev.voidcraft.application.damage;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipHandle;
import java.nio.file.Path;
import java.util.Objects;

/** Server-owned, reloadable protection composition for one world. */
public final class DamageProtectionRuntime {

    private final Path file;
    private final java.util.Optional<java.util.Map<dev.voidcraft.model.ship.ShipKey, DamageClaim>> operatorClaims;
    private final DamageClaimRegistry claims = new DamageClaimRegistry();
    private final ScopedDamageClaims scoped = new ScopedDamageClaims();
    private final UnclaimedShips unclaimed;
    private final ProtectionPolicy policy;
    /**
     * True while the operator's file exists but has never parsed: every hit is refused until a
     * reload succeeds. Without it an unparseable file left the registry unconfigured, which under
     * {@link UnclaimedShips#OPEN} is "anyone may hit anything" — including the ships the file was
     * written to protect.
     */
    private volatile boolean invalidFile;
    /** Who owns each ship, for the collision policy (Issue #670); bootstrap installs the survival ownership book. */
    private volatile DamageProtectionPolicies.ShipOwners owners = DamageProtectionPolicies.ShipOwners.NONE;
    /** Which ships' beams hold each ship (Issue #670); bootstrap installs the tractor system. */
    private volatile DamageProtectionPolicies.ShipTugs tugs = DamageProtectionPolicies.ShipTugs.NONE;
    /** {@code -Dvoidcraft.match.ramming=off} turns ramming damage between match ships off (Issue #670). */
    public static final String MATCH_RAMMING_PROPERTY = "voidcraft.match.ramming";

    /** The refusal reason while {@link #invalidFile} holds. */
    public static final String INVALID_FILE_REASON = "CLAIMS_FILE_INVALID";

    /**
     * A runtime that protects every unclaimed ship, as Issue #23 first composed it.
     *
     * @param file the operator's claim file
     */
    public DamageProtectionRuntime(Path file) {
        this(file, UnclaimedShips.PROTECTED);
    }

    /**
     * @param file the operator's claim file
     * @param unclaimed what a ship no claim names answers (ADR-0067 D6)
     */
    public DamageProtectionRuntime(Path file, UnclaimedShips unclaimed) {
        this(file, unclaimed, MatchSides.NONE);
    }

    /**
     * @param file the operator's claim file
     * @param unclaimed what a ship no claim names answers (ADR-0067 D6)
     * @param sides the side of every match ship, which is her claim while the file does not name her (Issue #314)
     */
    public DamageProtectionRuntime(Path file, UnclaimedShips unclaimed, MatchSides sides) {
        this(file, unclaimed, sides, java.util.Optional.empty());
    }

    /** Uses the config's validated claims in place of the save-local legacy file when supplied. */
    public DamageProtectionRuntime(Path file, UnclaimedShips unclaimed, MatchSides sides,
            java.util.Optional<java.util.Map<dev.voidcraft.model.ship.ShipKey, DamageClaim>> operatorClaims) {
        this.file = Objects.requireNonNull(file, "file");
        this.operatorClaims = operatorClaims.map(java.util.Map::copyOf);
        this.unclaimed = Objects.requireNonNull(unclaimed, "unclaimed");
        String ramming = System.getProperty(MATCH_RAMMING_PROPERTY, "on").trim();
        boolean matchRamming = !(ramming.equalsIgnoreCase("off") || ramming.equalsIgnoreCase("false"));
        ProtectionPolicy configured = DamageProtectionPolicies.configured(
                claims, scoped, unclaimed, sides, () -> owners, () -> tugs, matchRamming);
        // Issue #314: a file that never parsed names no ship, so it cannot speak for a match ship either; her side
        // still decides, and an operator's typo does not turn every match into one nobody can damage.
        this.policy = new ProtectionPolicy() {
            @Override
            public ProtectionVerdict evaluate(DamageHit hit) {
                return invalidFile && !sides.owns(hit.ship().ship())
                        ? ProtectionVerdict.deny(INVALID_FILE_REASON)
                        : configured.evaluate(hit);
            }

            @Override
            public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                return invalidFile
                        ? ProtectionVerdict.deny(INVALID_FILE_REASON)
                        : configured.evaluateContact(target, provenance);
            }
        };
    }

    /**
     * Installs who owns each ship, read by the collision policy at each decision (Issue #670).
     *
     * @param owners the ownership lookup
     */
    public void useOwners(DamageProtectionPolicies.ShipOwners owners) {
        this.owners = Objects.requireNonNull(owners, "owners");
    }

    /**
     * Installs which ships' tractor beams hold each ship, read by the collision policy (Issue #670).
     *
     * @param tugs the tow lookup
     */
    public void useTugs(DamageProtectionPolicies.ShipTugs tugs) {
        this.tugs = Objects.requireNonNull(tugs, "tugs");
    }

    /** @return what a ship no claim names answers */
    public UnclaimedShips unclaimed() {
        return unclaimed;
    }

    public ProtectionPolicy policy() {
        return policy;
    }

    public Path file() {
        return file;
    }

    /**
     * The operator's claims, as last loaded from {@link #file()}.
     *
     * @return the registry the policy reads
     */
    public DamageClaimRegistry fileClaims() {
        return claims;
    }

    /**
     * Claims trusted server state registered for ships it created; see {@link ScopedDamageClaims}.
     *
     * @return the scoped claims the policy consults for ships the file does not claim
     */
    public ScopedDamageClaims scoped() {
        return scoped;
    }

    /**
     * Reloads the operator's file. A file that does not parse keeps the previous claims when there
     * were any; when there never were (a bad file at startup), damage fails closed — every hit is
     * refused as {@link #INVALID_FILE_REASON} — until a reload succeeds.
     *
     * @return what {@link DamageClaimFile#reload} answers
     * @throws IllegalArgumentException when the file does not parse
     */
    public boolean reload() {
        if (operatorClaims.isPresent()) {
            claims.replace(operatorClaims.orElseThrow());
            return true;
        }
        try {
            boolean loaded = DamageClaimFile.reload(file, claims);
            invalidFile = false;
            return loaded;
        } catch (IllegalArgumentException invalid) {
            if (!claims.snapshot().configured()) {
                invalidFile = true;
            }
            throw invalid;
        }
    }

    /** @return whether every hit is being refused because the file never parsed */
    public boolean failedClosed() {
        return invalidFile;
    }
}
