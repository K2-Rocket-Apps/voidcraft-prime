package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatHelmWords;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.model.bridge.AlertLevel;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;

/** Mix client-visible outcomes. The worker owns all blocking device access and stops stale motors. */
final class Feedback {
    private record Frame(int device, Layout layout, int low, int high, int rgb, long time) {
    }

    private static final AtomicReference<Frame> REQUEST = new AtomicReference<>();
    private static final java.util.concurrent.ScheduledExecutorService OUTPUT =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "Voidcraft controller feedback");
                thread.setDaemon(true);
                return thread;
            });
    private static boolean started;
    private static long ship = -1;
    private static int damage;
    private static long shot;
    private static boolean moving;
    private static double pulse;
    private static Frame last;
    private static Motors motors = Motors.SILENT;

    private Feedback() {
    }

    static void tick(Minecraft client, int device, Layout layout, int strength) {
        if (client.player == null || strength == 0 || client.isPaused()) {
            stop();
            return;
        }
        long aboard = ShieldImpactClientState.aboard(client.player).orElse(-1L);
        boolean changed = ship != aboard;
        ship = aboard;
        double low = 0;
        double high = 0;
        int rgb = 0x1671ac;
        if (ship != -1) {
            var report = ShipSystemsClientState.projection(ship);
            int now = report.map(r -> r.damagedBlocks() + r.destroyedBlocks()).orElse(damage);
            boolean red = ShipAlertClientState.display(ship, 1)
                    .map(d -> d.shipLevel() == AlertLevel.CRITICAL).orElse(false);
            rgb = red ? 0xff0810 : now > 0 ? 0xff6700 : rgb;
            var fire = FireResultClientState.latest(ship).filter(f -> f.refusal().isEmpty());
            long sequence = fire.map(f -> f.sequence()).orElse(shot);
            boolean warp = WarpClient.visuals().underWay(System.nanoTime());
            if (!changed) {
                if (now > damage || moving != warp) {
                    pulse = 1;
                } else if (shot != sequence) {
                    pulse = .72;
                }
            }
            shot = sequence;
            damage = now;
            moving = warp;
            high = ShieldImpactClientState.effects().bridgeFeedback(ship, ShieldImpactClientState.tick())
                    .map(hit -> Math.min(1, hit.flashIntensity() + hit.shakeMagnitude())).orElse(0.0);
            for (var beam : TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0)) {
                if (beam.sourceId() == ship && !beam.ending()) {
                    low = Math.max(low, beam.intensity() * (.12 + beam.sample().strainBand() * .13));
                }
            }
            if (SeatHelmWords.tokenHeld().orElse(0) == 1) {
                low += Math.abs(Gamepad.stick().translateZ()) / 127.0 * .22
                        * SeatHelmWords.throttlePermille().orElse(0) / 1000.0;
            }
        }
        if (changed) {
            pulse = 0;
        }
        double scale = strength * 2.55;
        REQUEST.set(new Frame(device, layout, (int) (Math.min(1, pulse + low) * scale),
                (int) (Math.min(1, high + pulse * .75) * scale), rgb, System.nanoTime()));
        pulse = Math.max(0, pulse - .18);
        if (!started) {
            started = true;
            OUTPUT.scheduleWithFixedDelay(Feedback::write, 0, 40, TimeUnit.MILLISECONDS);
        }
    }

    static void stop() {
        REQUEST.set(null);
        ship = -1;
        damage = 0;
        shot = 0;
        pulse = 0;
    }

    static void close() {
        stop();
        OUTPUT.execute(Feedback::write);
        OUTPUT.shutdown();
        try {
            OUTPUT.awaitTermination(250, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void write() {
        Frame next = REQUEST.get();
        if (next != null && System.nanoTime() - next.time > 300_000_000L) {
            next = null;
        }
        if (last != null && (next == null || next.device != last.device || next.layout != last.layout)) {
            motors.close();
            motors = Motors.SILENT;
            last = null;
        }
        if (next == null || last != null && next.low == last.low && next.high == last.high && next.rgb == last.rgb
                && next.time - last.time < 120_000_000L) {
            return;
        }
        try {
            if (last == null) {
                motors = Motors.open(next.layout);
            }
            motors.set(next.low, next.high, next.rgb);
        } catch (Exception | LinkageError unsupported) {
            motors.close();
            motors = Motors.SILENT;
        }
        last = next;
    }
}
