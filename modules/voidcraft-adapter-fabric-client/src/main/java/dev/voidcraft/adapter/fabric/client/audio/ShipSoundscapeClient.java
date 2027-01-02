package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.ShipAmbience;
import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientState;
import dev.voidcraft.adapter.fabric.client.weapon.FlakTurretClientState;
import dev.voidcraft.client.audio.AmbientSources;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.LoopMixer;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.client.audio.TurretSounds;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.model.audio.AmbientKind;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The ship's standing and mechanical sounds on the client: machines humming where they stand, turrets turning,
 * charging and locking, a Nullstar passing, doors and airlocks, and a console waking.
 *
 * <p>Every one follows something the client already holds from the server (a block's state, a turret's reported
 * charge and drawn turn, a projectile track, a door the server moved). The loops are {@link LoopMixer}s with fixed
 * caps; the one-shots go through {@link CombatAudioClient} and its limits. In the classic sound set none of this
 * existed, so all of it is silent there.
 */
public final class ShipSoundscapeClient {

    /** The most machine loops at once. */
    static final int MAX_AMBIENT_LOOPS = 6;

    /** Degrees a second: a nozzle trimming its aim is not worth a motor's whir, one swinging round is. */
    private static final double QUIETEST_SWIVEL = 12.0;
    private static final double FASTEST_SWIVEL = 200.0;

    /** The most turret motors at once. */
    static final int MAX_TURRET_LOOPS = 4;

    /** The most Nullstar flight loops at once. */
    static final int MAX_FLIGHT_LOOPS = 2;

    private static final AmbientSources<Long> MACHINES = new AmbientSources<>();
    private static final TurretSounds<Long> TURRETS = new TurretSounds<>();
    private static final LoopMixer<Long> AMBIENT_MIX = new LoopMixer<>(MAX_AMBIENT_LOOPS, 0.04);
    private static final LoopMixer<Long> TURRET_MIX = new LoopMixer<>(MAX_TURRET_LOOPS, 0.2);
    private static final LoopMixer<Long> FLIGHT_MIX = new LoopMixer<>(MAX_FLIGHT_LOOPS, 0.1);
    private static final LoopPlayer<Long> AMBIENT_LOOPS = new LoopPlayer<>();
    private static final LoopPlayer<Long> TURRET_LOOPS = new LoopPlayer<>();
    private static final LoopPlayer<Long> FLIGHT_LOOPS = new LoopPlayer<>();
    private static ClientLevel lastLevel;
    private static Screen lastConsole;
    private static long tick;

    private ShipSoundscapeClient() {
    }

    /** Registers the listeners and receivers. Called once at start. */
    public static void registerAll() {
        ShipAmbience.listen(ShipSoundscapeClient::sighted);
        ClientPlayNetworking.registerGlobalReceiver(ShipCuePacket.CHANNEL, (client, handler, buf, sender) -> {
            if (buf.readableBytes() != ShipCuePacket.ENCODED_BYTES) {
                return;
            }
            ShipCuePacket.Payload payload = ShipCuePacket.read(buf);
            client.execute(() -> cue(client, payload));
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> consoleOpened(client, screen));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> reset(client)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> reset(client)));
    }

    /** A machine block was shown to the client by the display tick. */
    private static void sighted(net.minecraft.world.level.Level level, BlockPos pos, AmbientKind kind, int band) {
        Minecraft client = Minecraft.getInstance();
        if (client.level != level || !client.isSameThread()) {
            return;
        }
        Optional<AmbientSources.Transition> transition = MACHINES.sighted(pos.asLong(), kind, band, tick);
        transition.ifPresent(change -> ShipPoints.ofBlock(level, pos).ifPresent(at -> CombatAudioClient.play(
                client.level, CombatAudio.reactor(change == AmbientSources.Transition.STARTED,
                        AccessibilityHolder.get(), SoundSetHolder.get()), at)));
    }

    /** Something the server committed at a block. */
    private static void cue(Minecraft client, ShipCuePacket.Payload payload) {
        ShipCuePacket.Kind kind = ShipCuePacket.kindOf(payload);
        if (kind == null || client.level == null) {
            return;
        }
        AccessibilityConfig config = AccessibilityHolder.get();
        SoundSet set = SoundSetHolder.get();
        ShipPoints.ofBlock(client.level, new BlockPos(payload.x(), payload.y(), payload.z())).ifPresent(at ->
                CombatAudioClient.play(client.level, switch (kind) {
                    case DOOR_OPENED -> CombatAudio.door(true, config, set);
                    case DOOR_CLOSED -> CombatAudio.door(false, config, set);
                    case AIRLOCK_EQUALISING -> CombatAudio.airlockPump(config, set);
                    case BREAKER_OPENED -> CombatAudio.breaker(false, config, set);
                    case BREAKER_CLOSED -> CombatAudio.breaker(true, config, set);
                    case LIFE_SUPPORT_LOCK_ON -> CombatAudio.lifeSupportLock(true, config, set);
                    case LIFE_SUPPORT_LOCK_OFF -> CombatAudio.lifeSupportLock(false, config, set);
                }, at));
    }

    /** A Voidcraft console screen opening is heard once; a resize re-initialises the same screen and is not. */
    private static void consoleOpened(Minecraft client, Screen screen) {
        if (screen == lastConsole) {
            return;
        }
        lastConsole = screen;
        String name = screen.getClass().getName();
        if (client.level == null || !name.startsWith("dev.voidcraft.") || !name.endsWith("ConsoleScreen")) {
            return;
        }
        CombatAudioClient.playToViewer(CombatAudio.consoleOpen(AccessibilityHolder.get(), SoundSetHolder.get()));
    }

    /**
     * Advances every loop and edge one client tick.
     *
     * @param client the client
     */
    public static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || level != lastLevel) {
            lastLevel = level;
            reset(client);
            return;
        }
        tick++;
        if (client.screen == null) {
            lastConsole = null;
        }
        Vec3 camera = client.gameRenderer.getMainCamera().getPosition();
        Vector3d listener = new Vector3d(camera.x, camera.y, camera.z);
        AccessibilityConfig config = AccessibilityHolder.get();
        boolean recorded = SoundSetHolder.get() == SoundSet.RECORDED;
        boolean table = dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.quietTable(client.screen);
        ambience(client, level, listener, config, recorded && !table);
        turrets(client, level, listener, config, recorded);
        flights(client, listener, config, recorded);
    }

    private static void ambience(
            Minecraft client, ClientLevel level, Vector3d listener, AccessibilityConfig config, boolean recorded) {
        List<Candidate> candidates = new ArrayList<>();
        if (recorded) {
            MACHINES.standing(tick).forEach((key, seen) -> {
                BlockPos pos = BlockPos.of(key);
                // A block that is no longer that machine (broken, replaced) hums no more, without waiting to expire.
                if (ShipAmbience.kindOf(level.getBlockState(pos).getBlock()).orElse(null) != seen.kind()) {
                    return;
                }
                CombatCue cue = seen.kind().loop();
                ShipPoints.ofBlock(level, pos).ifPresent(at -> offer(candidates, key, at, listener, cue,
                        AmbientSources.level(seen), AmbientSources.pitch(seen)));
            });
        }
        play(client, AMBIENT_MIX, AMBIENT_LOOPS, candidates, config);
    }

    private static void turrets(
            Minecraft client, ClientLevel level, Vector3d listener, AccessibilityConfig config, boolean recorded) {
        List<Candidate> candidates = new ArrayList<>();
        SoundSet set = SoundSetHolder.get();
        FlakTurretClientState.forEachTurret(turret -> {
            BlockPos pos = BlockPos.of(turret.pos());
            Optional<Vector3d> at = ShipPoints.ofBlock(level, pos);
            if (at.isEmpty()) {
                return;
            }
            // An idle mount scans for show; only one the server says is following a target turns for a reason.
            double turned = turret.tracking() ? turret.degreesPerTick() : 0.0;
            for (TurretSounds.Moment moment : TURRETS.observe(turret.pos(), turned, turret.charge(), tick)) {
                CombatAudioClient.play(level, switch (moment) {
                    case LOCKED -> CombatAudio.turretLock(turret.grade(), config, set);
                    case CHARGING -> CombatAudio.weaponCharge(turret.grade(), config, set);
                    case READY -> CombatAudio.weaponReady(turret.grade(), config, set);
                }, at.get());
            }
            if (recorded) {
                double motor = TURRETS.motorSpeed(turret.pos());
                boolean quiet = dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.quietTable(client.screen);
                offer(candidates, turret.pos(), at.get(), listener, TurretSounds.motorOf(turret.grade()),
                        TurretSounds.motorLevel(motor, turret.fastestDegreesPerTick()) * (quiet ? .15 : 1),
                        TurretSounds.motorPitch(motor, turret.fastestDegreesPerTick()));
            }
        });
        // A swivel engine's nozzle turns on the same sort of motor (ADR-0197).
        ThrusterPlumeClientState.forEachTurningNozzle((cell, degreesPerSecond) -> {
            BlockPos pos = BlockPos.of(cell);
            if (recorded && degreesPerSecond > QUIETEST_SWIVEL) {
                ShipPoints.ofBlock(level, pos).ifPresent(at -> offer(candidates, cell, at, listener,
                        CombatCue.TURRET_TRAVERSE_STANDARD,
                        0.7 * TurretSounds.motorLevel(degreesPerSecond, FASTEST_SWIVEL),
                        1.15f * TurretSounds.motorPitch(degreesPerSecond, FASTEST_SWIVEL)));
            }
        });
        TURRETS.forgetBefore(tick - FlakTurretClientState.FORGET_TICKS);
        play(client, TURRET_MIX, TURRET_LOOPS, candidates, config);
    }

    private static void flights(Minecraft client, Vector3d listener, AccessibilityConfig config, boolean recorded) {
        List<Candidate> candidates = new ArrayList<>();
        if (recorded) {
            int nullstar = MunitionKind.NULLSTAR.ordinal();
            long now = ProjectileClientState.tick();
            ProjectilePose pose = new ProjectilePose();
            ProjectileClientState.tracks().forEachTrack(track -> {
                if (track.munitionKindOrdinal() != nullstar || track.expired(now)) {
                    return;
                }
                track.sample(now, 0.0, pose);
                offer(candidates, track.projectileVisualId(), new Vector3d(pose.worldX(), pose.worldY(), pose.worldZ()),
                        listener, CombatCue.NULLSTAR_FLIGHT, 1.0, 1.0f);
            });
        }
        play(client, FLIGHT_MIX, FLIGHT_LOOPS, candidates, config);
    }

    private record Candidate(long key, Vector3d at, double distanceSquared, LoopMixer.Source source) {
    }

    /** Offers a source only if the viewer could hear it, so a distant one never holds a loop slot. */
    private static void offer(
            List<Candidate> candidates, long key, Vector3d at, Vector3d listener, CombatCue cue, double level,
                    float pitch) {
        double distanceSquared = at.distanceSquared(listener);
        double range = CombatCueProfile.audibleBlocks(cue);
        if (level > 0.0 && distanceSquared <= range * range) {
            candidates.add(new Candidate(key, at, distanceSquared, new LoopMixer.Source(cue, Math.min(1.0, level),
                    pitch)));
        }
    }

    private static void play(
            Minecraft client, LoopMixer<Long> mixer, LoopPlayer<Long> player, List<Candidate> candidates,
            AccessibilityConfig config) {
        // Nearest by how deep the viewer is inside each source's own range: a reactor ten blocks off outranks a
        // console six blocks off, because the reactor is the bigger part of what that place sounds like.
        candidates.sort(Comparator.comparingDouble(candidate -> candidate.distanceSquared()
                / Math.pow(CombatCueProfile.audibleBlocks(candidate.source().cue()), 2)));
        Map<Long, LoopMixer.Source> wanted = new LinkedHashMap<>();
        Map<Long, Vector3d> points = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            wanted.putIfAbsent(candidate.key(), candidate.source());
            points.putIfAbsent(candidate.key(), candidate.at());
        }
        player.apply(client, mixer.update(wanted, config), points);
    }

    private static void reset(Minecraft client) {
        AMBIENT_LOOPS.apply(client, AMBIENT_MIX.stopAll(), Map.of());
        TURRET_LOOPS.apply(client, TURRET_MIX.stopAll(), Map.of());
        FLIGHT_LOOPS.apply(client, FLIGHT_MIX.stopAll(), Map.of());
        AMBIENT_LOOPS.clear();
        TURRET_LOOPS.clear();
        FLIGHT_LOOPS.clear();
        MACHINES.clear();
        TURRETS.clear();
        lastConsole = null;
    }
}
