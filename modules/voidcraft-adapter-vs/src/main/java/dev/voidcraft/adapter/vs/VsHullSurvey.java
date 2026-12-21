package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.ShipBuild;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Server-thread preparation only. Neither the suppliers nor the world reader
 * travel with the completed survey. Recheck current() before admitting a build.
 */
public final class VsHullSurvey {
    record Hull(ShipHandle handle, DimensionKey dimension, BlockRegion extent, long generation) {
        Hull {
            Objects.requireNonNull(handle);
            Objects.requireNonNull(dimension);
            Objects.requireNonNull(extent);
        }
    }

    private final Supplier<Hull> left, right;
    private final Hull first, second;
    private final ShipBuild.Source source;
    private final ShipBuild.Capture capture;
    private boolean invalid;

    VsHullSurvey(Supplier<Hull> left, Supplier<Hull> right, ShipBuild.Source source) {
        this.left = left;
        this.right = right;
        this.source = Objects.requireNonNull(source);
        first = Objects.requireNonNull(left.get());
        second = Objects.requireNonNull(right.get());
        if (first.handle().ship().equals(second.handle().ship()) || !first.dimension().equals(second.dimension()))
            throw new IllegalArgumentException("expected distinct hulls in one dimension");
        capture = new ShipBuild.Capture(first.extent(), second.extent(), first.generation());
    }

    public boolean current() {
        if (invalid) return false;
        try {
            invalid = !first.equals(left.get()) || !second.equals(right.get());
            return !invalid;
        } catch (RuntimeException | Error failure) {
            invalid = true;
            throw failure;
        }
    }

    /** Null means the same capture needs another server budget. A failure invalidates both sides. */
    public ShipBuild.Survey advance(BooleanSupplier permits) {
        if (!current()) throw new IllegalStateException("changed hull before survey");
        try {
            var result = capture.advance(first.generation(), source, permits);
            if (!current()) throw new IllegalStateException("changed hull during survey");
            return result;
        } catch (RuntimeException | Error failure) {
            invalid = true;
            throw failure;
        }
    }
}
