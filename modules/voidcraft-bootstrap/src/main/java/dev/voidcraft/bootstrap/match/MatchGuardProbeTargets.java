package dev.voidcraft.bootstrap.match;

import dev.voidcraft.adapter.fabric.match.MatchGuardProbe;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Where {@code /voidcraftdev match guardprobe} acts (Issue #314's live check of ADR-0123 D5): one cell inside the
 * fixed arena, away from the spawns; one control cell 16 blocks beyond its edge, which no match guards; and the top
 * block of the middle column of every match ship, in her shipyard, which is where Valkyrien Skies keeps her blocks.
 * Developer command only; server thread only.
 */
public final class MatchGuardProbeTargets implements Supplier<List<MatchGuardProbe.Target>> {

    private final MinecraftServer server;
    private final Supplier<MatchRuntime> runtime;
    private final MatchSides sides;
    private final VsShipAdapter ships;

    /**
     * @param server the live server
     * @param runtime the match runtime, or null while none is composed
     * @param sides which ships a match owns
     * @param ships the Valkyrien Skies adapter
     */
    public MatchGuardProbeTargets(MinecraftServer server, Supplier<MatchRuntime> runtime, MatchSides sides,
            VsShipAdapter ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    @Override
    public List<MatchGuardProbe.Target> get() {
        MatchRuntime match = runtime.get();
        if (match == null) {
            return List.of();
        }
        MatchArena arena = match.fixedArena();
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(arena.dimension().namespace(), arena.dimension().path())));
        if (level == null) {
            return List.of();
        }
        BlockCell centre = arena.centreCell();
        BlockRegion volume = arena.volume();
        List<MatchGuardProbe.Target> targets = new ArrayList<>();
        targets.add(new MatchGuardProbe.Target("arena", level,
                new BlockPos(centre.x(), centre.y(), volume.min().z() + 8), true));
        targets.add(new MatchGuardProbe.Target("control", level,
                new BlockPos(centre.x(), centre.y(), volume.max().z() + 16), true));
        List<ShipHandle> owned = new ArrayList<>(ships.directory().activeShips().stream()
                .filter(handle -> sides.owns(handle.ship())).toList());
        owned.sort(Comparator.comparingLong(handle -> handle.ship().value()));
        for (ShipHandle handle : owned) {
            ShipResult<BlockRegion> extent = ships.blocks().extentOf(handle);
            if (!extent.isAvailable()) {
                continue;
            }
            BlockRegion box = extent.orElseThrow();
            int x = Math.floorDiv(box.min().x() + box.max().x(), 2);
            int z = Math.floorDiv(box.min().z() + box.max().z(), 2);
            for (int y = box.max().y(); y >= box.min().y(); y--) {
                BlockPos pos = new BlockPos(x, y, z);
                if (!level.getBlockState(pos).isAir()) {
                    targets.add(new MatchGuardProbe.Target("ship-" + handle.ship().value(), level, pos, false));
                    break;
                }
            }
        }
        return List.copyOf(targets);
    }
}
