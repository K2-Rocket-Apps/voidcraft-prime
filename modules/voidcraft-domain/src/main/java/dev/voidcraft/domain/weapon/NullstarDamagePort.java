package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * The three {@link DamageEngine} calls a Nullstar detonation makes (ADR-0151). Every shield,
 * polarization, crew, armour and integrity spend happens inside the engine; the detonation only
 * submits requests and books what the engine reports.
 */
public interface NullstarDamagePort {

    Optional<Long> boundFrameVersion(ShipHandle ship);

    long mintRequestSequence(ShipHandle ship);

    /** Submits as {@code DamageOrigin.SERVER}. */
    DamageResult<?> submit(DamageRequest request);

    /** @return the port over a live engine */
    static NullstarDamagePort of(DamageEngine engine) {
        Objects.requireNonNull(engine, "engine");
        return new NullstarDamagePort() {
            @Override
            public Optional<Long> boundFrameVersion(ShipHandle ship) {
                return engine.boundFrameVersion(ship);
            }

            @Override
            public long mintRequestSequence(ShipHandle ship) {
                return engine.mintRequestSequence(ship);
            }

            @Override
            public DamageResult<?> submit(DamageRequest request) {
                return engine.submit(DamageOrigin.SERVER, request);
            }
        };
    }
}
