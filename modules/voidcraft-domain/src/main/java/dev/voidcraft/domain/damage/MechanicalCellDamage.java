package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.ContactMaterial;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalWork;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/** Per-cell evaluation for a collision planner. All outputs are proposals for the authoritative damage transaction. */
public final class MechanicalCellDamage {
    private final MechanicalMaterialCatalog mechanical;
    private final MaterialCatalog materials;
    private final DamageState state;

    public MechanicalCellDamage(MechanicalMaterialCatalog mechanical, MaterialCatalog materials, DamageState state) {
        this.mechanical = Objects.requireNonNull(mechanical, "mechanical");
        this.materials = Objects.requireNonNull(materials, "materials");
        this.state = Objects.requireNonNull(state, "state");
    }

    public Prediction plan(ShipKey ship, BlockCell cell, Sample sample, boolean protectedCell,
            MechanicalWork.Load load, Joules authorized) {
        ContactMaterial contact = mechanical.resolve(sample, protectedCell);
        if (!(contact instanceof Deformable deformable)) {
            return new Prediction(contact, false, Joules.ZERO, authorized, Optional.empty(), Optional.empty());
        }
        // The weapon catalog supplies the shared point scale and remnant identity. No EU value prices this work.
        MaterialProfile material = materials.profileOf(sample.type());
        int maximum = material.integrity();
        int before = state.remainingIntegrity(ship, cell, sample.type(), maximum);
        MechanicalWork.Result work = MechanicalWork.resolve(deformable.profile(), load, authorized, maximum, before);
        Optional<BlockIntegrityChange> change = Optional.empty();
        Optional<BlockMutation> mutation = Optional.empty();
        if (work.after() < before) {
            change = Optional.of(new BlockIntegrityChange(cell, sample.type(), maximum, before, work.after()));
            if (work.after() == 0) {
                BlockTypeId remnant = material.remnant();
                mutation = Optional.of(remnant.equals(BlockTypeId.AIR)
                        ? new BlockMutation.RemoveBlock(cell) : new BlockMutation.SetBlock(cell, remnant));
            }
        }
        return new Prediction(contact, work.yielded(), work.consumed(), work.remaining(), change, mutation);
    }

    /**
     * Issue #676 (C9): the mechanical profile a sample deforms with, empty for air, a barrier or bedrock.
     *
     * @param sample the cell's material
     * @return its profile
     */
    public java.util.Optional<dev.voidcraft.model.collision.MechanicalMaterialProfile> profileOf(Sample sample) {
        return mechanical.resolve(sample, false) instanceof Deformable deformable
                ? java.util.Optional.of(deformable.profile()) : java.util.Optional.empty();
    }

    /**
     * Issue #679 (D3): what a structural shock at one cell is priced against, without yielding anything: the cell's
     * mechanical profile, its integrity scale and its integrity now. Empty for a rigid, protected or air cell.
     *
     * @param ship the ship
     * @param cell the cell
     * @param sample its material
     * @param protectedCell whether the cell may not be damaged
     * @return the quote
     */
    public Optional<ShockQuote> shockQuote(ShipKey ship, BlockCell cell, Sample sample, boolean protectedCell) {
        if (!(mechanical.resolve(sample, protectedCell) instanceof Deformable deformable)) {
            return Optional.empty();
        }
        int maximum = materials.profileOf(sample.type()).integrity();
        int before = state.remainingIntegrity(ship, cell, sample.type(), maximum);
        return Optional.of(new ShockQuote(deformable.profile(), maximum, before));
    }

    /**
     * @param profile the cell's mechanical profile
     * @param maximum its integrity scale
     * @param before its integrity now
     */
    public record ShockQuote(dev.voidcraft.model.collision.MechanicalMaterialProfile profile, int maximum,
            int before) {
        /** @return the joules one integrity point of this cell costs: its crush work over its scale, at least 1 */
        public long joulesPerPoint() {
            long work = profile.crushWork().value();
            return Math.max(1, (work + maximum - 1) / Math.max(1, maximum));
        }
    }

    /** Collision planners carry this health consequence in the same atomic transaction as the block change. */
    public static ComponentHealth occupantAfter(ComponentHealth before, BlockIntegrityChange change) {
        return ComponentStrike.healthAfterCellDamage(before, change.before() - change.after(), change.destroyed());
    }

    /** Rigid contact stops the walk. Destruction of a cell can leave a solid remnant for a subsequent evaluation. */
    public record Prediction(ContactMaterial contact, boolean yielded, Joules consumed, Joules remaining,
            Optional<BlockIntegrityChange> integrityChange, Optional<BlockMutation> mutation) {
    }
}
