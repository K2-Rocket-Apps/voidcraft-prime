package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Creates a real Valkyrien Skies ship for developer testing, the only way this release supports.
 *
 * <h2>What Valkyrien Skies 2.4.11 actually offers, verified against the pinned jar</h2>
 *
 * <p>ADR-0005 observation O1 recorded that "the public API has no assembly, disassembly, create, or
 * delete method". That statement was re-checked against the resolved
 * {@code org.valkyrienskies:valkyrienskies-120-fabric:2.4.11} and
 * {@code org.valkyrienskies.core:api:1.1.0+cf208d8b56} artifacts rather than taken on trust, and it
 * still holds exactly:
 *
 * <ul>
 *   <li>{@code org.valkyrienskies.mod.api.VsApi} — the whole mod-side public surface — exposes ship
 *       <i>lookup</i> ({@code getShipManagingBlock}, {@code getShipManagingChunk},
 *       {@code getShipsIntersecting}, {@code getServerShipWorld}, {@code isChunkInShipyard}) and
 *       three render/registration events. It has no create, assemble, or delete method.
 *   <li>{@code org.valkyrienskies.core.api.VsCoreApi} exposes events, attachment registration, and
 *       transform/kinematics factories. It has no ship constructor either.
 *   <li>{@code org.valkyrienskies.core.api.world.ServerShipWorld} exposes queries, aerodynamics, and
 *       the connectivity augmentation surface. Nothing on it creates a ship.
 * </ul>
 *
 * <p>The code that does create one is
 * {@code org.valkyrienskies.mod.common.assembly.ShipAssembler#assembleToShip}. That package is
 * <b>forbidden to every module including this one</b> by ADR-0002's
 * {@code forbid * org.valkyrienskies.mod.common VS_IMPLEMENTATION_PACKAGE} rule, and both boundary
 * gates enforce it. Naming it here would fail the build; naming it by reflected string to evade the
 * gates would be worse, because it would defeat the check rather than satisfy it.
 *
 * <h2>What this class does instead</h2>
 *
 * <p>It performs the supported player workflow, server-side. ADR-0005 called that workflow "the only
 * supported way": a player right-clicks a block with {@code valkyrienskies:ship_assembler}. This
 * class does the same thing through Minecraft's own item API:
 *
 * <ol>
 *   <li>build a deterministic {@link VsTestShipPlan 7x7 stone plate} in the world, refusing rather
 *       than overwriting anything that is not already replaceable;
 *   <li>look the assembler item up in {@code BuiltInRegistries.ITEM} by its registry id;
 *   <li>call {@link Item#useOn} with a {@link UseOnContext} aimed at the plate's centre block.
 * </ol>
 *
 * <p>The engine's own item implementation then does the assembly, on the server thread, with the
 * same 7x7 footprint and unit scale a player's right-click produces — including its own
 * already-a-ship guard. <b>No Valkyrien Skies implementation type is named anywhere in this
 * class.</b> The single Valkyrien Skies detail it depends on is the item's registry id, which is
 * content rather than code: it survives internal refactors, it is checked at runtime with a clear
 * refusal when absent, and if a future release renames it this class fails loudly at the one line
 * that names it rather than failing to classload.
 *
 * <h2>What it deliberately does not do</h2>
 *
 * <p>It does not mint a {@link dev.voidcraft.model.ship.ShipHandle}, touch
 * {@link VsShipAdapter}'s maps, or move a lifecycle state. The plate becomes an engine ship and is
 * then discovered by {@link VsShipAdapter#reconcileLifecycle()} on a later tick through
 * {@code getLoadedShips()} — the same path, in the same order, with the same
 * {@code DISCOVERED -> ACTIVE} promotion gate, as a ship a player assembled by hand. That is why
 * {@link VsTestShipSpawn} carries an engine id and no Voidcraft identity: at the instant this method
 * returns, Voidcraft correctly does not have one yet.
 */
public final class VsTestShipFixture {

    private static final Logger LOGGER = LoggerFactory.getLogger(VsTestShipFixture.class);

    /**
     * The registered item whose right-click assembles a ship on Valkyrien Skies 2.4.11.
     *
     * <p>The one piece of Valkyrien Skies knowledge in this class, and deliberately the most stable
     * kind: a registry id is content that upstream's own recipes, advancements, and creative tabs
     * also depend on, so it does not move when implementation classes are renamed or repackaged.
     */
    private static final ResourceLocation SHIP_ASSEMBLER_ITEM =
            new ResourceLocation("valkyrienskies", "ship_assembler");

    /**
     * What the plate is made of.
     *
     * <p>Stone: it is not in {@code valkyrienskies:assemble_blacklist}, it has no block entity, no
     * gravity, and no orientation, and it is what ADR-0005's Issue #5 fixture used — so a plate
     * spawned here and a plate a reviewer builds by hand from that record are the same body.
     */
    private static final Block PLATE_BLOCK = Blocks.STONE;

    private final MinecraftServer server;

    private VsTestShipFixture(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    /**
     * Binds a fixture spawner to a running server.
     *
     * @param server the running server
     * @return the spawner
     */
    public static VsTestShipFixture attachedTo(MinecraftServer server) {
        return new VsTestShipFixture(server);
    }

    /**
     * Builds a deterministic plate at a planned site and assembles it into a real ship.
     *
     * <p>Must be called on the server thread: it mutates world block state and then drives an item
     * use, neither of which is safe from anywhere else.
     *
     * @param dimension the dimension to build in
     * @param plan where the plate goes, from {@link VsTestShipPlan#inFrontOf} or explicit coordinates
     * @return what was created
     * @throws VsTestShipSpawnException when the site is unusable or the engine created no ship
     */
    public VsTestShipSpawn spawn(DimensionKey dimension, VsTestShipPlan plan) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(plan, "plan");
        if (!server.isSameThread()) {
            throw new VsTestShipSpawnException(
                    "a test ship may only be spawned from the server thread; this ran on "
                            + Thread.currentThread().getName());
        }
        ServerLevel level = levelOf(dimension);
        if (level == null) {
            throw new VsTestShipSpawnException("no loaded level for dimension " + dimension);
        }
        requireInsideBuildHeight(level, plan);
        requireOutsideShipyard(level, plan);
        List<BlockState> replaced = requireClearAndCapture(level, plan);

        Item assembler = assemblerItem();
        Set<Long> before = engineShipIds();
        try {
            placePlate(level, plan);
            useAssemblerOn(level, plan, assembler);
        } catch (RuntimeException failed) {
            restore(level, plan, replaced);
            throw new VsTestShipSpawnException(
                    "the Valkyrien Skies ship assembler failed on the test plate; the blocks it would "
                            + "have used have been put back. See the server log for the cause.",
                    failed);
        }

        List<Long> created = newEngineShipIds(before);
        if (created.isEmpty()) {
            // Nothing was assembled, so the plate is still sitting in the world and is ours to undo.
            restore(level, plan, replaced);
            throw new VsTestShipSpawnException(
                    "Valkyrien Skies did not create a ship from the test plate at "
                            + plan.centreX() + " " + plan.centreY() + " " + plan.centreZ()
                            + "; the blocks have been put back. Check the server log for a Valkyrien "
                            + "Skies assembly message.");
        }
        if (created.size() > 1) {
            // Deliberately no rollback here. More than one new ship means assembly did happen and
            // has already moved the plate's blocks into shipyard space, so writing the captured
            // states back would not undo anything — it would only stamp air over a site the engine
            // has already emptied while leaving the ships behind. Naming them is the useful act.
            throw new VsTestShipSpawnException(
                    "Valkyrien Skies created " + created.size() + " ships from one test plate at "
                            + plan.centreX() + " " + plan.centreY() + " " + plan.centreZ()
                            + " (ids " + created + "). That is not a result this command can claim, and"
                            + " the plate was not rolled back because assembly already consumed it."
                            + " Remove them with Valkyrien Skies' own /vs delete.");
        }
        long engineShipId = created.get(0);
        LOGGER.info(
                "Voidcraft developer test ship assembled: Valkyrien Skies ship {} from a {}x{} {} plate at"
                        + " {} {} {} in {}",
                engineShipId,
                VsTestShipPlan.PLATE_EDGE,
                VsTestShipPlan.PLATE_EDGE,
                BuiltInRegistries.BLOCK.getKey(PLATE_BLOCK),
                plan.centreX(),
                plan.centreY(),
                plan.centreZ(),
                dimension);
        return new VsTestShipSpawn(
                engineShipId,
                plan.centreX(),
                plan.centreY(),
                plan.centreZ(),
                VsTestShipPlan.PLATE_BLOCK_COUNT);
    }

    // -----------------------------------------------------------------
    // Site checks
    // -----------------------------------------------------------------

    private static void requireInsideBuildHeight(ServerLevel level, VsTestShipPlan plan) {
        if (plan.centreY() < level.getMinBuildHeight()
                || plan.clearanceTopY() >= level.getMaxBuildHeight()) {
            throw new VsTestShipSpawnException(
                    "the test plate would sit outside the buildable height of " + level.dimension().location()
                            + " (y " + plan.centreY() + " with " + VsTestShipPlan.HEADROOM_LAYERS
                            + " layers of headroom, limits " + level.getMinBuildHeight() + " to "
                            + level.getMaxBuildHeight() + ")");
        }
    }

    /**
     * Refuses a site any part of which is already shipyard space.
     *
     * <p>The same guard {@code ShipAssemblerItem} applies to the clicked block, applied to the whole
     * footprint and applied <b>before</b> any block is placed. Doing it first is the point: the item
     * would refuse after this class had already written 49 stone blocks into a shipyard chunk, and
     * those blocks would then belong to somebody else's ship.
     */
    private void requireOutsideShipyard(ServerLevel level, VsTestShipPlan plan) {
        for (int chunkX = plan.minChunkX(); chunkX <= plan.maxChunkX(); chunkX++) {
            for (int chunkZ = plan.minChunkZ(); chunkZ <= plan.maxChunkZ(); chunkZ++) {
                if (ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ)) {
                    throw new VsTestShipSpawnException(
                            "chunk " + chunkX + ", " + chunkZ + " is already Valkyrien Skies shipyard space;"
                                    + " move away from the ship you are standing on and try again");
                }
            }
        }
    }

    /**
     * Checks every cell the plate and its headroom occupy, and captures what the plate will replace.
     *
     * <p>Refusing on anything that is not already replaceable is what keeps this command from eating
     * a developer's build. The captured states are the rollback: if the engine then declines to
     * assemble, {@link #restore} puts back exactly what was there, in the same order.
     */
    private static List<BlockState> requireClearAndCapture(ServerLevel level, VsTestShipPlan plan) {
        List<BlockState> replaced = new ArrayList<>(VsTestShipPlan.PLATE_BLOCK_COUNT);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = plan.minX(); x <= plan.maxX(); x++) {
            for (int z = plan.minZ(); z <= plan.maxZ(); z++) {
                for (int y = plan.centreY(); y <= plan.clearanceTopY(); y++) {
                    BlockState state = level.getBlockState(cursor.set(x, y, z));
                    if (!state.isAir() && !state.canBeReplaced()) {
                        throw new VsTestShipSpawnException(
                                "the test plate needs a clear " + VsTestShipPlan.PLATE_EDGE + "x"
                                        + VsTestShipPlan.PLATE_EDGE + " site with "
                                        + VsTestShipPlan.HEADROOM_LAYERS + " layers of headroom, but "
                                        + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + " is at "
                                        + x + " " + y + " " + z + ". Move somewhere open and try again.");
                    }
                    if (y == plan.centreY()) {
                        replaced.add(state);
                    }
                }
            }
        }
        return replaced;
    }

    // -----------------------------------------------------------------
    // World mutation
    // -----------------------------------------------------------------

    private static void placePlate(ServerLevel level, VsTestShipPlan plan) {
        BlockState plate = PLATE_BLOCK.defaultBlockState();
        for (int x = plan.minX(); x <= plan.maxX(); x++) {
            for (int z = plan.minZ(); z <= plan.maxZ(); z++) {
                level.setBlock(new BlockPos(x, plan.centreY(), z), plate, Block.UPDATE_ALL);
            }
        }
    }

    /**
     * Puts back what {@link #requireClearAndCapture} recorded, in the order it recorded it.
     *
     * <p>Iteration order here must match that method's exactly, which is why both walk x then z.
     */
    private static void restore(ServerLevel level, VsTestShipPlan plan, List<BlockState> replaced) {
        int index = 0;
        for (int x = plan.minX(); x <= plan.maxX(); x++) {
            for (int z = plan.minZ(); z <= plan.maxZ(); z++) {
                level.setBlock(new BlockPos(x, plan.centreY(), z), replaced.get(index++), Block.UPDATE_ALL);
            }
        }
    }

    /**
     * Right-clicks the plate's centre with the assembler, exactly as a player standing on top of it
     * would.
     *
     * <p>The context carries no player. {@code ShipAssemblerItem} reads
     * {@code UseOnContext#getPlayer} only to send a chat line and is null-safe about it, so a null
     * player costs one upstream message that this command replaces with its own — and it avoids
     * claiming that a player used an item they were never given. The hit is on the block's up face
     * at its centre, which is what a player looking down at the deck produces; the assembler uses
     * only {@code getClickedPos}, so the face and the exact hit vector do not change the outcome.
     */
    private static void useAssemblerOn(ServerLevel level, VsTestShipPlan plan, Item assembler) {
        BlockPos centre = new BlockPos(plan.centreX(), plan.centreY(), plan.centreZ());
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(centre), Direction.UP, centre, false);
        assembler.useOn(new UseOnContext(
                level, null, InteractionHand.MAIN_HAND, new ItemStack(assembler), hit));
    }

    // -----------------------------------------------------------------
    // Engine access
    // -----------------------------------------------------------------

    private static Item assemblerItem() {
        return BuiltInRegistries.ITEM.getOptional(SHIP_ASSEMBLER_ITEM).orElseThrow(() ->
                new VsTestShipSpawnException(
                        "no item is registered as " + SHIP_ASSEMBLER_ITEM + "; this server is not running "
                                + "a Valkyrien Skies build that provides the ship assembler, so there is no "
                                + "supported way to create a ship on it"));
    }

    private Set<Long> engineShipIds() {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        if (shipWorld == null) {
            throw new VsTestShipSpawnException("Valkyrien Skies has no server ship world for this server");
        }
        Set<Long> ids = new HashSet<>();
        for (ServerShip ship : shipWorld.getAllShips()) {
            ids.add(ship.getId());
        }
        return ids;
    }

    /**
     * Every engine ship id that exists now and did not before.
     *
     * <p>Diffing the id set is how this class learns what the item created, because {@link Item#useOn}
     * returns an {@code InteractionResult} and not the ship. The diff is sound because both halves are
     * taken on the server thread with the item use between them, and ship creation is a server-thread
     * operation — so nothing else can add a ship inside the window.
     *
     * <p>The set read is {@code getAllShips()} rather than {@code getLoadedShips()} on purpose: a
     * freshly assembled ship is registered immediately but its shipyard chunks load over the following
     * seconds, so the loaded set is the wrong place to look for it and would report a false "no ship
     * was created" — after which this class would roll back a plate the engine had already consumed.
     */
    private List<Long> newEngineShipIds(Set<Long> before) {
        List<Long> added = new ArrayList<>();
        for (Long id : engineShipIds()) {
            if (!before.contains(id)) {
                added.add(id);
            }
        }
        return added;
    }

    private ServerLevel levelOf(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation location = level.dimension().location();
            if (location.getNamespace().equals(dimension.namespace())
                    && location.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
