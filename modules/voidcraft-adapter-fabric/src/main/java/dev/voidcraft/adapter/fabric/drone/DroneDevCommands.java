package dev.voidcraft.adapter.fabric.drone;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import dev.voidcraft.model.drone.DroneFleetView;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/** Read-only, operator-level observations for live verification of installed fleets. */
public final class DroneDevCommands {
    private DroneDevCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Function<ShipKey, Optional<DroneFleetView>> fleets, Function<ShipKey, Optional<String>> driveReport) {
        register(dispatcher, fleets, driveReport, ship -> Optional.empty());
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Function<ShipKey, Optional<DroneFleetView>> fleets, Function<ShipKey, Optional<String>> driveReport,
            Function<ShipKey, Optional<DroneConsoleReport>> navigation) {
        dispatcher.register(Commands.literal("voidcraftdev").requires(source -> source.hasPermission(4))
                .then(Commands.literal("drones").then(Commands.argument("ship", LongArgumentType.longArg(1))
                        .executes(ctx -> {
                            ShipKey ship = new ShipKey(LongArgumentType.getLong(ctx, "ship"));
                            var fleet = fleets.apply(ship);
                            if (fleet.isEmpty()) {
                                ctx.getSource().sendFailure(Component.literal("No commissioned fleet on " + ship));
                                return 0;
                            }
                            navigation.apply(ship).ifPresent(report -> report.units().forEach(unit -> {
                                var nav = unit.navigation();
                                ctx.getSource().sendSuccess(() -> Component.literal("navigation drone="
                                        + unit.drone().id().value() + " status=" + nav.status() + " waitTicks="
                                        + nav.waitingTicks() + " replans=" + nav.replans() + " expanded="
                                        + nav.expandedNodes() + " returnTicks=" + nav.returnTicks()
                                        + " rejected=" + nav.obstruction() + " next=" + nav.route()), false);
                            }));
                            DroneFleetView view = fleet.orElseThrow();
                            for (DroneView drone : view.drones()) {
                                ctx.getSource().sendSuccess(() -> Component.literal("drone " + drone.designation()
                                        + " grade=" + drone.grade() + " bay=" + drone.bay().value()
                                        + " state=" + drone.state() + " pose=" + drone.pose() + " task=" + drone.task()
                                        + " held=" + drone.held() + " battery=" + drone.batteryPercent()
                                        + " health=" + drone.health() + " fault=" + drone.fault()), false);
                            }
                            driveReport.apply(ship).ifPresent(report -> ctx.getSource()
                                    .sendSuccess(() -> Component.literal(report), false));
                            ctx.getSource().sendSuccess(() -> Component.literal("fleet " + ship
                                    + " drones=" + view.drones().size() + " active=" + view.active()
                                    + " docked=" + view.docked() + " locker=" + view.lockerItems()
                                    + " capacity=" + view.lockerCapacity() + " locked=" + view.fleetBattleLocked()),
                                    false);
                            return 1;
                        }))));
    }
}
