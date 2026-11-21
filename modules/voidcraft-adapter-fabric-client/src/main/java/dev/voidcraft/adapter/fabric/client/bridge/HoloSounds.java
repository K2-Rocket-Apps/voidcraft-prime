package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.ReticleMotion;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * The Tactical holo console's interface sounds (ADR-0135 Amendment 3): a tick for a key, and a tone when the seat's
 * designation changes, when its lock is made, when it degrades and when it is lost.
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
