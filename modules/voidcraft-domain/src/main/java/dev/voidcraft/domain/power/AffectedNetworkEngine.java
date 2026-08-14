package dev.voidcraft.domain.power;

/**
 * Rebuild only the connected components that a mutation could have split or merged.
 *
 * <p>Untouched networks are left alone. This is the conservative incremental algorithm: every
 * conduction-changing edit rebuilds the closed seed set under the visit budget.
 */
public final class AffectedNetworkEngine extends AbstractConnectivityEngine {

    public AffectedNetworkEngine() {
        super("affected-network-rebuild");
    }
}
