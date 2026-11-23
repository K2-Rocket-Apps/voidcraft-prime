package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlock;
import dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

/** A crew member commissioning a physical bay on their own hull. This path grants no drones or materials. */
public record SurvivalDroneBays(ShipLocatorPort locator, ShipBlockPort blocks, ComponentRegistry registry,
        RepairDroneSystem drones, MatchSides matches, Supplier<SurvivalOwnershipHost> ownership) {
    private static final BlockTypeId LEAF = new BlockTypeId("voidcraft", "drone_bay_leaf");
    private static final BlockTypeId FEED = new BlockTypeId("voidcraft", "drone_bay_feed");
    private static final BlockTypeId ARMOUR = new BlockTypeId("voidcraft", "capital_hull_plate");

    public static void listen(Supplier<SurvivalDroneBays> active) {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            BlockPos pos = hit.getBlockPos();
            if (hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty() || player.isSpectator()
                    || !player.getAbilities().mayBuild || !level.getBlockState(pos).is(DroneBayControllerBlock.BLOCK)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer crew && active.get() != null) {
                crew.displayClientMessage(Component.literal(active.get().commission(crew, pos)), false);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        });
    }

    private String commission(ServerPlayer crew, BlockPos pos) {
        var level = crew.serverLevel();
        var key = level.dimension().location();
        var source = locator.shipOwningPlacedBlock(new DimensionKey(key.getNamespace(), key.getPath()),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ())).orElse(null);
        if (source == null) {
            return "Assemble and claim the ship before commissioning its repair bay.";
        }
        var ship = source.ship();
        if (matches.owns(ship.ship())) {
            return "Repair bays are disabled during Fleet Battle.";
        }
        var owner = ownership.get();
        if (owner == null || owner.book().ownerOf(ship.ship()).isEmpty()
                || owner.refusesHull(crew, level, pos)) {
            return "Commission a player-owned ship and obtain permission to modify its hull.";
        }
        BlockCell base = source.cell();
        var read = blocks.sampleRegion(ship, BlockRegion.between(base.offset(-2, 0, -2), base.offset(2, 7, 2)));
        if (!read.isAvailable()) {
            return "The bay is still loading. Try again when the hull is ready.";
        }
        Map<BlockCell, BlockSample> shape = new HashMap<>();
        read.orElseThrow().forEach(sample -> shape.put(sample.cell(), sample));
        String problem = inspect(base, shape);
        if (problem != null) {
            return problem;
        }
        var feed = registry.inRegion(ship.ship(), BlockRegion.of(base.offset(1, 0, 0))).value().stream()
                .flatMap(List::stream).filter(record -> record.typeId().equals(PowerTypes.CONSUMER)).findFirst();
        if (feed.isEmpty()) {
            return "The bay power feed is awaiting discovery. Connect it to the ship grid and try again.";
        }
        ComponentGrade grade = capitalDeck(base, shape) ? ComponentGrade.CAPITAL : ComponentGrade.STANDARD;
        var problemFitting = drones.fitEmptyBay(ship, base.offset(0, 1, 0), feed.get().key(), grade);
        if (problemFitting.isPresent()) {
            return "A nearby bay is already commissioned or the ship holds its limit of " + DroneFleetSnapshot.MAX_BAYS
                    + ". Use Damage Control to manage existing bays.";
        }
        return grade + " bay commissioned. Load materials into ship cargo and select Fabricate at Damage Control.";
    }

    static String inspect(BlockCell base, Map<BlockCell, BlockSample> cells) {
        if (!type(cells, base.offset(1, 0, 0)).equals(FEED)) {
            return "Place a repair bay power feed immediately east of the controller, connected to a conduit.";
        }
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (!solid(cells, base.offset(x, 0, z))) {
                    return "Complete the solid 3 by 3 cradle floor around the controller.";
                }
                if (!type(cells, base.offset(x, 4, z)).equals(LEAF)) {
                    return "Place a 3 by 3 roof of repair bay leaves four blocks above the controller.";
                }
                for (int y = 1; y <= 7; y++) {
                    if (y != 4 && !type(cells, base.offset(x, y, z)).equals(BlockTypeId.AIR)) {
                        return "Clear the 3 by 3 lift shaft and leave three blocks of open sky above the leaves.";
                    }
                }
            }
        }
        for (int y = 1; y <= 3; y++) {
            for (int n = -1; n <= 1; n++) {
                if (!solid(cells, base.offset(-2, y, n)) || !solid(cells, base.offset(2, y, n))
                        || !solid(cells, base.offset(n, y, -2)) || !solid(cells, base.offset(n, y, 2))) {
                    return "Enclose the three-block-high bay on four sides and close its crew hatch.";
                }
            }
        }
        for (int y : List.of(1, 2)) {
            if (!type(cells, base.offset(-2, y, 0)).equals(AtmosphereTypes.PRESSURE_DOOR)) {
                return "Install two pressure door cells in the middle of the west wall and close both.";
            }
        }
        return null;
    }

    static boolean capitalDeck(BlockCell base, Map<BlockCell, BlockSample> cells) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if ((z != 0 || x == -1) && !type(cells, base.offset(x, 0, z)).equals(ARMOUR)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static BlockTypeId type(Map<BlockCell, BlockSample> cells, BlockCell at) {
        return cells.getOrDefault(at, BlockSample.empty(at)).type();
    }

    private static boolean solid(Map<BlockCell, BlockSample> cells, BlockCell at) {
        var block = cells.get(at);
        return block != null && block.solid();
    }
}
