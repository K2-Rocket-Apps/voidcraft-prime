package dev.voidcraft.domain.weapon.personal;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.damage.PersonnelCauses;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalShotRequest;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Authoritative handheld phaser fire (ADR-0149).
 *
 * <p>A shot reaches here already paid for: the server took its energy from the weapon's own state when the holder
 * pulled the trigger. It is resolved in P7, after this tick's ship frames and shields are bound and before the damage
 * engine resolves its queue, by exactly the rules a ship-mounted beam follows: the first charged shield face it
 * enters ({@link ShipSegmentSweep#firstField}), the first ship cell ({@link ShipSegmentSweep#firstContact}), the
 * first world block ({@link WorldBlockImpactPort#firstHit}) and every living body before whichever of those comes
 * first ({@link EntityImpactPort}), each body taking its share in path order. What reaches a ship is an ordinary
 * {@link DamageRequest}: ray, primary, origin at the shooter's eye. So a shot from outside meets the shield, then
 * the polarized hull, then the plating; a shot fired from inside her bubble and her rooms meets the plating it is aimed
 * at; and the material decides, by its armour class, whether the energy does anything at all.
 *
 * <p><b>Every setting is physical.</b> A stun shot is resolved exactly like this, with its own energy: it stops at a
 * field, drains it, and breaks what its energy can break. Only a living body treats its energy differently, as a dose.
 *
 * <p>Game thread only.
 */
@CalledOn(ThreadRole.GAME)
public final class PersonalWeaponSystem {

    /**
     * The fixed shield frequency every handheld phaser emits, in tenths of a GHz. A personal weapon has no tunable
     * emitter: letting a player dial a frequency would let a pistol match a ship's shields.
     */
    public static final int PERSONAL_FREQUENCY_DECI_GHZ = 500;

    /** The most shots one tick resolves; the rest wait for the next tick, in order. */
    public static final int MAX_SHOTS_PER_TICK = 256;

    /** The most shots held waiting; a shot past it is dropped and counted. */
    public static final int MAX_QUEUED = 1024;

    private final DamageEngine damage;
    private final AxShipStress stress;
    private final ShipStatePort shipState;
    private final ShipBlockPort blocks;
    private final ShipLocatorPort locator;
    private final ShieldFieldLookup fields;
    private final MaterialCatalog worldMaterials = ProductionMaterialCatalog.create();
    private final Deque<PersonalShotRequest> queue = new ArrayDeque<>();
    private final List<Consumer<PersonalShotOutcome>> observers = new ArrayList<>();
    private WorldBlockImpactPort worldBlocks = WorldBlockImpactPort.none();
    private EntityImpactPort entities = EntityImpactPort.none();
    private long dropped;
    private long observerFailures;
    private long resolvedShots;
    private long failures;

    /**
     * @param damage the pipeline every ship hit is submitted to
     * @param shipState each ship's live frame
     * @param blocks each ship's cell reads
     * @param locator the world-to-ship lookup
     * @param fields where each ship's shield field stands
     */
    public PersonalWeaponSystem(DamageEngine damage, ShipStatePort shipState, ShipBlockPort blocks,
            ShipLocatorPort locator, ShieldFieldLookup fields) {
        this.damage = Objects.requireNonNull(damage, "damage");
        stress = new AxShipStress(damage);
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.fields = Objects.requireNonNull(fields, "fields");
    }

    public void observeAx(java.util.function.Consumer<dev.voidcraft.model.personal.AxReport> sink,
            java.util.function.IntSupplier stride) {
        stress.observe(sink, stride);
    }

    /** @param port the ordinary-world adapter, installed before the first tick */
    public void useWorldBlocks(WorldBlockImpactPort port) {
        this.worldBlocks = Objects.requireNonNull(port, "port");
    }

    /** @param port the living-body adapter, installed before the first tick */
    public void useEntities(EntityImpactPort port) {
        this.entities = Objects.requireNonNull(port, "port");
    }

    /** @param observer told every resolved shot, for presentation and the shooter's feedback */
    public void addObserver(Consumer<PersonalShotOutcome> observer) {
        observers.add(Objects.requireNonNull(observer, "observer"));
    }

    /**
     * Queues a paid-for shot for this tick's P7.
     *
     * @param request the shot
     * @return false when the queue was full and the shot was dropped
     */
    public boolean submit(PersonalShotRequest request) {
        Objects.requireNonNull(request, "request");
        if (queue.size() >= MAX_QUEUED) {
            dropped = dropped == Long.MAX_VALUE ? dropped : dropped + 1;
            return false;
        }
        queue.addLast(request);
        return true;
    }

    /**
     * Resolves the queued shots, oldest first, at most {@link #MAX_SHOTS_PER_TICK}.
     *
     * @return each shot's outcome, in order
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<PersonalShotOutcome> resolve() {
        stress.tick();
        List<PersonalShotOutcome> outcomes = new ArrayList<>();
        for (int count = 0; count < MAX_SHOTS_PER_TICK && !queue.isEmpty(); count++) {
            PersonalShotRequest shot = queue.pollFirst();
            PersonalShotOutcome outcome;
            try {
                outcome = resolveOne(shot);
            } catch (RuntimeException failed) {
                // A world or body adapter that throws must not take the server tick (and every later shot) with it:
                // the shot was paid for, and it is reported as having met nothing.
                failures = failures == Long.MAX_VALUE ? failures : failures + 1;
                outcome = new PersonalShotOutcome(shot, PersonalShotOutcome.End.MISS, shot.origin(), 0,
                        Optional.empty(), false);
            }
            outcomes.add(outcome);
            resolvedShots = resolvedShots == Long.MAX_VALUE ? resolvedShots : resolvedShots + 1;
            for (Consumer<PersonalShotOutcome> observer : observers) {
                try {
                    observer.accept(outcome);
                } catch (RuntimeException failed) {
                    observerFailures = observerFailures == Long.MAX_VALUE ? observerFailures : observerFailures + 1;
                }
            }
        }
        return outcomes;
    }

    /** @return shots waiting */
    public int queued() {
        return queue.size();
    }

    /** @return shots dropped because the queue was full */
    public long dropped() {
        return dropped;
    }

    /** @return observers that threw */
    public long observerFailures() {
        return observerFailures;
    }

    /** @return shots whose resolution threw and were reported as meeting nothing */
    public long failures() {
        return failures;
    }

    /** @return shots resolved since the server started */
    public long resolvedShots() {
        return resolvedShots;
    }

    private PersonalShotOutcome resolveOne(PersonalShotRequest shot) {
        WorldPoint from = shot.origin();
        WorldPoint to = shot.reach();
        var dimension = shot.dimension();
        Optional<ShipSegmentSweep.Contact> hull = ShipSegmentSweep.firstContact(
                locator, shipState, blocks, dimension, from, to, ignored -> true);
        Optional<ShipSegmentSweep.FieldContact> field = ShipSegmentSweep.firstField(
                locator, shipState, fields, dimension, from, to, ignored -> true)
                .filter(contact -> hull.map(block -> contact.entry() <= block.entry()).orElse(true));
        Optional<WorldBlockImpactPort.Hit> world = worldBlocks.firstHit(dimension, from, to)
                .filter(hit -> field.map(contact -> hit.entry() < contact.entry()).orElse(true))
                .filter(hit -> hull.map(contact -> hit.entry() < contact.entry()).orElse(true));
        double stopEntry = world.map(WorldBlockImpactPort.Hit::entry)
                .or(() -> field.map(ShipSegmentSweep.FieldContact::entry))
                .or(() -> hull.map(ShipSegmentSweep.Contact::entry))
                .orElse(Double.POSITIVE_INFINITY);

        int energy = shot.shot().energyEu();
        List<EntityImpactPort.BodyHit> bodies = entities.bodiesOn(dimension, from, to, shot.setting().effect(),
                Optional.of(shot.shooter()), shot.provenance());
        BodyInterception.Result shared = BodyInterception.distribute(
                energy, bodies.stream().map(EntityImpactPort.BodyHit::body).toList(), stopEntry, share -> {
                    if (shot.probe()) return true;
                    boolean paid = entities.commit(dimension, share, shot.setting().effect(), from,
                            shot.provenance(), false, shot.annihilator());
                    return paid;
                });
        int bodiesStruck = (int) shared.shares().stream().filter(s -> s.body().field().isEmpty()).count();
        Optional<WorldPoint> first = shared.shares().stream()
                .filter(s -> s.body().field().isEmpty()).findFirst()
                .map(share -> along(from, to, share.body().entry()));
        if (shared.stopped()) {
            var last = shared.shares().get(shared.shares().size() - 1);
            var end = last.body().field().isPresent() ? PersonalShotOutcome.End.SHIELD
                    : PersonalShotOutcome.End.PERSONNEL;
            return new PersonalShotOutcome(shot, end, along(from, to,
                    shared.stoppedAt()), bodiesStruck, Optional.empty(), false, first);
        }
        energy = shared.remaining();

        if (world.isPresent()) {
            WorldBlockImpactPort.Hit hit = world.orElseThrow();
            // Terrain has no persistent integrity: one shot either defeats a fresh block of its material or stops,
            // exactly as a ship beam's does; the adapter rechecks breakability and every protection.
            if (!shot.probe() && hit.breakable() && hit.blockType().isPresent() && PenetrationMath.strike(
                    energy, worldMaterials.profileOf(hit.blockType().orElseThrow())).destroyed()) {
                worldBlocks.breakBlock(dimension, hit, shot.provenance());
            }
            return new PersonalShotOutcome(shot, PersonalShotOutcome.End.TERRAIN, hit.point(), bodiesStruck,
                    Optional.empty(), false, first);
        }
        if (field.isPresent()) {
            ShipSegmentSweep.FieldContact contact = field.orElseThrow();
            boolean submitted = submit(shot, contact.ship(), contact.strikePoint(from, to), energy, contact.entry());
            return new PersonalShotOutcome(shot, PersonalShotOutcome.End.SHIELD, along(from, to, contact.entry()),
                    bodiesStruck, Optional.of(contact.ship().ship().value()), submitted, first);
        }
        if (hull.isPresent()) {
            ShipSegmentSweep.Contact contact = hull.orElseThrow();
            boolean submitted = submit(shot, contact.ship(), contact.point(), energy, contact.entry());
            return new PersonalShotOutcome(shot, PersonalShotOutcome.End.HULL, along(from, to, contact.entry()),
                    bodiesStruck, Optional.of(contact.ship().ship().value()), submitted, first);
        }
        return new PersonalShotOutcome(shot, PersonalShotOutcome.End.MISS, to, bodiesStruck, Optional.empty(), false,
                first, energy);
    }

    private boolean submit(PersonalShotRequest shot, ShipHandle ship, WorldPoint impact, int energy, double entry) {
        if (shot.ax().isPresent()) {
            return stress.contact(shot, ship, impact, energy, entry);
        }
        Optional<Long> frameVersion = damage.boundFrameVersion(ship);
        if (frameVersion.isEmpty() || energy <= 0) {
            // A ship with no frame this tick still stopped the beam: it is physically there.
            return false;
        }
        // What is left of the shot's reach past where it met her, so a shot cannot reach further inside a hull than
        // its own range from the muzzle.
        int travel = Math.max(1, (int) Math.ceil(shot.shot().rangeMetres() * (1.0 - Math.max(0.0, Math.min(1.0,
                entry)))));
        DamageRequest request = new DamageRequest(
                ship, frameVersion.orElseThrow(), impact, shot.origin(), Optional.of(shot.direction()),
                energy, PERSONAL_FREQUENCY_DECI_GHZ, DamageKind.RAY, DamageIngress.PRIMARY, 0, travel,
                PersonnelCauses.of(shot.setting().key(), shot.family().name().toLowerCase(java.util.Locale.ROOT)),
                damage.mintRequestSequence(ship), shot.provenance())
                .withShieldSource(ShieldHitSource.PHASER)
                .withRayEntry(shot.origin().plus(shot.direction().scaled(shot.shot().rangeMetres() * entry)));
        DamageResult<QueuedDamage> result = damage.submit(DamageOrigin.SERVER, request);
        return result.isAvailable();
    }

    private static WorldPoint along(WorldPoint from, WorldPoint to, double fraction) {
        double t = Double.isFinite(fraction) ? Math.max(0.0, Math.min(1.0, fraction)) : 1.0;
        return new WorldPoint(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                from.z() + (to.z() - from.z()) * t);
    }
}
