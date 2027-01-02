package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalGunPacket;
import dev.voidcraft.adapter.fabric.farhull.FarHullNetworking;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/**
 * GitHub's "Collision diagnostics live" check on PR #1101 (2027-01-01): a player the Endeavour's field held, standing
 * still at her Tactical console on a client drawing a frame in 155 ms at p50 and 354 ms at p95, right-clicked the
 * console twice and nothing opened, and in another run pressed FIRE and was refused NOT_AT_CONSOLE. Each time the
 * server's last report of their feet was older than its {@code CrewGravityHook.POSE_FRESH_TICKS} (4), so it judged
 * them nowhere.
 *
 * <p>Driven here as the client drives it: each frame runs its ticks in one burst (keys bound to the mouse are handled
 * at the start of a tick, before the movement packet), then draws, then polls the window, which is when a console's
 * on-screen key is pressed. The server ticks every 50 ms and sees each packet when it arrives, in order.
 */
class HeldPoseReportsTest {

    private static final int FRESH_TICKS = 4;
    private static final long SHIP = 7L;
    private static final ModelPoint FEET = new ModelPoint(-28665854.5, 130.0, 12290062.0);
    private static final Optional<ResourceLocation> NONE = Optional.empty();

    private static Optional<CrewGravityPosePacket.Pose> held() {
        return HeldPoseReports.held(true, true, SHIP, SHIP, FEET, 0L);
    }

    /** A client whose frames take {@code frameMillis}, pressing at given ticks and after given frames' draws. */
    private static final class SlowClient {

        final HeldPoseReports reports = new HeldPoseReports();
        final boolean ahead;
        /** Server ticks at which a report arrived, and at which each press was judged, in order. */
        final List<Long> reportTicks = new ArrayList<>();
        final List<Long> staleness = new ArrayList<>();
        long lastReport = Long.MIN_VALUE;

        SlowClient(boolean ahead) {
            this.ahead = ahead;
        }

        private static long serverTick(long millis) {
            return millis / 50;
        }

        private void report(long millis) {
            lastReport = serverTick(millis);
            reportTicks.add(lastReport);
        }

        private void press(Class<?> packet, long millis, int judgedAfter) {
            if (ahead) {
                reports.beforeSend(packet, NONE, held(), 600, 66, 40_000).ifPresent(pose -> report(millis));
            }
            staleness.add(serverTick(millis) + judgedAfter - lastReport);
        }

        void run(int frames, int frameMillis, int clickEveryFrames, int buttonEveryFrames) {
            int ticksPerFrame = frameMillis / 50;
            long now = 0;
            for (int frame = 0; frame < frames; frame++) {
                for (int t = 0; t < ticksPerFrame; t++) {
                    long at = now + t;
                    if (clickEveryFrames > 0 && frame % clickEveryFrames == 1 && t == 0) {
                        // A use on a block is judged as it is handled.
                        press(ServerboundUseItemOnPacket.class, at, 0);
                    }
                    reports.afterMovement(held(), 600, 66, 40_000).ifPresent(pose -> report(at));
                    reports.tickEnded();
                }
                if (buttonEveryFrames > 0 && frame % buttonEveryFrames == 2) {
                    // A console key is submitted as it is handled and judged at the next tick's drain.
                    press(ServerboundContainerButtonClickPacket.class, now + frameMillis - 5, 1);
                }
                now += frameMillis;
            }
        }
    }

    @Test
    void onASlowClientTheKeptReportIsOftenStaleWhenAClickComes() {
        // The defect this fixes, as the check measured it: without a report ahead of the click.
        SlowClient client = new SlowClient(false);
        client.run(40, 350, 3, 3);
        assertTrue(client.staleness.stream().anyMatch(age -> age > FRESH_TICKS), client.staleness::toString);
    }

    @Test
    void aClickAfterABurstGapIsJudgedByAFreshPose() {
        SlowClient client = new SlowClient(true);
        client.run(40, 350, 3, 0);
        assertFalse(client.staleness.isEmpty());
        assertTrue(client.staleness.stream().allMatch(age -> age == 0), client.staleness::toString);
    }

    @Test
    void aConsoleKeyAfterABurstGapIsJudgedByAFreshPose() {
        SlowClient client = new SlowClient(true);
        client.run(40, 350, 0, 3);
        assertFalse(client.staleness.isEmpty());
        assertTrue(client.staleness.stream().allMatch(age -> age <= 1), client.staleness::toString);
    }

    @Test
    void standingStillWithoutClickingSendsNoMoreThanBefore() {
        SlowClient before = new SlowClient(false);
        before.run(40, 350, 0, 0);
        SlowClient after = new SlowClient(true);
        after.run(40, 350, 0, 0);
        assertEquals(before.reportTicks, after.reportTicks);
        assertEquals(40 * 7 / CrewGravityPosePacket.Pace.KEEP_TICKS + 1, after.reportTicks.size());
    }

    @Test
    void holdingUseOrBreakingABlockSendsOneReportATickAtMost() {
        HeldPoseReports reports = new HeldPoseReports();
        int sent = 0;
        for (int tick = 0; tick < 100; tick++) {
            sent += reports.beforeSend(ServerboundUseItemOnPacket.class, NONE, held(), 600, 66, 40_000).isPresent()
                    ? 1 : 0;
            sent += reports.beforeSend(ServerboundPlayerActionPacket.class, NONE, held(), 600, 66, 40_000)
                    .isPresent() ? 1 : 0;
            sent += reports.beforeAction(held(), 600, 66, 40_000).isPresent() ? 1 : 0;
            sent += reports.afterMovement(held(), 600, 66, 40_000).isPresent() ? 1 : 0;
            reports.tickEnded();
        }
        assertEquals(100, sent);
    }

    @Test
    void aReportAheadIsTheCurrentPoseAndMoveCount() {
        Optional<CrewGravityPosePacket.Pose> now = HeldPoseReports.held(true, true, SHIP, SHIP,
                new ModelPoint(1, 2, 3), 5L);
        assertEquals(now, new HeldPoseReports().beforeSend(ServerboundUseItemOnPacket.class, NONE, now, 600, 66,
                40_000));
        assertEquals(now, new HeldPoseReports().beforeAction(now, 600, 66, 40_000));
    }

    @Test
    void notHeldSendsNone() {
        HeldPoseReports reports = new HeldPoseReports();
        ModelPoint feet = new ModelPoint(1, 2, 3);
        assertEquals(Optional.empty(), HeldPoseReports.held(false, true, SHIP, SHIP, feet, 0L), "the client let go");
        assertEquals(Optional.empty(), HeldPoseReports.held(true, false, SHIP, SHIP, feet, 0L), "the server let go");
        assertEquals(Optional.empty(), HeldPoseReports.held(true, true, SHIP, 8L, feet, 0L), "another ship");
        for (int tick = 0; tick < 20; tick++) {
            assertEquals(Optional.empty(), reports.beforeSend(ServerboundUseItemOnPacket.class, NONE, Optional.empty(),
                    600, 66, 40_000));
            assertEquals(Optional.empty(), reports.beforeAction(Optional.empty(), 600, 66, 40_000));
            assertEquals(Optional.empty(), reports.afterMovement(Optional.empty(), 600, 66, 40_000));
            reports.tickEnded();
        }
    }

    @Test
    void onlyWhatTheServerJudgesByWhereTheyStandIsPreceded() {
        assertTrue(HeldPoseReports.judged(ServerboundUseItemOnPacket.class, NONE));
        assertTrue(HeldPoseReports.judged(ServerboundContainerButtonClickPacket.class, NONE));
        assertTrue(HeldPoseReports.judged(ServerboundCustomPayloadPacket.class,
                Optional.of(TacticalGunPacket.CHANNEL)));
        assertFalse(HeldPoseReports.judged(ServerboundMovePlayerPacket.Pos.class, NONE));
        assertFalse(HeldPoseReports.judged(ServerboundCustomPayloadPacket.class,
                Optional.of(FarHullNetworking.REQUEST)), "sent by itself, standing still");
        assertFalse(HeldPoseReports.judged(ServerboundCustomPayloadPacket.class,
                Optional.of(CrewGravityPosePacket.CHANNEL)), "the report itself");
        HeldPoseReports reports = new HeldPoseReports();
        assertEquals(Optional.empty(), reports.beforeSend(ServerboundCustomPayloadPacket.class,
                Optional.of(FarHullNetworking.REQUEST), held(), 600, 66, 40_000));
    }
}
