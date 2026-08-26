package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #31 acceptance criterion 8's network and client-presentation half.
 *
 * <p><b>These are not ADR-0003 budget claims.</b> ADR-0003 D6 reserves absolute network budgets for
 * a registered {@code ref-server}, and none is registered — the same blocker
 * {@link CascadeBudgetBenchmarkTest} records for tick cost. What is asserted here is the class of
 * claim that <em>is</em> checkable without reference hardware: bytes per client are counted rather
 * than estimated, they are bounded by the contracts the packets declare for themselves, and a
 * client's share is decided by what it is entitled to rather than by how much is happening.
 *
 * <p>Every byte counted is a byte the shipped codec produced. Nothing here models a packet.
 *
 * <p><b>These are payload bytes.</b> A real {@code ServerPlayNetworking.send} wraps each of them in
 * a vanilla custom-payload frame carrying the channel name, which adds roughly 25 bytes for
 * {@code voidcraft:shield_impact} and 31 for {@code voidcraft:decompression_state}. What is counted
 * below is what Voidcraft's own codecs produced; it is not a whole-wire measurement, and the
 * comparison against ADR-0003's per-observer ceilings is correspondingly optimistic by that margin.
 */
class CascadeNetworkBudgetTest {

    /** Replays used to measure client decode-and-apply cost. */
    private static final int PRESENTATION_REPLAYS = 200;

    /** Replays run before measurement starts, so the figures describe compiled code. */
    private static final int PRESENTATION_WARMUPS = 50;

    /** Ticks at the end of the run, long after the ship settled, that must carry no traffic. */
    private static final int QUIET_TAIL_TICKS = 40;

    @Test
    @DisplayName("bytes per client are counted, bounded, and proportional to entitlement")
    void bytesPerClientAreBoundedAndScopedToEntitlement() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        assertTrue(run.detonated(), "the run must have landed a shot to replicate");

        int ticks = clients.publishedTicks();
        for (CascadeClients.Client client : clients.all()) {
            if (client.actor() == CascadeClients.LATE_ACTOR) {
                // Never brought online in this run, so its row is a row of zeroes. Printed for the
                // record below, but skipped here: "0 is under the ceiling" is not a budget result.
                continue;
            }
            Percentiles perTick = Percentiles.of(client.bytesPerTick(ticks));
            System.out.println(String.format(
                    Locale.ROOT,
                    "issue-31 network client=%s ticks=%d totalBytes=%d decompressionBytes=%d "
                            + "shieldBytes=%d packets=%d perTickP50Bytes=%d perTickP95Bytes=%d "
                            + "perTickP99Bytes=%d peakTickBytes=%d",
                    client.name(), ticks, client.totalBytes(), client.decompressionBytes(),
                    client.shieldBytes(),
                    client.decompressionPacketsReceived() + client.shieldPacketsReceived(),
                    perTick.p50, perTick.p95, perTick.p99, client.peakTickBytes()));

            assertTrue(client.totalBytes() > 0L,
                    client.name() + " is connected, so it must have been queued something");
            assertTrue(client.peakTickBytes() < 16 * 1024,
                    client.name() + " must stay inside the smallest per-observer tick ceiling any"
                            + " ADR-0003 tier names, and used " + client.peakTickBytes());
        }

        CascadeClients.Client observer = clients.observer();
        assertEquals(ShieldImpactPacket.ENCODED_BYTES, observer.totalBytes(),
                "an unauthorized observer's whole share of this cascade is the one impact it saw");
        assertTrue(clients.damageControl().totalBytes() > observer.totalBytes(),
                "and an entitled seat must cost more than an unentitled one, or scoping is a no-op");
    }

    @Test
    @DisplayName("no single packet exceeds the budget its own contract declares")
    void noPacketExceedsItsDeclaredBudget() {
        CascadeClients clients = new CascadeClients();
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client chief = clients.damageControl();
        int largest = chief.largestDecompressionPacketBytes();
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 network largestDecompressionPacketBytes=%d contractMax=%d impactBytes=%d",
                largest, DecompressionStatePacket.MAX_ENCODED_BYTES,
                ShieldImpactPacket.ENCODED_BYTES));

        assertTrue(largest > 0, "the chief must have been sent something to measure");
        assertTrue(largest <= DecompressionStatePacket.MAX_ENCODED_BYTES,
                "a real cascade must fit the packet's own declared ceiling; largest was " + largest);
        assertEquals(1, clients.helm().shieldPacketsReceived(),
                "the pilot must have been queued the one impact, or the next line is 0 == 0");
        assertEquals(
                ShieldImpactPacket.ENCODED_BYTES * clients.helm().shieldPacketsReceived(),
                clients.helm().shieldBytes(),
                "and the impact packet must really be the fixed size its contract claims");
    }

    @Test
    @DisplayName("the channel stops when the ship stops changing, not when the run ends")
    void theChannelGoesQuietOnceTheShipSettles() {
        CascadeClients clients = new CascadeClients();
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        int ticks = clients.publishedTicks();
        assertTrue(clients.damageControl().decompressionPacketsReceived() > 0,
                "a channel that never spoke is trivially quiet; there must be traffic to go quiet");
        long[] series = clients.damageControl().bytesPerTick(ticks);
        long silentTicks = Arrays.stream(series).filter(bytes -> bytes == 0L).count();
        long tailBytes = 0L;
        for (int tick = Math.max(0, ticks - QUIET_TAIL_TICKS); tick < ticks; tick++) {
            tailBytes += series[tick];
        }

        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 network changeOnly ticks=%d silentTicks=%d busiestTickBytes=%d "
                        + "tailTicks=%d tailBytes=%d",
                ticks, silentTicks, Arrays.stream(series).max().orElse(0L),
                QUIET_TAIL_TICKS, tailBytes));

        // The bounded-work claim, and the one a broken channel would fail: a settled ship costs
        // nothing to replicate. It is asserted on the tail rather than on a whole-run ratio,
        // because a venting compartment legitimately changes every tick and a majority-silent
        // assertion would only be measuring how long this particular run happens to be. What the
        // busy stretch costs is reported above and read in the verification record instead.
        assertTrue(silentTicks > 0,
                "a change-only channel that never stops speaking is not change-only");
        assertEquals(0L, tailBytes,
                "a settled ship must cost an entitled client nothing at all, and cost " + tailBytes);
    }

    @Test
    @DisplayName("decoding and applying one delivery costs a client a measured, bounded amount")
    void clientPresentationCostIsMeasured() {
        CascadeClients clients = new CascadeClients();
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client chief = clients.damageControl();
        int packets = chief.decompressionPacketsReceived();
        assertTrue(packets > 0, "there must be deliveries to decode");

        // Warm up first. Without this the first replays run interpreted and land in the tail,
        // which makes the recorded maximum a property of JIT rather than of the decode.
        for (int warmup = 0; warmup < PRESENTATION_WARMUPS; warmup++) {
            chief.decompressionReplay();
        }

        long[] nanos = new long[PRESENTATION_REPLAYS];
        for (int replay = 0; replay < PRESENTATION_REPLAYS; replay++) {
            long start = System.nanoTime();
            chief.decompressionReplay();
            nanos[replay] = (System.nanoTime() - start) / packets;
        }
        Percentiles cost = Percentiles.of(nanos);

        // Named for what it is. Each sample times one whole replay of the client's stream and
        // divides by its length, so these are percentiles of per-delivery *means*, not of
        // individual deliveries: they say what a delivery costs on average, and say nothing about
        // the tail of any single one.
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 client-presentation replays=%d packets=%d perDeliveryMeanP50ns=%d "
                        + "perDeliveryMeanP95ns=%d perDeliveryMeanP99ns=%d perDeliveryMeanMaxNs=%d",
                PRESENTATION_REPLAYS, packets, cost.p50, cost.p95, cost.p99, cost.max));

        // A bound worth having on an unpinned four-vCPU container: a delivery is a bounded decode
        // of a packet the contract caps at 8 KiB, so it must cost microseconds rather than
        // milliseconds. A previous form of this assertion carried an additive one-millisecond
        // slack that made it unfalsifiable; this one is an absolute ceiling two orders of
        // magnitude above the measured p50 and would catch an accidental O(n^2) or an allocation
        // storm, which is what it is for.
        assertTrue(cost.p50 < 500_000L,
                "one delivery must decode in microseconds, not milliseconds; p50=" + cost.p50);
    }

    /** Sorted percentile view of a sample set, in the shape Issue #27's benchmarks print. */
    private record Percentiles(long p50, long p95, long p99, long max) {

        static Percentiles of(long[] samples) {
            long[] sorted = Arrays.copyOf(samples, samples.length);
            Arrays.sort(sorted);
            return new Percentiles(
                    at(sorted, 0.50), at(sorted, 0.95), at(sorted, 0.99), sorted[sorted.length - 1]);
        }

        private static long at(long[] sorted, double quantile) {
            int index = (int) Math.min(sorted.length - 1L, Math.round(quantile * (sorted.length - 1)));
            return sorted[index];
        }
    }
}
