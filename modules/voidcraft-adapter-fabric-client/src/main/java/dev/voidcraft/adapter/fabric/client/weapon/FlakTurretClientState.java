package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The client's picture of every flak turret it has been told about (Issue #716), keyed by the mount's
 * shipyard cell ({@code BlockPos.asLong}).
 *
 * <p><b>Advanced once per client tick, read any number of times.</b> {@link #advance} is the only thing
 * that moves a servo or the clock; {@link #pose} is a pure read with a partial tick, so the player's
 * view and a viewscreen's nested pass of the same frame draw the same turret once each and neither moves
 * it. Directions are ship-local, and Valkyrien Skies draws a ship's block entities in the ship's own
 * frame, so a turret stays laid on its target however the hull moves or rotates. Bounded by
 * {@link #MAX_TRACKS}; a turret unheard of for {@link #FORGET_TICKS} is dropped and scans idle.
 */
public final class FlakTurretClientState {

    /** The most turrets remembered. */
    public static final int MAX_TRACKS = 256;

    /** How long an unheard-of turret is remembered, client ticks. */
    public static final int FORGET_TICKS = 400;

    private static final long NEVER = Long.MIN_VALUE / 4;

    /** The barrels of the class with the most: a shot can arrive before the turret's block, and its class, is seen. */
    private static final int MOST_BARRELS = Arrays.stream(ComponentGrade.values())
            .mapToInt(grade -> FlakTurretMotion.spec(grade).barrels()).max().orElseThrow();

    /** What the level holds at a cell: a flak mount's facing and class, or null. */
    public interface MountLookup {
        /**
         * @param pos the cell
         * @return the mount there, or null when there is none
         */
        Mount at(long pos);
    }

    /**
     * @param facing the block's facing, 3D data value
     * @param grade its class
     */
    public record Mount(int facing, ComponentGrade grade) {
    }

    /**
     * Everything the renderer draws for one turret this frame.
     *
     * @param yaw degrees about the facing
     * @param elevation degrees up from the mounting plane
     * @param recoil per barrel, sixteenths of a block
     * @param heat per barrel, 0 to 1
     * @param housingKick sixteenths of a block
     * @param charge 0 to 1
     * @param tracking whether it is laid on a target
     * @param sinceShot per barrel, ticks since its last shot with the partial tick, negative for never
     */
    public record Pose(double yaw, double elevation, double[] recoil, double[] heat, double housingKick,
            double charge, boolean tracking, double[] sinceShot) {
    }

    private static final class Track {
        final FlakTurretMotion.Servo servo = new FlakTurretMotion.Servo();
        ComponentGrade grade;
        double aimX;
        double aimY;
        double aimZ;
        boolean tracking;
        double charge;
        long statusTick = NEVER;
        final long[] shotTick = new long[MOST_BARRELS];
        int next;
        long heardAt;
        double[] snap;

        Track() {
            Arrays.fill(shotTick, NEVER);
        }
    }

    /**
     * One tracked turret as the soundscape hears it.
     *
     * @param pos its block position, as the level stores it
     * @param grade its class
     * @param degreesPerTick how far its drawn mount turned this tick
     * @param fastestDegreesPerTick the fastest its class traverses
     * @param charge its capacitor charge as the server last reported it, in {@code [0, 1]}
     * @param tracking whether the server reports it following a target; an idle mount's scan is decoration
     */
    public record Turret(long pos, ComponentGrade grade, double degreesPerTick, double fastestDegreesPerTick,
            double charge, boolean tracking) {
    }

    private static final Map<Long, Track> TRACKS = new LinkedHashMap<>();
    private static long clientTick;

    private FlakTurretClientState() {
    }

    /** A turret's lay from the server. */
    public static void status(long pos, double aimX, double aimY, double aimZ, boolean tracking, int charge) {
        Track track = track(pos);
        if (track == null) {
            return;
        }
        track.aimX = aimX;
        track.aimY = aimY;
        track.aimZ = aimZ;
        track.tracking = tracking && Double.isFinite(aimX + aimY + aimZ);
        track.charge = Math.max(0, Math.min(255, charge)) / 255.0;
        track.statusTick = clientTick;
        track.heardAt = clientTick;
    }

    /** A shell the server fired: its barrel recoils from now and the turret is put on its heading. */
    public static void shot(long pos, int barrageIndex, double headingX, double headingY, double headingZ,
            ComponentGrade grade) {
        Track track = track(pos);
        if (track == null) {
            return;
        }
        FlakTurretMotion.Spec spec = FlakTurretMotion.spec(grade);
        int barrel = FlakTurretMotion.barrelFor(barrageIndex, track.next, spec);
        track.shotTick[barrel] = clientTick;
        if (barrageIndex < 0) {
            track.next = (barrel + 1) % spec.barrels();
        }
        if (Double.isFinite(headingX + headingY + headingZ)) {
            track.snap = new double[] {headingX, headingY, headingZ};
        }
        track.heardAt = clientTick;
    }

    /**
     * One client tick: the clock, then every servo one step toward its lay or its idle scan.
     *
     * @param lookup what the level holds at a cell
     * @param reducedMotion whether the idle scan holds still
     */
    public static void advance(MountLookup lookup, boolean reducedMotion) {
        clientTick++;
        Iterator<Map.Entry<Long, Track>> entries = TRACKS.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<Long, Track> entry = entries.next();
            Track track = entry.getValue();
            Mount mount = lookup == null ? null : lookup.at(entry.getKey());
            if (clientTick - track.heardAt > FORGET_TICKS || mount == null) {
                entries.remove();
                continue;
            }
            FlakTurretMotion.Spec spec = FlakTurretMotion.spec(mount.grade());
            track.grade = mount.grade();
            if (track.snap != null) {
                double[] local = FlakTurretMotion.toTurretFrame(mount.facing(), track.snap[0], track.snap[1],
                        track.snap[2]);
                double[] angles = FlakTurretMotion.aim(local[0], local[1], local[2], spec);
                track.servo.snap(angles[0], angles[1]);
                track.snap = null;
                continue;
            }
            double[] target = target(entry.getKey(), track, mount, spec, reducedMotion, clientTick);
            track.servo.step(target[0], target[1], spec);
        }
    }

    /**
     * Visits every tracked turret whose mount the last {@link #advance} found, with how it moved in that step.
     *
     * @param visitor told each turret
     */
    public static void forEachTurret(java.util.function.Consumer<Turret> visitor) {
        for (Map.Entry<Long, Track> entry : TRACKS.entrySet()) {
            Track track = entry.getValue();
            if (track.grade == null) {
                continue;
            }
            visitor.accept(new Turret(entry.getKey(), track.grade,
                    track.servo.placed() ? track.servo.lastStepDegrees() : 0.0,
                    FlakTurretMotion.spec(track.grade).traverseDegreesPerTick(), track.charge,
                    track.tracking && clientTick - track.statusTick <= FlakTurretMotion.TRACK_STALE_TICKS));
        }
    }

    /**
     * What to draw for one turret this frame; a pure read.
     *
     * @param pos the cell
     * @param mount the block there
     * @param partialTick the frame's partial tick
     * @param reducedMotion whether the idle scan and glow pulse hold still
     * @return the pose
     */
    public static Pose pose(long pos, Mount mount, double partialTick, boolean reducedMotion) {
        FlakTurretMotion.Spec spec = FlakTurretMotion.spec(mount.grade());
        double time = clientTick + partialTick;
        Track track = TRACKS.get(pos);
        double[] recoil = new double[spec.barrels()];
        double[] heat = new double[spec.barrels()];
        double[] since = new double[spec.barrels()];
        Arrays.fill(since, -1.0);
        if (track == null || !track.servo.placed()) {
            return new Pose(FlakTurretMotion.idleYaw(time, pos, spec, reducedMotion),
                    FlakTurretMotion.idleElevation(time, pos, spec, reducedMotion), recoil, heat, 0.0,
                    FlakTurretMotion.chargeGlow(0.0, time, true), false, since);
        }
        double kick = 0.0;
        for (int barrel = 0; barrel < spec.barrels(); barrel++) {
            since[barrel] = track.shotTick[barrel] <= NEVER ? -1.0 : clientTick - track.shotTick[barrel] + partialTick;
            recoil[barrel] = FlakTurretMotion.recoil(since[barrel], spec);
            heat[barrel] = FlakTurretMotion.heat(since[barrel]);
            kick = Math.max(kick, FlakTurretMotion.housingKick(since[barrel], spec));
        }
        return new Pose(track.servo.yaw(partialTick), track.servo.elevation(partialTick), recoil, heat, kick,
                FlakTurretMotion.chargeGlow(track.charge, time, reducedMotion), isTracking(track), since);
    }

    /** Forgets everything: a new connection. */
    public static void reset() {
        TRACKS.clear();
        clientTick = 0L;
    }

    /** @return how many turrets are remembered */
    public static int size() {
        return TRACKS.size();
    }

    private static boolean isTracking(Track track) {
        return track.tracking && clientTick - track.statusTick <= FlakTurretMotion.TRACK_STALE_TICKS;
    }

    private static double[] target(long pos, Track track, Mount mount, FlakTurretMotion.Spec spec,
            boolean reducedMotion, long time) {
        if (isTracking(track)) {
            double[] local = FlakTurretMotion.toTurretFrame(mount.facing(), track.aimX, track.aimY, track.aimZ);
            return FlakTurretMotion.aim(local[0], local[1], local[2], spec);
        }
        return new double[] {FlakTurretMotion.idleYaw(time, pos, spec, reducedMotion),
            FlakTurretMotion.idleElevation(time, pos, spec, reducedMotion)};
    }

    private static Track track(long pos) {
        Track track = TRACKS.get(pos);
        if (track != null) {
            return track;
        }
        if (TRACKS.size() >= MAX_TRACKS) {
            return null;
        }
        track = new Track();
        track.heardAt = clientTick;
        TRACKS.put(pos, track);
        return track;
    }
}
