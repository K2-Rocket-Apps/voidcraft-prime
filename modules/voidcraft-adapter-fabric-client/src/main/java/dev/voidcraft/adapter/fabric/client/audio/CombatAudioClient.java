package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CueRateLimiter;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.ModelPoint;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The one place a combat one-shot reaches the sound engine.
 *
 * <p>Every receiver that turns a committed outcome into a sound — the weapon, shield, and guided
 * weapon receivers — asks {@link CombatAudio} what to play and hands the answer here, so the rate
 * limit and the playback call exist once. Nothing here decides whether something happened, how
 * loud it is, or how it is pitched: the cue arrives with its final volume and pitch, already through
 * the viewer's accessibility damping, and this class only spends the cue's per-tick and concurrent
 * budget and calls {@code playLocalSound}. That call, with a world position, already gives correct
 * 3D attenuation and direction, which is why Issue #168 forbids building a sound system beside it.
 *
 * <p>A cue whose source is past its audible range ({@code CombatCueProfile#audibleBlocks}) is
 * dropped before it costs any budget. The remaining budget drops are deliberate: a refused play is
 * one more voice of a cue that already has its full complement sounding at the viewer, where it
 * would be masked, and a hit that is refused its explosion is still heard as its own strike, which
 * has a separate budget.
 *
 * <p>The clock is this class's own tick counter, advanced from the client tick event, for the same
 * reason the shield and weapon states keep their own: a frozen world must not freeze a cue's
 * voices, or a stuck voice would starve its cue forever.
 *
 * <p>Client-thread confined. The receivers hand their work over with {@code Minecraft#execute}.
 */
public final class CombatAudioClient {

    private static final CueRateLimiter LIMITER = new CueRateLimiter();

    /** Client-thread only, as every play is. */
    private static final Map<CombatCue, SoundEvent> CLASSIC = new EnumMap<>(CombatCue.class);

    private static long tick;

    private CombatAudioClient() {
    }

    /** Registers the connection-lifetime reset. Called once at start. */
    public static void registerAll() {
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(CombatAudioClient::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(CombatAudioClient::reset));
    }

    /** Advances the clock the rate limiter budgets against. Called once per client tick. */
    public static void advanceTick() {
        tick++;
    }

    /** Forgets every sounding voice, for a disconnect or on joining a world. */
    public static void reset() {
        LIMITER.reset();
    }

    /**
     * The sound event a cue plays through in the viewer's sound set.
     *
     * <p>A classic sample's event is not in the registry: it is only ever played locally, by its {@code
     * sounds.json} key, so a client-side event for that key is all the sound engine needs and the server's
     * registry is left as it was.
     */
    private static SoundEvent event(CombatCue cue) {
        return SoundSetHolder.get().eventPath(cue)
                .map(path -> CLASSIC.computeIfAbsent(cue, unused -> SoundEvent.createVariableRangeEvent(
                        new ResourceLocation(CombatSounds.NAMESPACE, path))))
                .orElseGet(() -> CombatSounds.event(cue));
    }

    /**
     * Plays a cue to the viewer wherever they are, for a sound that belongs to them and not to a place (a ship
     * alert).
     *
     * <p>It is listener-relative with no attenuation. A sound fixed at the world point the camera was at would be
     * left behind by the ship the viewer is aboard, and fade out within a second at combat speeds. It is on the
     * master category, so turning the Blocks slider down cannot silence an alarm.
     *
     * @param plan the planned play, if any
     */
    public static void playToViewer(Optional<CuePlay> plan) {
        plan.ifPresent(CombatAudioClient::viewer);
    }

    static boolean visualAlert(boolean tactical, CombatCue cue) {
        return tactical && (cue == CombatCue.ALERT_CAUTION || cue == CombatCue.ALERT_WARNING
                || cue == CombatCue.ALERT_CRITICAL);
    }

    static boolean viewer(CuePlay play) {
        var screen = Minecraft.getInstance().screen;
        boolean tactical = dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.quietTable(screen);
        if (visualAlert(tactical, play.cue())) {
            return false;
        }
        SoundSet set = SoundSetHolder.get();
        if (!LIMITER.tryAcquire(play.cue(), tick, set)) {
            return false;
        }
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(
                event(play.cue()).getLocation(), SoundSource.MASTER, presentationVolume(play), play.pitch(),
                RandomSource.create(), false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true));
        return true;
    }

    /** A finite one-shot follows its disclosed model point until the sample ends or the ship leaves. */
    static boolean onShip(ClientLevel level, CuePlay play, long ship, ModelPoint anchor, Vector3d at) {
        if (!admit(play, at.x, at.y, at.z)) {
            return false;
        }
        Minecraft.getInstance().getSoundManager().play(new AbstractTickableSoundInstance(event(play.cue()),
                SoundSource.BLOCKS, SoundInstance.createUnseededRandom()) {
            {
                x = at.x;
                y = at.y;
                z = at.z;
                volume = presentationVolume(play);
                pitch = play.pitch();
            }

            @Override
            public void tick() {
                if (Minecraft.getInstance().level != level) {
                    stop();
                    return;
                }
                VsClientShipTransforms.renderShipToWorld(level, ship).ifPresentOrElse(transform -> {
                    Vector3d world = transform.transformPosition(new Vector3d(anchor.x(), anchor.y(), anchor.z()));
                    x = world.x;
                    y = world.y;
                    z = world.z;
                }, this::stop);
            }
        });
        return true;
    }

    /**
     * Plays a planned cue at a world position, if there is one and its budget allows.
     *
     * @param level the client's level
     * @param plan the cue {@link CombatAudio} chose, or empty when there is nothing to play
     * @param at the authoritative world position the outcome happened at
     */
    public static void play(ClientLevel level, Optional<CuePlay> plan, Vector3d at) {
        plan.ifPresent(play -> play(level, play, at.x, at.y, at.z));
    }

    /**
     * Plays a planned cue at a world position, if its budget allows.
     *
     * @param level the client's level
     * @param play the cue, with its final volume and pitch
     * @param x the world-space x the outcome happened at
     * @param y the world-space y the outcome happened at
     * @param z the world-space z the outcome happened at
     */
    public static void play(ClientLevel level, CuePlay play, double x, double y, double z) {
        if (!admit(play, x, y, z)) {
            return;
        }
        level.playLocalSound(
                x, y, z,
                event(play.cue()),
                SoundSource.BLOCKS,
                presentationVolume(play),
                play.pitch(),
                false);
    }

    private static float presentationVolume(CuePlay play) {
        var screen = Minecraft.getInstance().screen;
        if (!dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.quietTable(screen)) {
            return play.volume();
        }
        return play.volume() * tableGain(play.cue());
    }

    static float tableGain(CombatCue cue) {
        // A single incoming beam generates impact, shield and alert events in the same tick.
        // The station displays alerts in its footer. Keep spatial sounds below the station cues.
        return switch (cue) {
            case INTERNAL_EXPLOSION, INTERNAL_EXPLOSION_MUFFLED, STRUCTURAL_GROAN -> .05f;
            case BEAM_IMPACT, PROJECTILE_IMPACT, TURRET_LOCK -> .055f;
            case EXPLOSION, SHIELD_COLLAPSE -> .10f;
            case PHASER_FIRE, PHASER_FIRE_LIGHT, PHASER_FIRE_CAPITAL, TORPEDO_LAUNCH -> .14f;
            case SHIELD_IMPACT, HULL_IMPACT_LIGHT, HULL_IMPACT_HEAVY -> .13f;
            default -> 1f;
        };
    }

    private static boolean admit(CuePlay play, double x, double y, double z) {
        // Out of earshot first: a source the viewer cannot hear must not spend the cue's few
        // concurrent voices, or a collapse across the fleet would silence the one beside them.
        Vec3 listener = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double dx = x - listener.x;
        double dy = y - listener.y;
        double dz = z - listener.z;
        return CombatAudio.audible(play.cue(), dx * dx + dy * dy + dz * dz)
                && LIMITER.tryAcquire(play.cue(), tick, SoundSetHolder.get());
    }
}
