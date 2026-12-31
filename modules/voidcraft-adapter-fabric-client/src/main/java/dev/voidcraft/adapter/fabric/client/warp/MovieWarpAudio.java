package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.warp.WarpEars;
import dev.voidcraft.client.warp.WarpTrack;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The bridge demo Movie's warp sound in the game (the warp proof of concept): its own synth, rendered into five pieces
 * by {@code scripts/warp-sound/render.mjs}, each started at the drive's moment so the Movie's timing holds. The crew
 * hear the spin-up with its snap exactly 3 s in, the bed under warp, and the drop-out 1.6 s before she arrives; anyone
 * outside hears the departure or the arrival at her hull. Transwarp and
 * Riptide have their own pieces of the same score. It plays beside the drive's own cues, in either sound set,
 * and only with the Movie's look.
 */
final class MovieWarpAudio {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");

    /** The spin-up piece carries the first seconds of warp space; the bed comes in under its tail. */
    private static final int BED_DELAY_TICKS = 60;

    private static final WarpTrack TRACK = new WarpTrack();
    private static Bed bed;

    private MovieWarpAudio() {
    }

    /** A crew record arrived. */
    static void onRecord(Warp.Progress before, Warp.Progress after, long ship, boolean boarded) {
        if (!WarpClient.MOVIE) {
            return;
        }
        // Whoever comes aboard her in her spin-up is hearing it already.
        if (after.state() == Warp.State.ENGAGING && before.state() != Warp.State.ENGAGING && !boarded) {
            if (engage != null) {
                Minecraft.getInstance().getSoundManager().stop(engage);
            }
            engage = aboard(switch (after.kind()) {
                case NORMAL -> CombatCue.WARP_MOVIE_ENGAGE;
                case TRANSWARP -> CombatCue.TRANSWARP_MOVIE_ENGAGE;
                case RIPTIDE -> CombatCue.RIPTIDE_MOVIE_ENGAGE;
            });
        } else if (before.state() == Warp.State.ENGAGING && after.state() != Warp.State.ENGAGING
                && after.state() != Warp.State.TRANSIT && engage != null) {
            // Stood down before the snap: the track must not go on to a jump that is not coming.
            Minecraft.getInstance().getSoundManager().stop(engage);
            engage = null;
        }
        if (TRACK.startsBed(ship, after.request(), after.kind(), before.state(), after.state(),
                after.etaTicks() > 0 ? after.etaTicks() / 20.0 : Double.NaN, bed != null && !bed.isStopped())) {
            bed = new Bed(after.kind(), before.state() == Warp.State.ENGAGING ? BED_DELAY_TICKS : 0);
            Minecraft.getInstance().getSoundManager().play(bed);
        } else if (after.state() != Warp.State.TRANSIT && bed != null) {
            // Dropped without the eta running out (a fault, an abort, an arrival the bed did not see coming).
            if (TRACK.leavesUnheard(before.state(), after.state())) {
                WarpAudio.heard(aboard(bed.out));
            }
            bed.end();
            bed = null;
        }
    }

    /** The spin-up's own sound, stopped when it is stood down. */
    private static SoundInstance engage;
    private static final WarpEars<SoundInstance> EARS = new WarpEars<>();

    /**
     * Another ship going or coming, heard from where she is: the Movie's outside track from 3 s before the snap is
     * played as her spin-up starts. A departure whose spin-up was not heard (she began out of range) has none.
     */
    static void onEvent(Warp.Event event) {
        Minecraft client = Minecraft.getInstance();
        long now = System.nanoTime();
        if (!WarpClient.MOVIE || client.level == null || client.player == null) {
            return;
        }
        if (event.kind() == Warp.EventKind.CANCEL) {
            SoundInstance stood = EARS.cancelled(event);
            if (stood != null) {
                client.getSoundManager().stop(stood);
            } else if (engage != null && WarpClient.visuals().current().state() == Warp.State.IDLE) {
                // They stepped off her in the spin-up, and it is stood down: its sound is the one still playing.
                client.getSoundManager().stop(engage);
                engage = null;
            }
            return;
        }
        java.util.Optional<Long> aboard = WarpHold.aboard(client.player);
        WarpEars.Place place = aboard.isEmpty() ? WarpEars.Place.OUTSIDE
                : WarpClient.visuals().warpSpace(now) > 0 ? WarpEars.Place.IN_WARP
                : WarpClient.visuals().underWay(now) ? WarpEars.Place.ABOARD_WARPING : WarpEars.Place.ABOARD;
        WarpEars.Due due = EARS.hear(event, now / 1e9, place,
                aboard.flatMap(id -> WarpHull.of(client.level, id, true)).map(WarpHull::centre).orElse(null));
        if (due == null) {
            return;
        }
        CombatCue cue = switch (event.way()) {
            case NORMAL -> due.cue() == WarpEars.Cue.GOING ? CombatCue.WARP_MOVIE_DEPART : CombatCue.WARP_MOVIE_ARRIVE;
            case TRANSWARP -> switch (due.cue()) {
                case GOING -> CombatCue.TRANSWARP_MOVIE_DEPART;
                case OPENING -> CombatCue.TRANSWARP_MOVIE_OPEN;
                case COMING -> CombatCue.TRANSWARP_MOVIE_ARRIVE;
            };
            case RIPTIDE -> switch (due.cue()) {
                case GOING -> CombatCue.RIPTIDE_MOVIE_DEPART;
                case OPENING -> CombatCue.RIPTIDE_MOVIE_OPEN;
                case COMING -> CombatCue.RIPTIDE_MOVIE_ARRIVE;
            };
        };
        SoundInstance sound = new SimpleSoundInstance(CombatSounds.event(cue), SoundSource.MASTER, (float) due.volume(),
                1.0f, RandomSource.create(), event.x(), event.y(), event.z());
        EARS.started(sound);
        LOGGER.info("WARP-SOUND {} at ({}, {}, {}) volume={}", cue, (int) event.x(), (int) event.y(), (int) event.z(),
                due.volume());
        client.getSoundManager().play(sound);
    }

    /**
     * Once a client tick: a ship heard going or coming who has been camouflaged or cloaked since, and so is hidden
     * from this player, is heard no more (ADR-0148 D11). The game keeps a stealthed ship's sounds from starting
     * ({@code SoundEngineHideMixin}); her warp's sound began before she was hidden and would tell where she is.
     *
     * @param level the client level
     */
    static void silenceHidden(Level level) {
        if (level == null) {
            return;
        }
        for (SoundInstance playing : EARS.silence(e -> ClientShips.engine().hidesPoint(level, e.x(), e.y(), e.z()))) {
            Minecraft.getInstance().getSoundManager().stop(playing);
            LOGGER.info("WARP-SOUND stopped at ({}, {}, {}): she is hidden from this player since",
                    (int) playing.getX(), (int) playing.getY(), (int) playing.getZ());
        }
    }

    /** A disconnect or a join: the trip itself is forgotten too. */
    static void forgetTrip() {
        TRACK.reset();
    }

    /** The crew's pieces stop (the bed, the spin-up's); an outside track goes on. */
    static void endCrew() {
        if (bed != null) {
            bed.end();
            bed = null;
        }
        if (engage != null) {
            Minecraft.getInstance().getSoundManager().stop(engage);
            engage = null;
        }
    }

    /** Everything playing stops; what was heard on this trip is remembered. */
    static void reset() {
        if (bed != null) {
            bed.end();
            bed = null;
        }
        if (engage != null) {
            Minecraft.getInstance().getSoundManager().stop(engage);
        }
        for (SoundInstance playing : EARS.clear()) {
            Minecraft.getInstance().getSoundManager().stop(playing);
        }
        engage = null;
    }

    private static SoundInstance aboard(CombatCue cue) {
        SoundInstance sound = new SimpleSoundInstance(CombatSounds.event(cue).getLocation(), SoundSource.MASTER, 1.0f,
                1.0f, RandomSource.create(), false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        LOGGER.info("WARP-SOUND {} aboard", cue);
        Minecraft.getInstance().getSoundManager().play(sound);
        return sound;
    }

    /** Under warp: the Movie's bed, looping, until shortly before the drop-out, whose own sound then takes over. */
    private static final class Bed extends AbstractTickableSoundInstance {

        private static final float LEVEL = 1.0f;
        private int wait;
        private boolean ending;
        /** What takes over from it. */
        private final CombatCue out;

        /** The stream's two sounds play over it once each, and it gives way to them. */
        private final boolean streams;
        private boolean closed;
        private boolean opened;
        private int under;

        Bed(Warp.Kind kind, int wait) {
            super(CombatSounds.event(switch (kind) {
                case NORMAL -> CombatCue.WARP_MOVIE_TRANSIT;
                case TRANSWARP -> CombatCue.TRANSWARP_MOVIE_TRANSIT;
                case RIPTIDE -> CombatCue.RIPTIDE_MOVIE_TRANSIT;
            }), SoundSource.MASTER, RandomSource.create());
            this.out = switch (kind) {
                case NORMAL -> CombatCue.WARP_MOVIE_DROP_OUT;
                case TRANSWARP -> CombatCue.TRANSWARP_MOVIE_DROP_OUT;
                case RIPTIDE -> CombatCue.RIPTIDE_MOVIE_DROP_OUT;
            };
            this.streams = kind == Warp.Kind.RIPTIDE;
            this.wait = wait;
            this.looping = true;
            this.delay = 0;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.volume = 0.001f;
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
            double left = WarpClient.visuals().secondsToDropOut(System.nanoTime());
            if (!ending && TRACK.nearsDropOut(left)) {
                WarpAudio.heard(aboard(out));
                ending = true;
            }
            if (ending) {
                volume -= LEVEL / 8f;
                if (volume <= 0f) {
                    stop();
                }
                return;
            }
            if (wait > 0) {
                wait--;
                return;
            }
            stream(left);
            float level = under > 0 ? LEVEL * 0.35f : LEVEL;
            under = Math.max(0, under - 1);
            volume += Math.max(-LEVEL / 20f, Math.min(LEVEL / 20f, level - volume));
        }

        /** The stream closing round her and letting her go, each heard once, at the moment it is seen. */
        private void stream(double left) {
            double gone = WarpClient.visuals().secondsSinceJump(System.nanoTime());
            if (!streams || !(gone + left >= dev.voidcraft.client.warp.RiptideMotion.STREAM_TRIP_SECONDS)) {
                return;
            }
            double closes = dev.voidcraft.client.warp.RiptideMotion.closes(gone + left)
                    - dev.voidcraft.client.warp.RiptideMotion.STREAM_RISE_SECONDS;
            if (!closed && gone >= closes) {
                closed = true;
                // One who comes to it later has missed it.
                if (gone < closes + 1) {
                    WarpAudio.heard(aboard(CombatCue.RIPTIDE_MOVIE_STREAM));
                    under = 130;
                }
            }
            double opens = dev.voidcraft.client.warp.RiptideMotion.opens(gone + left);
            if (!opened && left <= opens) {
                opened = true;
                if (left > opens - 1) {
                    WarpAudio.heard(aboard(CombatCue.RIPTIDE_MOVIE_RELEASE));
                    under = 50;
                }
            }
        }
    }
}
