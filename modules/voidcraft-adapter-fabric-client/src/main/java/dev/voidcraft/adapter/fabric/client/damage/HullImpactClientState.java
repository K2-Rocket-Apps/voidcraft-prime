package dev.voidcraft.adapter.fabric.client.damage;

import dev.voidcraft.client.damage.HullImpactEffects;
import dev.voidcraft.client.damage.HullImpactSparkBudget;
import java.util.Optional;

/**
 * The client's one live {@link HullImpactEffects} store, its own tick clock, and the last hull
 * impact this player was told which system it struck.
 *
 * <p>A private counter rather than {@code Level#getGameTime}, for the same reason
 * {@code ShieldImpactClientState} keeps one: effect lifetimes are a presentation concern, and a
 * frozen or paused world must not leave a spark burned onto a hull forever.
 *
 * <p>Client-thread confined. Every method here is called from the client tick, which in Minecraft
 * is the same thread the render callbacks run on; the network receiver hands its work over with
 * {@code execute} rather than touching this state from the netty thread.
 */
public final class HullImpactClientState {

    private static final HullImpactEffects EFFECTS = new HullImpactEffects();
    private static final HullImpactSparkBudget SPARK_BUDGET = new HullImpactSparkBudget();

    private static long clientTick;
    private static Optional<StationReadout> lastStationReadout = Optional.empty();

    private HullImpactClientState() {
    }

    /**
     * The live effect store.
     *
     * @return the store
     */
    public static HullImpactEffects effects() {
        return EFFECTS;
    }

    /**
     * The live particle budget a burst is granted against.
     *
     * @return the budget
     */
    public static HullImpactSparkBudget sparkBudget() {
        return SPARK_BUDGET;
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
     * Records the most recent hull impact this player was entitled to see the struck system of.
     *
     * <p>Only ever set from a payload {@code HullImpactPacket.Payload.hasSystem()} says is present
     * — the server already decided this player's seat holds {@code CommandDomain.DAMAGE_CONTROL}
     * on the struck ship before sending it, so nothing here re-derives that entitlement.
     *
     * @param readout the readout
     */
    public static void acceptStationReadout(StationReadout readout) {
        lastStationReadout = Optional.of(readout);
    }

    /**
     * The last station readout received, if any, and if it has not yet aged out.
     *
     * @return the readout, empty once {@link StationReadout#tick()} is more than
     *     {@code maxAgeTicks} behind the current clock
     */
    public static Optional<StationReadout> lastStationReadout(long maxAgeTicks) {
        return lastStationReadout.filter(readout -> clientTick - readout.tick() <= maxAgeTicks);
    }

    /**
     * Drops every effect and the last readout.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a spark
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away.
     */
    public static void reset() {
        EFFECTS.clear();
        SPARK_BUDGET.reset();
        lastStationReadout = Optional.empty();
    }

    /**
     * One entitled "which region, which system" readout, timestamped for staleness.
     *
     * @param shipId the struck ship's Valkyrien Skies id
     * @param regionOrdinal the struck {@code ShieldRegion}'s ordinal
     * @param systemNamespace the struck system type's namespace
     * @param systemPath the struck system type's path
     * @param tick the client tick it was received on
     */
    public record StationReadout(
            long shipId, int regionOrdinal, String systemNamespace, String systemPath, long tick) {
    }
}
