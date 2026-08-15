package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Binds Helm's control token to the station lease for one role.
 *
 * <p>This is the migration Issue #18's scope asks for. Before it, Helm minted its own token and
 * nothing connected that token to a seat; after it, acquiring the lease at a helm station is what
 * grants flight control and losing the lease — released, transferred, taken over, timed out,
 * disconnected, died, fenced, or the console mined — is what takes it away. There is no second
 * path: {@link HelmCommands} still refuses a CLIENT origin on grant and revoke, so nothing but a
 * lease event can put a ship under control.
 *
 * <p>The role is a constructor argument rather than a hard-coded {@code HELM} so a server that
 * names its flight station something else still gets flight control wired to it.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmLeaseBridge implements StationLeaseListener {

    private final HelmCommands helm;
    private final StationRole flightRole;

    /**
     * @param helm the Helm origin gate
     * @param flightRole the role whose lease grants flight control
     */
    public HelmLeaseBridge(HelmCommands helm, StationRole flightRole) {
        this.helm = Objects.requireNonNull(helm, "helm");
        this.flightRole = Objects.requireNonNull(flightRole, "flightRole");
    }

    @Override
    public void onLeaseGranted(ControlLease lease, ShipHandle ship, TickStamp tick) {
        if (!lease.role().equals(flightRole)) {
            return;
        }
        helm.grant(HelmCommandOrigin.SERVER, ship, lease.actor(), lease.id(), tick);
    }

    @Override
    public void onLeaseEnded(
            ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        if (!lease.role().equals(flightRole)) {
            return;
        }
        // Revoke only when the ending lease is still the one control is bound to. An
        // unconditional revoke would let a late-arriving end event for a superseded lease strip
        // control from the successor that already holds it.
        helm.tokenOf(lease.ship())
                .filter(token -> token.id() == lease.id())
                .ifPresent(token -> helm.revoke(HelmCommandOrigin.SERVER, ship, tick));
    }
}
