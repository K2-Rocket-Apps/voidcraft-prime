package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.vessel.AssembledPlate;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.ShipConstructionException;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.SiteReport;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A {@link ShipConstructionPort} over a {@link FakeShipWorld}, which mirrors the engine's observable contract and
 * nothing more (ADR-0111 D4).
 *
 * <ul>
 *   <li>{@link #assemble} records a 7x7 plate ship under a label and creates <b>at most one</b> ship; the ship is
 *       <i>undiscovered</i> until the next {@link #reconcile()}, as a real one is until Voidcraft's reconciliation
 *       tick;
 *   <li>{@link #shipsLabelled} matches the exact label only, and counts an undiscovered ship separately;
 *   <li>{@link #inspectSite} answers from what the test put in the world: a block, a parked ship, a player, an
 *       unloaded region;
 *   <li>{@link #crash} models a hard stop, which is what lets the spawner's crash harness run in a unit test.
 * </ul>
 *
 * <p>It is as strict as the live adapter about a label (one that is not a slug is refused here too) and <b>kinder than
 * the engine</b> in four places the tests must not lean on: {@link #crash} keeps every block a surviving ship holds,
 * where the engine loses what it had not saved; {@link #inspectSite} sees another ship's 7x7 plate and a player, where
 * the engine checks a ship's whole bounds and any entity; {@link #delete} answers true unless {@link #failDeletes} says
 * otherwise; and {@link #swapKeys} is the only way a stored key can come to name another ship. The live proof
 * ({@code scripts/vessel-spawn-smoke.sh}) is where the engine's own behaviour is read.
 */
public final class FakeVesselYard implements ShipConstructionPort {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,64}");
    private static final int PLATE_RADIUS = 3;
    private static final long MODEL_BASE_X = 2_000_000L;
    private static final long MODEL_BASE_Z = 2_000_000L;
    private static final int MODEL_BASE_Y = 128;
    private static final int MODEL_SLOT_METRES = 4_096;
    private static final int CLAIM_RADIUS = 96;

    /** One ship the engine has made, discovered by Voidcraft or not. */
    private static final class Assembly {
        final long engineId;
        final DimensionKey dimension;
        final BlockCell plateCentre;
        String label;
        ShipKey key;
        boolean saved;
        boolean hidden;

        Assembly(long engineId, DimensionKey dimension, BlockCell plateCentre, String label) {
            this.engineId = engineId;
            this.dimension = dimension;
            this.plateCentre = plateCentre;
            this.label = label;
        }
    }

    private record Placed(DimensionKey dimension, BlockCell cell) {
    }

    private record Boxed(DimensionKey dimension, BlockRegion box) {
    }

    private final FakeShipWorld world;
    private final Map<Long, Assembly> assemblies = new LinkedHashMap<>();
    private final List<Placed> worldBlocks = new ArrayList<>();
    private final List<Placed> players = new ArrayList<>();
    private final List<Boxed> unloaded = new ArrayList<>();
    private final List<Boxed> parked = new ArrayList<>();
    private final Map<ShipKey, Boxed> parkedShips = new LinkedHashMap<>();
    private final Deque<String> refusals = new ArrayDeque<>();
    private long nextEngineId = 1_000L;
    private int nextModelSlot;
    private boolean deleteFails;
    private int assembleCalls;
    private int deleteCalls;

    /** @param world the world whose ships this yard assembles */
    public FakeVesselYard(FakeShipWorld world) {
        this.world = Objects.requireNonNull(world, "world");
    }

    // -----------------------------------------------------------------
    // The port
    // -----------------------------------------------------------------

    @Override
    public SiteReport inspectSite(DimensionKey dimension, BlockRegion hullVolume) {
        for (Boxed region : unloaded) {
            if (region.dimension().equals(dimension) && overlaps(region.box(), hullVolume)) {
                return new SiteReport(SiteReport.Kind.NOT_RESIDENT, "chunks around " + region.box().min()
                        + " are not loaded");
            }
        }
        for (Placed block : worldBlocks) {
            if (block.dimension().equals(dimension) && hullVolume.contains(block.cell())) {
                return new SiteReport(SiteReport.Kind.BLOCKS_IN_VOLUME, "a block stands at " + block.cell());
            }
        }
        for (Boxed ship : parked) {
            if (ship.dimension().equals(dimension) && overlaps(ship.box(), hullVolume)) {
                return new SiteReport(SiteReport.Kind.SHIP_IN_VOLUME, "a ship reaches " + ship.box().min());
            }
        }
        for (Assembly assembly : assemblies.values()) {
            if (assembly.dimension.equals(dimension) && overlaps(plateBox(assembly), hullVolume)) {
                return new SiteReport(SiteReport.Kind.SHIP_IN_VOLUME, "a plate stands at " + assembly.plateCentre);
            }
        }
        for (Placed player : players) {
            if (player.dimension().equals(dimension) && hullVolume.contains(player.cell())) {
                return new SiteReport(SiteReport.Kind.ENTITY_IN_VOLUME, "a player stands at " + player.cell());
            }
        }
        return SiteReport.clear();
    }

    @Override
    public AssembledPlate assemble(DimensionKey dimension, BlockCell plateCentre, String label)
            throws ShipConstructionException {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(plateCentre, "plateCentre");
        Objects.requireNonNull(label, "label");
        assembleCalls++;
        if (!refusals.isEmpty()) {
            throw new ShipConstructionException(refusals.poll());
        }
        if (!SLUG.matcher(label).matches()) {
            throw new ShipConstructionException("the label \"" + label + "\" is not a slug");
        }
        BlockRegion footprint = plateBox(dimension, plateCentre);
        for (Placed block : worldBlocks) {
            if (block.dimension().equals(dimension) && footprint.contains(block.cell())) {
                throw new ShipConstructionException("a block stands at " + block.cell() + " inside the plate");
            }
        }
        Assembly assembly = new Assembly(nextEngineId++, dimension, plateCentre, label);
        assemblies.put(assembly.engineId, assembly);
        return new AssembledPlate(assembly.engineId, plateCentre);
    }

    @Override
    public Optional<ShipKey> shipOf(AssembledPlate plate) {
        Assembly assembly = assemblies.get(plate.engineShipId());
        return assembly == null ? Optional.empty() : Optional.ofNullable(assembly.key);
    }

    @Override
    public Labelled shipsLabelled(String label) {
        Objects.requireNonNull(label, "label");
        List<ShipKey> found = new ArrayList<>();
        int undiscovered = 0;
        for (Assembly assembly : assemblies.values()) {
            if (assembly.label.equals(label)) {
                if (assembly.key == null) {
                    undiscovered++;
                } else {
                    found.add(assembly.key);
                }
            }
        }
        return new Labelled(found, undiscovered);
    }

    @Override
    public boolean crewAboard(ShipKey ship) {
        return world.hasActors(ship);
    }

    @Override
    public boolean delete(ShipKey ship) {
        deleteCalls++;
        if (deleteFails) {
            return false;
        }
        Assembly assembly = assemblyOf(ship);
        if (assembly != null) {
            assemblies.remove(assembly.engineId);
        }
        Boxed box = parkedShips.remove(ship);
        if (box != null) {
            parked.remove(box);
        }
        if (assembly != null || box != null) {
            world.retire(ship);
        }
        return true;
    }

    // -----------------------------------------------------------------
    // The engine, as a test drives it
    // -----------------------------------------------------------------

    /**
     * What Voidcraft's reconciliation tick does: every ship the engine has made and Voidcraft has not seen becomes a
     * ship in the world, with a key.
     */
    public void reconcile() {
        for (Assembly assembly : new ArrayList<>(assemblies.values())) {
            if (assembly.key == null && !assembly.hidden) {
                assembly.key = addPlateShip(assembly);
            }
        }
        world.reconcileLifecycle();
    }

    /** Marks every ship made so far as saved: what survives a hard stop that does not keep unsaved ships. */
    public void save() {
        assemblies.values().forEach(assembly -> assembly.saved = true);
    }

    /**
     * A hard stop. Ships assembled since the last {@link #save()} vanish unless {@code keepUnsavedShips}; with
     * {@code remintKeys} every surviving, discovered ship comes back under a freshly minted key, so none keeps the key
     * it had. Labels survive with their ship, and so do its blocks. Nothing is told to any listener.
     *
     * @param keepUnsavedShips whether the engine had saved the ships made since the last save anyway
     * @param remintKeys whether the identity store minted every key again
     */
    public void crash(boolean keepUnsavedShips, boolean remintKeys) {
        for (Assembly assembly : new ArrayList<>(assemblies.values())) {
            if (!assembly.saved && !keepUnsavedShips) {
                assemblies.remove(assembly.engineId);
                if (assembly.key != null) {
                    world.forget(assembly.key);
                }
            }
        }
        if (remintKeys) {
            for (Assembly assembly : assemblies.values()) {
                if (assembly.key != null) {
                    assembly.key = world.remint(assembly.key);
                }
            }
        }
    }

    /**
     * Exchanges the keys of two ships, with everything a restart that re-mints keys can do to a stored key: the key a
     * record or a binding holds now names the other ship. Each ship keeps its blocks, its place and its label.
     *
     * @param a one ship's key
     * @param b the other's
     */
    public void swapKeys(ShipKey a, ShipKey b) {
        world.swap(a, b);
        Assembly first = assemblyOf(a);
        Assembly second = assemblyOf(b);
        if (first != null) {
            first.key = b;
        }
        if (second != null) {
            second.key = a;
        }
        Boxed boxFirst = parkedShips.remove(a);
        Boxed boxSecond = parkedShips.remove(b);
        if (boxFirst != null) {
            parkedShips.put(b, boxFirst);
        }
        if (boxSecond != null) {
            parkedShips.put(a, boxSecond);
        }
    }

    /**
     * Makes the engine decline every deletion from now on, as {@code /vs delete} does for a ship it cannot find.
     *
     * @param fails whether {@link #delete} answers false
     */
    public void failDeletes(boolean fails) {
        deleteFails = fails;
    }

    /** @param reason the refusal the next {@link #assemble} throws, once */
    public void refuseNext(String reason) {
        refusals.add(Objects.requireNonNull(reason, "reason"));
    }

    /**
     * Puts a world block where the site check and the plate will find it.
     *
     * @param dimension the dimension
     * @param cell the block
     */
    public void placeWorldBlock(DimensionKey dimension, BlockCell cell) {
        worldBlocks.add(new Placed(dimension, cell));
    }

    /**
     * Puts a player where the site check will find it.
     *
     * @param dimension the dimension
     * @param cell the player's block
     */
    public void placePlayer(DimensionKey dimension, BlockCell cell) {
        players.add(new Placed(dimension, cell));
    }

    /** Takes every player away from the site. */
    public void removePlayers() {
        players.clear();
    }

    /**
     * Makes a region read as not loaded, until {@link #markLoaded}.
     *
     * @param dimension the dimension
     * @param box the world blocks
     */
    public void markUnloaded(DimensionKey dimension, BlockRegion box) {
        unloaded.add(new Boxed(dimension, box));
    }

    /** Makes every region read as loaded again. */
    public void markLoaded() {
        unloaded.clear();
    }

    /**
     * Parks an unlabelled ship, so the site check sees one: a ship nobody built from content.
     *
     * @param dimension the dimension
     * @param box the world blocks its bounds cover
     * @return its key
     */
    public ShipKey parkShip(DimensionKey dimension, BlockRegion box) {
        WorldPoint at = new WorldPoint(box.min().x() + 0.5, box.min().y() + 0.5, box.min().z() + 0.5);
        ShipKey key = world.addPlateShip(dimension, at, 1.0);
        parkedShips.put(key, new Boxed(dimension, box));
        parked.add(new Boxed(dimension, box));
        return key;
    }

    /**
     * Renames a ship, as a player with the engine's own rename command does.
     *
     * @param ship the ship
     * @param label its new label
     */
    public void relabel(ShipKey ship, String label) {
        assemblyOf(ship).label = Objects.requireNonNull(label, "label");
    }

    /**
     * Makes a second ship carry a label, as if someone copied or renamed one.
     *
     * @param ship a ship this yard made
     * @return its label, or empty when this yard did not make it
     */
    public Optional<String> labelOf(ShipKey ship) {
        Assembly assembly = assemblyOf(ship);
        return assembly == null ? Optional.empty() : Optional.of(assembly.label);
    }

    /**
     * Makes a ship Voidcraft never discovers: the engine has it and it carries its label, and {@link #shipsLabelled}
     * counts it as undiscovered for ever.
     *
     * @param ship a ship this yard assembled
     */
    public void hideFromDiscovery(ShipKey ship) {
        Assembly assembly = assemblyOf(ship);
        if (assembly != null) {
            assembly.key = null;
            assembly.hidden = true;
        }
    }

    /**
     * Destroys a ship the way combat or an operator would: it is retired and gone.
     *
     * @param ship the ship
     */
    public void destroyShip(ShipKey ship) {
        Assembly assembly = assemblyOf(ship);
        if (assembly != null) {
            assemblies.remove(assembly.engineId);
        }
        world.retire(ship);
    }

    /**
     * Makes a ship exist with a label that was set by hand, the way an operator's {@code /vs rename} would, and
     * discovered at once. A copy of a vessel, for the ambiguity tests.
     *
     * @param dimension the dimension
     * @param plateCentre where
     * @param label what it is called
     * @return its key
     */
    public ShipKey impostor(DimensionKey dimension, BlockCell plateCentre, String label) {
        Assembly assembly = new Assembly(nextEngineId++, dimension, plateCentre, label);
        assemblies.put(assembly.engineId, assembly);
        assembly.key = addPlateShip(assembly);
        return assembly.key;
    }

    /** @return how many times {@link #assemble} was called, refused or not */
    public int assembleCalls() {
        return assembleCalls;
    }

    /** @return how many times {@link #delete} was called */
    public int deleteCalls() {
        return deleteCalls;
    }

    /** @return how many ships the engine holds that this yard made */
    public int shipCount() {
        return assemblies.size();
    }

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    private Assembly assemblyOf(ShipKey ship) {
        for (Assembly assembly : assemblies.values()) {
            if (ship.equals(assembly.key)) {
                return assembly;
            }
        }
        return null;
    }

    private ShipKey addPlateShip(Assembly assembly) {
        long baseX = MODEL_BASE_X + (long) nextModelSlot * MODEL_SLOT_METRES;
        nextModelSlot++;
        int bx = (int) baseX;
        int bz = (int) MODEL_BASE_Z;
        Map<BlockCell, BlockTypeId> plate = new LinkedHashMap<>();
        for (int dx = -PLATE_RADIUS; dx <= PLATE_RADIUS; dx++) {
            for (int dz = -PLATE_RADIUS; dz <= PLATE_RADIUS; dz++) {
                plate.put(new BlockCell(bx + dx, MODEL_BASE_Y, bz + dz), FakeShipWorld.STONE);
            }
        }
        BlockCell at = assembly.plateCentre;
        ShipFrame frame = new ShipFrame(assembly.dimension, new ModelPoint(bx + 0.5, MODEL_BASE_Y + 0.5, bz + 0.5),
                new WorldPoint(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5), Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(new BlockCell(bx - CLAIM_RADIUS, -64, bz - CLAIM_RADIUS),
                new BlockCell(bx + CLAIM_RADIUS, 320, bz + CLAIM_RADIUS));
        return world.addShip(frame, new MassProperties(plate.size() * 2_500.0, new ModelPoint(bx + 0.5,
                MODEL_BASE_Y + 0.5, bz + 0.5)), plate, claim);
    }

    private static BlockRegion plateBox(Assembly assembly) {
        return plateBox(assembly.dimension, assembly.plateCentre);
    }

    private static BlockRegion plateBox(DimensionKey dimension, BlockCell centre) {
        Objects.requireNonNull(dimension, "dimension");
        return BlockRegion.between(new BlockCell(centre.x() - PLATE_RADIUS, centre.y(), centre.z() - PLATE_RADIUS),
                new BlockCell(centre.x() + PLATE_RADIUS, centre.y(), centre.z() + PLATE_RADIUS));
    }

    private static boolean overlaps(BlockRegion a, BlockRegion b) {
        return a.min().x() <= b.max().x() && b.min().x() <= a.max().x()
                && a.min().y() <= b.max().y() && b.min().y() <= a.max().y()
                && a.min().z() <= b.max().z() && b.min().z() <= a.max().z();
    }
}
