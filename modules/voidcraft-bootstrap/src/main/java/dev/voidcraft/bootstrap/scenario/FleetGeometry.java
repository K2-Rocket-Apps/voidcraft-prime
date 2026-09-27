package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;

/**
 * Where the scenarios' ships stand relative to each other, and why.
 *
 * <p>These are Issue #171's live measurements, kept in one place so every scenario inherits them:
 *
 * <ul>
 *   <li>A torpedo arms only after its {@linkplain #armingRunMetres arming run} (about 153 m under the
 *       shipped tuning), so ships that torpedo each other stand further apart than that.
 *   <li>The spinal mount reaches 256 cells along its own fixed axis, so the enemy stands on the line
 *       that axis runs down — level with the warship's Deck 6 aim cell.
 *   <li>Valkyrien Skies sends a ship to a client only within its {@code shipLoadDistance}, 128 m by
 *       default, and integrates nothing without a player near. So the observer's camera is placed
 *       between the ships, never more than {@link #OBSERVER_REACH} from any of them.
 * </ul>
 */
public final class FleetGeometry {

    /** Metres between the warship's aim cell and an enemy launcher: past the arming run, with margin. */
    public static final double STANDOFF = 190.0;

    /** How far a raider's plate sits along {@code +Z} from the aim line, so its launcher is off its own mass. */
    public static final int RAIDER_SHIFT = 6;

    /** The furthest the observer's camera may be from any ship: inside the default 128 m load distance. */
    public static final double OBSERVER_REACH = 120.0;

    private FleetGeometry() {
    }

    /**
     * How far a round travels before its fuse may trigger, from the shipped tuning; the same walk
     * {@code CascadeHarness.armingRunMetres} takes.
     *
     * @param tuning the round's tuning
     * @return metres
     */
    public static double armingRunMetres(ProjectileTuning tuning) {
        double maxSpeed = tuning.propulsion().maxSpeedMetresPerTick();
        double speed = maxSpeed / 4.0;
        double travelled = 0.0;
        for (int step = 0; step <= tuning.warhead().armDelayTicks(); step++) {
            speed = Math.min(speed + tuning.propulsion().accelerationMetresPerTick2(), maxSpeed);
            travelled += speed;
        }
        return travelled;
    }

    /**
     * The warship's Deck 6 starboard armour cell, in the world, through its current frame: the point an
     * enemy on its starboard beam fires at, and the line its own spinal mount fires along.
     *
     * @param read the readouts
     * @param warship the warship
     * @return the world point
     */
    public static WorldPoint aim(ScenarioReadouts read, ScenarioShip warship) {
        return read.world(warship, warship.local(DevCascadeHull.IMPACT_ARMOUR_CELL))
                .orElseThrow(() -> new ScenarioException(warship + " has no readable frame"));
    }

    /**
     * Where a raider's plate goes to stand on a bearing from the warship's aim point.
     *
     * @param site the arena
     * @param aim the warship's aim point
     * @param bearingDegrees 0 is due west (the warship's starboard beam), positive swings toward {@code -Z}
     * @return the world cell of the raider's plate centre
     */
    public static BlockCell raiderPlate(ArenaSite site, WorldPoint aim, double bearingDegrees) {
        return plateOnBearing(site, aim, bearingDegrees, STANDOFF, RAIDER_SHIFT);
    }

    /**
     * Where a ship's plate goes to stand a distance off a point on a bearing.
     *
     * @param site the arena
     * @param aim the point it faces
     * @param bearingDegrees 0 is due west of the point, 180 due east; positive swings toward
     *     {@code -Z}
     * @param standoff metres from the point to the plate
     * @param shiftZ how far along {@code +Z} to move the plate off that line
     * @return the world cell of the plate centre
     */
    public static BlockCell plateOnBearing(ArenaSite site, WorldPoint aim, double bearingDegrees, double standoff,
            int shiftZ) {
        double radians = Math.toRadians(bearingDegrees);
        double dx = -Math.cos(radians) * (standoff + 1.0);
        double dz = -Math.sin(radians) * (standoff + 1.0);
        return new BlockCell((int) Math.floor(aim.x() + dx), site.padY() + 1,
                (int) Math.floor(aim.z() + dz) + shiftZ);
    }

    /**
     * Which way a ship laid on a bearing faces: toward the point it stands off.
     *
     * @param bearingDegrees 0, 90, 180 or 270, as {@link #plateOnBearing} takes them
     * @return {@code EAST} from due west, {@code SOUTH} from due north, and so on
     */
    public static dev.voidcraft.model.space.BlockFacing facingFrom(double bearingDegrees) {
        long quarter = Math.round(((bearingDegrees % 360.0) + 360.0) % 360.0 / 90.0) % 4;
        if (Math.abs(bearingDegrees / 90.0 - Math.rint(bearingDegrees / 90.0)) > 1.0e-9) {
            throw new IllegalArgumentException("a fixed mount faces a whole quarter; bearing " + bearingDegrees);
        }
        return switch ((int) quarter) {
            case 0 -> dev.voidcraft.model.space.BlockFacing.EAST;
            case 1 -> dev.voidcraft.model.space.BlockFacing.SOUTH;
            case 2 -> dev.voidcraft.model.space.BlockFacing.WEST;
            default -> dev.voidcraft.model.space.BlockFacing.NORTH;
        };
    }

    /**
     * The pad a corvette stands on, around its plate: its hull runs back from its bow mount, so the
     * pad reaches further behind the plate than ahead of it, whichever way it faces. It is wide
     * enough for the machinery either side of the cabin and the exhaust grid astern.
     *
     * @param plate the plate's centre cell
     * @param facing which way the corvette faces
     * @return the pad volume, one layer under the plate
     */
    public static BlockRegion corvettePad(BlockCell plate, dev.voidcraft.model.space.BlockFacing facing) {
        BlockCell a = Blueprint.turn(new BlockCell(-13, 0, -10), facing);
        BlockCell b = Blueprint.turn(new BlockCell(4, 0, 10), facing);
        return BlockRegion.between(
                new BlockCell(plate.x() + Math.min(a.x(), b.x()), plate.y() - 1, plate.z() + Math.min(a.z(), b.z())),
                new BlockCell(plate.x() + Math.max(a.x(), b.x()), plate.y() - 1, plate.z() + Math.max(a.z(), b.z())));
    }

    /**
     * Where a corvette's turret stands, in its unturned blueprint, so that once turned to face
     * {@code facing} it fires straight down the line to the aim point.
     *
     * @param frame the assembled corvette's frame
     * @param plateCentre its plate centre, ship-local
     * @param aim the point it is laid on
     * @param facing which way it faces
     * @return the turret's plate-relative height and its offset across the unturned hull
     */
    public static ScenarioHulls.RaiderLayout corvetteLayout(ShipFrame frame, BlockCell plateCentre, WorldPoint aim,
            dev.voidcraft.model.space.BlockFacing facing) {
        ModelPoint local = frame.toModel(aim);
        int dx = (int) Math.floor(local.x()) - plateCentre.x();
        int dy = (int) Math.floor(local.y()) - plateCentre.y();
        int dz = (int) Math.floor(local.z()) - plateCentre.z();
        int across = switch (facing) {
            case EAST -> dz;
            case SOUTH -> -dx;
            case WEST -> -dz;
            case NORTH -> dx;
            default -> throw new IllegalArgumentException("not horizontal: " + facing);
        };
        return new ScenarioHulls.RaiderLayout(dy, across);
    }

    /**
     * The pad a raider stands on, around its plate.
     *
     * @param plate the plate's centre cell
     * @return the pad volume, one layer under the plate
     */
    public static BlockRegion raiderPad(BlockCell plate) {
        return BlockRegion.between(new BlockCell(plate.x() - 15, plate.y() - 1, plate.z() - 18),
                new BlockCell(plate.x() + 3, plate.y() - 1, plate.z() + 15));
    }

    /**
     * The pad a gunboat stands on, around its plate: its hull runs back from its bow mount, so the
     * pad reaches further behind the plate than ahead of it.
     *
     * @param plate the plate's centre cell
     * @param facingWest whether the gunboat faces {@code -X} (a mirrored hull) rather than {@code +X}
     * @return the pad volume, one layer under the plate
     */
    public static BlockRegion gunboatPad(BlockCell plate, boolean facingWest) {
        int back = facingWest ? 12 : -12;
        int ahead = facingWest ? -4 : 4;
        return BlockRegion.between(new BlockCell(plate.x() + Math.min(back, ahead), plate.y() - 1, plate.z() - 7),
                new BlockCell(plate.x() + Math.max(back, ahead), plate.y() - 1, plate.z() + 7));
    }

    /**
     * Where a raider's launcher stands so it fires straight down the line to the warship's aim
     * point, measured through the raider's own frame once it exists.
     *
     * @param raiderFrame the assembled raider's frame
     * @param plateCentre the raider's plate centre, ship-local
     * @param aim the warship's aim point
     * @return the launcher's plate-relative height and z
     */
    public static ScenarioHulls.RaiderLayout raiderLayout(ShipFrame raiderFrame, BlockCell plateCentre,
            WorldPoint aim) {
        ModelPoint local = raiderFrame.toModel(aim);
        return new ScenarioHulls.RaiderLayout(
                (int) Math.floor(local.y()) - plateCentre.y(), (int) Math.floor(local.z()) - plateCentre.z());
    }

    /**
     * A camera point between some ships, offset to one side and raised, that stays within
     * {@link #OBSERVER_REACH} of each; pulled toward the ships until it does.
     *
     * @param anchors the ships' world anchors
     * @param sideZ how far along {@code -Z} to stand off the line between them
     * @param up how far to rise
     * @return the camera point
     */
    public static WorldPoint vantage(java.util.List<WorldPoint> anchors, double sideZ, double up) {
        double x = 0;
        double y = 0;
        double z = 0;
        for (WorldPoint anchor : anchors) {
            x += anchor.x();
            y += anchor.y();
            z += anchor.z();
        }
        WorldPoint centre = new WorldPoint(x / anchors.size(), y / anchors.size(), z / anchors.size());
        for (double scale = 1.0; scale > 0.0; scale -= 0.1) {
            WorldPoint eye = new WorldPoint(centre.x(), centre.y() + up * scale, centre.z() - sideZ * scale);
            boolean near = anchors.stream().allMatch(anchor -> CombatSteps.distance(anchor, eye) <= OBSERVER_REACH);
            if (near) {
                return eye;
            }
        }
        return centre;
    }

    /**
     * A camera shot of one ship, taken from the side another ship lies on: as close to the subject
     * as the load distance allows while every other ship stays within {@link #OBSERVER_REACH}, raised
     * and swung a little off the line so both the subject and what flies at it are in frame.
     *
     * @param subject the ship to film
     * @param others every other ship, which must stay loaded on the observer's client
     * @param toward the ship whose side of the subject the camera stands on
     * @return the eye point, or empty when no point satisfies the reach
     */
    public static java.util.Optional<WorldPoint> shot(WorldPoint subject, java.util.List<WorldPoint> others,
            WorldPoint toward) {
        double dx = toward.x() - subject.x();
        double dz = toward.z() - subject.z();
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 1.0) {
            return java.util.Optional.empty();
        }
        dx /= length;
        dz /= length;
        // Perpendicular, swung toward -Z-ish so the camera is not on the line of fire.
        double px = dz;
        double pz = -dx;
        // The closest point that keeps every ship loaded: two ships STANDOFF apart put the eye at
        // least STANDOFF - OBSERVER_REACH from the subject, so step out from there in small steps.
        for (double back = 40.0; back <= length; back += 2.0) {
            WorldPoint eye = new WorldPoint(subject.x() + dx * back + px * 14.0, subject.y() + 10.0,
                    subject.z() + dz * back + pz * 14.0);
            boolean reach = CombatSteps.distance(eye, subject) <= OBSERVER_REACH
                    && others.stream().allMatch(other -> CombatSteps.distance(eye, other) <= OBSERVER_REACH);
            if (reach) {
                return java.util.Optional.of(eye);
            }
        }
        return java.util.Optional.empty();
    }

    /**
     * The centre of some points.
     *
     * @param points the points
     * @return their centroid
     */
    public static WorldPoint centre(java.util.List<WorldPoint> points) {
        return vantage(points, 0.0, 0.0);
    }
}
