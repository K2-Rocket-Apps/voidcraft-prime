package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.warp.WarpCueTimer;
import dev.voidcraft.client.warp.WarpCues;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/**
 * The warp drive's sounds on the client (Issue #43, ADR-0171 D9). The crew hear each step of their own drive where they
 * stand ({@link WarpCues} decides which, from the committed record), and the subspace hum for the whole transit; an
 * observer hears a departure or an arrival at the hull. Played through {@link CombatAudioClient}, so the cue budgets,
 * the sound set and the out-of-earshot check are the ones every combat cue gets.
 */
final class WarpAudio {

    private static final WarpCueTimer TIMER = new WarpCueTimer();
    private static TransitHum hum;

    private WarpAudio() {
    }

    /**
     * A record arrived: sound its change, and start or stop the hum. When the player is no longer aboard the ship they
     * were told of, whatever is left of her sounds stops first (ADR-0171 Amendment 7).
     *
     * @param before the record the client held
     * @param heard the record its sound is a change from ({@code WarpVisuals.heard}), nearly always the same
     * @param after the record just received
     * @param now {@link WarpClient#now}
     */
    static void onRecord(Warp.CrewReport before, Warp.CrewReport heard, Warp.CrewReport after, long now) {
        if (before.aboard() && (!after.aboard() || before.ship() != after.ship())) {
            leave();
        }
        WarpCues.on(heard, after).flatMap(cue -> TIMER.start(cue, now)).ifPresent(WarpAudio::sound);
        boolean wanted = WarpCues.transitHum(after.progress());
        if (wanted && (hum == null || hum.isStopped())) {
            hum = new TransitHum();
            Minecraft.getInstance().getSoundManager().play(hum);
        } else if (!wanted && hum != null) {
            hum.end();
            hum = null;
        }
    }

    /**
     * Once a client tick: a sound that waits for its moment in the picture starts when that comes.
     *
     * @param now {@link WarpClient#now}
     */
    static void tick(long now) {
        TIMER.due(now).ifPresent(WarpAudio::sound);
    }

    private static void sound(CombatCue cue) {
        CombatAudioClient.playToViewer(Optional.of(play(cue)));
    }

    /** An observer's event: the jump or the drop-out, at the hull. */
    static void onEvent(Warp.Event event) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }
        CombatCue cue = event.kind() == Warp.EventKind.DEPART ? CombatCue.WARP_JUMP : CombatCue.WARP_DROP_OUT;
        CombatAudioClient.play(client.level, play(cue), event.x(), event.y(), event.z());
    }

    /** Turbulence: the field shook; the alarm sounds where the crew stand. */
    static void onShudder() {
        sound(CombatCue.WARP_ABORT);
    }

    /** The player is off the ship: her hum and her one-shots are cut, not faded, because she is not round them. */
    private static void leave() {
        TIMER.cancel();
        if (hum != null) {
            hum.cut();
            hum = null;
        }
        WarpCues.CREW_ONE_SHOTS.forEach(CombatAudioClient::stopToViewer);
    }

    /** Disconnect or join: the hum stops, and nothing is left waiting to sound. */
    static void reset() {
        TIMER.cancel();
        if (hum != null) {
            hum.end();
            hum = null;
        }
    }

    private static CuePlay play(CombatCue cue) {
        return new CuePlay(cue, (float) CombatCueProfile.oneShot(cue).volume(), 1.0f);
    }

    /**
     * The subspace hum: listener-relative, looping, faded in over a second and out over half a second. It fades with
     * the tunnel when the server falls silent, and rises again if a record comes before it is gone.
     */
    private static final class TransitHum extends AbstractTickableSoundInstance {

        private static final float LEVEL = 0.55f;
        private boolean ending;

        TransitHum() {
            super(CombatSounds.event(CombatCue.WARP_TRANSIT), SoundSource.MASTER, RandomSource.create());
            this.looping = true;
            this.delay = 0;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.volume = 0.01f;
            this.pitch = 1.0f;
            this.x = 0;
            this.y = 0;
            this.z = 0;
        }

        void end() {
            ending = true;
        }

        void cut() {
            stop();
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (ending || !WarpClient.visuals().hum(WarpClient.now())) {
                volume -= LEVEL / 10f;
                if (volume <= 0f) {
                    stop();
                }
                return;
            }
            volume = Math.min(LEVEL, volume + LEVEL / 20f);
        }
    }
}
