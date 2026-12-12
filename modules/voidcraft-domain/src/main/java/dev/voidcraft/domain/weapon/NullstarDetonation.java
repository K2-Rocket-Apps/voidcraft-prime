package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.BlastShell;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.weapon.NullstarCorridor;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Mutable per-detonation state owned by {@link NullstarDetonationSystem}; game thread only. */
final class NullstarDetonation {

    enum Phase { PUNCH, SPLASH, CLOSING }

    /** A submitted pulse awaiting its engine outcome. */
    record Pending(boolean volume, int energy, Optional<ShipKey> splash) {
        Pending(boolean volume, int energy) {
            this(volume, energy, Optional.empty());
        }
    }

    /**
     * One ship's radial splash: a ball about a ship-local centre, worked through band by band
     * ({@link dev.voidcraft.model.damage.ExplosionVolume#shells}), one pulse a tick. A band is left only when a pulse
     * walked every cell of it with energy to spare; a pulse that ran dry or reached the plan's unit ceiling is
     * followed by another over the same band. All geometry is ship-local and re-projected through the ship's
     * current frame for every pulse, so a hull that moves or turns is still struck where it was struck.
     */
    static final class ShipSplash {
        final ShipHandle ship;
        /** The ship's frame when the splash began; used only when the engine cannot supply a current one. */
        final ShipFrame anchor;
        /** Centre of the cell the ball is centred on. */
        final ModelPoint centre;
        /** Where the pulse meets the ship (the shield boundary is tested on {@code origin -> entry}). */
        final ModelPoint entry;
        final ModelPoint origin;
        final ModelVector incoming;
        final int radius;
        final List<BlastShell> shells;
        int shell;
        int pulses;
        int refused;
        boolean pending;
        long pendingSince;
        boolean finished;

        ShipSplash(ShipHandle ship, ShipFrame anchor, ModelPoint centre, ModelPoint entry, ModelPoint origin,
                ModelVector incoming, int radius, List<BlastShell> shells) {
            this.ship = ship;
            this.anchor = anchor;
            this.centre = centre;
            this.entry = entry;
            this.origin = origin;
            this.incoming = incoming;
            this.radius = radius;
            this.shells = shells;
        }

        /** @return whether every band has been walked through */
        boolean gutted() {
            return shell >= shells.size();
        }
    }

    final ProjectileKey key;
    final ComponentGrade grade;
    final NullstarTuning tuning;
    final DimensionKey dimension;
    final WorldPoint contact;
    final WorldVector forward;
    final Optional<ShipHandle> struck;
    final Optional<DamageProvenance> provenance;
    final NullstarLedger ledger;
    final int punch;
    final List<int[]> offsets;
    final Map<Long, Pending> pending = new HashMap<>();
    /** Every ship this detonation is splashing, the struck one first. */
    final Map<ShipKey, ShipSplash> splashes = new LinkedHashMap<>();
    /** The struck ship's frame at contact; an identity frame when there is none. */
    ShipFrame anchor;
    /** True while {@link #anchor} is the world's own frame because the struck ship had no bound frame yet. */
    boolean worldAnchored;
    /** The round reached the struck hull from inside her bubble: no pulse of it is charged to her field. */
    boolean fromInsideField;
    /** The launcher of a round that went off before it armed: its wave strikes nothing of her. */
    Optional<ShipKey> sparedLauncher = Optional.empty();
    /** The contact, the corridor axis and its lateral basis in the struck ship's own space. */
    ModelPoint contactLocal;
    ModelVector forwardLocal;
    ModelVector uLocal;
    ModelVector vLocal;
    /** Along-axis extent (ship-local metres from the contact) of every cell the punch corridor struck. */
    double spanNear = Double.POSITIVE_INFINITY;
    double spanFar = Double.NEGATIVE_INFINITY;
    int punchPending;
    long punchEndedAt = Long.MIN_VALUE;
    Phase phase = Phase.PUNCH;
    int nextPulse;
    /** Set when a step faulted: the remainder is booked refused at close. */
    boolean forced;
    long closeAtTick = Long.MIN_VALUE;
    /** False while a reporting wave sink still spends this detonation's pool. */
    boolean waveDone = true;
    /** Safety close if a reporting sink never answers. */
    long waveDeadline = Long.MAX_VALUE;
    /** Where the wave began, for the shield test of a ship the wave reaches. */
    WorldPoint waveOrigin;

    NullstarDetonation(
            ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension, WorldPoint contact,
            WorldVector forward, Optional<ShipHandle> struck, Optional<DamageProvenance> provenance,
            ShipFrame anchor) {
        this.key = key;
        this.grade = grade;
        this.tuning = NullstarTuning.of(grade);
        this.dimension = dimension;
        this.contact = contact;
        this.forward = forward;
        this.struck = struck;
        this.provenance = provenance;
        this.ledger = NullstarLedger.open(budget);
        this.punch = NullstarCorridor.punchShare(budget);
        this.offsets = NullstarCorridor.lateralOffsets(tuning);
        anchorTo(anchor);
        this.waveOrigin = contact;
    }

    /**
     * Expresses the contact and the corridor axis in {@code frame}'s ship-local space. Called at contact, and once
     * more if the struck ship had no bound frame then (her geometry was held in world space until she had one).
     */
    void anchorTo(ShipFrame frame) {
        this.anchor = frame;
        this.contactLocal = frame.toModel(contact);
        ModelVector axis = frame.toModel(forward);
        double length = Math.sqrt(axis.x() * axis.x() + axis.y() * axis.y() + axis.z() * axis.z());
        this.forwardLocal = axis.scaled(1.0 / length);
        WorldVector[] basis = NullstarCorridor.basis(
                new WorldVector(forwardLocal.x(), forwardLocal.y(), forwardLocal.z()));
        this.uLocal = new ModelVector(basis[0].x(), basis[0].y(), basis[0].z());
        this.vLocal = new ModelVector(basis[1].x(), basis[1].y(), basis[1].z());
    }

    String causeRef() {
        return NullstarDetonationSystem.CAUSE_PREFIX + key;
    }
}
