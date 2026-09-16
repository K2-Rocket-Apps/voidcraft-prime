package dev.voidcraft.application.damage;

import dev.voidcraft.model.damage.ProtectionPolicy;
import java.nio.file.Path;
import java.util.Objects;

/** Server-owned, reloadable protection composition for one world. */
public final class DamageProtectionRuntime {

    private final Path file;
    private final DamageClaimRegistry claims = new DamageClaimRegistry();
    private final ProtectionPolicy policy = DamageProtectionPolicies.configured(claims);

    public DamageProtectionRuntime(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    public ProtectionPolicy policy() {
        return policy;
    }

    public Path file() {
        return file;
    }

    public boolean reload() {
        return DamageClaimFile.reload(file, claims);
    }
}
