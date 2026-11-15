package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorCapture;
import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Retains existing reactor bytes with bounded selected-file reads and explicit owner/generation provenance. */
public final class ReactorCheckpointCodec {
    public static final int MAX_BYTES = PlanetTransfer.MAX_BUNDLE_BYTES;
    private final ReactorFrameCodec codec = new ReactorFrameCodec();

    /** Owned immutable pages. Flattening never consults the live thermal system or its cursors. */
    public record Captured(ShipKey ship, List<ReactorCapture.Page> pages) {
        public Captured { requireShip(ship); pages = List.copyOf(pages); }

        @CalledOn(ThreadRole.WORKER)
        public ReactorPersistState flatten() {
            long size = 40;
            for (var page : pages) {
                size += 37L * page.reactors().size()
                        + 12L * page.breakerStress().size() + 12L * page.unprotectedTicks().size();
                requireSize(size);
            }
            var reactors = new LinkedHashMap<PowerNodeId, ReactorState>();
            var stress = new LinkedHashMap<PowerNodeId, Integer>();
            var unprotected = new LinkedHashMap<Long, Integer>();
            for (var page : pages) {
                for (var entry : page.reactors().entrySet()) {
                    if (reactors.putIfAbsent(entry.getKey(), entry.getValue()) != null) { throw duplicate(); }
                }
                for (var entry : page.breakerStress().entrySet()) {
                    if (stress.putIfAbsent(entry.getKey(), entry.getValue()) != null) { throw duplicate(); }
                }
                for (var entry : page.unprotectedTicks().entrySet()) {
                    if (unprotected.putIfAbsent(entry.getKey(), entry.getValue()) != null) { throw duplicate(); }
                }
            }
            var state = new ReactorPersistState(ship, reactors, stress, unprotected);
            requireState(state);
            return state;
        }
    }

    @CalledOn(ThreadRole.WORKER)
    public Checkpoint encode(ReactorPersistState state, long generation) {
        requireState(state);
        if (generation <= 0) { throw new IllegalArgumentException("invalid reactor checkpoint generation"); }
        return new Checkpoint("reactor", generation, "reactor/" + state.ship().value(), new Bytes(codec.encode(state)));
    }

    @CalledOn(ThreadRole.WORKER)
    public ReactorPersistState decode(Checkpoint checkpoint, ShipKey ship) {
        Objects.requireNonNull(checkpoint, "checkpoint"); requireShip(ship);
        if (!checkpoint.participant().equals("reactor") || checkpoint.generation() <= 0
                || !checkpoint.provenance().equals("reactor/" + ship.value())) {
            throw new IllegalArgumentException("invalid reactor checkpoint scope");
        }
        requireSize(checkpoint.payload().size());
        return decodeFile(checkpoint.payload().copy(), ship);
    }

    static ReactorPersistState decodeFile(byte[] bytes, ShipKey ship) {
        Objects.requireNonNull(bytes, "bytes"); requireShip(ship); requireSize(bytes.length);
        var codec = new ReactorFrameCodec();
        // The existing codec allocates entries only after checking their bytes are present, never from a count alone.
        var state = codec.decode(bytes);
        if (!state.ship().equals(ship)) { throw new IllegalArgumentException("reactor file belongs to another ship"); }
        requireState(state);
        // The legacy decoder permits repeated map keys; a retained checkpoint must preserve every encoded entry.
        if (!Arrays.equals(bytes, codec.encode(state))) { throw duplicate(); }
        return state;
    }

    private static void requireState(ReactorPersistState state) {
        Objects.requireNonNull(state, "state"); requireShip(state.ship());
        requireSize(40L + 37L * state.reactors().size()
                + 12L * state.breakerStress().size() + 12L * state.unprotectedTicks().size());
        state.reactors().forEach((node, value) -> {
            Objects.requireNonNull(node, "reactor node"); Objects.requireNonNull(value, "reactor stock");
        });
        state.breakerStress().forEach((node, value) -> {
            Objects.requireNonNull(node, "breaker node");
            if (value == null || value < 0) { throw new IllegalArgumentException("invalid breaker stress"); }
        });
        state.unprotectedTicks().forEach((network, value) -> {
            if (network == null || network <= 0 || value == null || value < 0) {
                throw new IllegalArgumentException("invalid unprotected-overload counter");
            }
        });
    }

    private static void requireShip(ShipKey ship) {
        if (Objects.requireNonNull(ship, "ship").reserved()) {
            throw new IllegalArgumentException("reserved reactor checkpoint owner");
        }
    }
    private static void requireSize(long size) {
        if (size > MAX_BYTES) { throw new IllegalArgumentException("reactor checkpoint exceeds transfer byte limit"); }
    }
    private static IllegalArgumentException duplicate() {
        return new IllegalArgumentException("reactor checkpoint contains duplicate or noncanonical entries");
    }
}
