package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.client.weapon.WeaponImpactSparkBudget;
import java.lang.ref.WeakReference;
import java.util.Optional;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * The client's one live {@link ShieldImpactEffects} store and its own tick clock.
 *
 * <p>A private counter rather than {@code Level#getGameTime} on purpose: effect lifetimes are a
 * presentation concern, and a world whose game time is frozen — {@code /tick freeze}, a paused
 * singleplayer world — must not leave a ripple burned onto a hull forever. This clock advances
 * with the client, so an effect always ages and always expires.
 *
 * <p>Client-thread confined. Every method here is called from the client tick or the render
 * thread, which in Minecraft are the same thread; the network receiver hands its work over with
 * {@code execute} rather than touching the store from the netty thread.
 */
public final class ShieldImpactClientState {

    private static final ShieldImpactEffects EFFECTS = new ShieldImpactEffects();

    /** What the Plasma shield is in the middle of showing of those effects. */
    private static final PlasmaEvents PLASMA = new PlasmaEvents();

    /**
     * How long a ship with live effects may be missing from the client before its effects are
     * dropped: two seconds, well past a load or an impact packet that beat its ship, well short of
     * a held look lingering over the place a deleted ship used to be.
     */
    static final int ABSENT_SHIP_GRACE_TICKS = 40;

    /**
     * Sparks at a shield impact: at most sixteen for one hit and thirty-two in one tick, whatever
     * the fire rate, so a barrage costs the particle engine a constant.
     */
    private static final WeaponImpactSparkBudget SPARK_BUDGET = new WeaponImpactSparkBudget(16, 32);

    private static long clientTick;
    private static WeakReference<Object> observedLevel = new WeakReference<>(null);
    private static boolean inLevel;
    private static long aboardShipId;
    private static boolean aboardKnown;
    private static long aboardResolvedAtTick = Long.MIN_VALUE;
    private static int aboardResolvedFor = Integer.MIN_VALUE;

    private ShieldImpactClientState() {
    }

    /**
     * The ship the given entity is aboard, resolved at most once per client tick.
     *
     * <p>The underlying Valkyrien Skies lookup is a spatial query. Both the HUD overlay and the
     * viewscreen ask this question, and both run per frame rather than per tick, so caching it on
     * the tick clock keeps the query rate at the simulation rate instead of the frame rate.
     *
     * <p>The cache is keyed on both the tick and the entity, so a second caller in the same tick
     * asking about a different entity gets that entity's answer rather than the first one's.
     *
     * @param entity the viewer, may be null
     * @return the ship's id, empty when the entity is not aboard a ship
     */
    public static Optional<Long> aboard(Entity entity) {
        if (entity == null) {
            return Optional.empty();
        }
        if (aboardResolvedAtTick != clientTick || aboardResolvedFor != entity.getId()) {
            Optional<Long> resolved = VsClientShipTransforms.shipCarrying(entity);
            aboardKnown = resolved.isPresent();
            aboardShipId = resolved.orElse(0L);
            aboardResolvedAtTick = clientTick;
            aboardResolvedFor = entity.getId();
        }
        return aboardKnown ? Optional.of(aboardShipId) : Optional.empty();
    }

    /**
     * The live effect store.
     *
     * @return the store
     */
    public static ShieldImpactEffects effects() {
        return EFFECTS;
    }

    /** @return what the Plasma shield is in the middle of showing */
    static PlasmaEvents plasma() {
        return PLASMA;
    }

    /**
     * The current client tick.
     *
     * @return a monotonically increasing count of client ticks since launch
     */
    public static long tick() {
        return clientTick;
    }

    /** Advances the clock. Called once per client tick. */
    public static void advanceTick() {
        clientTick++;
    }

    /**
     * Drops the effects of every ship the level can no longer place, once it has been gone for
     * {@link #ABSENT_SHIP_GRACE_TICKS}. Called once per client tick.
     *
     * <p>{@code forget} existed and nothing called it, so a ship deleted by {@code scenario stop}
     * or left behind in another dimension kept its collapsed-dark patch in the store until the
     * session ended.
     *
     * @param level the client's level, may be null
     */
    public static void pruneAbsentShips(Level level) {
        if (level == null) {
            return;
        }
        EFFECTS.pruneAbsentShips(ship -> VsClientShipTransforms.isLoaded(level, ship), clientTick,
                ABSENT_SHIP_GRACE_TICKS);
    }

    /**
     * Resets the store when the client's level becomes a different instance or goes away, the
     * dimension-change leg {@code WeaponFireClientState#observeLevel} already gives the beams:
     * Fabric publishes no client dimension-change event, and neither connection callback fires when
     * a portal swaps the level.
     *
     * @param level the client's current level, may be null
     */
    public static void observeLevel(Object level) {
        if (level == null) {
            if (inLevel) {
                inLevel = false;
                observedLevel = new WeakReference<>(null);
                reset();
            }
            return;
        }
        if (inLevel && observedLevel.get() == level) {
            return;
        }
        inLevel = true;
        observedLevel = new WeakReference<>(level);
        reset();
    }

    /**
     * How many sparks one impact may spawn this tick.
     *
     * @param requested what the impact asks for
     * @return what the per-impact and per-tick caps allow
     */
    public static int grantSparks(int requested) {
        return SPARK_BUDGET.grant(requested, clientTick);
    }

    /** Whether any effect is currently live, the cheap early-out every per-frame hook takes. */
    public static boolean idle() {
        return EFFECTS.activeCount(clientTick) == 0;
    }

    /**
     * Drops every effect.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a ripple
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away, and
     * an id that no longer resolves would otherwise sit in the store until it aged out.
     */
    public static void reset() {
        EFFECTS.clear();
        PLASMA.clear();
        SPARK_BUDGET.reset();
        aboardKnown = false;
        aboardResolvedAtTick = Long.MIN_VALUE;
        aboardResolvedFor = Integer.MIN_VALUE;
    }
}
