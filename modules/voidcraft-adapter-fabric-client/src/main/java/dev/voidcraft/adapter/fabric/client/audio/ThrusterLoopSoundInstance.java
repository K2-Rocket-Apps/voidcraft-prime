package dev.voidcraft.adapter.fabric.client.audio;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/**
 * One positional loop, as the sound engine sees it: first a ship's engine burn, now any loop.
 *
 * <p>A dumb puppet on purpose. It owns no decision about when it starts, how loud it is, or when it
 * ends: {@code EngineSoundClient} moves a ship's engine loop with {@link #follow} from what {@code
 * EngineSoundController} answered, once per client tick, and ends it with {@link #end} (ADR-0189).
 * The sound engine reads its volume, pitch, and position every tick, which is what lets one looping
 * sample follow the ship and swell and fall with the authoritative thrust.
 *
 * <p>{@code TractorLoopClient} drives a tractor beam's hum with the same puppet (ADR-0073 D5), and
 * the transporter, ship sound and collision loops do too: what it plays is the event it is
 * constructed with, and nothing in it is specific to an engine.
 */
final class ThrusterLoopSoundInstance extends AbstractTickableSoundInstance {

    ThrusterLoopSoundInstance(SoundEvent event) {
        super(event, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.looping = true;
        this.delay = 0;
        // Volume rises from the controller's first, near-silent step; a loop that started at zero
        // must not be skipped by the engine as inaudible.
        this.volume = 0.0f;
    }

    /** Moves the loop to where the burn is and how hard it is. */
    void follow(double worldX, double worldY, double worldZ, float loopVolume, float loopPitch) {
        this.x = worldX;
        this.y = worldY;
        this.z = worldZ;
        this.volume = loopVolume;
        this.pitch = loopPitch;
    }

    /** Ends the loop; the controller has already faded it to silence. */
    void end() {
        stop();
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    @Override
    public void tick() {
        // Driven from its owner's own once-per-tick update, so nothing to do here.
    }
}
