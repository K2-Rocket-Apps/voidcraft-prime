package dev.voidcraft.bootstrap.weapon;

import dev.voidcraft.adapter.fabric.projectile.NullstarBroadcast;
import dev.voidcraft.adapter.fabric.projectile.NullstarDetonatePacket;
import dev.voidcraft.adapter.fabric.projectile.NullstarWaveEndPacket;
import dev.voidcraft.adapter.fabric.projectile.NullstarWaveProgressPacket;
import dev.voidcraft.application.weapon.NullstarWaveEnd;
import dev.voidcraft.application.weapon.NullstarWaveProgress;
import dev.voidcraft.application.weapon.NullstarWaveScheduler;
import dev.voidcraft.domain.weapon.NullstarDetonateEvent;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Forwards Nullstar detonation and wave events to nearby clients (ADR-0151). Remembers each
 * detonation's world point so progress/end packets share the same interest origin.
 */
public final class NullstarBroadcastHook
        implements NullstarDetonateEvent.Listener, NullstarWaveScheduler.Listener {

    private final MinecraftServer server;
    private final Map<Long, Anchor> anchors = new HashMap<>();

    public NullstarBroadcastHook(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public void onDetonate(NullstarDetonateEvent event) {
        Objects.requireNonNull(event, "event");
        WorldPoint p = event.point();
        anchors.put(event.key().value(), new Anchor(event.dimension(), p.x(), p.y(), p.z()));
        NullstarBroadcast.broadcastDetonate(
                server,
                event.dimension().namespace(),
                event.dimension().path(),
                p.x(),
                p.y(),
                p.z(),
                new NullstarDetonatePacket.Payload(
                        event.key().value(),
                        (byte) event.grade().wireCode(),
                        p.x(),
                        p.y(),
                        p.z(),
                        event.forward().x(),
                        event.forward().y(),
                        event.forward().z()));
    }

    @Override
    public void onProgress(NullstarWaveProgress progress) {
        Objects.requireNonNull(progress, "progress");
        Anchor anchor = anchors.get(progress.key().value());
        if (anchor == null) {
            return;
        }
        List<Integer> coords = new ArrayList<>(progress.sampled().size() * 3);
        for (BlockCell cell : progress.sampled()) {
            coords.add(cell.x());
            coords.add(cell.y());
            coords.add(cell.z());
        }
        NullstarBroadcast.broadcastProgress(
                server,
                anchor.dimension.namespace(),
                anchor.dimension.path(),
                anchor.x,
                anchor.y,
                anchor.z,
                new NullstarWaveProgressPacket.Payload(
                        progress.key().value(), progress.radius(), progress.brokenSinceLast(), coords));
    }

    @Override
    public void onEnd(NullstarWaveEnd end) {
        Objects.requireNonNull(end, "end");
        Anchor anchor = anchors.remove(end.key().value());
        if (anchor == null) {
            return;
        }
        NullstarBroadcast.broadcastEnd(
                server,
                anchor.dimension.namespace(),
                anchor.dimension.path(),
                anchor.x,
                anchor.y,
                anchor.z,
                new NullstarWaveEndPacket.Payload(
                        end.key().value(),
                        end.finalRadius(),
                        (byte) end.reason().ordinal(),
                        end.ledger().budget(),
                        end.ledger().pool(),
                        end.ledger().inFlight()));
    }

    private record Anchor(DimensionKey dimension, double x, double y, double z) {}
}
