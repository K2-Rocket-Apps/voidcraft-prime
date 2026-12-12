package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.hangar.HangarConsoleTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/** Accessible service rooms, paired shuttle hangars and exterior maintenance airlocks. */
final class AeternumServices {

    static final List<HangarSite> HANGARS = List.of(hangar(1), hangar(-1));

    private AeternumServices() {
    }

    private static HangarSite hangar(int side) {
        return new HangarSite(side > 0 ? "Port Shuttle Bay" : "Starboard Shuttle Bay", HangarCraft.SHUTTLE,
                BlockRegion.between(new BlockCell(side * 58, 28, -60), new BlockCell(side * 81, 33, -50)),
                new BlockCell(side * 81, 30, -55), side > 0 ? BlockFacing.EAST : BlockFacing.WEST,
                List.of(), new BlockCell(side * 70, 28, -55));
    }

    static void interior(ShipworksBuild b) {
        String[] rooms = {"ventral machinery", "maintenance workshop", "emergency operations",
            "medical laboratories", "armory", "fleet operations", "science laboratories",
            "senior command", "crew quarters", "observation lounge"};
        for (int i = 0; i < AeternumFrame.FLOORS.length; i++) {
            int floor = AeternumFrame.FLOORS[i];
            b.room(rooms[i], floor, -6, 6, -10, -2);
        }
        b.room("sickbay", 22, -6, 6, -60, -48);
        b.room("captain ready room", 42, 9, 15, 24, 33);
        b.room("conference room", 42, -15, -9, 24, 33);
        b.room("stellar cartography", 37, -6, 6, 40, 49);
        b.room("cargo storage", 17, -6, 6, 5, 19);
        b.room("crew mess and arboretum", 32, 9, 17, 10, 25);
        for (int z : new int[] {-20, -10, 40, 50}) {
            ShipworksFit.quarters(b, 37, 11, z);
            ShipworksFit.quarters(b, 37, -12, z);
        }
    }

    static void install(ShipworksBuild b) {
        for (HangarSite bay : HANGARS) {
            int side = bay.outward().stepX();
            // Open, unpressurized launch bay. The inboard bulkhead/door separates its vacuum
            // from the wing; the service registers the actual docked craft, not a fake shuttle.
            for (int x = 58; x <= 81; x++) {
                for (int z = -60; z <= -50; z++) {
                    b.set(side * x, 27, z, AeternumFrame.ARMOUR);
                    for (int y = 28; y <= 33; y++) {
                        b.clear(side * x, y, z);
                    }
                    b.set(side * x, 34, z, AeternumFrame.ARMOUR);
                }
            }
            for (int z = -61; z <= -49; z++) {
                for (int y = 28; y <= 33; y++) {
                    b.set(side * 57, y, z, ShipworksBuild.BULKHEAD);
                }
            }
            for (int y = 28; y <= 29; y++) {
                b.fit(new BlockCell(side * 57, y, -55), AtmosphereTypes.PRESSURE_DOOR, null,
                        "hangar access pressure door", true);
            }
            for (int z : new int[] {-61, -49}) {
                for (int x = 58; x <= 81; x++) {
                    for (int y = 28; y <= 33; y++) {
                        b.set(side * x, y, z, AeternumFrame.ARMOUR);
                    }
                }
            }
            b.name(new BlockCell(side * 64, 28, -55), bay.name());
            b.fit(new BlockCell(side * 59, 28, -58), HangarConsoleTypes.CONSOLE_BLOCK,
                    bay.outward(), "hangar console", false);
            b.fit(new BlockCell(side * 59, 28, -55),
                    ShipworksFit.v(TractorTypes.EMITTER_BLOCK, AeternumFrame.GRADE),
                    bay.outward(), "hangar tractor", true);
            bay.placeShell(b.ship);
            // The shell is inert but is still physical: prevent later fit-out from replacing it.
            bay.shellBlocks().keySet().forEach(cell -> b.fitted.put(cell, "docked shuttle shell"));
        }
        // The airlocks use the original physical controller/door production path.
        b.airlock(1, 27, 0, 12);
        b.airlock(-1, 27, -1, -12);
        PresetDroneBays.AETERNUM.install(b.ship);
        for (var berth : PresetDroneBays.AETERNUM.berths) {
            // Keep the actual launch and recovery shaft free of automatic conduit routing.
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    for (int y = berth.dock().y(); y <= 64; y++) {
                        if (y != berth.hatchY()) {
                            b.clear(berth.dock().x() + x, y, berth.dock().z() + z);
                        }
                    }
                }
            }
            b.fitted.put(berth.consumer(), "repair bay power feed");
            b.powered.add(berth.consumer());
            b.fitted.put(berth.dock().offset(0, -1, 0), "repair bay controller");
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    BlockCell leaf = new BlockCell(berth.dock().x() + x, berth.hatchY(), berth.dock().z() + z);
                    b.fitted.put(leaf, "repair bay hatch leaf");
                }
            }
        }
        PresetDroneBays.AETERNUM.lockers.forEach(cell -> b.fitted.put(cell, "repair material locker"));
    }
}
