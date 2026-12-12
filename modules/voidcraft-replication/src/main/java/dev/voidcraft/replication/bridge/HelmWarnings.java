package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.domain.collision.CollisionWarning;
import java.util.Objects;

/** Issue #685 (E3): the server's collision warning as its Helm is sent it, without the contact's token. */
public final class HelmWarnings {

    private HelmWarnings() {
    }

    /**
     * @param result the warning computed for her
     * @return what her Helm is sent
     */
    public static HelmWarningProjection project(CollisionWarning.Result result) {
        Objects.requireNonNull(result, "result");
        return new HelmWarningProjection(HelmWarningProjection.Band.valueOf(result.band().name()),
                result.source().filter(source -> source == CollisionWarning.Source.TERRAIN).isPresent(),
                HelmWarningProjection.decis(result.seconds()), HelmWarningProjection.decis(result.closingSpeed()),
                result.terrainNoData());
    }
}
