package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportPath;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The shield path rule (ADR-0156 D1, plan section 12.1) on live ships: a beam is blocked by a raised, charged region of
 * the source ship it leaves through, of the destination ship it enters through, or of any other ship whose bubble it
 * passes through; by a region in an open transport window only when the transport is not friendly to the window's
 * ship. A transport within one ship crosses nothing.
 */
public final class ShieldPathEvaluator {

    private final ShieldFieldLookup fields;
    private final ShipStatePort state;
    private final TransportWindowLedger windows;
    private final TransportAffiliation affiliation;

    /**
     * @param fields every ship's active field and holding faces
     * @param state ship frames
     * @param windows the open transport windows
     * @param affiliation who is friendly to whom
     */
    public ShieldPathEvaluator(ShieldFieldLookup fields, ShipStatePort state, TransportWindowLedger windows,
            TransportAffiliation affiliation) {
        this.fields = Objects.requireNonNull(fields, "fields");
        this.state = Objects.requireNonNull(state, "state");
        this.windows = Objects.requireNonNull(windows, "windows");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
    }

    /**
     * @param source the ship the beam leaves
     * @param from the source slot, world space
     * @param destination the ship it arrives on
     * @param to the destination slot, world space
     * @param tick the tick now, for the windows
     * @return the fault that blocks the beam, empty when the path is clear
     */
    public Optional<TransportFaultCode> blocked(ShipHandle source, WorldPoint from, ShipHandle destination,
            WorldPoint to, long tick) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        if (source.ship().equals(destination.ship())) {
            return Optional.empty();
        }
        Optional<TransportFaultCode> leaving = crossing(source, from, to, Crossing.EXIT, source, destination, tick);
        if (leaving.isPresent()) {
            return leaving;
        }
        Optional<TransportFaultCode> arriving = crossing(destination, from, to, Crossing.ENTRY, source, destination,
                tick);
        if (arriving.isPresent()) {
            return arriving;
        }
        return between(source, from, destination, to, tick);
    }

    /**
     * The path of a beam from open space aboard no ship, a recall's holder on a spacewalk (ADR-0152 Amendment 8): the
     * destination's entry face and every ship the beam passes, with no exit to cross.
     *
     * @param from where the holder is, world space
     * @param destination the ship they arrive on
     * @param to the destination slot, world space
     * @param tick the tick now, for the windows
     * @return the fault that blocks the beam, empty when the path is clear
     */
    public Optional<TransportFaultCode> blockedFromOpenSpace(WorldPoint from, ShipHandle destination, WorldPoint to,
            long tick) {
        Objects.requireNonNull(destination, "destination");
        Optional<TransportFaultCode> arriving = crossing(destination, from, to, Crossing.ENTRY, destination,
                destination, tick);
        if (arriving.isPresent()) {
            return arriving;
        }
        return between(destination, from, destination, to, tick);
    }

    /**
     * The path of a beam out of a ship into open space aboard no ship, an involuntary transport's exterior slot
     * (ADR-0156 D5): the source's exit face and every ship the beam passes, with no entry to cross.
     *
     * @param source the ship the beam leaves
     * @param from where the passenger is, world space
     * @param to the slot in open space, world space
     * @param tick the tick now, for the windows
     * @return the fault that blocks the beam, empty when the path is clear
     */
    public Optional<TransportFaultCode> blockedIntoOpenSpace(ShipHandle source, WorldPoint from, WorldPoint to,
            long tick) {
        Objects.requireNonNull(source, "source");
        Optional<TransportFaultCode> leaving = crossing(source, from, to, Crossing.EXIT, source, source, tick);
        if (leaving.isPresent()) {
            return leaving;
        }
        return between(source, from, source, to, tick);
    }

    /**
     * A raised shield region in a beam's way, which a transport window could open (plan section 12.3, D-07).
     *
     * @param ship the ship whose region it is
     * @param region the region
     */
    public record Blocking(ShipKey ship, ShieldRegion region) {

        public Blocking {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(region, "region");
        }
    }

    /**
     * The first raised region a beam between two ships crosses: the source's exit face, the destination's entry face,
     * then any ship between. Windows are not consulted: this names what a window would have to open.
     *
     * @param source the ship the beam leaves
     * @param from the source slot, world space
     * @param destination the ship it arrives on
     * @param to the destination slot, world space
     * @return the region in the way, empty when none is raised or both ends are one ship
     */
    public Optional<Blocking> blockingRegion(ShipHandle source, WorldPoint from, ShipHandle destination,
            WorldPoint to) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        if (source.ship().equals(destination.ship())) {
            return Optional.empty();
        }
        Optional<ShieldRegion> exit = heldRegion(source, from, to, Crossing.EXIT);
        if (exit.isPresent()) {
            return Optional.of(new Blocking(source.ship(), exit.get()));
        }
        Optional<ShieldRegion> entry = heldRegion(destination, from, to, Crossing.ENTRY);
        if (entry.isPresent()) {
            return Optional.of(new Blocking(destination.ship(), entry.get()));
        }
        ShipResult<ShipFrame> sourceFrame = state.frameOf(source);
        if (!sourceFrame.isAvailable()) {
            return Optional.empty();
        }
        WorldAabb box = new WorldAabb(sourceFrame.orElseThrow().dimension(),
                new WorldPoint(Math.min(from.x(), to.x()), Math.min(from.y(), to.y()), Math.min(from.z(), to.z())),
                new WorldPoint(Math.max(from.x(), to.x()), Math.max(from.y(), to.y()), Math.max(from.z(), to.z())));
        for (ShipHandle other : fields.candidates(box).orElse(List.of())) {
            if (other.ship().equals(source.ship()) || other.ship().equals(destination.ship())) {
                continue;
            }
            Optional<ShieldRegion> through = heldRegion(other, from, to, Crossing.THROUGH);
            if (through.isPresent()) {
                return Optional.of(new Blocking(other.ship(), through.get()));
            }
        }
        return Optional.empty();
    }

    /**
     * One shield face a beam crosses, for the hologram's shield-path line (plan section 6.5): the server's verdict,
     * which the client draws and never works out from its own shield data.
     *
     * @param ship the ship whose face it is
     * @param region the face
     * @param open whether the beam may cross it now: not raised, or opened by a window to a friendly transport
     */
    public record Face(ShipKey ship, ShieldRegion region, boolean open) {

        public Face {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(region, "region");
        }
    }

    /**
     * The faces a beam crosses at its two ends.
     *
     * @param exit the source's face it leaves through, empty when the source has no field or the beam stays inside
     * @param entry the destination's face it arrives through, likewise
     */
    public record Verdict(Optional<Face> exit, Optional<Face> entry) {

        /** Nothing crossed. */
        public static final Verdict NONE = new Verdict(Optional.empty(), Optional.empty());

        public Verdict {
            Objects.requireNonNull(exit, "exit");
            Objects.requireNonNull(entry, "entry");
        }
    }

    /**
     * The source's exit face and the destination's entry face a beam crosses, each open or not by the same rule
     * {@link #blocked} applies, at this tick's frames and windows.
     *
     * @param source the ship the beam leaves
     * @param from the source slot, world space
     * @param destination the ship it arrives on
     * @param to the destination slot, world space
     * @param tick the tick now, for the windows
     * @return the two faces; {@link Verdict#NONE} for a beam within one ship
     */
    public Verdict verdict(ShipHandle source, WorldPoint from, ShipHandle destination, WorldPoint to, long tick) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        if (source.ship().equals(destination.ship())) {
            return Verdict.NONE;
        }
        return new Verdict(face(source, from, to, Crossing.EXIT, source, destination, tick),
                face(destination, from, to, Crossing.ENTRY, source, destination, tick));
    }

    private Optional<Face> face(ShipHandle ship, WorldPoint from, WorldPoint to, Crossing kind, ShipHandle source,
            ShipHandle destination, long tick) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(ship.ship());
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (field.isEmpty() || !frame.isAvailable()) {
            return Optional.empty();
        }
        ShieldResult<Optional<ShieldRegion>> crossed = kind == Crossing.EXIT
                ? TransportPath.exit(field.orElseThrow().geometry(), frame.orElseThrow(), from, to)
                : TransportPath.entry(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
        if (!crossed.isAvailable() || crossed.orElseThrow().isEmpty()) {
            return Optional.empty();
        }
        ShieldRegion region = crossed.orElseThrow().orElseThrow();
        boolean blocked = crossing(ship, from, to, kind, source, destination, tick).isPresent();
        return Optional.of(new Face(ship.ship(), region, !blocked));
    }

    private Optional<ShieldRegion> heldRegion(ShipHandle ship, WorldPoint from, WorldPoint to, Crossing kind) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(ship.ship());
        if (field.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShieldResult<Optional<ShieldRegion>> crossed = switch (kind) {
            case EXIT -> TransportPath.exit(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
            case ENTRY -> TransportPath.entry(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
            case THROUGH -> TransportPath.passThrough(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
        };
        if (!crossed.isAvailable()) {
            return Optional.empty();
        }
        return crossed.orElseThrow().filter(field.orElseThrow().holding()::contains);
    }

    /** Every other ship whose bubble the beam passes through. */
    private Optional<TransportFaultCode> between(ShipHandle source, WorldPoint from, ShipHandle destination,
            WorldPoint to, long tick) {
        ShipResult<ShipFrame> sourceFrame = state.frameOf(source);
        if (!sourceFrame.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        WorldAabb box = new WorldAabb(sourceFrame.orElseThrow().dimension(),
                new WorldPoint(Math.min(from.x(), to.x()), Math.min(from.y(), to.y()), Math.min(from.z(), to.z())),
                new WorldPoint(Math.max(from.x(), to.x()), Math.max(from.y(), to.y()), Math.max(from.z(), to.z())));
        for (ShipHandle other : fields.candidates(box).orElse(List.of())) {
            if (other.ship().equals(source.ship()) || other.ship().equals(destination.ship())) {
                continue;
            }
            Optional<TransportFaultCode> through = crossing(other, from, to, Crossing.THROUGH, source, destination,
                    tick);
            if (through.isPresent()) {
                return through;
            }
        }
        return Optional.empty();
    }

    private enum Crossing {
        EXIT,
        ENTRY,
        THROUGH
    }

    private Optional<TransportFaultCode> crossing(ShipHandle ship, WorldPoint from, WorldPoint to, Crossing kind,
            ShipHandle source, ShipHandle destination, long tick) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(ship.ship());
        if (field.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        ShieldResult<Optional<ShieldRegion>> crossed = switch (kind) {
            case EXIT -> TransportPath.exit(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
            case ENTRY -> TransportPath.entry(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
            case THROUGH -> TransportPath.passThrough(field.orElseThrow().geometry(), frame.orElseThrow(), from, to);
        };
        if (!crossed.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        Optional<ShieldRegion> region = crossed.orElseThrow();
        if (region.isEmpty()) {
            return Optional.empty();
        }
        boolean holding = field.orElseThrow().holding().contains(region.orElseThrow());
        boolean hostileThroughWindow = windows.isOpen(ship.ship(), region.orElseThrow(), tick)
                && !(friendly(ship.ship(), source.ship()) && friendly(ship.ship(), destination.ship()));
        if (!holding && !hostileThroughWindow) {
            return Optional.empty();
        }
        return Optional.of(switch (kind) {
            case EXIT -> TransportFaultCode.SHIELD_BLOCKED_SOURCE;
            case ENTRY -> TransportFaultCode.SHIELD_BLOCKED_DESTINATION;
            case THROUGH -> TransportFaultCode.SHIELD_BLOCKED_PATH;
        });
    }

    private boolean friendly(ShipKey a, ShipKey b) {
        return a.equals(b) || affiliation.friendly(a, b);
    }
}
