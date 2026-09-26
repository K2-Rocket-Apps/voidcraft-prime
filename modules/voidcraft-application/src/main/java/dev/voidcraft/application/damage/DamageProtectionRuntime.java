package dev.voidcraft.application.damage;

import dev.voidcraft.model.damage.ProtectionPolicy;
import java.nio.file.Path;
import java.util.Objects;

/** Server-owned, reloadable protection composition for one world. */
public final class DamageProtectionRuntime {

    private final Path file;
    private final DamageClaimRegistry claims = new DamageClaimRegistry();
    private final ScopedDamageClaims scoped = new ScopedDamageClaims();
    private final ProtectionPolicy policy = DamageProtectionPolicies.configured(claims, scoped);

    public DamageProtectionRuntime(Path file) {
        this.file = Objects.requireNonNull(file, "file");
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

    public boolean reload() {
        return DamageClaimFile.reload(file, claims);
    }
}
