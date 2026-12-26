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
import java.util.HashSet;
import java.util.HexFormat;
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
        /** Nothing of hers changes by itself from now on, so that she can be counted. */
        void still(VsShipRecord record);
        /** Nothing but the transfer may change her blocks from now on: from her fence until she is handed back. */
        void hold(VsShipRecord record);
        /** Ends either. */
        void letGo();
    }

    /** One change is a carpet laid on her deck. A second is something of hers that never stops. */
    private static final int CHANGES_BEFORE_SHE_IS_STILL = 2;

    private final Host host;
    private final Thread owner = Thread.currentThread();
    private Id request;
    private ShipKey ship;
    private Survey survey;
    private int changes;
    private ShipHandle fenced;
    private boolean recovery;
    private boolean attempted;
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
        if (survey == null || !survey.sameHull(sample)) {
            if (survey != null && fenced == null && ++changes == CHANGES_BEFORE_SHE_IS_STILL) { host.still(record); }
            survey = new Survey(sample);
        }
        if (inspectionTick != tick.tick()) {
            if (tick.tick() < inspectionTick) { return unavailable(id, handle, Fault.CONFLICT); }
            inspectionTick = tick.tick(); inspectedThisTick = 0;
        }
        int used = 0;
        int allowance = Math.min(budget.cells(), WorkBudget.MAX_CELLS - inspectedThisTick);
        while (!survey.complete() && used < allowance) {
            BlockCell cell = survey.nextCell();
            String state = host.cell(sample.motion().frame().dimension(), cell);
            used++; inspectedThisTick++;
            if (state == null) { break; }
            survey.accept(cell, state);
            if (survey.blocks > PlanetTransfer.MAX_HULL_BLOCKS || survey.columns.size() > PlanetTransfer.MAX_COLUMNS) {
                break;
            }
        }
        boolean oversized = survey.blocks > PlanetTransfer.MAX_HULL_BLOCKS
                || survey.columns.size() > PlanetTransfer.MAX_COLUMNS;
        boolean complete = survey.complete();
        boolean mismatch = complete && survey.blocks == 0;
        Progress progress = oversized || mismatch ? Progress.REFUSED : complete ? Progress.READY : Progress.PENDING;
        return new Inspection(id, handle, progress, Optional.of(sample.motion()), Optional.of(sample.bounds()),
                sample.binding(), survey.blocks, survey.columns.size(), complete ? survey.fingerprint() : "",
                new Usage(used, 0, 0), oversized ? Fault.CAPACITY : mismatch ? Fault.CONFLICT : Fault.NONE);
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
            host.hold(record);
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
                || manifest.hullBlocks() != survey.blocks || manifest.occupiedColumns() != survey.columns.size()
                || !manifest.hullFingerprint().equals(survey.fingerprint())) { return new Invoked(Fault.CONFLICT); }
        // Mark before calling: even an exception may mean the native terrain move already happened.
        attempted = true;
        host.move(record, invocation.destination());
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
        if (transition.isPresent()) { host.letGo(); }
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
        // Hers or not any more: she may have been unloaded while she was counted, and come back.
        host.letGo();
        if (record != null) { host.release(record); }
        // Whatever became of the record, the one-use momentum hook never outlives its operation.
        VsTransferReload.stop();
        request = null; ship = null; survey = null; changes = 0; fenced = null; recovery = false; attempted = false;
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
        return sample != null && eligibility(sample) == Fault.NONE && survey != null && survey.complete()
                && survey.sameHull(sample) && survey.blocks > 0 && survey.blocks <= PlanetTransfer.MAX_HULL_BLOCKS
                && survey.columns.size() <= PlanetTransfer.MAX_COLUMNS;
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

    private static final class Survey {
        final Sample initial;
        final MessageDigest digest;
        final Set<Long> columns = new HashSet<>();
        long cursor;
        int blocks;
        String fingerprint;

        Survey(Sample initial) {
            this.initial = initial;
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        }
        boolean sameHull(Sample next) {
            return initial.structureVersion() == next.structureVersion() && initial.bounds().equals(next.bounds())
                    && initial.motion().frame().dimension().equals(next.motion().frame().dimension())
                    && initial.binding().equals(next.binding());
        }
        boolean complete() { return cursor == initial.bounds().cellCount(); }
        BlockCell nextCell() {
            BlockRegion box = initial.bounds();
            long width = (long) box.max().x() - box.min().x() + 1;
            long depth = (long) box.max().z() - box.min().z() + 1;
            return new BlockCell((int) (box.min().x() + cursor % width),
                    (int) (box.min().y() + cursor / width / depth),
                    (int) (box.min().z() + cursor / width % depth));
        }
        void accept(BlockCell cell, String state) {
            if (!state.isEmpty()) {
                blocks++;
                columns.add(((long) Math.floorDiv(cell.x(), 16) << 32) ^ (Math.floorDiv(cell.z(), 16) & 0xffffffffL));
                byte[] bytes = state.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(16).putInt(cell.x()).putInt(cell.y()).putInt(cell.z())
                        .putInt(bytes.length).array());
                digest.update(bytes);
            }
            cursor++;
        }
        String fingerprint() {
            if (fingerprint == null) { fingerprint = HexFormat.of().formatHex(digest.digest()); }
            return fingerprint;
        }
    }
}
