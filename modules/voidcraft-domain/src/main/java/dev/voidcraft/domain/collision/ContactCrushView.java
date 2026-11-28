package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;

/** Read-only, game-thread view of current occupancy, material and damage eligibility. */
@CalledOn(ThreadRole.GAME)
public interface ContactCrushView {
    /** Index lifetime and observed structure revision. Both form the snapshot binding. */
    record Revision(long lifetime, long structure) {
        public Revision {
            if (lifetime < 0 || structure < 0) {
                throw new IllegalArgumentException("negative surface revision");
            }
        }
    }

    record Cell(SurfaceCellState surface, Sample material, boolean protectedCell, List<DamageOccupant> occupants) {
        public Cell {
            Objects.requireNonNull(surface);
            Objects.requireNonNull(material);
            occupants = occupants.stream().sorted(Comparator.comparingLong(o -> o.key().value())).toList();
        }
    }

    ShipResult<Revision> revision(ShipHandle ship);

    ShipResult<Cell> sample(ShipHandle ship, Revision revision, BlockCell cell, TickStamp tick);

    /** B5/B4 supply the collision-specific protection verdict. A denied cell is never traversed. */
    static ContactCrushView resident(ShipDirectory directory, HullSurfaceIndex surface, CollisionMaterialPort material,
            ComponentRegistry components, BiPredicate<ShipHandle, BlockCell> permitsDamage) {
        Objects.requireNonNull(directory);
        Objects.requireNonNull(surface);
        Objects.requireNonNull(material);
        Objects.requireNonNull(components);
        Objects.requireNonNull(permitsDamage);
        return new ContactCrushView() {
            @Override
            public ShipResult<Revision> revision(ShipHandle ship) {
                var resolved = directory.resolve(ship.ship());
                if (!resolved.isAvailable()) {
                    return ShipResult.unavailable(resolved.fault().orElseThrow());
                }
                if (!resolved.orElseThrow().equals(ship)) {
                    return ShipResult.unavailable(FaultCode.EPOCH_SUPERSEDED);
                }
                return surface.observedRevision(ship.ship())
                        .map(stamp -> ShipResult.of(new Revision(stamp.lifetime(), stamp.structure())))
                        .orElseGet(() -> ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT));
            }

            @Override
            public ShipResult<Cell> sample(ShipHandle ship, Revision revision, BlockCell cell, TickStamp tick) {
                BlockRegion point = BlockRegion.of(cell);
                var indexed = surface.query(ship.ship(), point, tick);
                if (!indexed.isAvailable()) {
                    return ShipResult.unavailable(indexed.fault().orElseThrow());
                }
                var query = indexed.orElseThrow();
                if (!query.usable() || query.revision() != revision.structure()) {
                    return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
                }
                SurfaceCellState occupancy = query.state(cell);
                var sampled = material.hullMaterial(ship, cell);
                if (!sampled.isAvailable()) {
                    return ShipResult.unavailable(sampled.fault().orElseThrow());
                }
                Sample current = sampled.orElseThrow();
                if (!occupancy.occupied() && current.contact()) {
                    return ShipResult.unavailable(FaultCode.LIFECYCLE_BUSY);
                }
                boolean permitted = permitsDamage.test(ship, cell);
                if (!permitted || !current.contact()) {
                    return ShipResult.of(new Cell(occupancy, current, !permitted, List.of()));
                }
                var found = components.inRegion(ship.ship(), point);
                if (!found.isAvailable()) {
                    return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
                }
                var occupants = found.orElseThrow().stream()
                        .filter(record -> record.placement().cell().equals(cell))
                        .map(record -> new DamageOccupant(record.key(), cell, record.health())).toList();
                return ShipResult.of(new Cell(occupancy, current, false, occupants));
            }
        };
    }
}
