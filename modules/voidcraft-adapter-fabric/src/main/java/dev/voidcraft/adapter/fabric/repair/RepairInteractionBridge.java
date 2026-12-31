package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.space.PlacedBlock;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;

/** Static adapter seam for common item singletons and a per-server repair runtime. */
public final class RepairInteractionBridge {

    private static volatile RepairInteractionGateway gateway;

    private RepairInteractionBridge() {
    }

    /** Installs the server runtime's authoritative repair ingress. */
    public static void install(RepairInteractionGateway installedGateway) {
        gateway = Objects.requireNonNull(installedGateway, "installedGateway");
    }

    /** Clears the current server runtime's authoritative repair ingress. */
    public static void uninstall() {
        gateway = null;
    }

    /**
     * Whether a repair tool used on this block would reach an open repair task on the running server.
     *
     * @return false with no server runtime installed
     */
    public static boolean hasTaskAt(ServerPlayer player, PlacedBlock clicked, Direction face, RepairToolId tool) {
        return Optional.ofNullable(gateway)
                .map(active -> active.hasTaskAt(player, clicked, face, tool))
                .orElse(false);
    }

    /** Offers a physical interaction to the running server, if any. */
    public static boolean submit(ServerPlayer player, PlacedBlock clicked, Direction face, RepairToolId tool) {
        return Optional.ofNullable(gateway)
                .map(active -> active.submit(
                        Objects.requireNonNull(player, "player"),
                        Objects.requireNonNull(clicked, "clicked"),
                        Objects.requireNonNull(face, "face"),
                        Objects.requireNonNull(tool, "tool")))
                .orElse(false);
    }
}
