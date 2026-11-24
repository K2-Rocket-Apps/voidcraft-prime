package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Same-ship cargo for repair drone resupply, behind the domain's ship cargo port (repair drone spec
 * section 9): the vanilla containers (chests, barrels,
 * any {@link Container} block entity) inside one ship's own block extent in her shipyard.
 *
 * <p><b>Authorized.</b> Only containers inside the asking ship's extent are ever read; the drone system asks only for
 * its own ship, so no drone draws from another ship or the world. <b>Bounded and cached.</b> A ship's container list
 * is built from the block entities of her loaded chunks (at most {@link #MAX_CHUNKS}), kept for
 * {@link #CACHE_TICKS}, and rebuilt early at most once per {@link #RESCAN_COOLDOWN_TICKS} when a withdrawal comes
 * up short; the drone system itself calls only on demand, at most its per-tick item budget.
 */
public final class FabricShipCargo {

    /** Where a ship's blocks are: her shipyard dimension and her block extent there. */
    public record Site(DimensionKey dimension, BlockRegion extent) {
        public Site {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(extent, "extent");
        }
    }

    static final int MAX_CHUNKS = 256;
    static final long CACHE_TICKS = 200L;
    static final long RESCAN_COOLDOWN_TICKS = 40L;

    private final MinecraftServer server;
    private final Function<ShipKey, Optional<Site>> sites;
    private final Map<ShipKey, Cached> cache = new HashMap<>();

    public FabricShipCargo(MinecraftServer server, Function<ShipKey, Optional<Site>> sites) {
        this.server = Objects.requireNonNull(server, "server");
        this.sites = Objects.requireNonNull(sites, "sites");
    }

    /** @return how many of a type were taken from the ship's containers, at most {@code max} */
    public int withdraw(ShipKey ship, BlockTypeId type, int max) {
        Item item = itemOf(type);
        if (item == null || max < 1) {
            return 0;
        }
        int taken = take(containers(ship, false), item, max);
        if (taken < max) {
            List<Container> fresh = containers(ship, true);
            if (fresh != null) {
                taken += take(fresh, item, max - taken);
            }
        }
        return taken;
    }

    /** @return how many of a type were put into the ship's containers */
    public int deposit(ShipKey ship, BlockTypeId type, int count) {
        Item item = itemOf(type);
        if (item == null || count < 1) {
            return 0;
        }
        List<Container> containers = containers(ship, false);
        int left = count;
        for (Container container : containers == null ? List.<Container>of() : containers) {
            left = put(container, item, left);
            if (left == 0) {
                break;
            }
        }
        return count - left;
    }

    /** A bounded observation of same-ship cargo that could actually be withdrawn, excluding tagged stacks. */
    public List<RepairMaterial> observedCargo(ShipKey ship) {
        List<Container> holds = containers(ship, false);
        return holds == null ? List.of() : observe(holds, 256);
    }

    static List<RepairMaterial> observe(List<Container> holds, int slotBudget) {
        Map<BlockTypeId, Integer> counts = new java.util.LinkedHashMap<>();
        for (Container hold : holds) {
            for (int slot = 0; slot < hold.getContainerSize() && slotBudget > 0; slot++, slotBudget--) {
                ItemStack stack = hold.getItem(slot);
                if (!stack.isEmpty() && !stack.hasTag()) {
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    counts.merge(new BlockTypeId(id.getNamespace(), id.getPath()), stack.getCount(), Integer::sum);
                }
            }
            if (slotBudget == 0) {
                break;
            }
        }
        return counts.entrySet().stream().map(e -> new RepairMaterial(e.getKey(), e.getValue())).toList();
    }

    /** Stocks the physical lockers of a freshly built preset. Container discovery never calls this. */
    public boolean stockStarterLockers(ShipKey ship, List<BlockCell> cells, List<RepairMaterial> manifest) {
        Site site = sites.apply(ship).orElse(null);
        ServerLevel level = site == null ? null : levelOf(site.dimension());
        if (level == null) {
            return false;
        }
        List<BarrelBlockEntity> lockers = new ArrayList<>();
        for (BlockCell cell : cells) {
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (!site.extent().contains(cell) || !level.isLoaded(pos)
                    || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity locker)) {
                return false;
            }
            lockers.add(locker);
        }
        List<SimpleContainer> packed = packStarterManifest(lockers, manifest);
        Component name = Component.literal("Repair Bay Supplies");
        for (BarrelBlockEntity locker : lockers) {
            if (!name.equals(locker.getCustomName()) && !locker.isEmpty()) {
                throw new IllegalStateException("Fresh repair bay locker contains items at " + locker.getBlockPos());
            }
        }
        for (int i = 0; i < lockers.size(); i++) {
            BarrelBlockEntity locker = lockers.get(i);
            if (name.equals(locker.getCustomName())) {
                continue;
            }
            SimpleContainer load = packed.get(i);
            for (int slot = 0; slot < load.getContainerSize(); slot++) {
                locker.setItem(slot, load.getItem(slot));
            }
            // Name and stacks persist in the same block entity save. A partially saved pair can resume per barrel.
            locker.setCustomName(name);
            locker.setChanged();
        }
        return true;
    }

    /** Preflights every item and slot before changing a single physical inventory. */
    static List<SimpleContainer> packStarterManifest(List<? extends Container> lockers, List<RepairMaterial> manifest) {
        List<SimpleContainer> plan = lockers.stream().map(c -> new SimpleContainer(c.getContainerSize())).toList();
        for (RepairMaterial material : manifest) {
            Item item = Objects.requireNonNull(itemOf(material.type()), "unregistered material " + material.type());
            int left = material.count();
            for (SimpleContainer container : plan) {
                left = put(container, item, left);
                if (left == 0) {
                    break;
                }
            }
            if (left > 0) {
                throw new IllegalArgumentException("No locker slot for " + left + " of " + material.type());
            }
        }
        return plan;
    }

    /** Forgets a retired ship's cache. */
    public void forget(ShipKey ship) {
        cache.remove(ship);
    }

    static int take(List<Container> containers, Item item, int max) {
        if (containers == null) {
            return 0;
        }
        int taken = 0;
        for (Container container : containers) {
            for (int slot = 0; slot < container.getContainerSize() && taken < max; slot++) {
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty() && stack.is(item) && !stack.hasTag()) {
                    int n = Math.min(max - taken, stack.getCount());
                    container.removeItem(slot, n);
                    taken += n;
                }
            }
            if (taken > 0) {
                container.setChanged();
            }
            if (taken >= max) {
                break;
            }
        }
        return taken;
    }

    static int put(Container container, Item item, int count) {
        int left = count;
        boolean changed = false;
        for (int slot = 0; slot < container.getContainerSize() && left > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            int limit = Math.min(container.getMaxStackSize(), item.getMaxStackSize());
            if (stack.isEmpty()) {
                int n = Math.min(left, limit);
                container.setItem(slot, new ItemStack(item, n));
                left -= n;
                changed = true;
            } else if (stack.is(item) && !stack.hasTag() && stack.getCount() < limit) {
                int n = Math.min(left, limit - stack.getCount());
                stack.grow(n);
                left -= n;
                changed = true;
            }
        }
        if (changed) {
            container.setChanged();
        }
        return left;
    }

    /** @return the ship's containers, from cache unless stale or a short withdrawal asks for a rescan */
    private List<Container> containers(ShipKey ship, boolean rescan) {
        long now = server.overworld().getGameTime();
        Cached cached = cache.get(ship);
        boolean stale = cached == null || now - cached.scannedAt >= CACHE_TICKS;
        if (!stale && rescan && now - cached.scannedAt < RESCAN_COOLDOWN_TICKS) {
            return null;
        }
        if (!stale && !rescan) {
            return live(cached);
        }
        Optional<Site> site = sites.apply(ship);
        ServerLevel level = site.map(Site::dimension).map(this::levelOf).orElse(null);
        if (level == null) {
            cache.remove(ship);
            return null;
        }
        Cached fresh = new Cached(level, scan(level, site.get().extent()), now);
        cache.put(ship, fresh);
        return live(fresh);
    }

    private static List<Container> live(Cached cached) {
        List<Container> out = new ArrayList<>(cached.positions.size());
        for (BlockPos pos : cached.positions) {
            if (cached.level.isLoaded(pos) && cached.level.getBlockEntity(pos) instanceof Container container) {
                out.add(container);
            }
        }
        return out;
    }

    private static List<BlockPos> scan(ServerLevel level, BlockRegion extent) {
        List<BlockPos> found = new ArrayList<>();
        int minX = extent.min().x() >> 4;
        int maxX = extent.max().x() >> 4;
        int minZ = extent.min().z() >> 4;
        int maxZ = extent.max().z() >> 4;
        int visited = 0;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (++visited > MAX_CHUNKS) {
                    return found;
                }
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (Map.Entry<BlockPos, BlockEntity> entry : chunk.getBlockEntities().entrySet()) {
                    BlockPos pos = entry.getKey();
                    if (entry.getValue() instanceof Container && extent.contains(
                            new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ()))) {
                        found.add(pos.immutable());
                    }
                }
            }
        }
        return found;
    }

    private ServerLevel levelOf(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation id = level.dimension().location();
            if (id.getNamespace().equals(dimension.namespace()) && id.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }

    private static Item itemOf(BlockTypeId type) {
        return BuiltInRegistries.ITEM.getOptional(new ResourceLocation(type.namespace(), type.path())).orElse(null);
    }

    private record Cached(ServerLevel level, List<BlockPos> positions, long scannedAt) {
    }
}
