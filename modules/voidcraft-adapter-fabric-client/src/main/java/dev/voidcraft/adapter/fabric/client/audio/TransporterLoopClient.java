package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.transporter.TransporterCondition;
import dev.voidcraft.adapter.fabric.transporter.TransporterEquipmentBlockEntity;
import dev.voidcraft.adapter.fabric.transporter.TransporterMachineBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterMotion;
import dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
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
import org.joml.Matrix4dc;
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
        if (!(entity.getLevel() instanceof ClientLevel level) || client.level != level) {
            return;
        }
        BlockState state = entity.getBlockState();
        if (!state.hasProperty(TransporterCondition.PROPERTY)) {
            return;
        }
        TransporterCondition now = state.getValue(TransporterCondition.PROPERTY);
        Optional<TransporterCondition> before = entity.swapSeen(now);
        BlockPos pos = entity.getBlockPos();
        Optional<Long> ship = VsClientShipTransforms.shipOwningPlacedBlock(level, pos);
        if (before.isPresent() && failed(before.get(), now)) {
            Vector3d at = worldOf(level, ship, pos);
            CombatAudio.personal(CombatCue.TRANSPORTER_EQUIPMENT_FAILURE, 1.0, 1.0f, AccessibilityHolder.get())
                    .ifPresent(play -> CombatAudioClient.play(level, play, at.x, at.y, at.z));
        }
        if (isCore(state.getBlock())) {
            Key key = new Key(ship.orElse(0L), pos.getX(), pos.getY(), pos.getZ());
            SEEN.put(key, new Seen(state, ship, pos));
        }
    }

    /** A part's look turned damaged, or dark from damaged: plan section 15.1's DEGRADED or INOPERATIVE. */
    static boolean failed(TransporterCondition before, TransporterCondition now) {
        return before != now && (now == TransporterCondition.DAMAGED
                || before == TransporterCondition.DAMAGED && now == TransporterCondition.OFFLINE);
    }

    private static boolean isCore(Block block) {
        return block == TransporterRegistrations.CORE_BLOCK || block == TransporterRegistrations.CORE_LIGHT_BLOCK
                || block == TransporterRegistrations.CORE_CAPITAL_BLOCK;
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
            Vector3d at = worldOf(level, seen.ship(), seen.pos());
            cores.put(entry.getKey(), new Core(lit, motion, state.getValue(TransporterMachineBlock.CHARGE),
                    at.distanceSquared(camera.x, camera.y, camera.z)));
            points.put(entry.getKey(), at);
        }
        // A core the client stopped ticking (unloaded, broken) is not reported again and its loop winds down.
        SEEN.clear();
        apply(client, CONTROLLER.update(cores, AccessibilityHolder.get()), points);
    }

    private static Vector3d worldOf(ClientLevel level, Optional<Long> ship, BlockPos pos) {
        Vector3d at = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        if (ship.isPresent()) {
            Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(level, ship.get());
            toWorld.ifPresent(matrix -> matrix.transformPosition(at));
        }
        return at;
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

    private record Seen(BlockState state, Optional<Long> ship, BlockPos pos) {
    }
}
