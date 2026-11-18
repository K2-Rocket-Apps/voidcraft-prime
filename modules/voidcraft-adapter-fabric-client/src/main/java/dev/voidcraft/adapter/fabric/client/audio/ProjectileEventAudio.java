package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a committed guided-weapon causal moment sounds like: the one place a wire event-kind ordinal
 * becomes a decision about audio.
 *
 * <p>It lives here rather than in {@code voidcraft-client} because the event kind is a wire-layer
 * enum owned by {@code voidcraft-adapter-fabric}, which the pure presentation module may not see —
 * the same reason {@code ProjectileClientState} owns the ordinal-to-kind decode for the track store.
 * The mapping is pure, so it is tested with no game running.
 *
 * <p>The moments and what they sound like:
 * <ul>
 *   <li>{@code LAUNCH}: the launch cue, pitched for the munition family the launch names;</li>
 *   <li>{@code IMPACT}: a strike on the hull, and the detonation of the warhead that made it;</li>
 *   <li>{@code INTERCEPT}: the detonation alone — point defense killed the round in space, so there
 *       is nothing for it to strike;</li>
 *   <li>{@code MISS}: nothing. A flight that ended on fuel, range, or a self-destruct does not say
 *       whether it detonated, and audio does not guess: a sound must follow a committed outcome.</li>
 * </ul>
 *
 * <p>An event kind this client does not have plays nothing, mirroring the store's decode: a newer
 * server's unknown moment is dropped, never thrown. A munition family this client does not have
 * costs the launch only its pitch — the launch itself was committed — and falls back to the family
 * the renderer draws an unidentified round as, so the ear and the eye agree about it.
 */
public final class ProjectileEventAudio {

    private ProjectileEventAudio() {
    }

    /**
     * The one-shots a committed causal moment plays, in the order they should sound.
     *
     * @param eventKindOrdinal the wire event kind's ordinal, exactly as it arrived
     * @param munitionKindOrdinal the wire munition ordinal; meaningful only on a launch
     * @param config the viewer's accessibility settings
     * @return the plays, possibly empty
     */
    public static List<CuePlay> plan(
            int eventKindOrdinal, int munitionKindOrdinal, AccessibilityConfig config) {
        return plan(eventKindOrdinal, munitionKindOrdinal, config, SoundSet.RECORDED);
    }

    /**
     * Plans a guided-weapon event's cues in a sound set.
     *
     * @param eventKindOrdinal the wire ordinal of the event kind
     * @param munitionKindOrdinal the wire ordinal of the munition family
     * @param config the viewer's accessibility settings
     * @param set the viewer's sound set
     * @return the plays, empty for a payload this client cannot read
     */
    public static List<CuePlay> plan(
            int eventKindOrdinal, int munitionKindOrdinal, AccessibilityConfig config, SoundSet set) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(set, "set");
        ProjectileEventKind[] kinds = ProjectileEventKind.values();
        if (eventKindOrdinal < 0 || eventKindOrdinal >= kinds.length) {
            return List.of();
        }
        List<CuePlay> plays = new ArrayList<>(2);
        switch (kinds[eventKindOrdinal]) {
            case LAUNCH -> CombatAudio.launch(munition(munitionKindOrdinal), config, set).ifPresent(plays::add);
            case IMPACT -> {
                CombatAudio.projectileImpact(config).ifPresent(plays::add);
                CombatAudio.explosion(config).ifPresent(plays::add);
            }
            case INTERCEPT -> CombatAudio.explosion(config).ifPresent(plays::add);
            case MISS -> {
                // A flight that ended without a hit is not a committed detonation.
            }
        }
        return List.copyOf(plays);
    }

    private static MunitionKind munition(int ordinal) {
        MunitionKind[] kinds = MunitionKind.values();
        return ordinal >= 0 && ordinal < kinds.length ? kinds[ordinal] : MunitionVisualStyle.DEFAULT_KIND;
    }
}
