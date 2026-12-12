package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.contract.collision.CollisionEventProjection;
import dev.voidcraft.contract.collision.CollisionEventWire;
import dev.voidcraft.model.collision.CollisionCue;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opt-in development range probe. Replays E1 inputs at the first already disclosed impact, client-side
 * only. These inputs exercise presentation independently of the future kinetic shield and gear solvers.
 */
final class CollisionAudioProbe {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/collision");
    private CollisionEventProjection seed;
    private int age;
    private long cpu;
    private long started;

    CollisionAudioProbe() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    void observe(CollisionEventProjection event) {
        if (seed == null && age == 0) {
            seed = event;
        }
    }

    private void tick(Minecraft client) {
        if (seed == null || client.isPaused()) {
            return;
        }
        if (client.level == null || ++age > 32) {
            seed = null;
            return;
        }
        if (age == 10) {
            var transform = VsClientShipTransforms.renderShipToWorld(client.level, seed.engineId());
            if (transform.isEmpty()) {
                return;
            }
            LOG.info("collision probe begin {}", CollisionAudioClient.describe());
            cpu = soundCpu();
            started = System.nanoTime();
            for (int i = 1; i <= 100; i++) {
                var kind = switch (i) {
                    case 2 -> CollisionCue.Kind.SHIELD_CONTACT;
                    case 3 -> CollisionCue.Kind.GEAR_FAILURE;
                    case 100 -> CollisionCue.Kind.CRUSH;
                    default -> CollisionCue.Kind.CONTACT_CUE;
                };
                var band = i == 100 ? CollisionCue.Band.SEVERE : CollisionCue.Band.LIGHT;
                var event = new CollisionEventProjection(seed.engineId(), Long.MAX_VALUE, i, kind, seed.anchor(),
                        seed.normal(), band, Optional.empty(), seed.tick());
                var replay = CollisionEventWire.decode(CollisionEventWire.encode(List.of(event))).get(0);
                CollisionAudioClient.event(client, replay, transform.get());
            }
            LOG.info("collision probe burst {}", CollisionAudioClient.describe());
        } else if (age == 30 && started != 0) {
            long end = soundCpu();
            LOG.info("collision probe windowNs={} soundThreadCpuNs={}", System.nanoTime() - started,
                    cpu < 0 || end < 0 ? -1 : end - cpu);
        }
    }

    private static long soundCpu() {
        var bean = ManagementFactory.getThreadMXBean();
        if (bean.isThreadCpuTimeSupported() && bean.isThreadCpuTimeEnabled()) {
            for (var info : bean.getThreadInfo(bean.getAllThreadIds())) {
                if (info != null && info.getThreadName().equals("Sound engine")) {
                    return bean.getThreadCpuTime(info.getThreadId());
                }
            }
        }
        return -1;
    }
}
