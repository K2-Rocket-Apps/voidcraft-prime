package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Locale;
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
    private ShipFrame fittedFrame;
    private dev.voidcraft.application.scenario.ScenarioStage.PlateTicket ticket;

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
     * The engine ticket the ship's plate became, which is what deletes exactly this ship.
     *
     * @return the ticket, empty for a ship a scenario did not assemble itself
     */
    public Optional<dev.voidcraft.application.scenario.ScenarioStage.PlateTicket> ticket() {
        return Optional.ofNullable(ticket);
    }

    /**
     * Records the engine ticket the ship's plate became.
     *
     * @param plate the ticket
     */
    void ticket(dev.voidcraft.application.scenario.ScenarioStage.PlateTicket plate) {
        this.ticket = Objects.requireNonNull(plate, "plate");
    }

    /**
     * Records the ship's frame the moment discovery finished authoring it, so a miss can later say
     * how far the ship has turned or moved since.
     *
     * @param frame the frame
     */
    void fitted(ShipFrame frame) {
        this.fittedFrame = Objects.requireNonNull(frame, "frame");
    }

    /**
     * How far the ship has turned and moved since it was fitted, in words.
     *
     * @param now its current frame
     * @return the drift, or empty before it was fitted
     */
    public Optional<String> driftSinceFitted(ShipFrame now) {
        if (fittedFrame == null) {
            return Optional.empty();
        }
        Rotation a = fittedFrame.rotation();
        Rotation b = now.rotation();
        double dot = Math.min(1.0, Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w()));
        double degrees = Math.toDegrees(2.0 * Math.acos(dot));
        // The same ship-local point then and now: an anchor moves with the centre of mass when
        // blocks are destroyed, which is not the ship moving.
        WorldPoint was = fittedFrame.worldAnchor();
        WorldPoint is = now.toWorld(fittedFrame.modelAnchor());
        double metres = Math.sqrt(Math.pow(is.x() - was.x(), 2) + Math.pow(is.y() - was.y(), 2)
                + Math.pow(is.z() - was.z(), 2));
        return Optional.of(String.format(Locale.ROOT, "%s has turned %.2f deg and moved %.1f m since it was fitted",
                name, degrees, metres));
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

    /**
     * A scenario name as a key: lower case, words joined by dashes — usable in step labels and in
     * a Valkyrien Skies slug, which takes {@code [a-z0-9-]} only.
     *
     * @param name a ship's scenario name, such as {@code Raider A}
     * @return the key, such as {@code raider-a}
     */
    public static String keyOf(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    @Override
    public String toString() {
        return name + "=ship#" + key.value();
    }
}
