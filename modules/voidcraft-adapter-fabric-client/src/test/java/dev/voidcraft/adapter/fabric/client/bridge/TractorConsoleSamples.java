package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Blip;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Cone;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Relation;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;

/** Pages of the Tractor console to draw and measure. */
final class TractorConsoleSamples {

    private TractorConsoleSamples() {
    }

    static Tile tile(int number, TractorEmitterPhase phase, double progress, double seconds, TractorMode mode,
            int strain, int heat, Role role) {
        return new Tile(number, 1, phase, progress, seconds, false, false, mode, strain, heat, role, true, true,
                Optional.empty());
    }

    /** The Tow line film a moment after the group latched again: two beams on the Strake, a shuttle docking. */
    static TractorConsoleView towLine() {
        List<Tile> tiles = List.of(
                tile(1, TractorEmitterPhase.HOLDING, 1.0, 0.0, TractorMode.TOW, 14, 640, Role.LEAD),
                tile(2, TractorEmitterPhase.HOLDING, 1.0, 0.0, TractorMode.TOW, 6, 310, Role.CALLED),
                tile(3, TractorEmitterPhase.CHARGING, 0.35, 0.8, TractorMode.DOCK, 0, 60, Role.LEAD),
                tile(4, TractorEmitterPhase.BOOTING, 0.62, 0.7, TractorMode.DOCK, 0, 0, Role.STANDBY),
                tile(5, TractorEmitterPhase.READY, 0.0, 0.0, TractorMode.RELEASE, 0, 120, Role.NONE),
                tile(6, TractorEmitterPhase.WARM, 0.32, 3.4, TractorMode.TOW, 0, 520, Role.NONE),
                tile(7, TractorEmitterPhase.TRIPPED, 0.0, 0.0, TractorMode.RELEASE, 0, 870, Role.NONE),
                tile(8, TractorEmitterPhase.NO_POWER, 0.0, 0.0, TractorMode.RELEASE, 0, 0, Role.NONE),
                tile(9, TractorEmitterPhase.COLD, 0.0, 0.0, TractorMode.RELEASE, 0, 0, Role.NONE),
                tile(10, TractorEmitterPhase.OFFLINE, 0.0, 0.0, TractorMode.RELEASE, 0, 0, Role.NONE));
        List<Group> groups = List.of(
                new Group(1, Component.literal("Strake"), TractorMode.TOW, 2, 2, 2900, 2500, 14, 640,
                        Status.NONE, 0.0, List.of(0, 1)),
                new Group(2, Component.literal("Halcyon"), TractorMode.DOCK, 0, 2, 0, 90, 0, 60,
                        Status.SYNC, 0.4, List.of(2, 3)));
        List<Blip> blips = List.of(
                new Blip(Component.literal("Strake"), -180, 260, Relation.NEUTRAL, 1, true, false),
                new Blip(Component.literal("Halcyon"), 240, -60, Relation.FRIEND, 2, false, true),
                new Blip(Component.literal("Kestrel"), 330, 300, Relation.HOSTILE, 0, false, false),
                new Blip(Component.literal("Unknown 7"), -400, -210, Relation.UNKNOWN, 0, false, false));
        List<Cone> cones = List.of(new Cone(-20, 60, -0.6, 400, true), new Cone(20, -20, 1.5, 400, true));
        return new TractorConsoleView(Level.GROUP, groups, 0, tiles, 0, 0, blips, cones, 500, 100,
                OptionalInt.of(40), OptionalInt.of(2), EnumSet.allOf(Key.class),
                EnumSet.of(Key.TOW, Key.STAY_ARMED, Key.AUTO_RELATCH), true, true, false);
    }

    /** As many of everything as a ship can have, each with its longest words. */
    static TractorConsoleView widest() {
        List<Tile> tiles = new ArrayList<>();
        TractorEmitterPhase[] phases = TractorEmitterPhase.values();
        for (int i = 0; i < 24; i++) {
            TractorEmitterPhase phase = phases[i % phases.length];
            Tile one = tile(i + 1, phase, 1.0, 12.8, TractorMode.PUSH, i % 2 == 0 ? 20 : 0, 1000,
                    i % 3 == 0 ? Role.STANDBY : Role.CALLED);
            tiles.add(new Tile(one.number(), 4, phase, 1.0, 12.8, i >= 11, i >= 15, TractorMode.PUSH,
                    one.strain(), 1000, one.role(), true, true,
                    Optional.of(Component.literal("The line of sight was blocked"))));
        }
        List<Group> groups = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            groups.add(new Group(i + 1, Component.literal("WWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW"),
                    TractorMode.HOLD, 24, 24, 188_888, 199_999, 20, 1000, Status.values()[i % Status.values().length],
                    12.8, List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)));
        }
        List<Blip> blips = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            blips.add(new Blip(Component.literal("A very long name for one ship " + i), Math.sin(i) * 90 * i,
                    Math.cos(i * 1.7) * 90 * i, Relation.values()[i % Relation.values().length], i % 9, i == 7,
                    i % 2 == 0));
        }
        return new TractorConsoleView(Level.CATCH, groups, 4, tiles, 17, 1, blips, List.of(), 1000, 100,
                OptionalInt.of(888), OptionalInt.of(24), EnumSet.allOf(Key.class), EnumSet.allOf(Key.class), true, true,
                true);
    }

    /** A ship with no emitter doing anything and no one near. */
    static TractorConsoleView quiet() {
        return new TractorConsoleView(Level.MANUAL, List.of(), -1, List.of(), -1, 0, List.of(), List.of(), 500, 100,
                OptionalInt.empty(), OptionalInt.empty(), EnumSet.noneOf(Key.class), EnumSet.noneOf(Key.class), true,
                false, false);
    }

    /** The same page with a ship picked, and what there is to say of her. */
    static TractorConsoleView aimed(TractorConsoleView v, String name, int reaching, Optional<Component> refusal) {
        return new TractorConsoleView(v.level(), v.groups(), v.group(), v.tiles(), v.tile(), v.page(), v.blips(),
                v.cones(), v.mapRange(), v.strength(), v.length(), v.cameIn(), v.live(), v.lit(), v.signal(),
                v.watching(), v.replay(), Optional.of(Component.literal(name)), reaching, refusal);
    }

    /** The same page while the picked group holds another ship than the seat's designation. */
    static TractorConsoleView otherHeld() {
        TractorConsoleView v = towLine();
        List<Group> groups = v.groups().stream().map(g -> new Group(g.number(), g.target(), g.mode(), g.linked(),
                g.total(), g.force(), g.need(), g.strain(), g.heat(), g.status(), g.seconds(), g.members(), false))
                .toList();
        return new TractorConsoleView(v.level(), groups, v.group(), v.tiles(), v.tile(), v.page(), v.blips(),
                v.cones(), v.mapRange(), v.strength(), v.length(), v.cameIn(), v.live(), v.lit(), v.signal(),
                v.watching(), v.replay());
    }

    /** A ship with emitters that hold no one. */
    static TractorConsoleView idle() {
        TractorConsoleView v = towLine();
        return new TractorConsoleView(v.level(), List.of(), -1, v.tiles(), -1, 0, v.blips(), v.cones(), v.mapRange(),
                v.strength(), OptionalInt.empty(), OptionalInt.empty(), v.live(), EnumSet.noneOf(Key.class), true,
                false, false);
    }
}
