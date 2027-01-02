package dev.voidcraft.adapter.fabric.client.propulsion;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionRegistrations;
import dev.voidcraft.adapter.fabric.propulsion.SwivelEngineBlock;
import dev.voidcraft.adapter.fabric.propulsion.SwivelEngineBlockEntity;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterBlock;
import dev.voidcraft.client.propulsion.SwivelNozzleMotion;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Draws a swivel engine's nozzle (ADR-0197): a turntable on the block's face, a yoke that turns on it, and a bell that
 * tilts in the yoke, worked by two rams, with petals that open as it burns and a throat that glows and cools. Where it
 * points is {@link SwivelNozzleMotion}'s, which the fire starts from too, so the flame always leaves the bell.
 */
final class SwivelEngineRenderer implements BlockEntityRenderer<SwivelEngineBlockEntity> {

    /** How far the ball the nozzle turns on stands out of the block's centre, metres. */
    static final double PIVOT = 1.2;
    /** How far the mouth is from the ball, metres. */
    static final double MOUTH = 1.62;

    private static final ResourceLocation SHEET = new ResourceLocation("voidcraft",
            "textures/entity/swivel_engine.png");
    private static final double FINE_METRES = 40.0;
    private static final int VIEW_BLOCKS = 256;
    private static final int PETALS = 12;
    private static final int GLOW_RGB = 0x5FE3FF;

    private static final SwivelNozzleMotion MOTION = new SwivelNozzleMotion();

    /** The four parts of the sheet. */
    private enum Skin {
        PLATE(0.0f, 0.0f), GUNMETAL(0.5f, 0.0f), STEEL(0.0f, 0.5f), PLAIN(0.5f, 0.5f);

        private final float u;
        private final float v;

        Skin(float u, float v) {
            this.u = u;
            this.v = v;
        }
    }

    static void registerAll() {
        BlockEntityRendererRegistry.register(SwivelEngineBlockEntity.type(), context -> new SwivelEngineRenderer());
        BuiltinItemRendererRegistry.INSTANCE.register(PropulsionRegistrations.SWIVEL_ENGINE_BLOCK,
                (stack, mode, poses, buffers, light, overlay) -> {
                    Minecraft.getInstance().getBlockRenderer().renderSingleBlock(
                            PropulsionRegistrations.SWIVEL_ENGINE_BLOCK.defaultBlockState()
                                    .setValue(ThrusterBlock.FACING, Direction.UP), poses, buffers, light, overlay);
                    draw(new Brush(buffers.getBuffer(RenderType.entityCutoutNoCull(SHEET)), poses, light, overlay, 20),
                            new Vector3d(0.0, 1.0, 0.0), new SwivelNozzleMotion.Pose(
                                    new Vector3d(0.35, 0.94, 0.0).normalize(), new Vector3d(0.0, 0.0, 1.0), 0.6, 0.35,
                                    0.0));
                });
    }

    /** What every nozzle is doing, for its sound. */
    static SwivelNozzleMotion motion() {
        return MOTION;
    }

    /** Forgets the world that was left. */
    static void reset() {
        MOTION.clear();
    }

    /**
     * Takes in one burning engine, when it is a swivel engine.
     *
     * @param anchor what the sample's place is measured from
     * @param sample what the server says of it
     * @param level where her blocks are
     * @param now seconds
     */
    static void aim(ModelPoint anchor, ActuatorPlumeSample sample, BlockGetter level, double now) {
        BlockPos cell = cell(anchor, sample);
        Vector3d mount = mountOf(level.getBlockState(cell));
        if (mount != null) {
            ModelVector out = sample.exhaustDirection();
            MOTION.aim(cell.asLong(), mount, new Vector3d(out.x(), out.y(), out.z()), sample.magnitude(), now);
        }
    }

    /**
     * An engine's sample as it is drawn: a swivel engine's fire leaves the bell where that now is, any other's is as
     * the server said.
     */
    static ActuatorPlumeSample drawn(ModelPoint anchor, ActuatorPlumeSample sample, BlockGetter level, double now) {
        BlockPos cell = cell(anchor, sample);
        Vector3d mount = mountOf(level.getBlockState(cell));
        if (mount == null) {
            return sample;
        }
        return moved(sample, mount, MOTION.pose(cell.asLong(), mount, now).exhaust());
    }

    /** The same engine with its nozzle straight out: a place that stays, for what its hull keeps of its light. */
    static ActuatorPlumeSample still(ModelPoint anchor, ActuatorPlumeSample sample, BlockGetter level) {
        Vector3d mount = mountOf(level.getBlockState(cell(anchor, sample)));
        return mount == null ? sample : moved(sample, mount, mount);
    }

    static ActuatorPlumeSample moved(ActuatorPlumeSample sample, Vector3dc mount, Vector3dc exhaust) {
        ModelPoint at = new ModelPoint(sample.position().x() + PIVOT * mount.x(),
                sample.position().y() + PIVOT * mount.y(), sample.position().z() + PIVOT * mount.z());
        return ActuatorPlumeSample.withinWireRange(at) ? new ActuatorPlumeSample(at,
                new ModelVector(-exhaust.x(), -exhaust.y(), -exhaust.z()), sample.actuatorClass(), sample.magnitude(),
                sample.impaired()) : sample;
    }

    private static BlockPos cell(ModelPoint anchor, ActuatorPlumeSample sample) {
        return BlockPos.containing(anchor.x() + sample.position().x(), anchor.y() + sample.position().y(),
                anchor.z() + sample.position().z());
    }

    /** Which way a swivel engine's block faces, or null for any other block. */
    private static Vector3d mountOf(BlockState state) {
        if (!(state.getBlock() instanceof SwivelEngineBlock)) {
            return null;
        }
        Vector3f out = state.getValue(ThrusterBlock.FACING).step();
        return new Vector3d(out.x, out.y, out.z);
    }

    @Override
    public void render(SwivelEngineBlockEntity entity, float partialTick, PoseStack poses, MultiBufferSource buffers,
            int light, int overlay) {
        Vector3d mount = mountOf(entity.getBlockState());
        if (mount == null) {
            return;
        }
        // The block itself lets no light in: what falls on the nozzle is what falls on the cell before it.
        int lit = entity.getLevel() == null ? light : LevelRenderer.getLightColor(entity.getLevel(),
                entity.getBlockPos().relative(entity.getBlockState().getValue(ThrusterBlock.FACING)));
        double metres = poses.last().pose().getTranslation(new Vector3f()).length();
        double now = (ThrusterPlumeClientState.tick() + partialTick) / 20.0;
        draw(new Brush(buffers.getBuffer(RenderType.entityCutoutNoCull(SHEET)), poses, lit, overlay,
                metres < FINE_METRES ? 24 : 12), mount, MOTION.pose(entity.getBlockPos().asLong(), mount, now));
    }

    @Override
    public int getViewDistance() {
        return VIEW_BLOCKS;
    }

    /** The bell reaches almost three blocks out, so it can be in view while the section that holds the block is not. */
    @Override
    public boolean shouldRenderOffScreen(SwivelEngineBlockEntity entity) {
        return true;
    }

    /** Draws one nozzle, the pose stack at the block's corner. */
    static void draw(Brush brush, Vector3dc mount, SwivelNozzleMotion.Pose pose) {
        Vector3d middle = new Vector3d(0.5, 0.5, 0.5);
        Vector3d ball = new Vector3d(mount).mul(PIVOT).add(middle);
        Vector3d yoke = new Vector3d(pose.yoke());
        Vector3d side = new Vector3d(yoke).cross(mount);
        Vector3d out = new Vector3d(pose.exhaust());
        // The bell's own axis across the yoke; they part only while the yoke is still catching up.
        Vector3d trunnion = new Vector3d(yoke).sub(new Vector3d(out).mul(yoke.dot(out)));
        trunnion = trunnion.lengthSquared() < 1.0e-6 ? new Vector3d(side) : trunnion.normalize();
        Vector3d over = new Vector3d(trunnion).cross(out);

        mounting(brush, middle, ball, new Vector3d(mount), yoke, side);
        rams(brush, middle, ball, new Vector3d(mount), yoke, side, out, trunnion);
        bell(brush, ball, out, trunnion, over, pose);
    }

    private static void mounting(Brush brush, Vector3d middle, Vector3d ball, Vector3d mount, Vector3d yoke,
            Vector3d side) {
        brush.skin(Skin.GUNMETAL, 0xFFFFFF, 0.0);
        brush.lathe(middle, mount, yoke, side, 8, new double[][] {{0.49, 0.49}, {0.56, 0.49}, {0.60, 0.44}});
        brush.skin(Skin.PLATE, 0xFFFFFF, 0.0);
        brush.lathe(middle, mount, yoke, side, 4, new double[][] {{0.60, 0.44}, {0.64, 0.38}, {0.64, 0.0}});
        for (int way = -1; way <= 1; way += 2) {
            Vector3d foot = at(middle, mount, 0.6, yoke, 0.49 * way, side, 0.0);
            Vector3d head = at(ball, yoke, 0.49 * way);
            brush.skin(Skin.PLATE, 0xFFFFFF, 0.0);
            brush.beam(foot, head, yoke, 0.055, side, 0.30, 0.15);
            brush.skin(Skin.GUNMETAL, 0xFFFFFF, 0.0);
            Vector3d inner = at(ball, yoke, 0.40 * way);
            Vector3d axle = new Vector3d(yoke).mul(way);
            brush.lathe(inner, axle, mount, side, 2, new double[][] {{0.0, 0.17}, {0.18, 0.17}, {0.21, 0.13}});
            brush.skin(Skin.STEEL, 0xFFFFFF, 0.0);
            brush.lathe(inner, axle, mount, side, 2, new double[][] {{0.21, 0.13}, {0.23, 0.08}, {0.23, 0.0}});
        }
    }

    /** Two rams, one on each side of the bell and from opposite ends of the turntable, that push it over. */
    private static void rams(Brush brush, Vector3d middle, Vector3d ball, Vector3d mount, Vector3d yoke, Vector3d side,
            Vector3d out, Vector3d trunnion) {
        for (int way = -1; way <= 1; way += 2) {
            Vector3d from = at(middle, mount, 0.66, yoke, 0.36 * way, side, 0.34 * way);
            Vector3d to = at(ball, out, 0.50, trunnion, 0.35 * way, side, 0.0);
            Vector3d along = new Vector3d(to).sub(from);
            double length = along.length();
            along.div(length);
            Vector3d square = new Vector3d(along).cross(yoke);
            if (square.lengthSquared() < 1.0e-6) {
                square.set(side);
            }
            square.normalize();
            Vector3d third = new Vector3d(along).cross(square);
            double sleeve = 0.5;
            brush.skin(Skin.GUNMETAL, 0xFFFFFF, 0.0);
            brush.lathe(from, along, square, third, 1, new double[][] {{-0.05, 0.0}, {-0.05, 0.07}, {sleeve, 0.07},
                {sleeve, 0.0}});
            brush.skin(Skin.PLAIN, 0xC9D3DC, 0.0);
            brush.lathe(from, along, square, third, 1, new double[][] {{Math.min(sleeve, length), 0.035},
                {length, 0.035}});
            brush.skin(Skin.STEEL, 0xFFFFFF, 0.0);
            brush.beam(at(ball, out, 0.50, trunnion, 0.22 * way, side, 0.0),
                    at(ball, out, 0.50, trunnion, 0.40 * way, side, 0.0), out, 0.05, new Vector3d(out).cross(trunnion),
                    0.06, 0.05);
        }
    }

    private static void bell(Brush brush, Vector3d ball, Vector3d out, Vector3d trunnion, Vector3d over,
            SwivelNozzleMotion.Pose pose) {
        double open = pose.open();
        double heat = pose.heat();
        brush.skin(Skin.STEEL, 0xFFFFFF, 0.0);
        brush.lathe(ball, out, trunnion, over, 4, new double[][] {{-0.30, 0.0}, {-0.27, 0.13}, {-0.19, 0.23},
            {-0.08, 0.29}, {0.05, 0.30}, {0.16, 0.26}});
        brush.skin(Skin.PLATE, 0xFFFFFF, 0.0);
        brush.lathe(ball, out, trunnion, over, 4, new double[][] {{0.16, 0.26}, {0.18, 0.29}, {0.33, 0.29}});
        // A band of light round the chamber, always alight and brighter with the burn.
        brush.skin(Skin.PLAIN, scaled(GLOW_RGB, 0.45 + 0.55 * open), 1.0);
        brush.lathe(ball, out, trunnion, over, 1, new double[][] {{0.33, 0.275}, {0.38, 0.275}});
        brush.skin(Skin.PLATE, 0xFFFFFF, 0.0);
        brush.lathe(ball, out, trunnion, over, 4, new double[][] {{0.38, 0.29}, {0.52, 0.29}, {0.62, 0.18}});
        brush.skin(Skin.GUNMETAL, 0xFFFFFF, 0.0);
        brush.lathe(ball, out, trunnion, over, 6, new double[][] {{0.62, 0.18}, {0.68, 0.18}, {0.78, 0.25},
            {0.92, 0.35}, {1.08, 0.43}, {1.24, 0.485}, {1.38, 0.51}});
        brush.skin(Skin.STEEL, 0xFFFFFF, 0.0);
        hoop(brush, ball, out, trunnion, over, 0.80, 0.26);
        hoop(brush, ball, out, trunnion, over, 1.00, 0.39);
        hoop(brush, ball, out, trunnion, over, 1.20, 0.47);
        hoop(brush, ball, out, trunnion, over, 1.37, 0.51);
        for (int pipe = 0; pipe < 4; pipe++) {
            double round = Math.PI * (0.25 + 0.5 * pipe);
            Vector3d away = new Vector3d(trunnion).mul(Math.cos(round)).add(new Vector3d(over).mul(Math.sin(round)));
            pipe(brush, at(ball, out, 0.24, away, 0.27), at(ball, out, 0.40, away, 0.36));
            pipe(brush, at(ball, out, 0.40, away, 0.36), at(ball, out, 0.72, away, 0.33));
            pipe(brush, at(ball, out, 0.72, away, 0.33), at(ball, out, 0.82, away, 0.27));
        }
        // The inside, hottest at the throat.
        brush.skin(Skin.PLAIN, hot(0x1C1F24, heat), heat);
        brush.lathe(ball, out, trunnion, over, 1, new double[][] {{0.70, 0.0}, {0.70, 0.15}, {0.80, 0.20}});
        brush.skin(Skin.PLAIN, hot(0x24282E, heat * 0.75), heat * 0.9);
        brush.lathe(ball, out, trunnion, over, 1, new double[][] {{0.80, 0.20}, {0.95, 0.32}, {1.10, 0.39}});
        brush.skin(Skin.PLAIN, hot(0x2C3138, heat * 0.5), heat * 0.8);
        brush.lathe(ball, out, trunnion, over, 1, new double[][] {{1.10, 0.39}, {1.26, 0.45}, {1.40, 0.48}});
        petals(brush, ball, out, trunnion, over, open, heat);
    }

    private static void petals(Brush brush, Vector3d ball, Vector3d out, Vector3d trunnion, Vector3d over, double open,
            double heat) {
        double lean = Math.toRadians(-24.0 + 34.0 * open);
        double length = 0.36;
        for (int petal = 0; petal < PETALS; petal++) {
            double turn = 2.0 * Math.PI / PETALS;
            double round = petal * turn;
            Vector3d away = new Vector3d(trunnion).mul(Math.cos(round)).add(new Vector3d(over).mul(Math.sin(round)));
            Vector3d across = new Vector3d(out).cross(away);
            Vector3d along = new Vector3d(out).mul(Math.cos(lean)).add(new Vector3d(away).mul(Math.sin(lean)));
            Vector3d face = new Vector3d(away).mul(Math.cos(lean)).sub(new Vector3d(out).mul(Math.sin(lean)));
            Vector3d hinge = at(ball, out, 1.37, away, 0.50);
            Vector3d tip = at(hinge, along, length);
            double wide = 0.53 * Math.tan(turn / 2.0) * 0.97;
            // Every other petal lies under its neighbours, so a shut nozzle still overlaps.
            double under = petal % 2 == 0 ? 0.012 : -0.012;
            hinge = at(hinge, face, under);
            tip = at(tip, face, under);
            brush.skin(Skin.STEEL, hot(0xFFFFFF, heat * 0.12), heat * 0.15);
            brush.plate(hinge, tip, across, wide, wide * 0.9, face);
            brush.skin(Skin.PLAIN, hot(0x2C3138, heat * 0.42), heat * 0.7);
            brush.plate(at(hinge, face, -0.025), at(tip, face, -0.025), across, wide, wide * 0.9,
                    new Vector3d(face).negate());
            brush.skin(Skin.STEEL, hot(0xFFFFFF, heat * 0.3), heat * 0.4);
            brush.quad(at(tip, across, -wide * 0.9), at(tip, across, wide * 0.9),
                    at(at(tip, across, wide * 0.9), face, -0.025), at(at(tip, across, -wide * 0.9), face, -0.025),
                    along, 0.0, 0.9, 1.0, 1.0);
        }
    }

    private static void hoop(Brush brush, Vector3d ball, Vector3d out, Vector3d trunnion, Vector3d over, double from,
            double radius) {
        brush.lathe(ball, out, trunnion, over, 8, new double[][] {{from - 0.03, radius - 0.03}, {from - 0.02,
            radius + 0.035}, {from + 0.02, radius + 0.035}, {from + 0.03, radius - 0.01}});
    }

    private static void pipe(Brush brush, Vector3d from, Vector3d to) {
        Vector3d along = new Vector3d(to).sub(from);
        double length = along.length();
        along.div(length);
        Vector3d square = Math.abs(along.y) > 0.9 ? new Vector3d(1.0, 0.0, 0.0) : new Vector3d(0.0, 1.0, 0.0);
        square.cross(along).normalize();
        brush.tube(from, along, square, new Vector3d(along).cross(square), length, 0.03);
    }

    private static Vector3d at(Vector3dc from, Vector3dc along, double by) {
        return new Vector3d(along).mul(by).add(from);
    }

    private static Vector3d at(Vector3dc from, Vector3dc one, double a, Vector3dc two, double b) {
        return at(at(from, one, a), two, b);
    }

    private static Vector3d at(Vector3dc from, Vector3dc one, double a, Vector3dc two, double b, Vector3dc three,
            double c) {
        return at(at(from, one, a, two, b), three, c);
    }

    private static int scaled(int rgb, double by) {
        return (int) ((rgb >> 16 & 255) * by) << 16 | (int) ((rgb >> 8 & 255) * by) << 8 | (int) ((rgb & 255) * by);
    }

    /** A colour of cold metal as it heats: dull red, orange, yellow, white. */
    static int hot(int cold, double heat) {
        double h = Math.max(0.0, Math.min(1.0, heat));
        double red = Math.min(1.0, h * 2.6);
        double green = Math.min(1.0, Math.max(0.0, h * 1.5 - 0.25));
        double blue = Math.min(1.0, Math.max(0.0, h * 2.2 - 1.2));
        double by = Math.min(1.0, h * 2.5);
        return mix(cold >> 16 & 255, red, by) << 16 | mix(cold >> 8 & 255, green, by) << 8 | mix(cold & 255, blue, by);
    }

    private static int mix(int cold, double hot, double by) {
        return (int) Math.round(cold * (1.0 - by) + 255.0 * hot * by);
    }

    /** Puts shapes into one buffer, in the skin and light last chosen. */
    static final class Brush {

        private final VertexConsumer to;
        private final PoseStack.Pose pose;
        private final int light;
        private final int overlay;
        private final int round;
        private Skin skin = Skin.PLAIN;
        private int rgb = 0xFFFFFF;
        private int lit;

        Brush(VertexConsumer to, PoseStack poses, int light, int overlay, int round) {
            this.to = to;
            this.pose = poses.last();
            this.light = light;
            this.overlay = overlay;
            this.round = round;
            lit = light;
        }

        /** @param glow how much of full light it gives off itself, {@code [0, 1]} */
        void skin(Skin to, int rgb, double glow) {
            skin = to;
            this.rgb = rgb;
            int block = Math.max(light & 0xFFFF, (int) (240 * Math.max(0.0, Math.min(1.0, glow))));
            int sky = Math.max(light >>> 16, (int) (240 * Math.max(0.0, Math.min(1.0, glow))));
            lit = sky << 16 | block;
        }

        /** Turns a line of (along, radius) points round an axis. */
        void lathe(Vector3dc from, Vector3dc along, Vector3dc x, Vector3dc y, int repeats, double[][] line) {
            turned(from, along, x, y, repeats, line, round);
        }

        void tube(Vector3dc from, Vector3dc along, Vector3dc x, Vector3dc y, double length, double radius) {
            turned(from, along, x, y, 1, new double[][] {{0.0, radius}, {length, radius}}, round >= 20 ? 6 : 4);
        }

        private void turned(Vector3dc from, Vector3dc along, Vector3dc x, Vector3dc y, int repeats, double[][] line,
                int sides) {
            double whole = 0.0;
            for (int i = 1; i < line.length; i++) {
                whole += Math.hypot(line[i][0] - line[i - 1][0], line[i][1] - line[i - 1][1]);
            }
            int each = Math.max(1, sides / repeats);
            double run = 0.0;
            for (int i = 1; i < line.length; i++) {
                double ds = line[i][0] - line[i - 1][0];
                double dr = line[i][1] - line[i - 1][1];
                double step = Math.hypot(ds, dr);
                double v0 = run / whole;
                run += step;
                double v1 = run / whole;
                for (int s = 0; s < sides; s++) {
                    Vector3d one = away(x, y, s, sides);
                    Vector3d two = away(x, y, s + 1, sides);
                    double u0 = (s % each) / (double) each;
                    double u1 = u0 + 1.0 / each;
                    point(at(from, along, line[i - 1][0], one, line[i - 1][1]), normal(one, along, ds, dr), u0, v0);
                    point(at(from, along, line[i - 1][0], two, line[i - 1][1]), normal(two, along, ds, dr), u1, v0);
                    point(at(from, along, line[i][0], two, line[i][1]), normal(two, along, ds, dr), u1, v1);
                    point(at(from, along, line[i][0], one, line[i][1]), normal(one, along, ds, dr), u0, v1);
                }
            }
        }

        private static Vector3d away(Vector3dc x, Vector3dc y, int step, int sides) {
            double angle = 2.0 * Math.PI * step / sides;
            return new Vector3d(x).mul(Math.cos(angle)).add(new Vector3d(y).mul(Math.sin(angle)));
        }

        private static Vector3d normal(Vector3d away, Vector3dc along, double ds, double dr) {
            return new Vector3d(away).mul(ds).sub(new Vector3d(along).mul(dr)).normalize();
        }

        /** A bar from one end to the other, tapering across its width. */
        void beam(Vector3dc from, Vector3dc to, Vector3dc thick, double half, Vector3dc wide, double first,
                double last) {
            Vector3d along = new Vector3d(to).sub(from).normalize();
            Vector3d[] a = corners(from, thick, half, wide, first);
            Vector3d[] b = corners(to, thick, half, wide, last);
            Vector3d[] out = {new Vector3d(wide).negate(), new Vector3d(thick), new Vector3d(wide),
                new Vector3d(thick).negate()};
            for (int i = 0; i < 4; i++) {
                int next = (i + 1) % 4;
                quad(a[i], a[next], b[next], b[i], out[i], 0.0, 0.0, 1.0, 1.0);
            }
            quad(b[0], b[1], b[2], b[3], along, 0.0, 0.0, 0.2, 0.2);
            quad(a[0], a[1], a[2], a[3], new Vector3d(along).negate(), 0.0, 0.0, 0.2, 0.2);
        }

        private static Vector3d[] corners(Vector3dc middle, Vector3dc thick, double half, Vector3dc wide, double by) {
            return new Vector3d[] {at(middle, thick, -half, wide, -by), at(middle, thick, half, wide, -by),
                at(middle, thick, half, wide, by), at(middle, thick, -half, wide, by)};
        }

        void plate(Vector3dc from, Vector3dc to, Vector3dc across, double first, double last, Vector3dc face) {
            quad(at(from, across, -first), at(from, across, first), at(to, across, last), at(to, across, -last), face,
                    0.0, 0.0, 1.0, 1.0);
        }

        void quad(Vector3dc a, Vector3dc b, Vector3dc c, Vector3dc d, Vector3dc face, double u0, double v0, double u1,
                double v1) {
            point(a, face, u0, v0);
            point(b, face, u1, v0);
            point(c, face, u1, v1);
            point(d, face, u0, v1);
        }

        private void point(Vector3dc at, Vector3dc face, double u, double v) {
            // Half a pixel in from the edge of its part of the sheet.
            float across = skin.u + 0.5f * (float) (0.004 + 0.992 * u);
            float down = skin.v + 0.5f * (float) (0.004 + 0.992 * v);
            to.vertex(pose.pose(), (float) at.x(), (float) at.y(), (float) at.z())
                    .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, 255).uv(across, down).overlayCoords(overlay)
                    .uv2(lit).normal(pose.normal(), (float) face.x(), (float) face.y(), (float) face.z()).endVertex();
        }
    }
}
