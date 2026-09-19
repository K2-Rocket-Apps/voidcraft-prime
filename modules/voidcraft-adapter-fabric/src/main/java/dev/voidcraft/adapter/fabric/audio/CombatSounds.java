package dev.voidcraft.adapter.fabric.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;

/**
 * The {@code voidcraft:} sound events Issue #168 registers, one per {@link CombatCue}.
 *
 * <p><b>Registered on both sides, played only on the client.</b> A sound event is registry content
 * like a block or an item, so it is registered here, in the common module, on the dedicated server
 * and the client alike: the two then agree on the sound-event registry's contents, and registry sync
 * has nothing to reconcile. The server never plays one — every cue is played by the client from a
 * packet describing a committed outcome — and the samples themselves ship only in the client
 * resources, where {@code ClientAssetCompletenessTest} proves each cue has its {@code sounds.json}
 * entry and files.
 *
 * <p><b>The ids come from the enum, not from a list kept beside it.</b> {@link #id} derives a
 * cue's identifier from {@link CombatCue#eventPath()}, and {@link #registerAll} walks {@link
 * CombatCue#values()}, so adding a cue registers it, and that same walk is what the completeness
 * gate uses to demand its assets. There is no second table to forget to update.
 */
public final class CombatSounds {

    /** The namespace every Voidcraft sound event lives in. */
    public static final String NAMESPACE = "voidcraft";

    private static final Map<CombatCue, SoundEvent> EVENTS = new EnumMap<>(CombatCue.class);

    private CombatSounds() {
    }

    /**
     * A cue's sound event identifier, which is also its {@code sounds.json} key.
     *
     * <p>Plain data: safe to call before the game's registries exist, which is what lets the
     * completeness gate run in an ordinary unit-test JVM.
     *
     * @param cue the cue
     * @return {@code voidcraft:<cue's event path>}
     */
    public static ResourceLocation id(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        return new ResourceLocation(NAMESPACE, cue.eventPath());
    }

    /** Registers one sound event per cue exactly once at common initialization. */
    public static void registerAll() {
        for (CombatCue cue : CombatCue.values()) {
            ResourceLocation id = id(cue);
            // The event's own range is not what limits how far a cue is heard. The client sound
            // engine reaches max(volume, 1) * the sample's attenuation_distance, and every combat cue
            // plays at volume 1 or less, so the per-sample attenuation_distance in sounds.json is the
            // reach (CombatCueProfile.audibleBlocks; the completeness gate keeps the two equal).
            SoundEvent event = SoundEvent.createVariableRangeEvent(id);
            Registry.register(BuiltInRegistries.SOUND_EVENT, id, event);
            EVENTS.put(cue, event);
        }
    }

    /**
     * The registered sound event for a cue.
     *
     * @param cue the cue
     * @return the event to hand to the sound engine
     * @throws IllegalStateException if called before {@link #registerAll}
     */
    public static SoundEvent event(CombatCue cue) {
        SoundEvent event = EVENTS.get(Objects.requireNonNull(cue, "cue"));
        if (event == null) {
            throw new IllegalStateException(cue + " has no sound event: CombatSounds.registerAll() has not run");
        }
        return event;
    }
}
