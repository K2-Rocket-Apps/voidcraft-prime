package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.ThrusterLoopController;
import dev.voidcraft.client.audio.ThrusterLoopController.Command;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.ShipExhaust;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Drives every ship's engine-burn loop from the authoritative exhaust the client already holds.
 *
 * <p>Each client tick this reads the same plume store {@code ThrusterPlumeRenderer} draws from, so
 * the ear and the eye follow one source of truth: a ship burns because the server's plume set says
 * an actuator is applying thrust, and stops when that set stops carrying it. {@link
 * ThrusterLoopController} decides the start, the sustain, and the cut — one loop per ship, however
 * many actuators it has — and this class only applies its answers to real sound instances.
 *
 * <p>The loop sounds at the intensity-weighted centre of the ship's exhaust, converted from ship-local
 * to world space at this one boundary with the same transform every other cue uses, so it moves with
 * the hull rather than sitting where the ship was.
 *
 * <p>Client-thread confined: the tick event and the connection hooks run on it.
 */
public final class ThrusterLoopClient {

    private static final ThrusterLoopController CONTROLLER = new ThrusterLoopController();
    private static final Map<Long, ThrusterLoopSoundInstance> LOOPS = new HashMap<>();

    private ThrusterLoopClient() {
    }

    /** Registers the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(() -> reset(client)));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(() -> reset(client)));
    }

    /**
     * Advances every loop by one client tick.
     *
     * @param client the client
     */
    public static void tick(Minecraft client) {
        if (client.level == null) {
            reset(client);
            return;
        }
        Map<Long, Double> levels = new HashMap<>();
        Map<Long, Vector3d> centres = new HashMap<>();
        Vec3 listener = client.gameRenderer.getMainCamera().getPosition();
        long now = ThrusterPlumeClientState.tick();
        for (ShipExhaust ship : ThrusterPlumeClientState.effects().exhaust(now, 0.0)) {
            Optional<Matrix4dc> transform =
                    VsClientShipTransforms.renderShipToWorld(client.level, ship.shipId());
            if (transform.isEmpty() || dev.voidcraft.adapter.vs.client.defense.VsShipHide.hides(ship.shipId())) {
                // A hull the client cannot place is a hull it cannot hear: it winds down like a
                // ship the server stopped reporting. So does one hidden from this player (ADR-0148).
                continue;
            }
            Vector3d centre = worldCentre(ship,
                    dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry.anchoredTransform(
                            transform.get(), ship.modelAnchor()));
            double dx = centre.x - listener.x;
            double dy = centre.y - listener.y;
            double dz = centre.z - listener.z;
            if (!CombatAudio.audible(CombatCue.THRUSTER_LOOP, dx * dx + dy * dy + dz * dz)) {
                // A hull out of earshot must not hold one of the few loop slots against one the
                // viewer can hear, so it is treated like a ship the server stopped reporting.
                continue;
            }
            levels.put(ship.shipId(), ThrusterLoopController.levelOf(ship.plumes()));
            centres.put(ship.shipId(), centre);
        }
        apply(client, CONTROLLER.update(levels, AccessibilityHolder.get()), centres);
    }

    /** Cuts every loop at once, for a disconnect or on joining a world. */
    static void reset(Minecraft client) {
        apply(client, CONTROLLER.stopAll(), Map.of());
        LOOPS.clear();
    }

    /** A replacement publication origin must not inherit a previous ship incarnation's sound. */
    public static void forget(Minecraft client, long shipId) {
        apply(client, CONTROLLER.stop(shipId), Map.of());
    }

    private static void apply(Minecraft client, List<Command> commands, Map<Long, Vector3d> centres) {
        for (Command command : commands) {
            ThrusterLoopSoundInstance loop = LOOPS.get(command.shipId());
            Vector3d at = centres.get(command.shipId());
            switch (command.kind()) {
                case START, SUSTAIN -> {
                    if (loop == null) {
                        if (at != null) {
                            ThrusterLoopSoundInstance started =
                                    new ThrusterLoopSoundInstance(CombatSounds.event(CombatCue.THRUSTER_LOOP));
                            started.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                            LOOPS.put(command.shipId(), started);
                            client.getSoundManager().play(started);
                        }
                        continue;
                    }
                    if (at != null) {
                        loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                    } else {
                        // Winding down with no transform this tick: keep the last position and
                        // change only how loud and how high the burn is.
                        loop.follow(loop.getX(), loop.getY(), loop.getZ(), command.volume(), command.pitch());
                    }
                    // The sound engine can drop a loop without telling the instance: a resource
                    // reload or F3+S clears its channel maps without calling stop(), and it discards
                    // one whose Blocks slider is at zero, or skips a play at zero master volume. The
                    // instance's own stopped flag stays false through all of that, so it is the engine
                    // that is asked. Playing the same instance again is what brings the burn back once
                    // audio does, and a play the engine skips is simply retried on the next tick.
                    if (!client.getSoundManager().isActive(loop)) {
                        client.getSoundManager().play(loop);
                    }
                }
                case STOP -> {
                    ThrusterLoopSoundInstance ending = LOOPS.remove(command.shipId());
                    if (ending != null) {
                        ending.end();
                        client.getSoundManager().stop(ending);
                    }
                }
            }
        }
    }

    /** The intensity-weighted centre of a ship's live exhaust, in world space. */
    private static Vector3d worldCentre(ShipExhaust ship, Matrix4dc shipToWorld) {
        double weight = 0.0;
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (var plume : ship.plumes()) {
            ActuatorPlumeSample sample = plume.sample();
            weight += plume.intensity();
            x += sample.position().x() * plume.intensity();
            y += sample.position().y() * plume.intensity();
            z += sample.position().z() * plume.intensity();
        }
        return shipToWorld.transformPosition(new Vector3d(x / weight, y / weight, z / weight));
    }
}
