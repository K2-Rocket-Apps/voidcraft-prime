package dev.voidcraft.bootstrap.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldHitSource;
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
 * <p>Every packet carries the struck ship's bubble colour (ADR-0063 D13): an impact the colour its
 * own committed event carries, and a collapse, recovery or strain edge the bank's colour as it is
 * committed when the edge is published — the same tick's committed state either way.
 */
public final class ShieldImpactBroadcastHook implements ShieldFailureEffectHook {

    /** How many ships' last impact points the hook remembers; the oldest is forgotten first. */
    static final int REMEMBERED_SHIPS = 256;

    private final MinecraftServer server;
    private final ReplicatedShips ships;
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
            ReplicatedShips ships,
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
        impactPresentation(event).ifPresent(shown -> send(event.ship(), event.anchor(), shown));
    }

    /**
     * What one committed consequence looks like on the wire, short of where on the ship it is
     * shown and which engine id names the ship — the two things only a live server can answer.
     *
     * @param severity the committed severity
     * @param collapsed whether the region collapsed
     * @param transition which presentation this is
     * @param colour the struck ship's bubble colour
     * @param source what struck, for an impact; {@link ShieldHitSource#OTHER} for a region-level edge
     * @param absorbedEnergy the energy the impact's face absorbed; 0 for a region-level edge
     */
    record Presentation(
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldPresentationTransition transition,
            ShieldColour colour,
            ShieldHitSource source,
            int absorbedEnergy) {

        Presentation {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(transition, "transition");
            Objects.requireNonNull(colour, "colour");
            Objects.requireNonNull(source, "source");
            if (absorbedEnergy < 0) {
                throw new IllegalArgumentException("absorbed energy must not be negative, got " + absorbedEnergy);
            }
        }

        /** A region-level edge, which no hit drives: no source and no energy. */
        Presentation(
                ShieldImpactSeverity severity,
                boolean collapsed,
                ShieldPresentationTransition transition,
                ShieldColour colour) {
            this(severity, collapsed, transition, colour, ShieldHitSource.OTHER, 0);
        }
    }

    /**
     * How one committed impact is shown: in the colour its own event carries, or not at all when
     * {@link #broadcasts} refuses its severity.
     *
     * @param event the committed impact
     * @return the presentation, empty when the wire refuses it
     */
    static Optional<Presentation> impactPresentation(ShieldImpactEvent event) {
        Objects.requireNonNull(event, "event");
        if (!broadcasts(event.severity())) {
            return Optional.empty();
        }
        // ADR-0063, 2026-12-28: what struck and how much the face absorbed, so the hit looks like what made it.
        return Optional.of(new Presentation(
                event.severity(), event.collapsed(), ShieldPresentationTransition.IMPACT, event.colour(),
                event.source(), event.absorbedEnergy()));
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
        return payloadFor(engineId, anchor, severity, collapsed, transition, colour, ShieldHitSource.OTHER, 0);
    }

    /**
     * The wire form of one committed impact that names what struck it and how much its face absorbed
     * (ADR-0063's 2026-12-28 amendment).
     *
     * @param engineId the Valkyrien Skies id the receiving client already holds for the struck ship
     * @param anchor the server-computed ship-local face anchor
     * @param severity the committed severity
     * @param collapsed whether this impact collapsed the region
     * @param transition which presentation this is
     * @param colour the struck ship's bubble colour
     * @param source what struck
     * @param absorbedEnergy the energy the face absorbed, EU, non-negative
     * @return the payload, ready to encode
     */
    public static ShieldImpactPacket.Payload payloadFor(
            long engineId,
            ShieldSurfaceAnchor anchor,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldPresentationTransition transition,
            ShieldColour colour,
            ShieldHitSource source,
            int absorbedEnergy) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(source, "source");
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
                anchor.halfExtentV(),
                source.wireId() & 0xFF,
                absorbedEnergy);
    }

    /**
     * The wire form of one presentation at one anchor.
     *
     * @param engineId the Valkyrien Skies id the receiving client already holds for the struck ship
     * @param anchor the ship-local anchor the presentation is shown at
     * @param shown what is shown
     * @return the payload, ready to encode
     */
    static ShieldImpactPacket.Payload payloadFor(
            long engineId, ShieldSurfaceAnchor anchor, Presentation shown) {
        Objects.requireNonNull(shown, "shown");
        return payloadFor(
                engineId, anchor, shown.severity(), shown.collapsed(), shown.transition(), shown.colour(),
                shown.source(), shown.absorbedEnergy());
    }

    @Override
    public void onShieldFailure(ShieldFailureEvent event) {
        Objects.requireNonNull(event, "event");
        failurePresentation(event, shields.snapshot(event.ship())).ifPresent(shown ->
                anchorFor(event.ship(), event.region()).ifPresent(anchor ->
                        send(event.ship(), anchor, shown)));
    }

    /**
     * How one committed failure edge is shown, if at all, given the struck ship's bank as it is
     * committed when the edge is published.
     *
     * <p>A pure function of already-committed values for the same reason {@link #payloadFor} is:
     * which edges are drawn, and in whose colour, can then be tested without a server.
     *
     * <p>A collapse that no impact caused — Issue #21's overcharge stress path — is still a
     * collapse the crew and anyone watching should see, and Issue #151 adds recovery and the
     * sustained-overload pair. None of the three has an impact point of its own, so each is shown
     * where the region was last struck ({@link #anchorFor}), and only at the face centre when it
     * never was. They used to be drawn at the face centre always, which on a big face put a
     * recovery and a strain patch metres from every crater the fighting had dug. Trips and
     * component damage remain deliberately unrendered here — they are ongoing conditions the bridge
     * alert model already carries, not momentary or standing exterior state.
     *
     * @param event the committed failure edge
     * @param bank the struck ship's committed bank, or its fault when it has none
     * @return the presentation, empty when the exterior shows nothing for this edge
     */
    static Optional<Presentation> failurePresentation(
            ShieldFailureEvent event, ShieldResult<ShieldBankSnapshot> bank) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(bank, "bank");
        ShieldColour colour = colourOf(bank);
        return switch (event.kind()) {
            case COLLAPSE -> Optional.of(new Presentation(
                    ShieldImpactSeverity.COLLAPSE, true, ShieldPresentationTransition.IMPACT, colour));
            // The simulation lifts a collapse after its countdown whether or not anything is left
            // to generate a field; a region with no emitters comes back empty. Showing "restored"
            // there is a false signal, so the exterior says nothing and the bridge alerts, which
            // read the region's real state, carry it.
            case RECOVERY -> hasEmitters(bank, event.region())
                    ? Optional.of(new Presentation(
                            ShieldImpactSeverity.NONE, false, ShieldPresentationTransition.RECOVERY, colour))
                    : Optional.empty();
            case OVERLOAD_ENGAGED -> Optional.of(new Presentation(
                    ShieldImpactSeverity.OVERLOAD, false, ShieldPresentationTransition.OVERLOAD_ENGAGED,
                    colour));
            case OVERLOAD_CLEARED -> Optional.of(new Presentation(
                    ShieldImpactSeverity.OVERLOAD, false, ShieldPresentationTransition.OVERLOAD_CLEARED,
                    colour));
            default -> Optional.empty();
        };
    }

    /**
     * The ship's committed bubble colour, for an edge that is not an impact and so carries none of
     * its own; the default when the ship has no bank, which never reaches the wire because such a
     * ship has no anchor either.
     */
    static ShieldColour colourOf(ShieldResult<ShieldBankSnapshot> bank) {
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

    private static boolean hasEmitters(ShieldResult<ShieldBankSnapshot> bank, ShieldRegion region) {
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

    private void send(ShipKey ship, ShieldSurfaceAnchor anchor, Presentation shown) {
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
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship);
        ShieldImpactBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                world.x(),
                world.y(),
                world.z(),
                payloadFor(engineId.get(), anchor, shown),
                bank.isAvailable()
                        ? viewerInterest(bank.orElseThrow().geometry(), live)
                        : ShieldImpactBroadcast.ViewerInterest.NONE);
    }

    /**
     * Who is told about an impact besides those standing near it: whoever stands within
     * {@link ShieldImpactBroadcast#INTEREST_RADIUS_METRES} of the struck ship's field box, which includes
     * everyone aboard her. A pure function of the box and the ship's frame, so it is tested without a
     * server.
     *
     * @param geometry the struck ship's field box, ship-local
     * @param frame her live frame
     * @return the rule
     */
    static ShieldImpactBroadcast.ViewerInterest viewerInterest(ShieldFieldGeometry geometry, ShipFrame frame) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        return (x, y, z) -> {
            try {
                return geometry.distanceFromBox(frame.toModel(new WorldPoint(x, y, z)))
                        <= ShieldImpactBroadcast.INTEREST_RADIUS_METRES;
            } catch (IllegalArgumentException outOfRange) {
                // A viewer whose coordinates are not finite (a corrupt position) is not near her.
                return false;
            }
        };
    }
}
