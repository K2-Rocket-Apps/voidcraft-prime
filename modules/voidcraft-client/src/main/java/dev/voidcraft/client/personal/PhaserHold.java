package dev.voidcraft.client.personal;

import dev.voidcraft.model.personal.PersonalWeaponFamily;

/**
 * Where a held phaser is and where the hands that hold it go (ADR-0149 Amendment 2): one placement of the weapon,
 * from which the arms, the drawn mesh and the emitter the beam leaves from are all derived, so they cannot disagree.
 *
 * <p>Two spaces, both pure arithmetic with no engine type:
 * <ul>
 * <li><b>Model space</b> (third person, every client's view of a player): the humanoid model's own pixels, +x to the
 * holder's left, +y down, -z forward, as {@code HumanoidModel} poses its parts. The weapon is placed from the look
 * (head yaw and pitch), and each arm is aimed at its grip by {@link #solveArm}, which is {@code ModelPart}'s own
 * rotation order (Z, then Y, then X) solved backwards. A rifle is held in a bladed stance (the torso turned
 * {@link #RIFLE_TWIST} radians), which is what lets two rigid twelve-pixel arms reach a pistol grip and a foregrip
 * eight pixels apart; the low ready is the same hold pitched down, so raising it to aim is one continuous motion.</li>
 * <li><b>View space</b> (first person): blocks from the eye, +x right, +y up, -z forward, before the camera's
 * rotation; the hand pass draws in it.</li>
 * </ul>
 *
 * <p>Mesh anchors are in the mesh's own pixels as {@code scripts/blender/build_phasers.py} models them (x right,
 * y up, barrel along -z).
 */
public final class PhaserHold {

    /** The rifle's bladed stance: how far the torso turns, left shoulder forward, radians. */
    public static final double RIFLE_TWIST = 0.5;

    /** Third-person scale: model pixels per mesh pixel. */
    public static final double RIFLE_SCALE_3P = 0.45;

    /** Third-person scale of the pistol. */
    public static final double PISTOL_SCALE_3P = 0.5;

    /** A hand grips anything this far down its arm from the shoulder pivot, in pixels (the hand's own box). */
    public static final double HAND_NEAR = 7.5;

    /** The far end of the hand's box. */
    public static final double HAND_FAR = 10.0;

    /** How far an arm may be stretched or shortened to reach a grip it cannot otherwise touch. */
    public static final double MIN_ARM_SCALE = 0.8;

    /** The longest stretch. */
    public static final double MAX_ARM_SCALE = 1.3;

    /** Where a first-person hand grips along its arm, pixels from the pivot. */
    public static final double VIEW_HAND = 8.5;

    private PhaserHold() {
    }

    /** A vector. */
    public record Vec(double x, double y, double z) {

        /** The origin. */
        public static final Vec ZERO = new Vec(0.0, 0.0, 0.0);

        public Vec plus(Vec other) {
            return new Vec(x + other.x, y + other.y, z + other.z);
        }

        public Vec minus(Vec other) {
            return new Vec(x - other.x, y - other.y, z - other.z);
        }

        public Vec times(double factor) {
            return new Vec(x * factor, y * factor, z * factor);
        }

        public double dot(Vec other) {
            return x * other.x + y * other.y + z * other.z;
        }

        public Vec cross(Vec other) {
            return new Vec(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x);
        }

        public double length() {
            return Math.sqrt(dot(this));
        }

        public Vec normalized() {
            double length = length();
            return length > 1e-12 ? times(1.0 / length) : new Vec(0.0, 0.0, -1.0);
        }

        /** @return this point's mirror image across the holder's centre plane (x negated), for a left hand */
        public Vec mirrored() {
            return new Vec(-x, y, z);
        }

        static Vec lerp(Vec a, Vec b, double t) {
            return a.plus(b.minus(a).times(t));
        }
    }

    /**
     * A rotation, row-major: {@code apply(v).x = xx * v.x + xy * v.y + xz * v.z}. Its columns are where the source
     * frame's axes land.
     */
    public record Rot(double xx, double xy, double xz, double yx, double yy, double yz, double zx, double zy,
            double zz) {

        /** No rotation. */
        public static final Rot IDENTITY = new Rot(1, 0, 0, 0, 1, 0, 0, 0, 1);

        /** The mesh's axes in model space: mesh right is the holder's right (model -x), mesh up is model -y. */
        public static final Rot MESH_TO_MODEL = new Rot(-1, 0, 0, 0, -1, 0, 0, 0, 1);

        public static Rot aboutX(double radians) {
            double c = Math.cos(radians);
            double s = Math.sin(radians);
            return new Rot(1, 0, 0, 0, c, -s, 0, s, c);
        }

        public static Rot aboutY(double radians) {
            double c = Math.cos(radians);
            double s = Math.sin(radians);
            return new Rot(c, 0, s, 0, 1, 0, -s, 0, c);
        }

        public static Rot aboutZ(double radians) {
            double c = Math.cos(radians);
            double s = Math.sin(radians);
            return new Rot(c, -s, 0, s, c, 0, 0, 0, 1);
        }

        /** The rotation whose columns are the three axes given. */
        public static Rot columns(Vec x, Vec y, Vec z) {
            return new Rot(x.x(), y.x(), z.x(), x.y(), y.y(), z.y(), x.z(), y.z(), z.z());
        }

        public Vec apply(Vec v) {
            return new Vec(xx * v.x() + xy * v.y() + xz * v.z(), yx * v.x() + yy * v.y() + yz * v.z(),
                    zx * v.x() + zy * v.y() + zz * v.z());
        }

        /** {@code this} after {@code other}: {@code times(o).apply(v) == apply(o.apply(v))}. */
        public Rot times(Rot o) {
            return new Rot(
                    xx * o.xx + xy * o.yx + xz * o.zx,
                    xx * o.xy + xy * o.yy + xz * o.zy,
                    xx * o.xz + xy * o.yz + xz * o.zz,
                    yx * o.xx + yy * o.yx + yz * o.zx,
                    yx * o.xy + yy * o.yy + yz * o.zy,
                    yx * o.xz + yy * o.yz + yz * o.zz,
                    zx * o.xx + zy * o.yx + zz * o.zx,
                    zx * o.xy + zy * o.yy + zz * o.zy,
                    zx * o.xz + zy * o.yz + zz * o.zz);
        }

        /**
         * This rotation seen in a mirror across the x = 0 plane ({@code S R S}, S = diag(-1, 1, 1)): still a
         * rotation, so a left-handed hold is drawn with no negative scale, which would turn faces inside out and
         * break the lighting.
         *
         * @return the mirrored rotation
         */
        public Rot mirrored() {
            return new Rot(xx, -xy, -xz, -yx, yy, yz, -zx, zy, zz);
        }

        public double determinant() {
            return xx * (yy * zz - yz * zy) - xy * (yx * zz - yz * zx) + xz * (yx * zy - yy * zx);
        }
    }

    /**
     * Where the hands and the emitter are on a weapon's mesh, in mesh pixels.
     *
     * @param grip where the firing hand closes on the pistol grip
     * @param support where the other hand holds it: a rifle's foregrip; a pistol's grip from below and beside
     * @param muzzle the emitter lens the beam leaves from
     * @param sight what the eye lines up when aiming: the rifle's scope eyepiece, the pistol's rear sight
     */
    public record Anchors(Vec grip, Vec support, Vec muzzle, Vec sight) {
    }

    private static final Anchors PISTOL = new Anchors(new Vec(8.0, 5.2, 11.6), new Vec(6.4, 3.6, 12.0),
            new Vec(8.0, 8.7, -0.35), new Vec(8.0, 11.0, 12.6));

    private static final Anchors RIFLE = new Anchors(new Vec(8.0, 4.4, 13.9), new Vec(8.0, 4.9, -1.5),
            new Vec(8.0, 9.07, -9.55), new Vec(8.0, 12.1, 12.34));

    /**
     * The anchors of a weapon family's mesh.
     *
     * @param family pistol or rifle
     * @return its anchors
     */
    public static Anchors anchors(PersonalWeaponFamily family) {
        return family == PersonalWeaponFamily.RIFLE ? RIFLE : PISTOL;
    }

    /**
     * One arm aimed at a point, in {@code ModelPart} terms.
     *
     * @param pivot the shoulder pivot, model pixels
     * @param xRot the part's x rotation, radians
     * @param yRot the part's y rotation, radians
     * @param yScale how far the arm is stretched along itself; 1 when the grip falls in the hand
     */
    public record Arm(Vec pivot, double xRot, double yRot, double yScale) {

        /** Where the arm's centre line is at a distance down it, model pixels, for checking a solution. */
        public Vec pointAlong(double centreX, double down) {
            Vec local = new Vec(centreX, down * yScale, 0.0);
            return pivot.plus(Rot.aboutY(yRot).times(Rot.aboutX(xRot)).apply(local));
        }
    }

    /**
     * Aims an arm at a target the way {@code ModelPart} rotates it (z, then y, then x, with z left at zero).
     *
     * @param pivot the shoulder pivot
     * @param target what the hand must hold
     * @param centreX the arm box's centre line offset from its pivot, pixels (the right arm's is negative)
     * @return the solution; the target lies on the arm's centre line, inside the hand unless the stretch was capped
     */
    public static Arm solveArm(Vec pivot, Vec target, double centreX) {
        Vec v = target.minus(pivot);
        double along = Math.sqrt(Math.max(v.dot(v) - centreX * centreX, 1e-6));
        double xRot = -Math.acos(clamp(v.y() / along, -1.0, 1.0));
        double reach = along * Math.sin(xRot);
        double yRot = Math.atan2(reach, centreX) - Math.atan2(v.z(), v.x());
        double scale = along < HAND_NEAR ? along / HAND_NEAR : along > HAND_FAR ? along / HAND_FAR : 1.0;
        return new Arm(pivot, xRot, wrap(yRot), clamp(scale, MIN_ARM_SCALE, MAX_ARM_SCALE));
    }

    /**
     * A third-person hold.
     *
     * @param bodyYaw the torso's turn, radians (the body part's y rotation)
     * @param weaponGrip where the mesh's grip anchor sits, model pixels
     * @param rotation mesh axes to model axes
     * @param scale model pixels per mesh pixel
     * @param anchors the mesh's anchors
     * @param right the firing arm
     * @param left the support arm
     * @param leftWeight 0 to leave the support arm as the game posed it, 1 to put it on the weapon
     */
    public record ThirdPerson(double bodyYaw, Vec weaponGrip, Rot rotation, double scale, Anchors anchors, Arm right,
            Arm left, double leftWeight) {

        /**
         * A mesh point in model space.
         *
         * @param mesh mesh pixels
         * @return model pixels
         */
        public Vec model(Vec mesh) {
            return weaponGrip.plus(rotation.apply(mesh.minus(anchors.grip())).times(scale));
        }

        /** @return the emitter, model pixels */
        public Vec muzzle() {
            return model(anchors.muzzle());
        }
    }

    /**
     * The third-person hold for a right-handed holder; a left-handed one is its mirror image ({@code x -> -x}).
     *
     * @param family pistol or rifle
     * @param p the motion
     * @param headYaw the head's yaw relative to the body, radians, as {@code HumanoidModel} sets {@code head.yRot}
     * @param headPitch the head's pitch, radians, positive down, as {@code head.xRot}
     * @param shoulderY the arms' pivot height, model pixels (2 standing; lower when crouched)
     * @param slim whether the arms are the three-pixel slim ones
     * @return the hold
     */
    public static ThirdPerson thirdPerson(PersonalWeaponFamily family, WeaponMotion.Pose p, double headYaw,
            double headPitch, double shoulderY, boolean slim) {
        boolean rifle = family == PersonalWeaponFamily.RIFLE;
        Anchors anchors = anchors(family);
        double aim = PersonalWeaponPose.smooth(clamp01(p.aim()));
        double engaged = clamp01(p.brace());
        double down = 1.0 - clamp01(p.raise());
        double kick = p.kick() * (rifle ? 1.0 : 0.8);
        double reload = p.reload();
        double sprint = clamp01(p.sprint()) * (1.0 - engaged);
        double pitchLimit = Math.toRadians(80.0);
        double look = clamp(headPitch, -pitchLimit, pitchLimit);
        Vec shoulders = new Vec(0.0, shoulderY, 0.0);
        // In time with the legs: the shoulders turn against them, and the weapon settles as each foot lands.
        double stride = p.walk() * (1.0 - 0.75 * engaged) * (1.0 + 0.6 * sprint);
        double swing = Math.sin(p.phase()) * stride;
        double step = -Math.cos(2.0 * p.phase() - 0.4) * stride;
        // Steps move a braced weapon a little. They never turn it off the look.
        double loose = 1.0 - engaged;
        double breath = p.life() * Math.sin(0.078 * p.time()) * (1.0 - 0.8 * aim);

        double twist;
        double yaw;
        double pitch;
        Vec grip;
        double carry = carry(WeaponMotion.Feel.of(family), p);
        double carrySprint = rifle ? sprint : 0.0;
        if (rifle) {
            // The low ready is the aimed hold pitched down about the shoulders: aiming raises it in one motion.
            // On the move it swings into a carry, muzzle to the holder's left, and at a sprint up across the chest
            // (port arms); the grip comes in toward the body.
            // Carrying, the holder squares up: the bladed stance relaxes as the muzzle swings left.
            twist = clamp(RIFLE_TWIST * (1.0 - 0.6 * carry) + 0.8 * headYaw, -0.4, 1.3) + 0.06 * swing;
            yaw = headYaw;
            pitch = lerp(0.5 - 0.15 * carry + 0.25 * look, look, engaged);
            grip = new Vec(-0.5 + 1.2 * carry, -2.0 + 2.6 * carrySprint, -4.0 + 0.6 * carry);
        } else {
            // A pistol: one hand at a low ready, both hands up the look line to aim. Running, the arm pumps.
            // It keeps to the look: the body swings half round on every sidestep, and would take it along.
            twist = headYaw * (0.4 + 0.2 * engaged) + 0.05 * swing;
            yaw = headYaw * (0.85 + 0.15 * engaged);
            pitch = lerp(0.85 + 0.3 * sprint + 0.25 * look + 0.04 * swing * (1.0 + 1.3 * sprint), look, engaged);
            grip = new Vec(lerp(-2.5, -1.0, aim), -1.0, -8.5);
        }
        twist += 0.05 * kick;
        pitch += 0.9 * down + 0.45 * reload - 0.15 * p.climb() + 0.012 * breath;
        Rot look3 = Rot.aboutY(yaw).times(Rot.aboutX(pitch)).times(Rot.aboutZ(-0.5 * reload));
        Vec gripModel = shoulders.plus(look3.apply(grip.plus(new Vec(0.0, 0.0, 0.9 * kick))))
                .plus(new Vec(0.3 * swing, -0.28 * step - 0.9 * p.lift() - 0.06 * breath, 0.0));
        // What trails the look turns the weapon about its grip, so the hands stay where the arms can hold it.
        double trailYaw = Math.toRadians(1.5 * p.pan() + 1.4 * swing * loose + 1.2 * p.twist());
        double trailPitch = Math.toRadians(1.3 * p.tilt() + 0.8 * step * loose + 4.0 * p.lift());
        double cant = Math.toRadians(-p.pan() - 3.0 * p.lean() + 2.5 * p.twist() + 14.0 * p.trip()
                - 1.2 * swing * loose);
        // The carry turns the weapon about its grip: the muzzle to the left, canted at a sprint.
        // At a sprint only the muzzle tips up (port arms), about the grip, which stays low at the waist.
        Rot carried = Rot.aboutY(yaw).times(Rot.aboutY(-CARRY_YAW * carry - trailYaw))
                .times(Rot.aboutX(pitch - 0.6 * carrySprint - trailPitch))
                .times(Rot.aboutZ(-0.5 * reload + 0.35 * carrySprint + cant));
        Rot rotation = carried.times(Rot.MESH_TO_MODEL);
        double scale = rifle ? RIFLE_SCALE_3P : PISTOL_SCALE_3P;

        Rot torso = Rot.aboutY(twist);
        Vec rightShoulder = shoulders.plus(torso.apply(new Vec(-5.0, 0.0, 0.0)));
        Vec leftShoulder = shoulders.plus(torso.apply(new Vec(5.0, 0.0, 0.0)));
        double centre = slim ? 0.5 : 1.0;
        ThirdPerson partial = new ThirdPerson(twist, gripModel, rotation, scale, anchors, null, null, 0.0);
        Arm right = solveArm(rightShoulder, gripModel, -centre);
        Vec supportTarget = partial.model(anchors.support());
        Arm left = solveArm(leftShoulder, supportTarget, centre);
        double leftWeight = rifle ? 1.0 - 0.8 * reload
                : clamp01(p.cup()) * (1.0 - clamp01(reload));
        return new ThirdPerson(twist, gripModel, rotation, scale, anchors, right, left, leftWeight);
    }

    /** How far the rifle's muzzle swings to the holder's left in the full carry, radians. */
    public static final double CARRY_YAW = 0.85;

    /**
     * How far into the moving carry a rifle is: 0 standing, aimed or shooting, rising with the walk to most of it, 1
     * at a sprint. Nothing else is carried.
     *
     * @param feel the weapon
     * @param p the motion
     * @return 0..1
     */
    public static double carry(WeaponMotion.Feel feel, WeaponMotion.Pose p) {
        return feel == WeaponMotion.Feel.RIFLE ? (1.0 - clamp01(p.brace())) * clamp01(p.carry()) : 0.0;
    }

    /**
     * An arm in first person: its part is drawn with its own pivot at {@code pivot} and turned by
     * {@code rotation}, both in view space.
     *
     * @param pivot the part's pivot, view blocks
     * @param rotation part axes to view axes
     */
    public record ViewArm(Vec pivot, Rot rotation) {

        /** @return where the hand grips, view blocks */
        public Vec hand(double centreX) {
            return pivot.plus(rotation.apply(new Vec(centreX / 16.0, VIEW_HAND / 16.0, 0.0)));
        }
    }

    /**
     * A first-person hold.
     *
     * @param weaponGrip where the mesh's grip anchor sits, view blocks
     * @param rotation mesh axes to view axes
     * @param scale view blocks per mesh pixel
     * @param anchors the mesh's anchors
     * @param right the firing arm
     * @param left the support arm, or null when it is not on the weapon
     * @param scoped 0 to 1: how far the rifle's scope has come to the eye (the weapon is not drawn at 1)
     */
    public record FirstPerson(Vec weaponGrip, Rot rotation, double scale, Anchors anchors, ViewArm right,
            ViewArm left, double scoped) {

        /**
         * A mesh point in view space.
         *
         * @param mesh mesh pixels
         * @return view blocks
         */
        public Vec view(Vec mesh) {
            return weaponGrip.plus(rotation.apply(mesh.minus(anchors.grip())).times(scale));
        }

        /** @return the emitter, view blocks */
        public Vec muzzle() {
            return view(anchors.muzzle());
        }
    }

    /** First-person scale of the rifle, view blocks per mesh pixel. */
    public static final double RIFLE_SCALE_1P = 0.64 / 16.0;

    /** First-person scale of the pistol. */
    public static final double PISTOL_SCALE_1P = 0.6 / 16.0;

    /** Where the rifle's scope eyepiece comes to when aimed, view blocks. */
    public static final Vec RIFLE_EYEPIECE = new Vec(0.0, -0.004, -0.16);

    /** Where the pistol's rear sight comes to when aimed: just under the crosshair. */
    public static final Vec PISTOL_SIGHT = new Vec(0.0, -0.012, -0.74);

    /** Aim past which the rifle is looked through rather than at. */
    public static final double SCOPE_FROM = 0.82;

    /**
     * The first-person hold, right-handed; a left-handed holder's is its mirror image.
     *
     * @param family pistol or rifle
     * @param p the motion
     * @param slim whether the arms are slim
     * @return the hold
     */
    public static FirstPerson firstPerson(PersonalWeaponFamily family, WeaponMotion.Pose p, boolean slim) {
        boolean rifle = family == PersonalWeaponFamily.RIFLE;
        Anchors anchors = anchors(family);
        double scale = rifle ? RIFLE_SCALE_1P : PISTOL_SCALE_1P;
        double aim = PersonalWeaponPose.smooth(clamp01(p.aim()));
        PersonalWeaponPose.Offset motion = PersonalWeaponPose.firstPerson(WeaponMotion.Feel.of(family), p);

        Vec hip = rifle ? new Vec(0.28, -0.37, -0.60) : new Vec(0.25, -0.30, -0.66);
        Rot hipTurn = Rot.aboutY(Math.toRadians(rifle ? 4.0 : 5.0)).times(Rot.aboutX(Math.toRadians(1.5)));
        Vec sightTarget = rifle ? RIFLE_EYEPIECE : PISTOL_SIGHT;
        Vec aimed = sightTarget.minus(anchors.sight().minus(anchors.grip()).times(scale));
        Vec grip = Vec.lerp(hip, aimed, aim).plus(new Vec(motion.x(), motion.y(), motion.z()));
        Rot turn = (aim < 1.0 ? slerpSmall(hipTurn, aim) : Rot.IDENTITY)
                .times(Rot.aboutY(Math.toRadians(motion.yaw())))
                .times(Rot.aboutX(Math.toRadians(motion.pitch())))
                .times(Rot.aboutZ(Math.toRadians(motion.roll())));

        FirstPerson weapon = new FirstPerson(grip, turn, scale, anchors, null, null, 0.0);
        double centre = slim ? 0.5 : 1.0;
        Vec gripView = weapon.view(anchors.grip());
        ViewArm right = viewArm(gripView, new Vec(0.62, -1.15, 0.10), -centre);
        ViewArm left = null;
        if (rifle) {
            left = viewArm(weapon.view(anchors.support()), new Vec(-0.30, -1.05, -0.25), centre);
        } else if (p.cup() > 0.0) {
            // From below the screen, so the hand arrives rather than appears.
            Vec hand = Vec.lerp(new Vec(-0.34, -0.62, -0.45), weapon.view(anchors.support()), clamp01(p.cup()));
            left = viewArm(hand, new Vec(-0.62, -1.50 + 0.35 * clamp01(p.cup()), 0.05), centre);
        }
        double scoped = scoped(family, p.aim());
        return new FirstPerson(grip, turn, scale, anchors, right, left, scoped);
    }

    /**
     * How far a weapon's scope is at the eye: 0 until the rifle is nearly up, 1 when it is looked through.
     *
     * @param family pistol or rifle (a pistol has none)
     * @param aim the raw aim blend, 0..1
     * @return 0..1
     */
    public static double scoped(PersonalWeaponFamily family, double aim) {
        if (family != PersonalWeaponFamily.RIFLE) {
            return 0.0;
        }
        double smoothed = PersonalWeaponPose.smooth(clamp01(aim));
        return clamp01((smoothed - SCOPE_FROM) / (1.0 - SCOPE_FROM));
    }

    /**
     * An arm whose hand closes on {@code hand}, coming from {@code shoulder}: its back of the hand up.
     *
     * @param hand where it grips, view blocks
     * @param shoulder where the arm comes from, view blocks (off the bottom of the screen)
     * @param centreX the arm box's centre line offset, pixels
     * @return the arm
     */
    static ViewArm viewArm(Vec hand, Vec shoulder, double centreX) {
        Vec down = hand.minus(shoulder).normalized();
        Vec up = new Vec(0.0, 1.0, 0.0);
        Vec upPerp = up.minus(down.times(up.dot(down))).normalized();
        Vec zAxis = upPerp.times(-1.0);
        Vec xAxis = down.cross(zAxis);
        Rot rotation = Rot.columns(xAxis, down, zAxis);
        Vec pivot = hand.minus(rotation.apply(new Vec(centreX / 16.0, VIEW_HAND / 16.0, 0.0)));
        return new ViewArm(pivot, rotation);
    }

    /** A weight-bearing AX-07 hold. Both arms and emitter use the same rigid transform. */
    public static FirstPerson axFirst(WeaponMotion.Pose p, boolean slim) {
        PersonalWeaponPose.Offset motion = PersonalWeaponPose.firstPerson(WeaponMotion.Feel.HEAVY, p);
        double aim = PersonalWeaponPose.smooth(clamp01(p.aim()));
        Vec grip = Vec.lerp(new Vec(.28, -.37, -.60), new Vec(.002, -.341, -.53), aim)
                .plus(new Vec(motion.x(), motion.y(), motion.z()));
        Rot turn = Rot.aboutY(Math.toRadians(4 * (1 - aim) + motion.yaw()))
                .times(Rot.aboutX(Math.toRadians(1.5 * (1 - aim) + motion.pitch())))
                .times(Rot.aboutZ(Math.toRadians(motion.roll())));
        double centre = slim ? .5 : 1;
        FirstPerson weapon = new FirstPerson(grip, turn, RIFLE_SCALE_1P, RIFLE, null, null, 0);
        ViewArm right = viewArm(grip, new Vec(.62, -1.15, .1), -centre);
        ViewArm left = viewArm(weapon.view(RIFLE.support()), new Vec(-.30, -1.05, -.25), centre);
        return new FirstPerson(grip, turn, RIFLE_SCALE_1P, RIFLE, right, left, 0);
    }

    /** Keep the support hand registered while the muzzle swings and the shoulder absorbs recoil. */
    public static ThirdPerson axThird(WeaponMotion.Pose motion, double yaw, double look, double y, boolean slim) {
        PersonalWeaponPose.Offset p = PersonalWeaponPose.firstPerson(WeaponMotion.Feel.HEAVY, motion);
        double swing = Math.sin(motion.phase()) * motion.walk();
        double ready = clamp01(motion.brace());
        double twist = clamp(.48 + .78 * yaw - .18 * motion.sprint(), -.42, 1.35)
                + .05 * swing * (1 - .75 * ready) + .05 * motion.kick();
        double pitch = clamp(look, -1.36, 1.36) + .20 * (1 - ready) - Math.toRadians(p.pitch());
        Vec shoulders = new Vec(0, y, 0);
        Rot alignment = Rot.aboutY(yaw).times(Rot.aboutX(pitch));
        Rot rotation = alignment.times(Rot.aboutY(-Math.toRadians(p.yaw())))
                .times(Rot.aboutZ(Math.toRadians(p.roll()))).times(Rot.MESH_TO_MODEL);
        Vec grip = shoulders.plus(alignment.apply(new Vec(-.55 - p.x() * 9, -1.65 - p.y() * 11,
                -3.4 + 10 * p.z())));
        Rot torso = Rot.aboutY(twist);
        double centre = slim ? .5 : 1;
        double scale = .70;
        // The support socket moves with the long chassis. Bring the assembly back inside
        // the reach of a rigid player arm when looking steeply across the shoulder.
        Vec pivot = shoulders.plus(torso.apply(new Vec(5, 0, 0)));
        Vec support = grip.plus(rotation.apply(RIFLE.support().minus(RIFLE.grip())).times(scale));
        Vec reach = support.minus(pivot);
        double max = HAND_FAR * MAX_ARM_SCALE;
        double length = Math.sqrt(reach.dot(reach));
        if (length > max) {
            grip = grip.plus(reach.times(max / length - 1));
        }
        ThirdPerson partial = new ThirdPerson(twist, grip, rotation, scale, RIFLE, null, null, 0);
        Arm right = solveArm(shoulders.plus(torso.apply(new Vec(-5, 0, 0))), grip, -centre);
        Arm left = solveArm(pivot, partial.model(RIFLE.support()), centre);
        return new ThirdPerson(twist, grip, rotation, scale, RIFLE, right, left, 1);
    }

    /**
     * A small rotation scaled toward none: fine for the few degrees a hip hold turns, where the axis-angle
     * interpolation of a general rotation is not needed.
     */
    private static Rot slerpSmall(Rot rotation, double aim) {
        double yaw = Math.atan2(rotation.xz(), rotation.zz());
        double pitch = Math.asin(clamp(-rotation.yz(), -1.0, 1.0));
        return Rot.aboutY(yaw * (1.0 - aim)).times(Rot.aboutX(pitch * (1.0 - aim)));
    }

    private static double wrap(double radians) {
        double wrapped = radians % (2.0 * Math.PI);
        if (wrapped > Math.PI) {
            wrapped -= 2.0 * Math.PI;
        } else if (wrapped < -Math.PI) {
            wrapped += 2.0 * Math.PI;
        }
        return wrapped;
    }

    static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    static double clamp(double value, double low, double high) {
        return Double.isFinite(value) ? Math.max(low, Math.min(high, value)) : low;
    }

    static double clamp01(double value) {
        return clamp(value, 0.0, 1.0);
    }
}
