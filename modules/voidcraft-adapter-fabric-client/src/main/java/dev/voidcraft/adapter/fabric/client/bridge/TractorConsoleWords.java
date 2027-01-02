package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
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

    /** How many of her emitters reach the ship this seat has picked. */
    static Component reach(TractorConsoleView view) {
        return view.reaching() == 0 ? say("aim.none") : say("aim.reach", view.reaching(), view.emitters());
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

    static Component relation(TractorConsoleView.Relation relation) {
        return say("relation." + relation.name().toLowerCase(Locale.ROOT));
    }

    /** What a click there does, or what is there, a line each. */
    static List<Component> tip(Hit hit, TractorConsoleView view) {
        if (hit instanceof Hit.Pressed pressed) {
            String name = pressed.key().name().toLowerCase(Locale.ROOT);
            return List.of(say("tip.press", say("name." + name), TractorConsoleDesk.hotkey(pressed.key()).words()),
                    say("tip." + name));
        }
        if (hit instanceof Hit.Set set) {
            return List.of(level(set.level()), say("tip.level." + set.level().name().toLowerCase(Locale.ROOT)));
        }
        if (hit instanceof Hit.Emitter one) {
            return tip(view.tiles().get(one.place()));
        }
        if (hit instanceof Hit.Held held) {
            Group group = view.groups().get(held.place());
            return List.of(group.target(), linked(group));
        }
        if (hit instanceof Hit.Ship ship) {
            TractorConsoleView.Blip blip = view.blips().get(ship.place());
            return List.of(blip.name(), dotted(say("range", Math.round(Math.hypot(blip.right(), blip.ahead()))),
                    relation(blip.relation())));
        }
        return List.of(say("tip.page"));
    }

    private static List<Component> tip(Tile tile) {
        Component heat = say("tip.heat", tile.heat());
        if (tile.mode() != TractorMode.RELEASE) {
            heat = dotted(mode(tile.mode()), heat);
        }
        if (tile.role() != Role.NONE) {
            heat = dotted(role(tile.role()), heat);
        }
        Component first = dotted(say("emitter", tile.number()), state(tile));
        // Why it last let go is over once it works again.
        return tile.fault().isPresent() && !works(tile.phase()) ? List.of(first, heat, tile.fault().get())
                : List.of(first, heat);
    }

    /** @return whether it is on its way to a hull or has one */
    private static boolean works(TractorEmitterPhase phase) {
        return switch (phase) {
            case BOOTING, CHARGING, LATCHING, HOLDING -> true;
            case OFFLINE, COLD, READY, WARM, CLOSING, TRIPPED, NO_POWER -> false;
        };
    }

    private static Component dotted(Component one, Component other) {
        return say("dotted", one, other);
    }

    /** What the narrator says of the page. */
    static Component narration(TractorConsoleView view) {
        if (!view.signal()) {
            return say("no_signal");
        }
        if (view.refusal().isPresent() && view.refusalIsForPicked()) {
            return view.refusal().get();
        }
        if (view.pickedGroup().isEmpty() && view.aimedAt().isPresent()) {
            return view.reaching() < 0 ? say("narration.aim", view.aimedAt().get())
                    : say("narration.aim.reach", view.aimedAt().get(), view.reaching(), view.emitters());
        }
        return view.pickedGroup().map(group -> say("narration", group.target(), mode(group.mode()), group.linked(),
                group.total(), group.strain(), group.heat())).orElseGet(() -> say("no_groups"));
    }

    static Component say(String key, Object... args) {
        return Component.translatable(KEY + key, args);
    }

    static String tenths(double number) {
        return String.format(Locale.ROOT, "%.1f", number);
    }
}
