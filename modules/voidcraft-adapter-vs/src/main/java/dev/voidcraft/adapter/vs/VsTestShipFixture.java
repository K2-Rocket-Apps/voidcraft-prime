package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.vessel.ShipPlateException;
import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.vessel.ShipPlateSpawn;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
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
 *   <li>build a deterministic {@link ShipPlatePlan 7x7 stone plate} in the world, refusing rather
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
 * {@link ShipPlateSpawn} carries an engine id and no Voidcraft identity: at the instant this method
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
     * @param plan where the plate goes, from {@link ShipPlatePlan#inFrontOf} or explicit coordinates
     * @return what was created
     * @throws ShipPlateException when the site is unusable or the engine created no ship
     */
    public ShipPlateSpawn spawn(DimensionKey dimension, ShipPlatePlan plan) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(plan, "plan");
        if (!server.isSameThread()) {
            throw new ShipPlateException(
                    "a test ship may only be spawned from the server thread; this ran on "
                            + Thread.currentThread().getName());
        }
        ServerLevel level = levelOf(dimension);
        if (level == null) {
            throw new ShipPlateException("no loaded level for dimension " + dimension);
        }
        // The item lookup happens before anything touches the world or Valkyrien Skies, so a server
        // that cannot do this at all says so without having placed a block first.
        Item assembler = assemblerItem();
        requireInsideBuildHeight(level, plan);
        requireOutsideShipyard(level, plan);
        int topY = Math.min(plan.clearanceTopY(), level.getMaxBuildHeight() - 1);
        requireNothingStandingThere(level, plan, topY);
        List<BlockState> replaced = requireClearAndCapture(level, plan, topY);

        Set<Long> before = engineShipIds();
        List<BlockPos> occupiedRingBefore = occupiedRingCells(level, plan);
        try {
            placePlate(level, plan);
            useAssemblerOn(level, plan, assembler);
        } catch (RuntimeException | Error failed) {
            // `Error` is in the net on purpose, and it is not defensive padding. The assembly this
            // drives reports one of its two documented failures by throwing
            // `AssertionError("Couldn't move blocks")` — after deleting the ship it had already
            // created — which is what happens when every candidate block is filtered out, for example
            // because a datapack added the plate's block to `valkyrienskies:assemble_blacklist`
            // (that tag ships `"replace": false`, so a datapack can). Catching only RuntimeException
            // let that escape every handler between here and the server tick loop: no rollback, 49
            // stone blocks abandoned in the world, and a dedicated server brought down by a developer
            // command. Verified in the 2.4.11 bytecode, not inferred.
            List<Long> orphans = restoreIfNothingWasAssembled(level, plan, topY, replaced, before, failed);
            if (failed instanceof VirtualMachineError) {
                // Out of memory or stack: the world has been put back if it could be, but nothing
                // here can honestly carry on pretending this is a command refusal.
                throw failed;
            }
            // Logged here, where the cause still exists. The refusal travels to chat as a message
            // only — DevCommandException carries no cause and the command tree does not log a
            // refusal — so without this line "see the server log" would point at nothing.
            LOGGER.error(
                    "Valkyrien Skies ship assembly threw for the Voidcraft test plate at {} {} {}",
                    plan.centreX(), plan.centreY(), plan.centreZ(), failed);
            throw new ShipPlateException(
                    "the Valkyrien Skies ship assembler failed on the test plate at "
                            + plan.centreX() + " " + plan.centreY() + " " + plan.centreZ()
                            + (orphans.isEmpty()
                                    ? "; the blocks it would have used have been put back."
                                    : "; ship(s) " + orphans + " had already been created before it"
                                            + " failed, so the plate was left as the engine had it."
                                            + " Remove them with Valkyrien Skies' own /vs delete.")
                            + " See the server log for the cause.",
                    failed);
        }

        List<Long> created = newEngineShipIds(before);
        if (created.isEmpty()) {
            // Nothing was assembled, so the plate is still sitting in the world and is ours to undo.
            restore(level, plan, topY, replaced);
            throw new ShipPlateException(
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
            throw new ShipPlateException(
                    "Valkyrien Skies created " + created.size() + " ships from one test plate at "
                            + plan.centreX() + " " + plan.centreY() + " " + plan.centreZ()
                            + " (ids " + created + "). That is not a result this command can claim, and"
                            + " the plate was not rolled back because assembly already consumed it."
                            + " Remove them with Valkyrien Skies' own /vs delete.");
        }
        long engineShipId = created.get(0);
        int consumed = consumedPlateCells(level, plan);
        int absorbed = emptiedSince(level, occupiedRingBefore);
        if (consumed != ShipPlatePlan.PLATE_BLOCK_COUNT || absorbed > 0) {
            // Not a refusal: the ship exists and the blocks are already gone, so there is nothing to
            // undo and refusing would only hide it. What matters is that it is said out loud, at
            // error level and in the reply, instead of the command reporting the plan back as if it
            // were the outcome.
            LOGGER.error(
                    "Valkyrien Skies did not assemble the footprint this command planned: it consumed {}"
                            + " of the {} planned plate cells and {} block(s) outside the planned"
                            + " footprint at {} {} {}. The assembler's footprint is hard-coded upstream"
                            + " and appears to have changed; treat surrounding terrain as absorbed.",
                    consumed,
                    ShipPlatePlan.PLATE_BLOCK_COUNT,
                    absorbed,
                    plan.centreX(),
                    plan.centreY(),
                    plan.centreZ());
        }
        LOGGER.info(
                "Voidcraft developer test ship assembled: Valkyrien Skies ship {} from a {}x{} {} plate at"
                        + " {} {} {} in {}",
                engineShipId,
                ShipPlatePlan.PLATE_EDGE,
                ShipPlatePlan.PLATE_EDGE,
                BuiltInRegistries.BLOCK.getKey(PLATE_BLOCK),
                plan.centreX(),
                plan.centreY(),
                plan.centreZ(),
                dimension);
        return new ShipPlateSpawn(
                engineShipId,
                plan.centreX(),
                plan.centreY(),
                plan.centreZ(),
                consumed,
                absorbed);
    }

    // -----------------------------------------------------------------
    // Checking what the engine actually took
    // -----------------------------------------------------------------

    /**
     * The cells in the ring just outside the planned footprint that currently hold something.
     *
     * <p>Read before the plate is placed. Anything in this list that is air afterwards was taken by
     * the assembler, which is the only evidence available that its hard-coded footprint still matches
     * the one {@link ShipPlatePlan} assumes — the item exposes no radius, returns the same
     * {@code InteractionResult} whatever it does, and reports nothing about what it consumed.
     */
    private static List<BlockPos> occupiedRingCells(ServerLevel level, ShipPlatePlan plan) {
        List<BlockPos> occupied = new ArrayList<>();
        plan.forEachRingCell((x, y, z) -> {
            BlockPos position = new BlockPos(x, y, z);
            if (!level.getBlockState(position).isAir()) {
                occupied.add(position);
            }
        });
        return occupied;
    }

    /** How many of the plate's own cells the assembler emptied. */
    private static int consumedPlateCells(ServerLevel level, ShipPlatePlan plan) {
        int[] consumed = {0};
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        plan.forEachPlateCell((x, y, z) -> {
            if (level.getBlockState(cursor.set(x, y, z)).isAir()) {
                consumed[0]++;
            }
        });
        return consumed[0];
    }

    /** How many of the given previously occupied cells are now empty. */
    private static int emptiedSince(ServerLevel level, List<BlockPos> occupiedBefore) {
        int emptied = 0;
        for (BlockPos position : occupiedBefore) {
            if (level.getBlockState(position).isAir()) {
                emptied++;
            }
        }
        return emptied;
    }

    // -----------------------------------------------------------------
    // Site checks
    // -----------------------------------------------------------------

    /**
     * Refuses a plate that cannot exist, which is only ever about the plate's own layer.
     *
     * <p>Headroom is deliberately not part of this check. The assembler needs no space above the
     * blocks it consumes; the two clear layers are a convenience so a developer can walk onto the
     * deck, and turning a convenience into a hard build-height failure would refuse a perfectly
     * assemblable plate at y=318 in the overworld. {@link #requireClearAndCapture} clamps its
     * headroom scan to the world instead.
     */
    private static void requireInsideBuildHeight(ServerLevel level, ShipPlatePlan plan) {
        if (!plan.isInsideBuildHeight(level.getMinBuildHeight(), level.getMaxBuildHeight())) {
            throw new ShipPlateException(
                    "the test plate would sit outside the buildable height of " + level.dimension().location()
                            + " (y " + plan.centreY() + ", limits " + level.getMinBuildHeight() + " to "
                            + (level.getMaxBuildHeight() - 1) + ")");
        }
    }

    /**
     * Refuses a site any part of which is already Valkyrien Skies shipyard space.
     *
     * <p>Shipyard space is a fixed far region of the world's coordinate range, not "wherever a ship
     * is" — a ship a player is standing on is at ordinary world coordinates, and its blocks live out
     * there. So this cannot trigger for the player-relative form of the command at all; it exists for
     * the explicit-coordinate form, where a developer can name a site out in that region, and it runs
     * before any block is placed because the item's own guard would only refuse after this class had
     * already written a plate into somebody else's claim.
     */
    private void requireOutsideShipyard(ServerLevel level, ShipPlatePlan plan) {
        for (int chunkX = plan.minChunkX(); chunkX <= plan.maxChunkX(); chunkX++) {
            for (int chunkZ = plan.minChunkZ(); chunkZ <= plan.maxChunkZ(); chunkZ++) {
                if (ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ)) {
                    throw new ShipPlateException(
                            "chunk " + chunkX + ", " + chunkZ + " is inside the far coordinate region "
                                    + "Valkyrien Skies reserves for shipyard blocks; pick a site in the "
                                    + "ordinary world instead");
                }
            }
        }
    }

    /**
     * Refuses a site with anything standing in it.
     *
     * <p>The standoff keeps the plate off the player who typed the command, and proves nothing about
     * anybody else. Without this check, a second developer standing where the plate lands is entombed
     * in stone at their own feet layer, takes suffocation damage, and is then left in a hole when the
     * assembler moves those blocks into shipyard space — with no drops and nothing in the log to say
     * why. Mobs, armour stands, item frames, and dropped items have the same problem.
     */
    private static void requireNothingStandingThere(ServerLevel level, ShipPlatePlan plan, int topY) {
        AABB site = new AABB(
                plan.minX(), plan.centreY(), plan.minZ(),
                plan.maxX() + 1.0, topY + 1.0, plan.maxZ() + 1.0);
        List<Entity> present = level.getEntities((Entity) null, site, entity -> true);
        if (!present.isEmpty()) {
            Entity first = present.get(0);
            throw new ShipPlateException(
                    "the test plate site is occupied by " + present.size() + " entit"
                            + (present.size() == 1 ? "y" : "ies") + ", starting with "
                            + first.getName().getString() + " at "
                            + Math.round(first.getX()) + " " + Math.round(first.getY()) + " "
                            + Math.round(first.getZ())
                            + ". Building the plate there would bury it. Move it, or move yourself.");
        }
    }

    /**
     * Checks every cell the plate and its headroom occupy, and captures all of them for rollback.
     *
     * <p>Refusing on anything that is not already replaceable is what keeps this command from eating
     * a developer's build — with the honest caveat that Minecraft counts water, lava, fire, snow
     * layers, grass, ferns and other plants as replaceable, so those are destroyed exactly as they
     * would be by placing a block on them by hand.
     *
     * <p>Every scanned layer is captured, not just the plate's own. Capturing one layer was not
     * enough: placing the plate sends neighbour updates upward, so a two-block plant whose lower half
     * the plate replaced loses its upper half too, and a one-layer rollback would put back a lower
     * half that immediately breaks itself. Restoring ascending in y — which
     * {@link ShipPlatePlan#forEachSiteCell} guarantees — is the other half of that.
     *
     * <p>The headroom scan is clamped to the world's own ceiling rather than allowed to refuse past
     * it, so a plate near the build limit is still buildable — it just has less room above it.
     */
    private static List<BlockState> requireClearAndCapture(ServerLevel level, ShipPlatePlan plan, int topY) {
        List<BlockState> replaced = new ArrayList<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        plan.forEachSiteCell(topY, (x, y, z) -> {
            BlockState state = level.getBlockState(cursor.set(x, y, z));
            if (!state.isAir() && !state.canBeReplaced()) {
                throw new ShipPlateException(
                        "the test plate needs a clear " + ShipPlatePlan.PLATE_EDGE + "x"
                                + ShipPlatePlan.PLATE_EDGE + " site with "
                                + ShipPlatePlan.HEADROOM_LAYERS + " layers of headroom, but "
                                + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + " is at "
                                + x + " " + y + " " + z + ". Move somewhere open and try again.");
            }
            replaced.add(state);
        });
        return replaced;
    }

    // -----------------------------------------------------------------
    // World mutation
    // -----------------------------------------------------------------

    private static void placePlate(ServerLevel level, ShipPlatePlan plan) {
        BlockState plate = PLATE_BLOCK.defaultBlockState();
        plan.forEachPlateCell((x, y, z) -> level.setBlock(new BlockPos(x, y, z), plate, Block.UPDATE_ALL));
    }

    /**
     * Rolls the plate back, but only if the engine did not already turn it into a ship.
     *
     * <p>Runs inside a {@code catch}, so it must not lose the failure it is cleaning up after: a
     * secondary failure is attached to the original as a suppressed exception rather than replacing
     * it, which is the difference between a log that names the real cause and one that names the
     * cleanup.
     *
     * @return true when the plate was put back, false when it was left as the engine had it
     */
    private List<Long> restoreIfNothingWasAssembled(
            ServerLevel level,
            ShipPlatePlan plan,
            int topY,
            List<BlockState> replaced,
            Set<Long> before,
            Throwable failure) {
        try {
            List<Long> orphans = newEngineShipIds(before);
            if (!orphans.isEmpty()) {
                return orphans;
            }
            restore(level, plan, topY, replaced);
            return List.of();
        } catch (RuntimeException | Error cleanupFailed) {
            failure.addSuppressed(cleanupFailed);
            return List.of();
        }
    }

    /**
     * Puts back what {@link #requireClearAndCapture} recorded, in the order it recorded it.
     *
     * <p>Both walk the same {@link ShipPlatePlan#forEachSiteCell}, so the two orders cannot drift
     * apart and the index cannot run past the end — which is the only thing that makes
     * {@code get(index++)} safe to write here. Best effort rather than perfect: a two-block plant put
     * back beside a neighbour that has since changed can still break itself, and no captured
     * {@code BlockState} carries a fluid's flow state or a block entity's contents.
     */
    private static void restore(
            ServerLevel level, ShipPlatePlan plan, int topY, List<BlockState> replaced) {
        int[] index = {0};
        plan.forEachSiteCell(topY, (x, y, z) ->
                level.setBlock(new BlockPos(x, y, z), replaced.get(index[0]++), Block.UPDATE_ALL));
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
     * The stack is inert here: the item never reads it, and nothing is consumed or damaged.
     *
     * <p><b>One platform coupling worth naming.</b> The five-argument {@link UseOnContext}
     * constructor is {@code protected} in vanilla Minecraft 1.20.1; it is {@code public} on this
     * classpath because Fabric API's {@code fabric-transitive-access-wideners-v1} widens it, at
     * compile time and at runtime alike. That is a real dependency on Fabric API beyond the mod
     * loader, and it is called out because it is not obvious from the phrase "Minecraft's own item
     * API". It fails loudly rather than silently — a compile error here, or an
     * {@code IllegalAccessError} on a runtime without the widener — and Voidcraft already requires
     * Fabric API. The alternative public constructor takes a non-null {@code Player}, which this
     * command deliberately does not have.
     */
    private static void useAssemblerOn(ServerLevel level, ShipPlatePlan plan, Item assembler) {
        BlockPos centre = new BlockPos(plan.centreX(), plan.centreY(), plan.centreZ());
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(centre), Direction.UP, centre, false);
        assembler.useOn(new UseOnContext(
                level, null, InteractionHand.MAIN_HAND, new ItemStack(assembler), hit));
    }

    // -----------------------------------------------------------------
    // Engine access
    // -----------------------------------------------------------------

    /**
     * The assembler item, or a refusal naming the id that was not found.
     *
     * <p>This is a version guard, not an is-Valkyrien-Skies-installed guard — Voidcraft hard-depends
     * on Valkyrien Skies, so a server without it never gets far enough to run a command. What it
     * actually catches is a release that renamed or removed the item, which is the one way the
     * registry-id coupling in this class can break; it breaks here, by name, instead of somewhere
     * less legible.
     */
    private static Item assemblerItem() {
        return BuiltInRegistries.ITEM.getOptional(SHIP_ASSEMBLER_ITEM).orElseThrow(() ->
                new ShipPlateException(
                        "no item is registered as " + SHIP_ASSEMBLER_ITEM + "; the installed Valkyrien "
                                + "Skies build does not provide the ship assembler under that id, so this "
                                + "command has no supported way to create a ship. Assemble one by hand "
                                + "with whatever assembly item this build does provide."));
    }

    /**
     * Whether a chunk is Valkyrien Skies shipyard space, where nothing may be built by hand.
     *
     * @param dimension the dimension
     * @param chunkX the chunk x
     * @param chunkZ the chunk z
     * @return true for a shipyard chunk, and for a dimension that is not loaded
     */
    public boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ) {
        ServerLevel level = levelOf(Objects.requireNonNull(dimension, "dimension"));
        return level == null || ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ);
    }

    /**
     * Describes the first ship of any owner whose world bounds reach into a volume, through the
     * public {@code QueryableShipData.getIntersecting}: a heightmap sees only world blocks, so a
     * player's parked ship is invisible to it.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minY lowest block y
     * @param minZ lowest block z
     * @param maxX highest block x, inclusive
     * @param maxY highest block y, inclusive
     * @param maxZ highest block z, inclusive
     * @return the ship's id, slug and world bounds, or empty when none reaches in
     */
    public java.util.Optional<String> shipIntersecting(
            DimensionKey dimension, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return shipIntersecting(dimension, minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0);
    }

    /**
     * Whether a ship's world bounds reach into a box given in metres, a ship that merely touches it (its bounds end
     * where the box begins) not counting: the engine's own test is inclusive, and a hull 8 m from another's must not
     * read as inside the other's margin.
     *
     * @param dimension the dimension
     * @param minX the box's lowest x
     * @param minY the box's lowest y
     * @param minZ the box's lowest z
     * @param maxX the box's highest x
     * @param maxY the box's highest y
     * @param maxZ the box's highest z
     * @return the ship's id, slug and world bounds, or empty when none reaches in
     */
    public java.util.Optional<String> shipIntersecting(
            DimensionKey dimension, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        ServerLevel level = levelOf(Objects.requireNonNull(dimension, "dimension"));
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        if (level == null || shipWorld == null) {
            return java.util.Optional.empty();
        }
        org.joml.primitives.AABBd box = new org.joml.primitives.AABBd(minX, minY, minZ, maxX, maxY, maxZ);
        for (ServerShip ship : shipWorld.getAllShips().getIntersecting(box,
                ValkyrienSkies.api().getDimensionId(level))) {
            var bounds = ship.getWorldAABB();
            return java.util.Optional.of(String.format(java.util.Locale.ROOT,
                    "ship %d (%s) spanning x %.0f..%.0f y %.0f..%.0f z %.0f..%.0f", ship.getId(),
                    ship.getSlug() == null ? "unnamed" : ship.getSlug(), bounds.minX(), bounds.maxX(),
                    bounds.minY(), bounds.maxY(), bounds.minZ(), bounds.maxZ()));
        }
        return java.util.Optional.empty();
    }

    /**
     * Names a ship this fixture created, so an operator can find it with the engine's own commands.
     *
     * <p>{@code setSlug} is on the public {@code ServerShip} API; nothing here reaches an
     * implementation type.
     *
     * @param engineShipId the engine's ship id
     * @param slug the name, lower case with dashes
     * @return whether the engine still had that ship to name
     */
    public boolean name(long engineShipId, String slug) {
        Objects.requireNonNull(slug, "slug");
        if (!slug.matches("[a-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("not a usable ship name: " + slug);
        }
        ServerShip ship = engineShip(engineShipId);
        if (ship == null) {
            return false;
        }
        ship.setSlug(slug);
        return true;
    }

    /**
     * The ships carrying exactly this name, by engine id.
     *
     * <p>{@code getSlug} is on the public {@code ServerShip} API. The comparison is {@code equals}, never a prefix or a
     * case fold: a label that finds a neighbour's ship would delete or adopt the wrong hull (ADR-0111 D6).
     *
     * @param slug the name
     * @return the engine ids of every ship carrying it, in the engine's order
     */
    public List<Long> shipsNamed(String slug) {
        Objects.requireNonNull(slug, "slug");
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        List<Long> found = new ArrayList<>();
        if (shipWorld == null) {
            return found;
        }
        for (ServerShip ship : shipWorld.getAllShips()) {
            if (slug.equals(ship.getSlug())) {
                found.add(ship.getId());
            }
        }
        return found;
    }

    /**
     * @param engineShipId the engine's ship id
     * @return the name the engine holds for it, or empty when it has no such ship or the ship has no name
     */
    public java.util.Optional<String> slugOf(long engineShipId) {
        ServerShip ship = engineShip(engineShipId);
        return ship == null ? java.util.Optional.empty() : java.util.Optional.ofNullable(ship.getSlug());
    }

    /**
     * Holds a ship this fixture created still, or lets her go (task #54).
     *
     * <p>{@code setStatic} is on the public {@code ServerShip} API: a static body is not integrated, so neither
     * gravity, contact nor an applied force moves her. A capital hull streamed into her shipyard section by
     * section rests on her drydock with part of her weight in place, and live she slid 22 m and tipped mid-build.
     *
     * @param engineShipId the engine's ship id
     * @param still whether to hold her
     * @return whether the engine still had that ship
     */
    public boolean holdStill(long engineShipId, boolean still) {
        if (!server.isSameThread()) {
            throw new ShipPlateException("a test ship may only be held from the server thread");
        }
        ServerShip ship = engineShip(engineShipId);
        if (ship == null) {
            return false;
        }
        ship.setStatic(still);
        LOGGER.info("Voidcraft developer test ship {} {}", engineShipId, still ? "held still" : "let go");
        return true;
    }

    /**
     * Turns a ship this fixture created about the vertical through Valkyrien Skies' own {@code /vs teleport} command,
     * leaving her where she stands (Issue #315's spawn layout).
     *
     * <p>Valkyrien Skies 2.4.11 publishes no rotation API, exactly as it publishes no creation or deletion API; its
     * teleport command is the supported way, it is what an operator would type, and it is reached exactly as
     * {@link #delete} reaches {@code /vs delete}: by engine id, from a suppressed permission-4 source. Two things about
     * the command were found live and are why it is written as it is: its angle and velocity triples parse only in
     * parentheses ({@code (0 180 0)}), and it moves the ship to the dimension of the command's source, so the source is
     * put in the ship's own level (a console source is in the overworld, and a plate in {@code voidcraft:space} was
     * moved there and fell). It takes the ship's world position (her centre of mass, which for a plate just assembled
     * is the plate's centre), the yaw, and zero linear and angular velocity. A hull is turned while she is still her
     * plate, before any blueprint is committed, so her own frame keeps her bow along ship-local {@code +Z} and only
     * her world orientation changes.
     *
     * @param engineShipId the engine's ship id
     * @param yawDegrees the right-handed rotation about world {@code +Y} to give her, in degrees
     * @return whether the engine turned her: she is still in her own dimension and faces within a degree of the yaw
     */
    public boolean turn(long engineShipId, double yawDegrees) {
        if (!server.isSameThread()) {
            throw new ShipPlateException("a test ship may only be turned from the server thread");
        }
        if (!Double.isFinite(yawDegrees)) {
            throw new IllegalArgumentException("yaw must be finite, not " + yawDegrees);
        }
        ServerShip ship = engineShip(engineShipId);
        if (ship == null) {
            return false;
        }
        String dimension = ship.getChunkClaimDimension();
        ServerLevel level = null;
        for (ServerLevel each : server.getAllLevels()) {
            if (ValkyrienSkies.api().getDimensionId(each).equals(dimension)) {
                level = each;
            }
        }
        if (level == null) {
            LOGGER.warn("Voidcraft developer test ship {} is in {}, which no loaded level is; not turned", engineShipId,
                    dimension);
            return false;
        }
        var at = ship.getTransform().getPositionInWorld();
        String command = String.format(java.util.Locale.ROOT,
                "vs teleport @v[id=%d] %.6f %.6f %.6f (0 %.6f 0) (0 0 0) (0 0 0)", engineShipId, at.x(), at.y(),
                at.z(), yawDegrees);
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput().withPermission(4), command);
        ServerShip turned = engineShip(engineShipId);
        if (turned == null || !dimension.equals(turned.getChunkClaimDimension())) {
            LOGGER.warn("Voidcraft developer test ship {} left {} when turned", engineShipId, dimension);
            return false;
        }
        var rotation = turned.getTransform().getRotation();
        double forwardX = 2.0 * (rotation.x() * rotation.z() + rotation.w() * rotation.y());
        double forwardZ = 1.0 - 2.0 * (rotation.x() * rotation.x() + rotation.y() * rotation.y());
        double yaw = Math.toDegrees(Math.atan2(forwardX, forwardZ));
        double off = Math.abs(((yaw - yawDegrees) % 360.0 + 540.0) % 360.0 - 180.0);
        LOGGER.info("Voidcraft developer test ship {} turned to yaw {} degrees about ({}, {}, {}) in {}: now {} ({}"
                + " degrees off)", engineShipId, yawDegrees, at.x(), at.y(), at.z(), dimension, yaw, off);
        return off <= 1.0;
    }

    /**
     * The ships whose name begins with a prefix, by engine id: the crash sweep's way to find a match's ships after a
     * server died mid-match (Issue #315). Unlike {@link #shipsNamed}, a prefix is wanted here, and the caller passes
     * one only Voidcraft's match runtime ever names ships with.
     *
     * @param prefix the name prefix, never blank
     * @return the engine ids of every ship whose slug starts with it, in the engine's order
     */
    public List<Long> shipsNamedWithPrefix(String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        if (prefix.isBlank()) {
            throw new IllegalArgumentException("a blank prefix would name every ship");
        }
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        List<Long> found = new ArrayList<>();
        if (shipWorld == null) {
            return found;
        }
        for (ServerShip ship : shipWorld.getAllShips()) {
            String slug = ship.getSlug();
            if (slug != null && slug.startsWith(prefix)) {
                found.add(ship.getId());
            }
        }
        return found;
    }

    /**
     * The shipyard claim a ship holds, through the public {@code Ship.getChunkClaim()}: the chunk columns the engine
     * gave her model space in, which it never gives another ship (Issue #315's save purge).
     *
     * @param engineShipId the engine's ship id
     * @return her dimension and claim, inclusive chunk columns {@code minX, minZ, maxX, maxZ}; empty when the engine no
     *     longer has her or her dimension is not a loaded level
     */
    public java.util.Optional<Claim> claimOf(long engineShipId) {
        ServerShip ship = engineShip(engineShipId);
        if (ship == null) {
            return java.util.Optional.empty();
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (ValkyrienSkies.api().getDimensionId(level).equals(ship.getChunkClaimDimension())) {
                ResourceLocation location = level.dimension().location();
                var claim = ship.getChunkClaim();
                return java.util.Optional.of(new Claim(new DimensionKey(location.getNamespace(), location.getPath()),
                        claim.getXStart(), claim.getZStart(), claim.getXEnd(), claim.getZEnd()));
            }
        }
        return java.util.Optional.empty();
    }

    /**
     * Whether any ship the engine holds, loaded or not, has a claim starting at these chunk columns (Issue #315: a
     * purge never touches a claim the engine has given a ship again).
     *
     * @param minChunkX the claim's lowest chunk x
     * @param minChunkZ the claim's lowest chunk z
     * @return true when a ship holds it
     */
    public boolean claimInUse(int minChunkX, int minChunkZ) {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        if (shipWorld == null) {
            return true;
        }
        for (ServerShip ship : shipWorld.getAllShips()) {
            var claim = ship.getChunkClaim();
            if (claim.getXStart() == minChunkX && claim.getZStart() == minChunkZ) {
                return true;
            }
        }
        return false;
    }

    /**
     * A ship's shipyard claim.
     *
     * @param dimension the level whose save holds it
     * @param minChunkX lowest chunk x
     * @param minChunkZ lowest chunk z
     * @param maxChunkX highest chunk x, inclusive
     * @param maxChunkZ highest chunk z, inclusive
     */
    public record Claim(DimensionKey dimension, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
    }

    /** @return how many ships the engine holds, loaded or not */
    public int shipCount() {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        return shipWorld == null ? 0 : shipWorld.getAllShips().size();
    }

    /**
     * Deletes a ship through Valkyrien Skies' own {@code /vs delete} command.
     *
     * <p>Valkyrien Skies 2.4.11 publishes no deletion API, exactly as it publishes no creation API;
     * its command is the supported way, and it is what an operator would type. The ship is named by
     * its engine id, which unlike a slug is unique. Deletion does not by itself retire the ship in
     * Voidcraft: she leaves the loaded set and waits out the adapter's retention window, unless the
     * caller also asks {@code VsShipAdapter.retireDeleted} (Issue #315), which retires her once she is
     * suspended and so prunes every per-ship store keyed by her.
     *
     * @param engineShipId the engine's ship id
     * @return whether the ship is gone afterwards
     */
    public boolean delete(long engineShipId) {
        if (!server.isSameThread()) {
            throw new ShipPlateException("a test ship may only be deleted from the server thread");
        }
        ServerShip ship = engineShip(engineShipId);
        if (ship == null) {
            return true;
        }
        // By id, which is unique: a slug is not, and a scenario must never delete a ship it did not
        // make because the two happened to share a name.
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput().withPermission(4),
                "vs delete @v[id=" + engineShipId + "]");
        boolean gone = engineShip(engineShipId) == null;
        LOGGER.info("Voidcraft developer test ship {} delete requested: {}", engineShipId,
                gone ? "deleted" : "STILL PRESENT");
        return gone;
    }

    private ServerShip engineShip(long engineShipId) {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        if (shipWorld == null) {
            return null;
        }
        for (ServerShip ship : shipWorld.getAllShips()) {
            if (ship.getId() == engineShipId) {
                return ship;
            }
        }
        return null;
    }

    private Set<Long> engineShipIds() {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        if (shipWorld == null) {
            throw new ShipPlateException("Valkyrien Skies has no server ship world for this server");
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
