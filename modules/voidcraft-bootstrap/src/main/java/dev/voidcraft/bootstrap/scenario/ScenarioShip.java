package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship a scenario built: its name in the scenario, its identity, and where its hull sits in its
 * own ship-local space.
 *
 * <p>The ship's {@link ShipHandle} is not kept: a handle names one incarnation, and the engine may
 * reload a ship under a new one while the scenario runs. Every read resolves the current handle
 * through the directory, so a script never acts on a superseded incarnation.
 */
public final class ScenarioShip {

    private final String name;
    private final ShipKey key;
    private final BlockCell plateCentre;
    private BlockCell hullOrigin;

    /**
     * @param name the ship's name in the scenario, such as {@code Resolute}
     * @param key its identity
     * @param plateCentre the ship-local cell of the centre of the plate it was assembled from
     */
    public ScenarioShip(String name, ShipKey key, BlockCell plateCentre) {
        this.name = Objects.requireNonNull(name, "name");
        this.key = Objects.requireNonNull(key, "key");
        this.plateCentre = Objects.requireNonNull(plateCentre, "plateCentre");
        this.hullOrigin = plateCentre;
    }

    /** @return the ship's name in the scenario */
    public String name() {
        return name;
    }

    /** @return its identity */
    public ShipKey key() {
        return key;
    }

    /** @return the ship-local centre cell of the plate it was assembled from */
    public BlockCell plateCentre() {
        return plateCentre;
    }

    /** @return the ship-local cell its blueprint's origin was committed at */
    public BlockCell hullOrigin() {
        return hullOrigin;
    }

    /**
     * Records where the blueprint's origin landed.
     *
     * @param origin the ship-local cell
     */
    void hullOrigin(BlockCell origin) {
        this.hullOrigin = Objects.requireNonNull(origin, "origin");
    }

    /**
     * A blueprint cell as a ship-local cell.
     *
     * @param local the cell relative to the blueprint origin
     * @return the ship-local cell
     */
    public BlockCell local(BlockCell local) {
        return new BlockCell(hullOrigin.x() + local.x(), hullOrigin.y() + local.y(), hullOrigin.z() + local.z());
    }

    /**
     * The current incarnation, if the ship is active.
     *
     * @param directory the ship directory
     * @return the handle
     */
    public Optional<ShipHandle> handle(ShipDirectory directory) {
        var resolved = directory.resolve(key);
        return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
    }

    @Override
    public String toString() {
        return name + "=ship#" + key.value();
    }
}
