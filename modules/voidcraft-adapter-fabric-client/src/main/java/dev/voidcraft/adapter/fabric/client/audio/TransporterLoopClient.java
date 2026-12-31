package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterCondition;
import dev.voidcraft.adapter.fabric.transporter.TransporterEquipmentBlockEntity;
import dev.voidcraft.adapter.fabric.transporter.TransporterIds;
import dev.voidcraft.adapter.fabric.transporter.TransporterMachineBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterMotion;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.TransporterLoopController;
import dev.voidcraft.client.audio.TransporterLoopController.Command;
import dev.voidcraft.client.audio.TransporterLoopController.Core;
import dev.voidcraft.client.audio.TransporterLoopController.Key;
import dev.voidcraft.model.audio.CombatCue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * Sounds the transporter parts' loops and failures (plan sections 15.1 and 15.2, ADR-0152 Amendment 17) from the
 * block states the server writes, as the parts' renderer draws them. Each core the client ticks reports itself; once
 * a tick {@link TransporterLoopController} decides which of them hum, scan or charge, at the core's place in the
 * world, which follows a moving deck. A part whose look turns damaged, or dark from damaged, sparks once with
 * {@link CombatCue#TRANSPORTER_EQUIPMENT_FAILURE}; one first seen is silent. Client thread only.
 */
public final class TransporterLoopClient {

    private static final TransporterLoopController CONTROLLER = new TransporterLoopController();
    private static final Map<Key, ThrusterLoopSoundInstance> LOOPS = new HashMap<>();
    private static final Map<Key, Seen> SEEN = new HashMap<>();
    private static ClientLevel lastLevel;

    private TransporterLoopClient() {
    }

    /** Registers the part hook, the tick and the connection resets; once. */
    public static void registerAll() {
        TransporterEquipmentBlockEntity.onClientTick(TransporterLoopClient::seen);
        ClientTickEvents.END_CLIENT_TICK.register(TransporterLoopClient::tick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> reset(client)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> reset(client)));
    }

    private static void seen(TransporterEquipmentBlockEntity entity) {
        Minecraft client = Minecraft.getInstance();
        if (!(entity.getLevel() instanceof ClientLevel level)) {
            return;
        }
        ClientBlock block = new ClientBlock(level, entity.getBlockPos());
        if (!block.current(client.level)) {
            return;
        }
        BlockState state = entity.getBlockState();
        if (!state.hasProperty(TransporterCondition.PROPERTY)) {
            return;
        }
        TransporterCondition now = state.getValue(TransporterCondition.PROPERTY);
        Optional<TransporterCondition> before = entity.swapSeen(now);
        BlockPos pos = block.pos();
        Optional<Long> ship = block.owner();
        if (level != client.level && ship.isEmpty()) {
            return;
        }
        if (before.isPresent() && failed(before.get(), now)) {
            ShipPoints.ofBlock(level, pos).ifPresent(at ->
                    CombatAudio.personal(CombatCue.TRANSPORTER_EQUIPMENT_FAILURE, 1.0, 1.0f, AccessibilityHolder.get())
                            .ifPresent(play -> CombatAudioClient.play(client.level, play, at.x, at.y, at.z)));
        }
        if (isCore(state.getBlock())) {
            Key key = new Key(ship.orElse(0L), pos.getX(), pos.getY(), pos.getZ());
            SEEN.put(key, new Seen(state, ship, block));
        }
    }

    /** A part's look turned damaged, or dark from damaged: plan section 15.1's DEGRADED or INOPERATIVE. */
    static boolean failed(TransporterCondition before, TransporterCondition now) {
        return before != now && (now == TransporterCondition.DAMAGED
                || before == TransporterCondition.DAMAGED && now == TransporterCondition.OFFLINE);
    }

    /** @return whether a block is a transporter core of any class, which hums, scans and charges */
    public static boolean isCore(Block block) {
        return TransporterIds.isCore(block);
    }

    private static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || level != lastLevel) {
            lastLevel = level;
            reset(client);
            return;
        }
        Vec3 camera = client.gameRenderer.getMainCamera().getPosition();
        Map<Key, Core> cores = new HashMap<>();
        Map<Key, Vector3d> points = new HashMap<>();
        for (Map.Entry<Key, Seen> entry : SEEN.entrySet()) {
            Seen seen = entry.getValue();
            BlockState state = seen.state();
            boolean lit = state.getValue(TransporterCondition.PROPERTY) != TransporterCondition.OFFLINE;
            TransporterLoopController.Motion motion = TransporterLoopController.Motion.named(
                    state.getValue(TransporterMotion.PROPERTY).getSerializedName());
            ClientBlock block = seen.block();
            if (!block.current(level) || !block.owner().equals(seen.ship())) {
                continue;
            }
            Optional<Vector3d> position = ShipPoints.ofBlock(block.level(), block.pos());
            if (position.isEmpty()) {
                continue;
            }
            Vector3d at = position.get();
            cores.put(entry.getKey(), new Core(lit, motion, state.getValue(TransporterMachineBlock.CHARGE),
                    at.distanceSquared(camera.x, camera.y, camera.z)));
            points.put(entry.getKey(), at);
        }
        // A core the client stopped ticking (unloaded, broken) is not reported again and its loop winds down.
        SEEN.clear();
        apply(client, CONTROLLER.update(cores, AccessibilityHolder.get()), points);
    }

    private static void reset(Minecraft client) {
        apply(client, CONTROLLER.stopAll(), Map.of());
        LOOPS.clear();
        SEEN.clear();
    }

    private static void apply(Minecraft client, List<Command> commands, Map<Key, Vector3d> points) {
        for (Command command : commands) {
            ThrusterLoopSoundInstance loop = LOOPS.get(command.key());
            Vector3d at = points.get(command.key());
            switch (command.kind()) {
                case START, SUSTAIN -> {
                    if (loop == null) {
                        if (at != null) {
                            ThrusterLoopSoundInstance started =
                                    new ThrusterLoopSoundInstance(CombatSounds.event(command.cue()));
                            started.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                            LOOPS.put(command.key(), started);
                            client.getSoundManager().play(started);
                        }
                        continue;
                    }
                    if (at != null) {
                        loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                    } else {
                        loop.follow(loop.getX(), loop.getY(), loop.getZ(), command.volume(), command.pitch());
                    }
                    if (!client.getSoundManager().isActive(loop)) {
                        client.getSoundManager().play(loop);
                    }
                }
                case STOP -> {
                    ThrusterLoopSoundInstance ending = LOOPS.remove(command.key());
                    if (ending != null) {
                        ending.end();
                        client.getSoundManager().stop(ending);
                    }
                }
            }
        }
    }

    private record Seen(BlockState state, Optional<Long> ship, ClientBlock block) {
    }
}
