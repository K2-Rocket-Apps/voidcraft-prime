package dev.voidcraft.model.weapon;

import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Server-authoritative living bodies on an energy weapon's path (ADR-0149). The adapter reads Minecraft's own
 * entities and hitboxes, never loads a chunk, and decides who may be harmed by whom; the domain decides only how a
 * shot's energy is shared between them and whatever stops it.
 */
public interface EntityImpactPort {

    /** Runtime ids can be reused across a restart. Only a persistent actor may own a queued blast share. */
    default Optional<UUID> persistentActor(DimensionKey dimension, long bodyId) {
        return Optional.empty();
    }

    /**
     * One body a segment passes through.
     *
     * @param body its identity, entry along the segment and capacity
     * @param point where the segment enters its hitbox, world space
     * @param ownerPoint shared position for assigning radial contacts to one hull and distance band
     */
    record BodyHit(BodyInterception.Body body, WorldPoint point, WorldPoint ownerPoint) {
        public BodyHit(BodyInterception.Body body, WorldPoint point) {
            this(body, point, point);
        }

        public BodyHit {
            Objects.requireNonNull(ownerPoint, "ownerPoint");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(point, "point");
        }
    }

    /**
     * Every living body the segment enters that this attacker may affect, nearest first, at most
     * {@link dev.voidcraft.model.damage.PersonnelCombatTuning#MAX_BODIES_PER_SHOT}. A body the attacker may not harm
     * (PvP off, a team mate, a match ally, a creative or spectating player) is not returned: the shot passes it.
     *
     * @param dimension the dimension both points are in
     * @param from segment start
     * @param to segment end
     * @param effect what the shot does to a body, which sets each body's capacity
     * @param shooter an entity the shot cannot strike (the person holding the weapon), if any
     * @param provenance who fired
     * @return the bodies
     */
    List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to, PersonnelEffect effect,
            Optional<UUID> shooter, Optional<DamageProvenance> provenance);

    /**
     * Every living body within a sphere this attacker may affect (Nullstar radial crew sweep),
     * nearest first. Same harm rules as {@link #bodiesOn}; {@code entry} is 0 for each.
     *
     * @param dimension the dimension
     * @param centre sphere centre, world space
     * @param radiusMetres sphere radius
     * @param effect what the energy does, which sets capacity
     * @param provenance who fired
     * @return the bodies; empty by default
     */
    default List<BodyHit> bodiesWithin(DimensionKey dimension, WorldPoint centre, double radiusMetres,
            PersonnelEffect effect, Optional<DamageProvenance> provenance) {
        return List.of();
    }

    /**
     * Applies absorbed energy to one body found by {@link #bodiesOn} this tick, re-resolving it first.
     *
     * @param dimension its dimension
     * @param bodyId the id {@link #bodiesOn} gave it
     * @param energy the energy it stopped, positive
     * @param effect lethal or stun
     * @param from where the shot came from, world space, for knockback and the hurt direction
     * @param provenance who fired
     * @param shipBeam true for a ship-mounted weapon, false for a handheld one (the damage type)
     * @return true when the effect was applied
     */
    boolean strike(DimensionKey dimension, long bodyId, int energy, PersonnelEffect effect, WorldPoint from,
            Optional<DamageProvenance> provenance, boolean shipBeam);

    /** Radial contacts for an admitted ship blast, sorted against hull cells by the damage planner. */
    default List<BodyHit> splash(DimensionKey dimension, WorldPoint centre, double radius,
            Optional<DamageProvenance> provenance) {
        return List.of();
    }

    default int radial(DimensionKey dimension, long id, int eu, WorldPoint origin,
            Optional<DamageProvenance> provenance) {
        return strike(dimension, id, eu, PersonnelEffect.LETHAL, origin, provenance, true) ? eu : 0;
    }

    /** A provisional debit must be reversible until the enclosing hull plan has committed. */
    interface FieldDebit {
        void rollback();
        void publish();
    }

    default Optional<FieldDebit> reserve(DimensionKey dimension, BodyInterception.Share share, boolean heavy) {
        return Optional.empty();
    }

    default boolean valid(DimensionKey dimension, BodyInterception.Share share) {
        return share.body().field().isEmpty();
    }

    /** Recheck permission and spendable capacity at the hull transaction boundary. */
    default boolean valid(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
            WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam) {
        return valid(dimension, share);
    }

    default boolean commit(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
            WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam, boolean ax) {
        return share.body().field().isEmpty() && strike(dimension, share.body().id(), share.absorbed(),
                effect, origin, provenance, shipBeam);
    }

    /** @return a port with no bodies, for pure-domain callers without a Minecraft world */
    static EntityImpactPort none() {
        return NoBodies.INSTANCE;
    }

    /** The empty port. */
    enum NoBodies implements EntityImpactPort {
        INSTANCE;

        @Override
        public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to, PersonnelEffect effect,
                Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
            return List.of();
        }

        @Override
        public boolean strike(DimensionKey dimension, long bodyId, int energy, PersonnelEffect effect,
                WorldPoint from, Optional<DamageProvenance> provenance, boolean shipBeam) {
            return false;
        }
    }
}
