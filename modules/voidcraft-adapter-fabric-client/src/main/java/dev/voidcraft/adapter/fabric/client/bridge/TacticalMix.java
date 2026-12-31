package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.firecontrol.BankFamily;
import java.util.HashMap;
import java.util.Map;

/** Per-console repeat attenuation and sample variation from the bridge demo's sound.js. */
final class TacticalMix {
    private record Heat(long at, double value) { }
    record Voice(float pitch, float gain) { }

    private final Map<String, Heat> played = new HashMap<>();
    enum ShieldChange { NONE, RAISE, LOWER, BOOST }
    private ShieldChange waiting = ShieldChange.NONE;
    private long until;
    private int boostFace;

    void reset() {
        played.clear();
        waiting = ShieldChange.NONE;
    }

    void expectPower(boolean raise, long now) {
        waiting = raise ? ShieldChange.RAISE : ShieldChange.LOWER;
        until = now + 1000;
    }

    void expectBoost(int face, long now) {
        waiting = ShieldChange.BOOST;
        boostFace = face;
        until = now + 1000;
    }

    boolean pendingShieldChange() {
        return waiting != ShieldChange.NONE;
    }

    ShieldChange observeShields(long now, boolean raised, int boosted) {
        if (now > until) {
            waiting = ShieldChange.NONE;
        }
        boolean confirmed = switch (waiting) {
            case NONE -> false;
            case RAISE -> raised;
            case LOWER -> !raised;
            case BOOST -> raised && (boosted & (1 << boostFace)) != 0;
        };
        if (!confirmed) {
            return ShieldChange.NONE;
        }
        var result = waiting;
        waiting = ShieldChange.NONE;
        return result;
    }

    // sound.js uses separate clocks even for effects from the same impact.
    boolean ready(String name, long now) {
        var last = played.get(name);
        if (last == null) {
            return true;
        }
        int gap = switch (name) {
            case "pickship", "pickblock", "picksys", "picknet" -> 50;
            case "lock" -> 1500;
            case "beam", "torp" -> 300;
            case "shieldhit" -> 280;
            case "hullhit" -> 260;
            case "cut", "partdead" -> 350;
            case "partoff", "shielddown" -> 500;
            default -> 30;
        };
        return now - last.at >= gap;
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
