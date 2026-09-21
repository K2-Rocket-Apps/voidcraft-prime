package dev.voidcraft.bootstrap.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Turns committed shield consequences into the client-visible effect packet, and is the one place
 * the server decides that a client may be told about one.
 *
 * <p>Composition-root code by construction: it reads already-committed domain state, converts one
 * ship-local anchor into the world point the interest test needs, and hands plain values to the
 * Fabric transport module. It names no {@code FriendlyByteBuf} and encodes nothing —
 * ADR-0002 Decision D1 forbids this module {@code net.minecraft.network} precisely so the module
 * that can reach the domain cannot also speak the wire.
 *
 * <p>Both entry points are one-way. Nothing a client receives here can come back as an input:
 * there is no client ingress for shield impacts at all, and {@code applyTestImpact} remains
 * SERVER-origin only.
 */
public final class ShieldImpactBroadcastHook implements ShieldFailureEffectHook {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final ShieldSystem shields;
    private final ShieldFeedbackTuning tuning;

    /**
     * @param server the running server, used to find the players near an impact
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and transforms
     * @param shields the bank the field geometry of a collapsing region is read from
     * @param tuning the presentation bounds a face-centre anchor is capped by
     */
    public ShieldImpactBroadcastHook(
            MinecraftServer server,
            VsShipAdapter ships,
            ShieldSystem shields,
            ShieldFeedbackTuning tuning) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    @Override
    public void onShieldImpact(ShieldImpactEvent event) {
        Objects.requireNonNull(event, "event");
        if (!broadcasts(event.severity())) {
            return;
        }
        send(event.ship(), event.anchor(), event.severity(), event.collapsed(),
                ShieldPresentationTransition.IMPACT);
    }

    /**
     * Whether a committed severity is allowed onto the wire at all.
     *
     * <p>{@code NONE} is not, and the reason is disclosure rather than bandwidth. A fully bypassed
     * hit is a hit whose frequency matched the defender's closely enough to skip the field
     * entirely, and an honest client renders nothing for it — so the packet would be consumable
     * only by a modified one, to which the mere arrival of an event carrying
     * {@code severity == NONE} says "that frequency matched". Sweeping frequencies and watching for
     * that event is exactly the sensor oracle Issue #22's non-goals forbid and Issue #35 owns. The
     * event still fires into the journal and {@code lastImpact}; only the wire refuses it.
     *
     * @param severity the committed severity
     * @return true when clients may be told
     */
    public static boolean broadcasts(ShieldImpactSeverity severity) {
        return severity != ShieldImpactSeverity.NONE;
    }

    /**
     * The wire form of one committed impact.
     *
     * <p>Separate from {@link #send} because the mapping is a pure function of already-committed
     * values and {@code send} is not: {@code send} needs a live adapter to resolve the engine id
     * and the frame. Splitting them means the layout can be exercised — and its byte cost
     * measured — without standing up a server, which is the difference between a wire format that
     * is tested and one that is only described.
     *
     * @param engineId the Valkyrien Skies id the receiving client already holds for the struck ship
     * @param anchor the server-computed ship-local face anchor
     * @param severity the committed severity
     * @param collapsed whether this impact collapsed the region
     * @return the payload, ready to encode
     */
    public static ShieldImpactPacket.Payload payloadFor(
            long engineId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldPresentationTransition transition) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(transition, "transition");
        return new ShieldImpactPacket.Payload(
                engineId,
                anchor.region().ordinal(),
                severity.ordinal(),
                collapsed,
                transition.ordinal(),
                anchor.point().x(),
                anchor.point().y(),
                anchor.point().z(),
                anchor.rippleRadiusCapMetres(),
                anchor.halfExtentU(),
                anchor.halfExtentV());
    }

    @Override
    public void onShieldFailure(ShieldFailureEvent event) {
        Objects.requireNonNull(event, "event");
        // A collapse that no impact caused — Issue #21's overcharge stress path — is still a
        // collapse the crew and anyone watching should see. It is anchored at the region's face
        // centre because there is no impact point to anchor it at, which is the honest answer
        // rather than a fabricated one.
        //
        // Issue #151 adds recovery and the sustained-overload pair on the same face-centre anchor,
        // for the same reason: none of the three has an impact point either. Trips and component
        // damage remain deliberately unrendered here — they are ongoing conditions the bridge
        // alert model already carries, not momentary or standing exterior state, and Issue #21's
        // fires and sparks remain a later issue.
        ShieldImpactSeverity severity;
        boolean collapsed;
        ShieldPresentationTransition transition;
        switch (event.kind()) {
            case COLLAPSE -> {
                severity = ShieldImpactSeverity.COLLAPSE;
                collapsed = true;
                transition = ShieldPresentationTransition.IMPACT;
            }
            case RECOVERY -> {
                severity = ShieldImpactSeverity.NONE;
                collapsed = false;
                transition = ShieldPresentationTransition.RECOVERY;
            }
            case OVERLOAD_ENGAGED -> {
                severity = ShieldImpactSeverity.OVERLOAD;
                collapsed = false;
                transition = ShieldPresentationTransition.OVERLOAD_ENGAGED;
            }
            case OVERLOAD_CLEARED -> {
                severity = ShieldImpactSeverity.OVERLOAD;
                collapsed = false;
                transition = ShieldPresentationTransition.OVERLOAD_CLEARED;
            }
            default -> {
                return;
            }
        }
        anchorAtFaceCentre(event.ship(), event.region()).ifPresent(anchor ->
                send(event.ship(), anchor, severity, collapsed, transition));
    }

    private Optional<ShieldSurfaceAnchor> anchorAtFaceCentre(ShipKey ship, ShieldRegion region) {
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship);
        if (!bank.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(
                ShieldImpactSurface.faceCentre(bank.orElseThrow().geometry(), region, tuning));
    }

    private void send(
            ShipKey ship,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldPresentationTransition transition) {
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (engineId.isEmpty()) {
            return;
        }
        Optional<ShipHandle> handle = ships.handleForEngineId(engineId.get());
        if (handle.isEmpty()) {
            return;
        }
        ShipResult<ShipFrame> frame = ships.state().frameOf(handle.get());
        if (!frame.isAvailable()) {
            return;
        }
        ShipFrame live = frame.orElseThrow();
        WorldPoint world = live.toWorld(anchor.point());
        ShieldImpactBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                world.x(),
                world.y(),
                world.z(),
                payloadFor(engineId.get(), anchor, severity, collapsed, transition));
    }
}
