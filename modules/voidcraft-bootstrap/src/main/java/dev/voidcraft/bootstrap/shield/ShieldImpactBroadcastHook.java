package dev.voidcraft.bootstrap.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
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
 *
 * <p>Every packet carries the struck ship's bubble colour (ADR-0060 D13): an impact the colour its
 * own committed event carries, and a collapse, recovery or strain edge the bank's colour as it is
 * committed when the edge is published — the same tick's committed state either way.
 */
public final class ShieldImpactBroadcastHook implements ShieldFailureEffectHook {

    /** How many ships' last impact points the hook remembers; the oldest is forgotten first. */
    static final int REMEMBERED_SHIPS = 256;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final ShieldSystem shields;
    private final ShieldFeedbackTuning tuning;

    /** Where each region of each ship was last struck; see {@link ShieldStrikeMemory}. */
    private final ShieldStrikeMemory lastStruck = new ShieldStrikeMemory(REMEMBERED_SHIPS);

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
        // Remembered even for a hit the wire refuses: the point is where the region was struck,
        // which is no secret, and a later collapse or recovery there still has a real place to be.
        lastStruck.remember(event.ship(), event.region(), event.anchor());
        if (!broadcasts(event.severity())) {
            return;
        }
        send(event.ship(), event.anchor(), event.severity(), event.collapsed(),
                ShieldPresentationTransition.IMPACT, event.colour());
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
     * @param transition which presentation this is
     * @param colour the struck ship's bubble colour
     * @return the payload, ready to encode
     */
    public static ShieldImpactPacket.Payload payloadFor(
            long engineId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldPresentationTransition transition,
            ShieldColour colour) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(transition, "transition");
        Objects.requireNonNull(colour, "colour");
        return new ShieldImpactPacket.Payload(
                engineId,
                anchor.region().ordinal(),
                severity.ordinal(),
                collapsed,
                transition.ordinal(),
                colour.wireId(),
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
        // collapse the crew and anyone watching should see, and Issue #151 adds recovery and the
        // sustained-overload pair. None of the three has an impact point of its own, so each is
        // shown where the region was last struck, and only at the face centre when it never was.
        // They used to be drawn at the face centre always, which on a big face put a recovery and
        // a strain patch metres from every crater the fighting had dug. Trips and component damage
        // remain deliberately unrendered here — they are ongoing conditions the bridge alert model
        // already carries, not momentary or standing exterior state.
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
                if (!hasEmitters(event.ship(), event.region())) {
                    // The simulation lifts a collapse after its countdown whether or not anything
                    // is left to generate a field; a region with no emitters comes back empty.
                    // Showing "restored" there is a false signal, so the exterior says nothing and
                    // the bridge alerts, which read the region's real state, carry it.
                    return;
                }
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
        anchorFor(event.ship(), event.region()).ifPresent(anchor ->
                send(event.ship(), anchor, severity, collapsed, transition, colourOf(event.ship())));
    }

    /**
     * The ship's committed bubble colour, for an edge that is not an impact and so carries none of
     * its own; the default when the ship has no bank, which never reaches the wire because such a
     * ship has no anchor either.
     */
    private ShieldColour colourOf(ShipKey ship) {
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship);
        return bank.isAvailable() ? bank.orElseThrow().colour() : ShieldColour.DEFAULT;
    }

    /**
     * Where a region-level transition is shown: where that region was last struck, or its face
     * centre when it never was.
     *
     * @param ship the ship
     * @param region the region
     * @return the anchor, empty when the ship has no bank
     */
    Optional<ShieldSurfaceAnchor> anchorFor(ShipKey ship, ShieldRegion region) {
        Optional<ShieldSurfaceAnchor> struck = lastStruck.lastStruck(ship, region);
        return struck.isPresent() ? struck : anchorAtFaceCentre(ship, region);
    }

    private boolean hasEmitters(ShipKey ship, ShieldRegion region) {
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship);
        return bank.isAvailable() && !bank.orElseThrow().region(region).emitters().isEmpty();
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
            ShieldPresentationTransition transition,
            ShieldColour colour) {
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
                payloadFor(engineId.get(), anchor, severity, collapsed, transition, colour));
    }
}
