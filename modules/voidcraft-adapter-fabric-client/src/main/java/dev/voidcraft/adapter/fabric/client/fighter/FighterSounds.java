package dev.voidcraft.adapter.fabric.client.fighter;

import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** The fighter's sounds, all of them from the mod's own recorded set, played in the pilot's ears. */
final class FighterSounds {

    private static Engine engine;
    private static boolean boosting;
    private static boolean locked;
    private static boolean jammed;
    private static double rushing;

    private FighterSounds() {
    }

    private static final class Engine extends AbstractTickableSoundInstance {

        Engine(String name) {
            super(event(name), SoundSource.PLAYERS, RandomSource.create());

            looping = true;
            delay = 0;
            volume = 0.01f;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (!FighterPilot.active()) {
                stop();
                return;
            }
            FighterCraft craft = FighterPilot.craft();
            double share = craft.speed() / craft.tuning().max();
            double work = craft.boosting() ? 1 : FighterPilot.input().brake() ? 0.3 : FighterPilot.lever();
            volume = (float) FighterMath.clamp(0.12 + 0.2 * work + 0.1 * share, 0, 0.5);
            pitch = (float) FighterMath.clamp(0.7 + 0.35 * share + (craft.boosting() ? 0.25 : 0), 0.5, 1.9);
        }

        void end() {
            stop();
        }
    }

    private static SoundEvent event(String name) {
        return SoundEvent.createVariableRangeEvent(new ResourceLocation("voidcraft", name));
    }

    private static void play(String name, double volume, double pitch) {
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(new ResourceLocation("voidcraft", name),
                SoundSource.PLAYERS, (float) volume, (float) pitch, RandomSource.create(), false, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true));
    }

    static void frame(double dt) {
        if (engine == null || engine.isStopped()) {
            engine = new Engine("combat.engine_main_loop");
            Minecraft.getInstance().getSoundManager().play(engine);
        }
        FighterCraft craft = FighterPilot.craft();
        if (craft.boosting() && !boosting) {
            play("combat.engine_main_surge", 0.7, 1.15);
        } else if (!craft.boosting() && boosting) {
            play("combat.engine_main_cut", 0.35, 1.2);
        }
        if (craft.locked() && !locked) {
            play("combat.phaser_low_energy", 0.6, 1);
        }
        if (FighterPilot.guns().jammed() && !jammed) {
            play("combat.phaser_overheat", 0.6, 1);
        }
        boosting = craft.boosting();
        locked = craft.locked();
        jammed = FighterPilot.guns().jammed();
        rushing = Math.max(0, rushing - dt);
    }

    static void shot() {
        play("combat.phaser_pistol_discharge", 0.4, 0.95 + Math.random() * 0.12);
    }

    /** A shot went close by. */
    static void near() {
        if (rushing <= 0) {
            rushing = 0.15;
            play("combat.flak_flight", 0.4, 1.5);
        }
    }

    static void happened(FighterEvent event) {
        switch (event.kind()) {
            case HIT -> play("tactical.pickblock", 0.55, 1.5);
            case KILL -> play("combat.explosion", 0.8, 1.15);
            case STRUCK -> play(FighterPilot.newest().shield() > 0 ? "combat.shield_impact"
                    : "combat.hull_impact_light", 0.6, 1.1);
            case DOWN -> play("combat.internal_explosion", 0.9, 1);
            case RING -> play("tactical.lock", 0.6, 1.1 + 0.03 * event.subject());
            case LAP, WAVE -> play("combat.transporter_complete", 0.6, 1.2);
            case FLIP -> play("combat.engine_thruster_puff_1", 0.9, 0.8);
            default -> { }
        }
    }

    static void stop() {
        if (engine != null) {
            engine.end();
            engine = null;
        }
        boosting = false;
    }
}
