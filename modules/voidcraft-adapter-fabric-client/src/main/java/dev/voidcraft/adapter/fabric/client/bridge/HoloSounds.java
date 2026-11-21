package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.ReticleMotion;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * The Tactical holo console's interface sounds (ADR-0135 Amendment 3): a tick for a key, a tone when the seat's
 * designation changes, when its lock is made, when it degrades and when it is lost, the acquisition beep that quickens
 * as the lock fills, the console coming up, a new contact, a refused press and a camera swinging.
 *
 * <p>They follow {@link ReticleMotion}'s cues, which follow the seat's own Science report: a sound is never a claim
 * the report did not make. They are interface sounds, heard only by the operator, played from the game's own sound
 * set at a pitch for each cue; the mod's recorded combat cues ({@code docs/combat-audio.md}) are untouched. Dedicated
 * samples for these five moments are the owner's to choose by ear.
 */
final class HoloSounds {

    private HoloSounds() {
    }

    private static void ui(Minecraft minecraft, Holder<SoundEvent> sound, float pitch, float volume) {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(sound.value(), pitch, volume));
    }

    private static void ui(Minecraft minecraft, SoundEvent sound, float pitch, float volume) {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }

    /**
     * The acquisition beep, as the mock's: quicker and higher as the lock fills, from a beep every 0.34 s to one
     * every 0.07 s.
     *
     * @param progress the lock component's own progress, 0 to 1
     * @param sinceLastMs how long since the last beep
     * @return whether it beeped
     */
    static boolean acquiring(Minecraft minecraft, double progress, long sinceLastMs) {
        double p = Math.max(0.0, Math.min(1.0, progress));
        long gap = Math.round((0.34 + (0.07 - 0.34) * p) * 1000.0);
        if (sinceLastMs < gap) {
            return false;
        }
        ui(minecraft, SoundEvents.NOTE_BLOCK_BIT, (float) (0.9 + p * 1.1), 0.22f);
        return true;
    }

    /** The console coming up. */
    static void boot(Minecraft minecraft) {
        ui(minecraft, SoundEvents.BEACON_ACTIVATE, 1.6f, 0.35f);
    }

    /** A contact the seat had not been told of before. */
    static void ping(Minecraft minecraft) {
        ui(minecraft, SoundEvents.NOTE_BLOCK_CHIME, 1.2f, 0.35f);
    }

    /** One of her own shield faces has collapsed. */
    static void alarm(Minecraft minecraft) {
        ui(minecraft, SoundEvents.NOTE_BLOCK_DIDGERIDOO, 1.2f, 0.6f);
        ui(minecraft, SoundEvents.NOTE_BLOCK_BIT, 0.5f, 0.5f);
    }

    /** The server refused a press. */
    static void deny(Minecraft minecraft) {
        ui(minecraft, SoundEvents.NOTE_BLOCK_BASS, 0.6f, 0.5f);
    }

    /** A camera swinging to a new view. */
    static void swing(Minecraft minecraft) {
        ui(minecraft, SoundEvents.UI_TOAST_IN, 1.4f, 0.4f);
    }

    static void click(Minecraft minecraft) {
        ui(minecraft, SoundEvents.UI_BUTTON_CLICK, 1.6f, 0.25f);
    }

    static void play(Minecraft minecraft, Set<ReticleMotion.Cue> cues) {
        for (ReticleMotion.Cue cue : cues) {
            switch (cue) {
                case DESIGNATED -> ui(minecraft, SoundEvents.NOTE_BLOCK_HAT, 1.5f, 0.5f);
                case LOCKED -> {
                    ui(minecraft, SoundEvents.NOTE_BLOCK_BIT, 1.8f, 0.6f);
                    ui(minecraft, SoundEvents.NOTE_BLOCK_BASEDRUM, 0.6f, 0.5f);
                }
                case DEGRADED -> ui(minecraft, SoundEvents.NOTE_BLOCK_BIT, 0.7f, 0.4f);
                case LOST -> ui(minecraft, SoundEvents.NOTE_BLOCK_DIDGERIDOO, 0.6f, 0.5f);
                default -> {
                }
            }
        }
    }
}
