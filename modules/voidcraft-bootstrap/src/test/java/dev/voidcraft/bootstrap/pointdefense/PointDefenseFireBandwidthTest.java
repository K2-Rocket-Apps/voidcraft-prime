package dev.voidcraft.bootstrap.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What point-defense fire costs <b>one observer</b>, measured rather than estimated, against
 * ADR-0003's per-observer network budgets.
 *
 * <p>The numbers that govern it, from {@code verification/issue-3-scale-and-budgets}: at
 * {@code tier-l-capital} an observer's whole Voidcraft traffic is budgeted at 24 KiB/s mean and
 * 64 KiB/s p95, the tier itself is <b>six active ships</b>, and this channel belongs to the
 * {@code high-rate-presentation} stream class, allowed 35% of that — 8.4 KiB/s mean. Thruster
 * exhaust already takes 3.94 KiB/s of it at the tier (ADR-0042).
 *
 * <p><b>Driven through the real system, not a synthetic emitter.</b> The fixture runs the true
 * P3-to-P7 sequence — demand, topology, allocation, heat and cooldown, engage — for an array of
 * real mounts fed by real generators, against a stream of incoming rounds topped up every tick so a
 * mount that is ready always has something to shoot at. What limits the fire rate is therefore what
 * limits it in the game: each mount's cooldown, its heat, and the power delivered to it, none of which
 * this test chooses. The byte count is {@link PointDefenseFirePacket#wireBytes} — the packet body
 * plus Minecraft's own custom-payload framing, because a per-observer budget is spent on what the
 * connection carries and not on what the encoder emits — which {@code PointDefenseFirePacketTest}
 * pins against the real encoder byte for byte. This module may not name
 * {@code net.minecraft.network}, so it cannot encode a packet itself.
 *
 * <p><b>Two arrays, because phase decides the packet count.</b> A volley is one packet per ship per
 * tick, so an array whose mounts fire in step pays fewer headers than one whose mounts are spread
 * across the cooldown. The staggered array is the worse case and is the one measured at the tier.
 *
 * <p><b>What the fixture is, and is not.</b> It keeps six rounds in flight at all times, far more than
 * any launcher fleet could supply, so every mount that is ready has a target and the array is limited
 * only by its own cooldown, heat and power. That makes it an <i>upper bound</i> on what an array of
 * this size can cost, which is what a budget needs, and not a forecast of a typical engagement — a
 * realistic salvo is a few rounds a second and costs a small fraction of these figures. The bound
 * does depend on how many mounts a hull carries, which the model does not cap; ADR-0043 says so.
 */
class PointDefenseFireBandwidthTest {

    private static final int TICKS_PER_SECOND = 20;
    private static final int MEASURED_SECONDS = 30;

    /** A heavy array: a capital hull with this many point-defense mounts. */
    private static final int ARRAY_MOUNTS = 32;

    /** ADR-0003, {@code tier tier-l-capital}: how many ships are active at this tier. */
    private static final int L_CAPITAL_SHIPS = 6;

    /** ADR-0003, {@code network tier-l-capital}: the per-observer mean for all Voidcraft traffic. */
    private static final double L_CAPITAL_MEAN_KIB_S = 24.0;

    /** ADR-0003, {@code network tier-l-capital}: the per-observer p95. */
    private static final double L_CAPITAL_P95_KIB_S = 64.0;

    /** ADR-0003, {@code stream-class high-rate-presentation}: this channel's class share. */
    private static final double HIGH_RATE_PRESENTATION_SHARE = 0.35;

    /**
     * The largest fraction of an observer's <i>whole</i> per-observer budget any one presentation
     * channel may take at this tier, mean and p95 alike.
     *
     * <p>Half. This is a fence against regression, not a claim that half is comfortable: it stops a
     * widened payload or a quickened cadence from letting a single channel starve every other one,
     * and it is the number ADR-0003's whole-observer budgets support without inventing a per-channel
     * allocation the ADR does not make. The stricter fact — that at this deliberately saturating
     * fixture the channel exceeds the {@code high-rate-presentation} class's own 35% share — is
     * reported by {@link #aWholeTierIsMeasuredAgainstTheBudgetsAndItsClassShare}, and recorded in
     * ADR-0043 as an open risk with the mitigations sized, rather than gated at a figure chosen to
     * pass.
     */
    private static final double WHOLE_BUDGET_FENCE = 0.5;

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipKey THREAT_OWNER = new ShipKey(999_999L);
    private static final PointDefenseTuning TUNING = PointDefenseTuning.defaults();

    /** Incoming rounds kept in range at all times: under the per-mount candidate limit of eight. */
    private static final int ROUNDS_IN_FLIGHT = 6;

    @Test
    @DisplayName("the array really is engaging continuously, at the rate heat and cooldown allow")
    void theArrayReallyEngagesContinuously() {
        Measurement measured = measure(1, ARRAY_MOUNTS, true);

        // A mount sheds 2 heat a tick and gains 30 an engagement, so once hot its steady-state ceiling
        // is 1 in 15 ticks (1.33 a second); its cooldown alone allows 1 in 11 (1.82 a second). A cold
        // array runs at the cooldown limit until heat trips it, so a 30 second window that starts cold
        // measures between the two. A measurement of an idle array would flatter every figure below,
        // so the rate is asserted rather than assumed.
        double perMountPerSecond = measured.shots() / (double) (ARRAY_MOUNTS * MEASURED_SECONDS);
        assertTrue(perMountPerSecond >= 1.0,
                "the array must be near its thermal ceiling to measure the worst case, measured "
                        + perMountPerSecond + " engagements per mount per second");
        assertTrue(perMountPerSecond <= TICKS_PER_SECOND / (double) (TUNING.cooldownTicks() + 1) + 1e-9,
                "and cannot exceed what its cooldown allows, measured " + perMountPerSecond);
    }

    @Test
    @DisplayName("an array firing in step pays fewer headers than one spread across its cooldown")
    void anArrayInStepPaysFewerHeaders() {
        Measurement staggered = measure(1, ARRAY_MOUNTS, true);
        Measurement inStep = measure(1, ARRAY_MOUNTS, false);

        report("one ship, staggered", staggered);
        report("one ship, in step", inStep);
        assertTrue(inStep.packets() < staggered.packets(),
                "in step " + inStep.packets() + " packets, staggered " + staggered.packets());
        assertTrue(inStep.meanKibPerSecond() < staggered.meanKibPerSecond());
    }

    @Test
    @DisplayName("a whole tier of saturated ships is measured against the whole budget, and against its class share")
    void aWholeTierIsMeasuredAgainstTheBudgetsAndItsClassShare() {
        Measurement tier = measure(L_CAPITAL_SHIPS, ARRAY_MOUNTS, true);

        report("the tier, staggered", tier);
        double classShare = L_CAPITAL_MEAN_KIB_S * HIGH_RATE_PRESENTATION_SHARE;
        System.out.printf(
                "POINT-DEFENSE-BANDWIDTH tier vs ADR-0003: %.1f%% of the %.0f KiB/s mean, %.1f%% of the %.0f KiB/s p95 "
                        + "(peak second %.1f%%), %.0f%% of the %.1f KiB/s high-rate-presentation class share%n",
                100.0 * tier.meanKibPerSecond() / L_CAPITAL_MEAN_KIB_S, L_CAPITAL_MEAN_KIB_S,
                100.0 * tier.p95SecondKibPerSecond() / L_CAPITAL_P95_KIB_S, L_CAPITAL_P95_KIB_S,
                100.0 * tier.peakSecondKibPerSecond() / L_CAPITAL_P95_KIB_S,
                100.0 * tier.meanKibPerSecond() / classShare, classShare);
        assertTrue(tier.meanKibPerSecond() <= L_CAPITAL_MEAN_KIB_S * WHOLE_BUDGET_FENCE,
                "the tier measured " + tier.meanKibPerSecond() + " KiB/s against a fence of "
                        + L_CAPITAL_MEAN_KIB_S * WHOLE_BUDGET_FENCE + " KiB/s of the " + L_CAPITAL_MEAN_KIB_S
                        + " KiB/s mean");
        assertTrue(tier.p95SecondKibPerSecond() <= L_CAPITAL_P95_KIB_S * WHOLE_BUDGET_FENCE,
                "p95 second was " + tier.p95SecondKibPerSecond() + " KiB/s against a fence of "
                        + L_CAPITAL_P95_KIB_S * WHOLE_BUDGET_FENCE + " KiB/s of the " + L_CAPITAL_P95_KIB_S
                        + " KiB/s p95");
        assertTrue(tier.peakSecondKibPerSecond() <= L_CAPITAL_P95_KIB_S,
                "no single second may exceed the p95 itself, was " + tier.peakSecondKibPerSecond());
    }

    @Test
    @DisplayName("aggregating a ship's mounts into one packet per tick is what keeps it inside, not a nicety")
    void aggregatingIsWhatKeepsItInside() {
        Measurement tier = measure(L_CAPITAL_SHIPS, ARRAY_MOUNTS, true);

        double asWeaponFire = weaponFireAlternativeKibPerSecond(tier.shots());

        report("the same shots as one WeaponFirePacket each", asWeaponFire);
        System.out.printf(
                "POINT-DEFENSE-BANDWIDTH per-shot WeaponFirePacket would be %.0f%% of the %.0f KiB/s mean%n",
                100.0 * asWeaponFire / L_CAPITAL_MEAN_KIB_S, L_CAPITAL_MEAN_KIB_S);
        assertTrue(asWeaponFire >= tier.meanKibPerSecond() * 2.0,
                "riding WeaponFirePacket would have cost " + asWeaponFire + " KiB/s against "
                        + tier.meanKibPerSecond() + " KiB/s for the aggregated channel");
        assertTrue(asWeaponFire > L_CAPITAL_MEAN_KIB_S * WHOLE_BUDGET_FENCE,
                "and would have broken the whole-budget fence this channel is held to");
    }

    @Test
    @DisplayName("no packet is ever larger than the shot cap allows")
    void noPacketExceedsTheCap() {
        Measurement tier = measure(L_CAPITAL_SHIPS, ARRAY_MOUNTS, false);

        assertTrue(tier.peakPacketBytes() <= PointDefenseFirePacket.MAX_ENCODED_BYTES
                        + PointDefenseFirePacket.WIRE_OVERHEAD_BYTES,
                "the largest packet was " + tier.peakPacketBytes() + " bytes on the wire");
        assertTrue(tier.peakShots() <= PointDefenseVolleyEvent.MAX_SHOTS);
    }

    // ------------------------------------------------------------------ measurement

    private static void report(String what, Measurement measured) {
        System.out.printf(
                "POINT-DEFENSE-BANDWIDTH %-44s mean %.3f KiB/s  p95 second %.3f  peak second %.3f  packets %d  "
                        + "shots %d  largest packet %d B on the wire%n",
                what, measured.meanKibPerSecond(), measured.p95SecondKibPerSecond(),
                measured.peakSecondKibPerSecond(), measured.packets(), measured.shots(),
                measured.peakPacketBytes());
    }

    private static void report(String what, double kibPerSecond) {
        System.out.printf("POINT-DEFENSE-BANDWIDTH %-44s mean %.3f KiB/s%n", what, kibPerSecond);
    }

    /**
     * What the same shots would have cost as one {@code WeaponFirePacket} each, the way a beam mount
     * is announced: that channel's body plus Minecraft's custom-payload framing, one packet per shot.
     *
     * <p>The framing is the packet id as a one-byte {@code VarInt} and the channel name as a
     * length-prefixed string, the same rule {@code PointDefenseFirePacketTest} pins against the real
     * encoder for this feature's own channel and {@code WeaponFirePacketTest} pins the body of that
     * one against. Computed rather than encoded because this module may not name
     * {@code net.minecraft.network} (ADR-0002 Decision D1), which is also why the point-defense figures
     * use {@link PointDefenseFirePacket#wireBytes}.
     */
    private static double weaponFireAlternativeKibPerSecond(long shots) {
        long wireBytesPerShot = WeaponFirePacket.ENCODED_BYTES + 2 + WeaponFirePacket.CHANNEL.toString().length();
        return shots * wireBytesPerShot / 1024.0 / MEASURED_SECONDS;
    }

    private static Measurement measure(int ships, int mountsPerShip, boolean staggered) {
        List<Array> arrays = new ArrayList<>();
        for (int ship = 0; ship < ships; ship++) {
            arrays.add(new Array(1L + ship, mountsPerShip, staggered));
        }
        long[] bytesPerSecond = new long[MEASURED_SECONDS];
        long totalBytes = 0L;
        long packets = 0L;
        long shots = 0L;
        int peakPacketBytes = 0;
        int peakShots = 0;
        for (int tick = 1; tick <= MEASURED_SECONDS * TICKS_PER_SECOND; tick++) {
            for (Array array : arrays) {
                for (PointDefenseVolleyEvent volley : array.tick(tick)) {
                    int wire = wireBytesOf(array.shipId, volley);
                    bytesPerSecond[(tick - 1) / TICKS_PER_SECOND] += wire;
                    totalBytes += wire;
                    packets++;
                    shots += volley.shots().size();
                    peakPacketBytes = Math.max(peakPacketBytes, wire);
                    peakShots = Math.max(peakShots, volley.shots().size());
                }
            }
        }
        long[] sorted = bytesPerSecond.clone();
        Arrays.sort(sorted);
        long peakSecond = sorted[sorted.length - 1];
        // Nearest-rank p95 of the per-second byte counts.
        long p95Second = sorted[(int) Math.ceil(0.95 * sorted.length) - 1];
        return new Measurement(
                totalBytes / 1024.0 / MEASURED_SECONDS, peakSecond / 1024.0, p95Second / 1024.0, packets, shots,
                peakPacketBytes, peakShots);
    }

    /**
     * What one volley costs the connection: the packet's own accounting, which {@code
     * PointDefenseFirePacketTest} pins against the real encoder byte for byte, plus the custom-payload
     * framing it also pins.
     */
    private static int wireBytesOf(long shipId, PointDefenseVolleyEvent volley) {
        return PointDefenseFirePacket.wireBytes(
                PointDefenseFireBroadcastHook.payloadOf(shipId, volley).shots().size());
    }

    private record Measurement(
            double meanKibPerSecond, double peakSecondKibPerSecond, double p95SecondKibPerSecond, long packets,
            long shots, int peakPacketBytes, int peakShots) {
    }

    // ------------------------------------------------------------------ the fixture

    /**
     * One ship's array: real generators, real mounts, the real system, and a hook that records what
     * the system announces. Each ship has its own registries so ships are independent, as they are on
     * a server, and each is its own observer-visible source of traffic.
     */
    private static final class Array {

        private final long shipId;
        private final ShipKey ship;
        private final ComponentRegistry registry;
        private final PowerNetworkSystem topology;
        private final PowerAllocationSystem allocation;
        private final ProjectileRegistry projectiles = new ProjectileRegistry();
        private final PointDefenseSystem system;
        private final List<PointDefenseVolleyEvent> announced = new ArrayList<>();
        private long nextRound = 1L;

        Array(long shipId, int mounts, boolean staggered) {
            this.shipId = shipId;
            this.ship = new ShipKey(shipId);
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            PowerTypes.registerInto(catalog);
            PointDefenseTypes.registerInto(catalog);
            registry = new ComponentRegistry(catalog);
            topology = new PowerNetworkSystem(
                    registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
            ShipFrame frame = new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
            system = new PointDefenseSystem(registry, allocation, projectiles, new FixedFrame(frame));
            system.addFireHook(announced::add);
            registry.addListener(topology);
            registry.addListener(allocation);
            admit();
            buildArray(mounts, staggered);
            settle();
        }

        /** One tick of the real sequence, returning what the system announced during it. */
        List<PointDefenseVolleyEvent> tick(long tick) {
            announced.clear();
            topUpRounds(tick);
            TickStamp stamp = new TickStamp(tick);
            ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
            system.declareDemand(handle, stamp);
            topology.pumpTopology();
            allocation.solve(handle, stamp);
            system.solve(handle, stamp);
            system.engage(handle, stamp);
            return List.copyOf(announced);
        }

        /**
         * Keeps a steady stream of incoming rounds ahead of the hull, up to the number a mount can
         * consider in one tick. Rounds a HIT removed are replaced, so a ready mount always has
         * something to shoot at and the array is limited by its own cooldown, heat and power.
         */
        private void topUpRounds(long tick) {
            while (projectiles.size() < ROUNDS_IN_FLIGHT) {
                long key = nextRound++;
                ProjectileState state = new ProjectileState(
                        new ProjectileKey(key + shipId * 1_000_000L),
                        THREAT_OWNER,
                        new ComponentKey(900_000L + key),
                        ProjectileTuning.missileDefaults(),
                        Optional.empty(),
                        new WorldPoint(2.0 + (key % 3), 2.0 + (key % 2), 30.0 + (key % 7)),
                        WorldVector.ZERO,
                        0,
                        LockQuality.NONE,
                        ProjectilePhase.IN_FLIGHT,
                        new TickStamp(tick),
                        1L);
                projectiles.spawn(OVERWORLD, state).orElseThrow();
            }
        }

        /**
         * A 5 x 5 x 8 checkerboard: a generator on every even cell and a mount on the first
         * {@code mounts} odd ones, so every mount touches a power node, and every mount is a few
         * metres from the others and well inside range and field of fire of the rounds ahead.
         */
        private void buildArray(int mounts, boolean staggered) {
            int placed = 0;
            for (int z = 0; z < 8; z++) {
                for (int y = 0; y < 5; y++) {
                    for (int x = 0; x < 5; x++) {
                        BlockCell at = new BlockCell(x, y, z);
                        if ((x + y + z) % 2 == 0) {
                            registry.register(
                                    ship, PowerTypes.GENERATOR, new ComponentPlacement(at, new ModelVector(0, 1, 0)),
                                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 10_000, 16, true)),
                                    ComponentCause.FIXTURE, new TickStamp(1L)).orElseThrow();
                        } else if (placed < mounts) {
                            // Staggered: mount i starts i ticks into its cooldown, modulo the cooldown,
                            // which spreads the array's shots across every tick of the cycle.
                            int startCooldown = staggered ? placed % (TUNING.cooldownTicks() + 1) : 0;
                            PointDefenseState state = new PointDefenseState(
                                    0, startCooldown, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO);
                            registry.register(
                                    ship, PointDefenseTypes.MOUNT,
                                    new ComponentPlacement(at, new ModelVector(0, 0, 1)),
                                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                                    Optional.of(new PointDefenseExtension(PointDefenseTypes.MOUNT, state)),
                                    ComponentCause.FIXTURE, new TickStamp(1L)).orElseThrow();
                            placed++;
                        }
                    }
                }
            }
            if (placed != mounts) {
                throw new IllegalStateException("the checkerboard holds " + placed + " mounts, not " + mounts);
            }
        }

        private void settle() {
            for (int i = 0; i < 1_000; i++) {
                if (topology.published(ship).map(view -> !view.dirty()).orElse(false) && !topology.dirty(ship)) {
                    return;
                }
                topology.pumpTopology();
            }
            throw new IllegalStateException("topology did not settle for " + ship);
        }

        private void admit() {
            ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
            ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
            ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
            TickStamp stamp = new TickStamp(1L);
            ShipLifecycleTransition appear = new ShipLifecycleTransition(
                    untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, stamp);
            ShipLifecycleTransition activate = new ShipLifecycleTransition(
                    discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                    LifecycleReason.INDEX_BUILD_PUBLISHED, stamp);
            topology.onLifecycleTransition(appear);
            topology.onLifecycleTransition(activate);
            allocation.onLifecycleTransition(appear);
            allocation.onLifecycleTransition(activate);
        }
    }

    /** A single-ship {@link ShipStatePort} test double; nothing here exercises kinematics. */
    private record FixedFrame(ShipFrame frame) implements ShipStatePort {

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by the bandwidth measurement");
        }
    }
}
