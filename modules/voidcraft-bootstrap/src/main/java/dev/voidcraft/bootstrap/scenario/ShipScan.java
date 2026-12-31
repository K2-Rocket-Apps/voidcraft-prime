package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Reads a live ship's blocks into a {@link ShipSnapshot}, a bounded number of 16-cube sections a server tick.
 *
 * <p>The scan is a state machine the owning step polls once a tick. It never reads the whole ship at once: a poll reads
 * at most {@value #SECTIONS_PER_TICK} sections and stops sooner when {@value #TICK_BUDGET_NANOS} nanoseconds have
 * gone, so a hull of a million blocks costs a few milliseconds of each of the ticks it takes rather than one long one.
 * It reads through the Ship API's {@code readSection} (or, for a port that cannot, {@code sampleRegion} one section's
 * cells at a time), in ship-local coordinates, and names no Valkyrien Skies type.
 *
 * <p>Chunks that are not resident are never guessed at. The shipyard under the ship's extent is force-loaded a strip a
 * tick in the background ({@link ScenarioBuild.ChunkLoad}) and nothing is read until it has loaded; a section the port
 * still refuses as not resident is waited for, and the owning step's watchdog says which one it was if it never
 * arrives. Whatever was forced is given back by {@link #release}.
 *
 * <p>The ship may be edited between ticks, and a scan spanning several is torn by an edit. So the extent is read again
 * when the scan ends, and so is the port's exact block count where it has one (it answers for small ships); either
 * differing from what was scanned starts the scan over, up to {@value #MAX_RESTARTS} times, and a count that disagrees
 * with a ship nobody touched fails the scan instead of copying a ship it did not read whole.
 */
final class ShipScan {

    /** The most sections one poll reads. */
    static final int SECTIONS_PER_TICK = 32;
    /** The wall-clock budget of one poll, checked after each section. */
    static final long TICK_BUDGET_NANOS = 5_000_000L;
    /** The most sections a ship's extent may span; a ship beyond it cannot be built beside terrain anyway. */
    static final long MAX_EXTENT_SECTIONS = 250_000L;
    /** The most occupied sections a snapshot holds: about 128 MB of palette indices at the very most. */
    static final int MAX_OCCUPIED_SECTIONS = 16_384;
    /** How many times an edit during the scan may start it over. */
    static final int MAX_RESTARTS = 3;

    /** What one poll decided. */
    enum Status {
        /** Sections were read; poll again. */
        READ,
        /** Nothing could be read this tick (chunks loading, a section not resident): poll again. */
        WAITING,
        /** Every section has been read, and the ship's extent and block count showed no edit while it was. */
        DONE,
        /** The scan cannot go on; {@link Result#reason} says why. */
        FAILED
    }

    /**
     * One poll's answer.
     *
     * @param status what happened
     * @param reason why it failed, empty otherwise
     */
    record Result(Status status, String reason) {
        static final Result READ = new Result(Status.READ, "");
        static final Result WAITING = new Result(Status.WAITING, "");
        static final Result DONE = new Result(Status.DONE, "");

        static Result failed(String reason) {
            return new Result(Status.FAILED, Objects.requireNonNull(reason, "reason"));
        }
    }

    private final ShipKey ship;
    private ShipSnapshot snapshot = new ShipSnapshot();
    private BlockRegion extent;
    private ShipLoad loading;
    private final List<ShipLoad> loads = new ArrayList<>();
    private int minSectionX;
    private int minSectionY;
    private int minSectionZ;
    private long spanX;
    private long spanY;
    private long spanZ;
    private long next;
    private boolean started;
    private boolean bySection = true;
    private OptionalInt countAtStart = OptionalInt.empty();
    private int restarts;
    private long residencyWaits;
    private long readSections;

    /**
     * @param ship the ship to read
     */
    ShipScan(ShipKey ship) {
        this.ship = Objects.requireNonNull(ship, "ship");
    }

    /** @return what has been read so far; complete only once {@link #advance} answered {@link Status#DONE} */
    ShipSnapshot snapshot() {
        return snapshot;
    }

    /** @return how many sections of the ship's extent the scan will read, 0 before the extent is known */
    long totalSections() {
        return spanX * spanY * spanZ;
    }

    /** @return how many sections have been read, restarts included */
    long sectionsRead() {
        return readSections;
    }

    /** @return how many times the Ship API refused a section as not resident */
    long residencyWaits() {
        return residencyWaits;
    }

    /** @return how many times an edit during the scan started it over */
    int restarts() {
        return restarts;
    }

    /**
     * Whether the blocks were read whole sections at a time. A port that cannot answers cell by cell, and a cell's
     * sample carries no state properties (ADR-0144 D2), so a copy read that way has types and facings only.
     *
     * @return true when the section read carried the state properties
     */
    boolean readsStateProperties() {
        return bySection;
    }

    /**
     * Lets go of what was read, once the copy has been built from it: a standing copy would otherwise keep the whole
     * snapshot (about 8 KB a section) for as long as she stands. The counts stay.
     */
    void forget() {
        snapshot = new ShipSnapshot();
    }

    /**
     * One tick's share of the scan.
     *
     * @param ctx the run's context, whose stage loads chunks and whose systems read the ship
     * @return what happened
     */
    Result advance(ScenarioContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        ShipResult<ShipHandle> resolved = ctx.systems().directory().resolve(ship);
        if (!resolved.isAvailable()) {
            ShipFault fault = resolved.fault().orElseThrow();
            return fault.faultClass() == FaultClass.TRANSIENT
                    ? Result.WAITING
                    : Result.failed("ship#" + ship.value() + " is no longer an active ship: " + fault.code());
        }
        ShipHandle handle = resolved.orElseThrow();
        if (extent == null) {
            Result started = begin(ctx, handle);
            if (started != null) {
                return started;
            }
        }
        if (loading != null) {
            try {
                if (!loading.advance()) {
                    return Result.WAITING;
                }
            } catch (ScenarioStageException refused) {
                return Result.failed("the shipyard of ship#" + ship.value() + " could not be kept loaded: "
                        + refused.getMessage());
            }
            loading = null;
        }
        return read(ctx, handle);
    }

    /**
     * Gives back every chunk the scan forced. Safe to call more than once.
     *
     * @param stage the world they were forced in
     */
    void release(ScenarioStage stage) {
        loads.forEach(ShipLoad::close);
        loads.clear();
        loading = null;
    }

    private Result begin(ScenarioContext ctx, ShipHandle handle) {
        ShipResult<BlockRegion> measured = ctx.systems().blocks().extentOf(handle);
        if (!measured.isAvailable()) {
            ShipFault fault = measured.fault().orElseThrow();
            return fault.faultClass() == FaultClass.TRANSIENT
                    ? Result.WAITING
                    : Result.failed("the extent of ship#" + ship.value() + " cannot be read: " + fault.code());
        }
        BlockRegion measuredExtent = measured.orElseThrow();
        long sectionsX = sectionSpan(measuredExtent.min().x(), measuredExtent.max().x());
        long sectionsY = sectionSpan(measuredExtent.min().y(), measuredExtent.max().y());
        long sectionsZ = sectionSpan(measuredExtent.min().z(), measuredExtent.max().z());
        if (sectionsX > MAX_EXTENT_SECTIONS || sectionsY > MAX_EXTENT_SECTIONS || sectionsZ > MAX_EXTENT_SECTIONS
                || sectionsX * sectionsY * sectionsZ > MAX_EXTENT_SECTIONS) {
            return Result.failed("ship#" + ship.value() + " spans " + sectionsX + " x " + sectionsY + " x " + sectionsZ
                    + " sections, more than the " + MAX_EXTENT_SECTIONS + " a copy reads");
        }
        extent = measuredExtent;
        minSectionX = Math.floorDiv(measuredExtent.min().x(), BlockSection.EDGE);
        minSectionY = Math.floorDiv(measuredExtent.min().y(), BlockSection.EDGE);
        minSectionZ = Math.floorDiv(measuredExtent.min().z(), BlockSection.EDGE);
        spanX = sectionsX;
        spanY = sectionsY;
        spanZ = sectionsZ;
        next = 0;
        started = false;
        snapshot = new ShipSnapshot();
        // Forced a strip a tick and waited for. A restart measures the extent again and forces what an edit grew it
        // into; what the first pass forced stays forced until release().
        loading = ShipyardLoad.open(ctx.stage(), ctx.dimension(), ship, ShipyardLoad.Mode.STREAM,
                measuredExtent.min().x(), measuredExtent.min().z(), measuredExtent.max().x(), measuredExtent.max().z());
        loads.add(loading);
        return null;
    }

    private Result read(ScenarioContext ctx, ShipHandle handle) {
        if (!started) {
            // The count a finished scan is checked against, taken once the chunks are resident so an adapter that
            // answers only from resident sections can answer it.
            countAtStart = ctx.systems().blocks().occupiedBlockCountOf(handle);
            bySection = ctx.systems().blocks().supportsSectionReads();
            started = true;
        }
        long total = totalSections();
        long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
        int read = 0;
        while (next < total && read < SECTIONS_PER_TICK) {
            long x = next % spanX;
            long z = (next / spanX) % spanZ;
            long y = next / (spanX * spanZ);
            ShipResult<BlockSection> section = sectionAt(ctx, handle, (int) (minSectionX + x),
                    (int) (minSectionY + y), (int) (minSectionZ + z));
            if (!section.isAvailable()) {
                ShipFault fault = section.fault().orElseThrow();
                if (fault.code() == FaultCode.REGION_NOT_RESIDENT || fault.faultClass() == FaultClass.TRANSIENT) {
                    residencyWaits++;
                    return read > 0 ? Result.READ : Result.WAITING;
                }
                return Result.failed("section " + (minSectionX + x) + "," + (minSectionY + y) + ","
                        + (minSectionZ + z) + " of ship#" + ship.value() + " was refused: " + fault.code());
            }
            snapshot.add(section.orElseThrow());
            if (snapshot.sectionCount() > MAX_OCCUPIED_SECTIONS) {
                return Result.failed("ship#" + ship.value() + " holds more than " + MAX_OCCUPIED_SECTIONS
                        + " occupied sections, more than a copy keeps");
            }
            next++;
            read++;
            readSections++;
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
        if (next < total) {
            return Result.READ;
        }
        return finish(ctx, handle);
    }

    private Result finish(ScenarioContext ctx, ShipHandle handle) {
        ShipResult<BlockRegion> measured = ctx.systems().blocks().extentOf(handle);
        OptionalInt count = ctx.systems().blocks().occupiedBlockCountOf(handle);
        // Growth, not change: the engine may shrink or recompute its bound for a ship nobody touched, and a bound that
        // only got smaller still holds every block that was read.
        boolean grew = measured.isAvailable() && (!extent.contains(measured.orElseThrow().min())
                || !extent.contains(measured.orElseThrow().max()));
        boolean counted = count.isPresent() && count.getAsInt() != snapshot.blockCount();
        boolean edited = grew || countAtStart.isPresent() && count.isPresent()
                && countAtStart.getAsInt() != count.getAsInt();
        if (!grew && !counted) {
            return Result.DONE;
        }
        if (counted && !edited) {
            return Result.failed("the scan of ship#" + ship.value() + " read " + snapshot.blockCount()
                    + " blocks, but she holds " + count.getAsInt() + " and nothing changed her while it ran");
        }
        if (restarts >= MAX_RESTARTS) {
            return Result.failed("ship#" + ship.value() + " was edited " + (restarts + 1)
                    + " times while it was scanned; stop building on her and copy her again");
        }
        restarts++;
        // Forget the extent: the next poll measures it again, forces what it grew into, and reads from the start.
        extent = null;
        return Result.READ;
    }

    private ShipResult<BlockSection> sectionAt(ScenarioContext ctx, ShipHandle handle, int sx, int sy, int sz) {
        var blocks = ctx.systems().blocks();
        if (blocks.supportsSectionReads()) {
            return blocks.readSection(handle, sx, sy, sz);
        }
        BlockCell min = new BlockCell(sx * BlockSection.EDGE, sy * BlockSection.EDGE, sz * BlockSection.EDGE);
        BlockRegion region = BlockRegion.between(min, min.offset(BlockSection.EDGE - 1, BlockSection.EDGE - 1,
                BlockSection.EDGE - 1));
        if (region.cellCount() > blocks.maxSampleRegionCells()) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.REQUEST_TOO_LARGE, handle));
        }
        ShipResult<List<BlockSample>> samples = blocks.sampleRegion(handle, region);
        if (!samples.isAvailable()) {
            return ShipResult.unavailable(samples.fault().orElseThrow());
        }
        Map<BlockSection.Entry, Short> palette = new LinkedHashMap<>();
        palette.put(BlockSection.Entry.AIR, (short) 0);
        short[] indices = new short[BlockSection.CELLS];
        boolean any = false;
        for (BlockSample sample : samples.orElseThrow()) {
            if (!sample.solid() && sample.type().equals(BlockTypeId.AIR)) {
                continue;
            }
            any = true;
            BlockSection.Entry entry = new BlockSection.Entry(sample.type(), sample.solid(), sample.facing());
            Short index = palette.get(entry);
            if (index == null) {
                index = (short) palette.size();
                palette.put(entry, index);
            }
            indices[BlockSection.index(sample.cell().x() - min.x(), sample.cell().y() - min.y(),
                    sample.cell().z() - min.z())] = index;
        }
        return ShipResult.of(any ? BlockSection.of(min, List.copyOf(palette.keySet()), indices)
                : BlockSection.empty(min));
    }

    private static long sectionSpan(int low, int high) {
        return (long) Math.floorDiv(high, BlockSection.EDGE) - Math.floorDiv(low, BlockSection.EDGE) + 1;
    }
}
