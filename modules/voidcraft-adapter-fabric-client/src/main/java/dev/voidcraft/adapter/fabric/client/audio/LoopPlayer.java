package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.client.audio.LoopMixer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

/**
 * The sound engine's side of a {@link LoopMixer}: one looping instance per source, moved and levelled as the mixer
 * says. It decides nothing.
 *
 * @param <K> the mixer's source key
 */
final class LoopPlayer<K> {

    private final Map<K, ThrusterLoopSoundInstance> loops = new HashMap<>();

    /**
     * Applies one tick's commands.
     *
     * @param client the client
     * @param commands what the mixer decided
     * @param points where each source is now; a source with no point keeps its loop where it was
     */
    void apply(Minecraft client, List<LoopMixer.Command<K>> commands, Map<K, Vector3d> points) {
        for (LoopMixer.Command<K> command : commands) {
            ThrusterLoopSoundInstance loop = loops.get(command.key());
            Vector3d at = points.get(command.key());
            switch (command.kind()) {
                case START, SUSTAIN -> {
                    if (loop == null) {
                        if (at == null) {
                            continue;
                        }
                        loop = new ThrusterLoopSoundInstance(CombatSounds.event(command.cue()));
                        loops.put(command.key(), loop);
                        loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                        client.getSoundManager().play(loop);
                        continue;
                    }
                    if (at != null) {
                        loop.follow(at.x, at.y, at.z, command.volume(), command.pitch());
                    } else {
                        loop.follow(loop.getX(), loop.getY(), loop.getZ(), command.volume(), command.pitch());
                    }
                    // The engine can drop a loop without telling the instance (a resource reload, a zero
                    // slider); asking it is the only test, as ThrusterLoopClient records.
                    if (!client.getSoundManager().isActive(loop)) {
                        client.getSoundManager().play(loop);
                    }
                }
                case STOP -> {
                    ThrusterLoopSoundInstance ending = loops.remove(command.key());
                    if (ending != null) {
                        ending.end();
                        client.getSoundManager().stop(ending);
                    }
                }
            }
        }
    }

    /** Forgets every instance; the caller has already stopped the mixer. */
    void clear() {
        loops.clear();
    }
}
