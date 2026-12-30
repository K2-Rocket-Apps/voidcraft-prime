package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.firecontrol.BankFamily;
import java.util.HashMap;
import java.util.Map;

/** Per-console repeat attenuation and sample variation from the bridge demo's sound.js. */
final class TacticalMix {
    private record Heat(long at, double value) { }
    record Voice(float pitch, float gain) { }

    private final Map<String, Heat> played = new HashMap<>();

    void reset() {
        played.clear();
    }

    static float pitch(BankFamily family) {
        if (family == null) {
            return 1; // A single weapon acknowledgement has no family.
        }
        return switch (family) {
            case PHASER -> .9f;
            case BEAM -> 1.15f;
            case SPINAL -> .62f;
            case LAUNCHER -> 1f;
        };
    }

    Voice voice(String name, long now, float gain, float pitch, double pitchSample, double gainSample) {
        var previous = played.get(name);
        double heat = previous == null ? 0 : previous.value * Math.exp(-Math.max(0, now - previous.at) / 4000.);
        played.put(name, new Heat(now, heat + 1));
        double tame = Math.max(.3, 1 / (1 + .45 * heat));
        double jitter = switch (name) {
            case "beam" -> .06;
            case "torp", "shieldhit" -> .05;
            case "cut", "hullhit" -> .08;
            case "partdead" -> .07;
            case "partoff" -> .04;
            default -> .008;
        };
        return new Voice((float) (pitch * (1 + (pitchSample * 2 - 1) * jitter)),
                (float) (gain * tame * (1 - gainSample * (jitter > .04 ? .18 : .06))));
    }
}
