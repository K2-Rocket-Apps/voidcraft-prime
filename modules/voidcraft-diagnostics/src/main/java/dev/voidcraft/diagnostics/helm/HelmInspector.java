package dev.voidcraft.diagnostics.helm;

import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of Helm session, authority, and last intent.
 *
 * <p>Phrases are derived from retained authoritative state. Nothing here recomputes allocation
 * or invents actuator availability.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmInspector {

    private final HelmSystem system;

    /**
     * @param system the live session
     */
    public HelmInspector(HelmSystem system) {
        this.system = Objects.requireNonNull(system, "system");
    }

    /**
     * Inspects one ship's Helm session.
     *
     * @param ship the ship
     * @return the inspection
     */
    public ShipInspection inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        HelmStatus status = system.statusOf(ship);
        Optional<ControlToken> token = system.tokenOf(ship);
        HelmIntent intent = system.intentOf(ship);
        Optional<ControlAuthoritySnapshot> authority = system.authorityOf(ship);
        String residual = authority
                .map(snapshot -> wrenchLine(snapshot.residual()))
                .orElse("residual:none");
        String outcome = authority
                .flatMap(ControlAuthoritySnapshot::outcome)
                .map(Enum::name)
                .orElse("none");
        return new ShipInspection(
                ship,
                status,
                token.map(ControlToken::id),
                token.map(item -> item.holder().value()),
                intent.emergencyStop(),
                intent.assists().damping(),
                intent.assists().headingHold(),
                intent.assists().velocityMatch(),
                outcome,
                residual,
                authority.map(ControlAuthoritySnapshot::saturated).orElse(false),
                authority.map(ControlAuthoritySnapshot::feasibleCount).orElse(0),
                authority.map(ControlAuthoritySnapshot::excludedCount).orElse(0));
    }

    private static String wrenchLine(Wrench wrench) {
        return String.format(Locale.ROOT, "residual:F=(%.1f,%.1f,%.1f):T=(%.1f,%.1f,%.1f)",
                wrench.forceNewtons().x(),
                wrench.forceNewtons().y(),
                wrench.forceNewtons().z(),
                wrench.torqueNewtonMetres().x(),
                wrench.torqueNewtonMetres().y(),
                wrench.torqueNewtonMetres().z());
    }

    /**
     * Bounded per-ship inspection payload.
     *
     * @param ship the ship
     * @param status session status
     * @param tokenId live token id
     * @param holderId live holder actor id
     * @param emergencyStop whether e-stop is latched
     * @param damping whether damping is armed
     * @param headingHold whether heading hold is armed
     * @param velocityMatch whether velocity match is armed
     * @param outcome last allocation outcome name, or {@code none}
     * @param residual residual phrase
     * @param saturated whether any actuator was pinned
     * @param feasibleCount actuators the solver saw
     * @param excludedCount actuators removed before solving
     */
    public record ShipInspection(
            ShipKey ship,
            HelmStatus status,
            Optional<Long> tokenId,
            Optional<Long> holderId,
            boolean emergencyStop,
            boolean damping,
            boolean headingHold,
            boolean velocityMatch,
            String outcome,
            String residual,
            boolean saturated,
            int feasibleCount,
            int excludedCount) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(tokenId, "tokenId");
            Objects.requireNonNull(holderId, "holderId");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(residual, "residual");
        }
    }
}
