package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * The build steps of {@code /voidcraftdev ship copy}: a second ship made of the blocks another ship holds now.
 *
 * <p>It is a spawn like any other and reuses what a spawn is built of rather than building anything of its own. The
 * steps are the arena survey, the pad, and {@link ScenarioBuild#streamedShip}, which assembles the plate, streams the
 * blocks in a section at a time within the per-tick mutation budget, and lets production discovery author every
 * component, console and array from them. What is new is the front and the back of that chain:
 *
 * <ol>
 * <li><b>scan</b> - {@link ShipScan} reads the source ship's blocks, a bounded number of sections a tick, into a
 *     {@link ShipSnapshot}. The source is only read: not a block of her changes, and not a force-load of hers outlives
 *     the scan.</li>
 * <li><b>survey</b> - the arena is sought beside the <em>source</em>, not beside whoever typed the command, at
 *     a distance that clears her whole world box ({@link #rings}), and sized for the copy's own hull.</li>
 * <li><b>stream</b> - the snapshot as a {@link CopiedHull}, lowest block on the plate's layer.</li>
 * <li><b>plate</b> - the assembler plate is seven blocks of stone the engine needs to make a ship at all. A designed
 *     hull overwrites it; a copy must not keep a stone the source never had, so what the hull does not occupy
 *     goes.</li>
 * <li><b>settle</b> - waits until discovery has nothing left to read and is no longer finding components, checks the
 *     new ship's block count against the snapshot where the Ship API can count, and lets her go.</li>
 * </ol>
 *
 * <p>The copy takes nothing of the source's live state. Components are discovered afresh, so a reactor starts as a
 * new reactor does; shield charge, inventories, crews and station sessions are other systems' state, keyed by the
 * source's own ship and component keys, and are never read here. Only blocks cross, and of a block's state only what
 * {@link CopiedBlockState} says was built rather than simulated.
 */
final class ShipCopy {

    /** Blocks of pad kept round the hull's footprint. */
    static final int PAD_MARGIN = 2;
    /** A footprint of up to this many cells is padded whole; a larger one gets a keel strip, as capital hulls do. */
    static final int FULL_PAD_CELLS = 4_096;
    /** How wide the keel strip is, as the USS Cosco's pad is (13). */
    static final int STRIP_WIDTH = 13;
    /**
     * The most cells a keel strip covers. The stage refuses a pad of more than 16,384 cells
     * ({@code FabricScenarioStage.MAX_PAD_CELLS}) and lays one in a single tick, so this stays well under: the largest
     * pad an existing hull lays is the Cosco's, about 5,700.
     */
    static final int MAX_STRIP_CELLS = 8_192;
    /** Blocks of clear air asked for above the hull. */
    static final int HEADROOM = 4;
    /**
     * Half the edge of the assembler plate (it is seven blocks across), plus one ring in case an engine ever makes
     * more.
     */
    static final int PLATE_CLEAR_RADIUS = 4;
    /** Ticks discovery must be idle, with the same components found, before the copy is called built. */
    static final int QUIET_TICKS = 6;
    /** The room asked for before the scan has measured the hull. */
    static final ArenaPlan UNMEASURED = new ArenaPlan(-PLATE_CLEAR_RADIUS, PLATE_CLEAR_RADIUS, -PLATE_CLEAR_RADIUS,
            PLATE_CLEAR_RADIUS, 8);

    /** The ground the copy covers, as offsets from the plate's centre column: the hull, the plate and a margin. */
    private record Footprint(int minDx, int maxDx, int minDz, int maxDz) {

        static Footprint of(BlockRegion hull) {
            return new Footprint(Math.min(-PLATE_CLEAR_RADIUS, hull.min().x()) - PAD_MARGIN,
                    Math.max(PLATE_CLEAR_RADIUS, hull.max().x()) + PAD_MARGIN,
                    Math.min(-PLATE_CLEAR_RADIUS, hull.min().z()) - PAD_MARGIN,
                    Math.max(PLATE_CLEAR_RADIUS, hull.max().z()) + PAD_MARGIN);
        }

        long width() {
            return (long) maxDx - minDx + 1;
        }

        long depth() {
            return (long) maxDz - minDz + 1;
        }
    }

    private final ShipKey original;
    private final String shipName;
    private final int[] rings;
    private final ShipScan scan;
    private CopiedHull hull;
    private long blocks;
    private ArenaPlan plan = UNMEASURED;
    private int lastComponents = -1;
    private int quiet;

    /**
     * @param original the ship to copy
     * @param shipName what the copy is called in her run
     * @param rings blocks between the source's world centre and each ring of candidate sites, nearest first
     */
    ShipCopy(ShipKey original, String shipName, int[] rings) {
        this.original = Objects.requireNonNull(original, "original");
        this.shipName = Objects.requireNonNull(shipName, "shipName");
        this.rings = rings.clone();
        this.scan = new ShipScan(original);
    }

    /** @return the copy's name in her run */
    String shipName() {
        return shipName;
    }

    /** @return the ship being copied */
    ShipKey original() {
        return original;
    }

    /** @return the room the copy needs: a placeholder until the scan has measured the hull */
    ArenaPlan arena() {
        return plan;
    }

    /** @return the scan, for status and tests */
    ShipScan scan() {
        return scan;
    }

    /**
     * The steps, from the scan to a settled copy.
     *
     * @return the steps, all in the setup phase
     */
    List<ScenarioStep> steps() {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(scanStep());
        steps.add(ScenarioBuild.survey(rings));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "copy-pad", this::padRegion));
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, shipName,
                run -> run.context().requireSite().cell(0, 1, 0),
                // The hull's lowest block lands on the plate's own layer, not up to fifteen blocks over it.
                (run, ship) -> ship.plateCentre().offset(0, -hull.rise(), 0),
                (run, ship) -> hull,
                run -> new ScenarioBuild.Fitted(java.util.Map.of(), List.of())));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "copy-plate",
                "clear what is left of the assembler plate", this::clearPlate).asStaging());
        steps.add(settleStep());
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "copy-let-go", "let the copy go", run -> {
            ScenarioShip ship = run.context().ship(shipName);
            boolean released = run.context().stage().holdStill(ship.key(), HoldOwner.BUILD, false);
            run.note(shipName + " let go" + (released ? "" : " (the engine no longer had her)"));
            // Built, checked and let go: a standing copy keeps none of what she was read from.
            scan.forget();
            hull.forget();
        }).asStaging());
        return steps;
    }

    // ------------------------------------------------------------------ scan

    private ScenarioStep scanStep() {
        return new ScenarioStep("copy-scan", "read ship#" + original.value() + "'s blocks a few sections a tick",
                ScenarioLifecycle.SETUP, ScenarioBuild.STREAMED_STALL_TICKS,
                run -> run.context().resources().hold("scan of ship#" + original.value() + " (force-loaded chunks)",
                        () -> scan.release(run.context().stage())),
                run -> {
                    ShipScan.Result result = scan.advance(run.context());
                    return switch (result.status()) {
                        case READ -> StepOutcome.PROGRESS;
                        case WAITING -> StepOutcome.CONTINUE;
                        case FAILED -> StepOutcome.fail(result.reason());
                        case DONE -> scanned(run);
                    };
                },
                run -> "read " + scan.sectionsRead() + " of " + scan.totalSections() + " sections of ship#"
                        + original.value() + "; " + scan.residencyWaits() + " residency waits", true);
    }

    private StepOutcome scanned(ScenarioRun run) {
        ShipSnapshot read = scan.snapshot();
        if (read.isEmpty()) {
            return StepOutcome.fail("ship#" + original.value() + " holds no blocks to copy");
        }
        CopiedHull candidate = new CopiedHull(read, PLATE_CLEAR_RADIUS);
        BlockRegion bounds = candidate.bounds();
        Footprint ground = Footprint.of(bounds);
        long tall = (long) bounds.max().y() - bounds.min().y() + 1;
        if (ground.width() > ArenaPlan.MAX_SPAN || ground.depth() > ArenaPlan.MAX_SPAN) {
            return StepOutcome.fail("ship#" + original.value() + " is " + ground.width() + " by " + ground.depth()
                    + " blocks with its margin, more than the " + ArenaPlan.MAX_SPAN + " an arena spans");
        }
        if (tall + 1 + HEADROOM > ArenaPlan.MAX_HEIGHT) {
            return StepOutcome.fail("ship#" + original.value() + " is " + tall + " blocks tall, more than the "
                    + (ArenaPlan.MAX_HEIGHT - 1 - HEADROOM) + " an arena has air for");
        }
        // The ship may have moved while she was read, which for a capital hull is long after the command was typed:
        // the survey judges where she is now.
        ScenarioContext ctx = run.context();
        try {
            ShipCopySite now = ShipCopySite.of(ctx.systems(), original);
            ScenarioStartRequest asked = ctx.request();
            ctx.rebase(new ScenarioStartRequest(now.dimension(), now.origin(), asked.yawDegrees(), asked.player(),
                    asked.size()));
        } catch (DevCommandException unreadable) {
            return StepOutcome.fail(unreadable.getMessage());
        }
        hull = candidate;
        blocks = read.blockCount();
        plan = new ArenaPlan(ground.minDx(), ground.maxDx(), ground.minDz(), ground.maxDz(),
                (int) Math.max(8, tall + 1 + HEADROOM));
        // The source's shipyard has been read: give back what holding it loaded before the copy's own chunks load.
        scan.release(ctx.stage());
        run.beat(String.format(Locale.ROOT, "Scanned ship#%d: %d blocks in %d sections, %d x %d x %d, read in %d"
                        + " sections%s%s.", original.value(), read.blockCount(), read.sectionCount(),
                bounds.max().x() - bounds.min().x() + 1, tall, bounds.max().z() - bounds.min().z() + 1,
                scan.sectionsRead(), scan.restarts() == 0 ? ""
                        : ", started over " + scan.restarts() + " time(s) because she was edited",
                scan.readsStateProperties() ? ""
                        : "; this block port reads a cell at a time, so block state properties (a stair's half, a"
                                + " chair's flight style) are not carried"));
        return StepOutcome.DONE;
    }

    // ------------------------------------------------------------------ pad and plate

    /**
     * The pad under the copy: her footprint and a margin when that is small, else a strip {@value #STRIP_WIDTH} wide
     * along her longer axis under her middle, as a capital hull's keel rests on, and at most
     * about {@value #MAX_STRIP_CELLS} cells.
     */
    private BlockRegion padRegion(ScenarioRun run) {
        BlockRegion hullBounds = hull.bounds();
        Footprint ground = Footprint.of(hullBounds);
        int minDx = ground.minDx();
        int maxDx = ground.maxDx();
        int minDz = ground.minDz();
        int maxDz = ground.maxDz();
        if (ground.width() * ground.depth() > FULL_PAD_CELLS) {
            int halfLength = MAX_STRIP_CELLS / STRIP_WIDTH / 2;
            int midX = (hullBounds.min().x() + hullBounds.max().x()) / 2;
            int midZ = (hullBounds.min().z() + hullBounds.max().z()) / 2;
            if (ground.width() >= ground.depth()) {
                minDz = Math.max(minDz, midZ - STRIP_WIDTH / 2);
                maxDz = Math.min(maxDz, midZ + STRIP_WIDTH / 2);
                minDx = Math.max(minDx, midX - halfLength);
                maxDx = Math.min(maxDx, midX + halfLength);
            } else {
                minDx = Math.max(minDx, midX - STRIP_WIDTH / 2);
                maxDx = Math.min(maxDx, midX + STRIP_WIDTH / 2);
                minDz = Math.max(minDz, midZ - halfLength);
                maxDz = Math.min(maxDz, midZ + halfLength);
            }
        }
        ArenaSite site = run.context().requireSite();
        return BlockRegion.between(site.cell(minDx, 0, minDz), site.cell(maxDx, 0, maxDz));
    }

    /**
     * Removes the assembler plate's stone wherever the copy places nothing. A cell the copy does place was overwritten
     * by the stream already; air is removed harmlessly, so the clearing radius errs wide.
     */
    private void clearPlate(ScenarioRun run) {
        ScenarioContext ctx = run.context();
        ScenarioShip ship = ctx.ship(shipName);
        BlockCell centre = ship.plateCentre();
        BlockCell origin = ship.hullOrigin();
        List<BlockMutation> removals = new ArrayList<>();
        for (int dx = -PLATE_CLEAR_RADIUS; dx <= PLATE_CLEAR_RADIUS; dx++) {
            for (int dz = -PLATE_CLEAR_RADIUS; dz <= PLATE_CLEAR_RADIUS; dz++) {
                BlockCell cell = centre.offset(dx, 0, dz);
                BlockCell inHull = new BlockCell(cell.x() - origin.x(), cell.y() - origin.y(), cell.z() - origin.z());
                if (!hull.places(inHull)) {
                    removals.add(new BlockMutation.RemoveBlock(cell));
                }
            }
        }
        if (removals.isEmpty()) {
            return;
        }
        ShipResult<ShipHandle> handle = ctx.systems().directory().resolve(ship.key());
        if (!handle.isAvailable()) {
            throw new ScenarioException(shipName + " is gone: " + handle.fault().orElseThrow().code());
        }
        var committed = ctx.systems().blocks().commit(new BlockMutationPlan(handle.orElseThrow(),
                new PlanId(ScenarioBuild.PLAN_ID - ctx.runNumber()), removals));
        if (!committed.isAvailable()) {
            throw new ScenarioException("the assembler plate could not be cleared from " + shipName + ": "
                    + committed.fault().orElseThrow().code());
        }
        run.note(shipName + ": cleared " + removals.size() + " plate cells the source never held");
    }

    // ------------------------------------------------------------------ settle

    private ScenarioStep settleStep() {
        return new ScenarioStep("copy-settle", "discovery to finish authoring the copy's components",
                ScenarioLifecycle.SETUP, ScenarioBuild.STREAMED_STALL_TICKS,
                run -> {
                    lastComponents = -1;
                    quiet = 0;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ShipKey key = ctx.ship(shipName).key();
                    long pending = ctx.systems().build().discoveryPendingCells(key);
                    int components = ctx.systems().registry().recordsOf(key).size();
                    if (pending != 0L || components != lastComponents) {
                        boolean moved = components != lastComponents;
                        lastComponents = components;
                        quiet = 0;
                        return moved ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
                    }
                    if (++quiet < QUIET_TICKS) {
                        return StepOutcome.CONTINUE;
                    }
                    return verified(run, key);
                },
                run -> "discovery still has " + run.context().systems().build().discoveryPendingCells(
                        run.context().ship(shipName).key()) + " cells to read, and has found " + lastComponents
                        + " components", true);
    }

    private StepOutcome verified(ScenarioRun run, ShipKey key) {
        ScenarioContext ctx = run.context();
        var handle = ctx.systems().directory().resolve(key);
        if (!handle.isAvailable()) {
            return StepOutcome.CONTINUE;
        }
        OptionalInt count = ctx.systems().blocks().occupiedBlockCountOf(handle.orElseThrow());
        String proof;
        if (count.isPresent()) {
            if (count.getAsInt() != blocks) {
                return StepOutcome.fail(shipName + " holds " + count.getAsInt() + " blocks but ship#"
                        + original.value() + " held " + blocks + " when she was scanned");
            }
            proof = "counted: " + count.getAsInt() + " blocks, as scanned";
        } else {
            proof = "too large for the Ship API to count; the " + blocks + " blocks streamed were not"
                    + " counted back";
        }
        int originalComponents = ctx.systems().registry().recordsOf(original).size();
        run.beat(String.format(Locale.ROOT, "%s built from ship#%d: %d blocks (%s); discovery authored %d components"
                        + " of her own (ship#%d has %d).", shipName, original.value(), blocks, proof,
                lastComponents, original.value(), originalComponents));
        return StepOutcome.DONE;
    }
}
