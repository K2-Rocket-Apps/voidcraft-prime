package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.warp.WarpCrewSounds;
import dev.voidcraft.client.warp.WarpCues;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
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

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/warp-client");
    private static final WarpCrewSounds<SoundInstance> CREW = new WarpCrewSounds<>();
    private static TransitHum hum;
    /** The drive's own cues the Movie's sound takes the place of, with its look. */
    private static final java.util.Set<CombatCue> MOVIE_SOUNDS = java.util.EnumSet.of(CombatCue.WARP_ENGAGE,
            CombatCue.WARP_JUMP, CombatCue.WARP_DROP_OUT);

    private WarpAudio() {
    }

    /** A record arrived: sound its change, and start or stop the hum. */
    static void onRecord(Warp.Progress before, Warp.Progress after, long ship, boolean boarded) {
        // Coming aboard a ship whose drive is already busy is not hearing it change (WarpCues).
        WarpCues.on(before, after, boarded).filter(cue -> !WarpClient.MOVIE || !MOVIE_SOUNDS.contains(cue))
                .ifPresent(cue -> {
                    LOGGER.info("WARP-SOUND {} aboard ship {}", cue, ship);
                    CombatAudioClient.viewerSound(play(cue)).ifPresent(WarpAudio::heard);
                });
        MovieWarpAudio.onRecord(before, after, ship, boarded);
        // The Movie's look brings the Movie's own sound for the jump, the transit and the drop-out (MovieWarpAudio).
        boolean wanted = WarpCues.transitHum(after) && !WarpClient.MOVIE;
        if (wanted && (hum == null || hum.isStopped())) {
            hum = new TransitHum();
            Minecraft.getInstance().getSoundManager().play(hum);
        } else if (!wanted && hum != null) {
            hum.end();
            hum = null;
        }
    }

    /** An observer's event: the jump or the drop-out, at the hull. */
    static void onEvent(Warp.Event event) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }
        if (WarpClient.MOVIE) {
            MovieWarpAudio.onEvent(event);
            return;
        }
        if (!WarpCues.classicOutside(event.kind())) {
            return;
        }
        CombatCue cue = event.kind() == Warp.EventKind.DEPART ? CombatCue.WARP_JUMP : CombatCue.WARP_DROP_OUT;
        CombatAudioClient.play(client.level, play(cue), event.x(), event.y(), event.z());
    }

    /** Turbulence: the field shook; the alarm sounds where the crew stand. */
    static void onShudder() {
        CombatAudioClient.viewerSound(play(CombatCue.WARP_ABORT)).ifPresent(WarpAudio::heard);
    }

    static void heard(SoundInstance sound) {
        var manager = Minecraft.getInstance().getSoundManager();
        CREW.heard(sound, manager::isActive, manager::stop);
    }

    /**
     * Her warp is no longer this player's (the server released them, or nothing has been heard of her for too long):
     * the crew's sounds stop, the bed and the spin-up's piece with them; what they hear of ships outside goes on.
     */
    static void endCrew() {
        CREW.clear(Minecraft.getInstance().getSoundManager()::stop);
        MovieWarpAudio.endCrew();
        if (hum != null) {
            hum.end();
            hum = null;
        }
    }

    /** Disconnect or join: the hum stops. */
    static void reset() {
        CREW.clear(Minecraft.getInstance().getSoundManager()::stop);
        MovieWarpAudio.reset();
        if (hum != null) {
            hum.end();
            hum = null;
        }
    }

    private static CuePlay play(CombatCue cue) {
        return new CuePlay(cue, (float) CombatCueProfile.oneShot(cue).volume(), 1.0f);
    }

    /** The subspace hum: listener-relative, looping, faded in over a second and out over half a second. */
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

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (ending) {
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
