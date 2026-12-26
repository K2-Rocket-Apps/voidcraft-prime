package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Completion;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Fence;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Invocation;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Invoked;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Usage;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** One game-thread operation, one bounded census, and at most one native invocation. ADR-0163. */
final class VsShipTransfer implements ShipTransferPort {
    record Sample(Motion motion, BlockRegion bounds, int nativeColumns, long structureVersion,
            String binding, VsTransferConstraints.State constraints) { }

    /** Native access stays here, while tests supply real lifecycle records and independently changing engine facts. */
    interface Host {
        VsShipRecord record(ShipKey key);
        Sample sample(VsShipRecord record);
        String cell(DimensionKey dimension, BlockCell cell);
        void publish(ShipLifecycleTransition transition);
        boolean indexesReady(ShipHandle handle);
        void move(VsShipRecord record, Motion destination);
        void release(VsShipRecord record);
    }

    private final Host host;
    private final Thread owner = Thread.currentThread();
    private Id request;
    private ShipKey ship;
    private Survey survey;
    private ShipHandle fenced;
    private boolean recovery;
    private boolean attempted;
    private boolean moving;
    private long inspectionTick = -1;
    private int inspectedThisTick;

    VsShipTransfer(Host host) { this.host = Objects.requireNonNull(host, "host"); }

    @Override
    public Inspection inspect(Id id, ShipHandle handle, WorkBudget budget, TickStamp tick) {
        requireOwner();
        VsShipRecord record = current(handle);
        if (record == null || !claim(id, handle.ship())) { return unavailable(id, handle, Fault.CONFLICT); }
        Sample sample = host.sample(record);
        if (sample == null) { return unavailable(id, handle, Fault.UNKNOWN); }
        Fault refusal = eligibility(sample);
        if (refusal != Fault.NONE) { return unavailable(id, handle, refusal); }
        // Once the native move has been asked for, the survey is what she must arrive as: it is never taken again.
        if (!attempted && (survey == null || !survey.follows(sample))) { survey = new Survey(sample); }
        if (inspectionTick != tick.tick()) {
            if (tick.tick() < inspectionTick) { return unavailable(id, handle, Fault.CONFLICT); }
            inspectionTick = tick.tick(); inspectedThisTick = 0;
        }
        int used = 0;
        int allowance = Math.min(budget.cells(), WorkBudget.MAX_CELLS - inspectedThisTick);
        while (!attempted && !survey.walked() && used < allowance) {
            BlockCell cell = survey.nextCell();
            String state = host.cell(sample.motion().frame().dimension(), cell);
            used++; inspectedThisTick++;
            if (state == null) { break; }
            survey.put(cell, state);
            survey.cursor++;
            if (survey.oversized()) { break; }
        }
        boolean oversized = survey.oversized();
        boolean complete = survey.complete();
        boolean mismatch = complete && survey.blocks() == 0;
        Progress progress = oversized || mismatch ? Progress.REFUSED : complete ? Progress.READY : Progress.PENDING;
        return new Inspection(id, handle, progress, Optional.of(sample.motion()), Optional.of(sample.bounds()),
                sample.binding(), survey.blocks(), survey.columns(), complete ? survey.give() : "",
                new Usage(used, 0, 0), oversized ? Fault.CAPACITY : mismatch ? Fault.CONFLICT : Fault.NONE);
    }

    /** Whether a crossing is following this ship's hull; false costs a block write nothing more. */
    boolean following(ShipKey key) { return survey != null && key.equals(ship); }

    /**
     * One reported block change on a ship, after it was made. Called by the adapter for every successful block write
     * on any ship; only the ship of the operation in hand matters here.
     *
     * @param key the ship
     * @param dimension the dimension the block was changed in
     * @param cell the changed cell
     * @param structureVersion her structure version with this change counted
     */
    void cellChanged(ShipKey key, DimensionKey dimension, BlockCell cell, long structureVersion) {
        requireOwner();
        if (!following(key)) { return; }
        boolean next = structureVersion == survey.version + 1;
        survey.version = structureVersion;
        // What the native move writes is its own work, never a change to her: a block it loses must stay missing.
        if (moving) { return; }
        // Before the move an unreported change means another walk. After it the hull it left with still stands.
        if (!next && !attempted) { survey = null; return; }
        survey.changed(dimension, cell);
    }

    @Override
    public Optional<Hull> hull(Id id) {
        requireOwner();
        if (recovery || survey == null || !Objects.equals(request, id) || !survey.complete()) {
            return Optional.empty();
        }
        return Optional.of(survey);
    }

    @Override
    public Optional<ShipHandle> handleOf(ShipKey key) {
        requireOwner();
        VsShipRecord record = host.record(Objects.requireNonNull(key, "key"));
        return record == null ? Optional.empty() : Optional.of(record.handle());
    }

    @Override
    public Fence fence(Id id, ShipHandle handle, ShipEpoch minimumEpoch, boolean recovering, TickStamp tick) {
        requireOwner();
        VsShipRecord record = current(handle);
        if (record == null || !claim(id, handle.ship()) || fenced != null
                || !recovering && !surveyValid(host.sample(record))) {
            return new Fence(id, Progress.REFUSED, handle, Fault.CONFLICT);
        }
        try {
            ShipLifecycleTransition transition = record.fenceTransfer(id, handle, minimumEpoch, tick);
            fenced = record.handle(); recovery = recovering;
            host.publish(transition);
            return new Fence(id, Progress.READY, fenced, Fault.NONE);
        } catch (IllegalStateException unavailable) {
            return new Fence(id, Progress.REFUSED, handle, Fault.CONFLICT);
        }
    }

    @Override
    public Invoked moveOnce(Invocation invocation, TickStamp tick) {
        requireOwner();
        var manifest = invocation.manifest();
        var original = manifest.request();
        VsShipRecord record = current(invocation.handle());
        if (record == null || recovery || attempted || !Objects.equals(request, original.id())
                || !Objects.equals(fenced, invocation.handle()) || !record.transferOwned()
                || record.state() != ShipLifecycleState.RECONCILING || !manifest.fenced().equals(fenced)
                || invocation.bodyTick() != tick.tick()) { return new Invoked(Fault.CONFLICT); }
        Sample sample = host.sample(record);
        if (!surveyValid(sample) || !sample.binding().equals(original.adapterBinding())
                || !sample.motion().equals(invocation.source())
                || !record.dimension().equals(sample.motion().frame().dimension())
                || !invocation.source().frame().dimension().equals(original.source().frame().dimension())
                || !invocation.destination().frame().dimension().equals(original.destination().frame().dimension())
                || invocation.destination().frame().scale() != 1
                || !sample.motion().frame().modelAnchor().equals(invocation.destination().frame().modelAnchor())
                || !survey.gave(manifest.hullBlocks(), manifest.occupiedColumns(), manifest.hullFingerprint())) {
            return new Invoked(Fault.CONFLICT);
        }
        // Mark before calling: even an exception may mean the native terrain move already happened.
        attempted = true;
        moving = true;
        try { host.move(record, invocation.destination()); }
        finally { moving = false; }
        return new Invoked(Fault.NONE);
    }

    @Override
    public Completion resume(Id id, ShipHandle handle, DimensionKey dimension, TickStamp tick) {
        requireOwner();
        VsShipRecord record = current(handle);
        Sample sample = record == null ? null : host.sample(record);
        if (!Objects.equals(request, id) || !Objects.equals(fenced, handle) || record == null
                || !record.transferOwned()) {
            return new Completion(id, handle, Progress.REFUSED, Usage.none(), Fault.CONFLICT);
        }
        if (sample == null) { return new Completion(id, handle, Progress.PENDING, Usage.none(), Fault.NONE); }
        if (sample.motion() == null || !sample.motion().frame().dimension().equals(dimension)) {
            return new Completion(id, handle, Progress.REFUSED, Usage.none(), Fault.CONFLICT);
        }
        record.observeDimension(dimension, tick).ifPresent(host::publish);
        var transition = record.resumeTransfer(id, handle, dimension, host.indexesReady(handle), tick);
        transition.ifPresent(host::publish);
        return new Completion(id, handle, transition.isPresent() ? Progress.READY : Progress.PENDING,
                Usage.none(), Fault.NONE);
    }

    @Override
    public void release(Id id) {
        requireOwner();
        if (!Objects.equals(request, id)) { return; }
        VsShipRecord record = host.record(ship);
        if (record != null && record.transferOwned()) {
            throw new IllegalStateException("cannot release an unresolved transfer fence");
        }
        if (record != null) { host.release(record); }
        // Whatever became of the record, the one-use momentum hook never outlives its operation.
        VsTransferReload.stop();
        request = null; ship = null; survey = null; fenced = null; recovery = false; attempted = false;
        moving = false;
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) { throw new IllegalStateException("transfer port requires game thread"); }
    }

    private boolean claim(Id id, ShipKey key) {
        Objects.requireNonNull(id, "id");
        if (request == null) { request = id; ship = key; }
        return request.equals(id) && ship.equals(key);
    }

    private VsShipRecord current(ShipHandle handle) {
        VsShipRecord record = host.record(handle.ship());
        return record != null && record.handle().equals(handle) ? record : null;
    }

    private boolean surveyValid(Sample sample) {
        return sample != null && eligibility(sample) == Fault.NONE && survey != null && survey.follows(sample)
                && survey.complete() && survey.blocks() > 0 && !survey.oversized();
    }

    private static Fault eligibility(Sample sample) {
        if (sample.motion() == null || sample.motion().frame().scale() != 1
                || sample.constraints() != VsTransferConstraints.State.CLEAR) {
            return Fault.UNRESOLVED;
        }
        // VS's active set includes empty resident columns around the hull. The census measures occupied columns;
        // the native set independently bounds how much terrain the engine can attempt to move (ADR-0163).
        return sample.nativeColumns() < 1 || sample.nativeColumns() > 64
                ? Fault.CAPACITY : Fault.NONE;
    }

    private static Inspection unavailable(Id id, ShipHandle handle, Fault fault) {
        return new Inspection(id, handle, fault == Fault.UNKNOWN ? Progress.PENDING : Progress.REFUSED,
                Optional.empty(), Optional.empty(), "", 0, 0, "", Usage.none(), fault);
    }

    /**
     * Her occupied cells, walked once and then followed through every reported change (ADR-0163 D5). A change costs
     * one cell read and never another walk, so a door, a lamp or a warp coil's paint cannot hold a crossing up.
     */
    private final class Survey implements Hull {
        /** The census's own order, so that the fingerprint is the one a destination census computes. */
        private static final Comparator<BlockCell> WALK = Comparator.comparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z).thenComparingInt(BlockCell::x);
        final DimensionKey dimension;
        final String binding;
        final Map<BlockCell, String> cells = new HashMap<>();
        final Map<Long, Integer> columns = new HashMap<>();
        /** Changed cells whose new state could not be read yet, with the dimension each was changed in. */
        final Map<BlockCell, DimensionKey> unread = new HashMap<>();
        /** Every hull this survey has handed out: a manifest must be one of them. */
        final Set<String> given = new HashSet<>();
        BlockRegion box;
        /** The box together with every cell reported since it was taken: how far she can have grown. */
        BlockRegion reach;
        long version;
        long cursor;
        String fingerprint;

        Survey(Sample initial) {
            dimension = initial.motion().frame().dimension();
            binding = initial.binding();
            box = initial.bounds();
            reach = box;
            version = initial.structureVersion();
        }

        /** Whether this is still the sampled hull, every change to her accounted for. */
        boolean follows(Sample next) {
            if (version != next.structureVersion() || !dimension.equals(next.motion().frame().dimension())
                    || !binding.equals(next.binding())) { return false; }
            if (box.equals(next.bounds())) { return true; }
            // She grew or shrank. The engine's box holds all her blocks and moves with the write itself, so once she
            // has been walked, reported changes alone must explain the new one. Anything else is walked again.
            BlockRegion grown = next.bounds();
            if (!walked() || !within(grown, reach) || !cells.keySet().stream().allMatch(grown::contains)) {
                return false;
            }
            box = grown;
            reach = grown;
            cursor = grown.cellCount();
            return true;
        }

        boolean walked() { return cursor == box.cellCount(); }

        boolean complete() {
            unread.entrySet().removeIf(entry -> read(entry.getValue(), entry.getKey()));
            return walked() && unread.isEmpty();
        }

        boolean oversized() { return blocks() > PlanetTransfer.MAX_HULL_BLOCKS || columns() > PlanetTransfer.MAX_COLUMNS; }

        int blocks() { return cells.size(); }

        int columns() { return columns.size(); }

        void changed(DimensionKey in, BlockCell cell) {
            reach = BlockRegion.between(
                    new BlockCell(Math.min(reach.min().x(), cell.x()), Math.min(reach.min().y(), cell.y()),
                            Math.min(reach.min().z(), cell.z())),
                    new BlockCell(Math.max(reach.max().x(), cell.x()), Math.max(reach.max().y(), cell.y()),
                            Math.max(reach.max().z(), cell.z())));
            if (read(in, cell)) { unread.remove(cell); }
            else { unread.put(cell, in); }
        }

        private boolean read(DimensionKey in, BlockCell cell) {
            String state = host.cell(in, cell);
            if (state != null) { put(cell, state); }
            return state != null;
        }

        BlockCell nextCell() {
            long width = (long) box.max().x() - box.min().x() + 1;
            long depth = (long) box.max().z() - box.min().z() + 1;
            return new BlockCell((int) (box.min().x() + cursor % width),
                    (int) (box.min().y() + cursor / width / depth),
                    (int) (box.min().z() + cursor / width % depth));
        }

        void put(BlockCell cell, String state) {
            String before = state.isEmpty() ? cells.remove(cell) : cells.put(cell, state);
            if (state.isEmpty() == (before == null)) {
                if (before != null && !before.equals(state)) { fingerprint = null; }
                return;
            }
            fingerprint = null;
            long column = ((long) Math.floorDiv(cell.x(), 16) << 32) ^ (Math.floorDiv(cell.z(), 16) & 0xffffffffL);
            columns.merge(column, state.isEmpty() ? -1 : 1, (a, b) -> a + b == 0 ? null : a + b);
        }

        /** The fingerprint of her as she stands, remembered as one this operation may carry. */
        String give() {
            if (fingerprint == null) {
                MessageDigest digest;
                try { digest = MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
                cells.entrySet().stream().sorted(Map.Entry.comparingByKey(WALK)).forEach(entry -> {
                    BlockCell cell = entry.getKey();
                    byte[] bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
                    digest.update(ByteBuffer.allocate(16).putInt(cell.x()).putInt(cell.y()).putInt(cell.z())
                            .putInt(bytes.length).array());
                    digest.update(bytes);
                });
                fingerprint = HexFormat.of().formatHex(digest.digest());
            }
            given.add(facts(blocks(), columns(), fingerprint));
            return fingerprint;
        }

        boolean gave(int blocks, int occupied, String carried) { return given.contains(facts(blocks, occupied, carried)); }

        private static String facts(int blocks, int occupied, String carried) {
            return blocks + "/" + occupied + "/" + carried;
        }

        @Override public String at(BlockCell cell) {
            String state = cells.get(cell);
            return state != null ? state : reach.contains(cell) && !unread.containsKey(cell) ? "" : null;
        }
    }

    private static boolean within(BlockRegion inner, BlockRegion outer) {
        return outer.contains(inner.min()) && outer.contains(inner.max());
    }
}
