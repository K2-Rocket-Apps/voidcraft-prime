package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/** The Tractor console's words: the tractor rules' own, one for each thing an emitter or a group can be doing. */
final class TractorConsoleWords {

    /** The strain from which it is called out: half way to the break, when the ship calls for help. */
    static final int STRAIN_CALLED = 10;

    private static final String KEY = "voidcraft.tractor_console.";

    private TractorConsoleWords() {
    }

    static Component state(Tile tile) {
        return switch (tile.phase()) {
            case OFFLINE -> say("offline");
            case COLD -> say("cold");
            case BOOTING -> tile.quick() ? say("quick") : say("booting", (int) Math.floor(tile.progress() * 100.0));
            case READY -> say("ready");
            case CHARGING -> tile.quick() ? say("quick") : say("charging", tenths(tile.seconds()));
            case LATCHING -> say(tile.again() ? "relatch" : "latching");
            case HOLDING -> tile.strain() >= STRAIN_CALLED ? say("strain", tile.strain())
                    : say("holding", mode(tile.mode()));
            case WARM -> say("warm", tenths(tile.seconds()));
            case CLOSING -> say("closing");
            case TRIPPED -> say("tripped");
            case NO_POWER -> say("no_power");
        };
    }

    static Component mode(TractorMode mode) {
        return say("mode." + mode.name().toLowerCase(Locale.ROOT));
    }

    static Component status(Status status, double seconds) {
        return switch (status) {
            case NONE -> Component.empty();
            case UNDER_CAP -> say("under_cap");
            case CANT_HOLD -> say("cant_hold");
            case SYNC -> say("sync", tenths(seconds));
        };
    }

    static Component cameIn(int emitter) {
        return say("came_in", emitter);
    }

    static Component role(Role role) {
        return role == Role.NONE ? Component.empty() : say("role." + role.name().toLowerCase(Locale.ROOT));
    }

    static Component key(Key key) {
        return say("key." + key.name().toLowerCase(Locale.ROOT));
    }

    static Component level(Level level) {
        return say("level." + level.name().toLowerCase(Locale.ROOT));
    }

    static Component linked(Group group) {
        return say("linked", mode(group.mode()), group.linked(), group.total());
    }

    /** What the beams pull against what it takes, in meganewtons once either is a thousand kilonewtons. */
    static Component force(int force, int need) {
        return Math.max(force, need) < 1000 ? say("force.kn", force, need)
                : say("force.mn", tenths(force / 1000.0), tenths(need / 1000.0));
    }

    static Component say(String key, Object... args) {
        return Component.translatable(KEY + key, args);
    }

    static String tenths(double number) {
        return String.format(Locale.ROOT, "%.1f", number);
    }
}
