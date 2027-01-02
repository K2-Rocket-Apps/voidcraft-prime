package dev.voidcraft.adapter.fabric.client.propulsion;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import java.lang.ref.WeakReference;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.AbstractGlassBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/**
 * What of her own hull stands in an engine's light: for each lit engine a small picture of how far it sees in every
 * direction before the first solid block. {@code engine_light.fsh} asks it, so that the light falls on the hull's
 * outside and through an opening, and not through a deck onto the floor behind it.
 *
 * <p>A picture is an octahedron laid flat, its fold at the ship's horizon. It is worked out a row at a time within a
 * budget, and kept fresh the same way, so a hole shot into the hull lets light in some seconds later. What lets
 * sight through lets light through. Another ship's hull is not asked: only her own stands in her engines' light here.
 * Render thread only.
 */
final class HullShade {

    /** Directions across a picture. The shader has the same number. */
    static final int SIDE = 64;
    /** What a direction holds in which nothing stands. */
    static final float OPEN = 1.0e4f;
    /** Pictures kept: more than one view lights, so that two views do not take them from each other. */
    static final int MOST = 32;
    /** Pictures in a row of the texture. The shader has the same number. */
    static final int ACROSS = 8;

    private static final long FIRST_NANOS = 3_000_000L;
    private static final long AGAIN_NANOS = 500_000L;
    private static final double FADE_SECONDS = 0.1;

    /** How far along a way light ends in a block, or {@link #OPEN} when it goes on behind it. */
    @FunctionalInterface
    interface Blocks {
        double stops(int x, int y, int z, Vector3dc from, Vector3dc way, double entered);
    }

    /** Where the rows of the pictures go: {@code SIDE} numbers from {@code offset}. */
    @FunctionalInterface
    interface Sheet {
        void row(int slot, int row, float[] far, int offset);
    }

    /** One engine's picture. */
    static final class Picture {
        final int slot;
        private final float[] far = new float[SIDE * SIDE];
        private long ship;
        private final Vector3d from = new Vector3d();
        private double reach;
        private int row;
        private boolean whole;
        private double wholeSince;
        private double used = Double.NEGATIVE_INFINITY;

        private Picture(int slot) {
            this.slot = slot;
        }

        /** How much of the light is let out, {@code [0, 1]}: none until it is known where it falls. */
        float shown(double now) {
            return whole ? (float) Math.max(0.0, Math.min(1.0, (now - wholeSince) / FADE_SECONDS)) : 0.0f;
        }
    }

    private final List<Picture> pictures = new ArrayList<>();
    private final Sheet sheet;
    private WeakReference<BlockGetter> world = new WeakReference<>(null);
    private int next;
    private int texture = -1;
    private FloatBuffer line;

    HullShade() {
        sheet = this::upload;
    }

    /** With somewhere else to lay the pictures, for the tests. */
    HullShade(Sheet sheet) {
        this.sheet = sheet;
    }

    /** Which world the ships are in. In another one nothing known of the last holds. */
    void in(BlockGetter level) {
        if (world.get() != level) {
            forget();
            world = new WeakReference<>(level);
        }
    }

    /** Forgets every picture. */
    void forget() {
        pictures.clear();
        next = 0;
        world.clear();
    }

    /**
     * The picture of the engine at this place, begun anew when there is none.
     *
     * @param ship whose engine it is
     * @param from where its light comes from, in the ship's own blocks: the same place for as long as it burns
     * @param reach how far the light goes at most, metres
     * @param now seconds
     */
    Picture of(long ship, Vector3dc from, double reach, double now) {
        for (Picture each : pictures) {
            if (each.ship == ship && each.from.distanceSquared(from) < 0.01) {
                each.used = now;
                return each;
            }
        }
        Picture free;
        if (pictures.size() < MOST) {
            free = new Picture(pictures.size());
            pictures.add(free);
        } else {
            free = pictures.stream().min(Comparator.comparingDouble(each -> each.used)).orElseThrow();
        }
        free.ship = ship;
        free.from.set(from);
        free.reach = reach;
        free.row = 0;
        free.whole = false;
        free.used = now;
        return free;
    }

    /** Works on the pictures used just now: first on those not yet whole, then once round again on the others. */
    void work(Blocks blocks, double now) {
        long start = System.nanoTime();
        boolean first = pictures.stream().anyMatch(each -> each.used == now && !each.whole);
        long until = start + (first ? FIRST_NANOS : AGAIN_NANOS);
        int begun = next;
        for (int i = 0; i < pictures.size() && System.nanoTime() < until; i++) {
            Picture each = pictures.get((begun + i) % pictures.size());
            if (each.used != now || first && each.whole) {
                continue;
            }
            while (System.nanoTime() < until) {
                trace(each, each.row, blocks);
                sheet.row(each.slot, each.row, each.far, each.row * SIDE);
                if (++each.row == SIDE) {
                    each.row = 0;
                    if (!each.whole) {
                        each.whole = true;
                        each.wholeSince = now;
                    }
                    next = (begun + i + 1) % pictures.size();
                    break;
                }
            }
        }
    }

    /** The blocks of the game: glass and bars let light by, and a slope, slab or grate stops it where it stands. */
    static Blocks blocks(BlockGetter level) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        return (x, y, z, from, way, entered) -> {
            BlockState state = level.getBlockState(at.set(x, y, z));
            if (state.isAir() || state.getBlock() instanceof AbstractGlassBlock
                    || state.getBlock() instanceof IronBarsBlock
                    || ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()) {
                return OPEN;
            }
            VoxelShape shape = state.getCollisionShape(level, at);
            if (shape.isEmpty()) {
                return OPEN;
            }
            if (Block.isShapeFullBlock(shape)) {
                return entered;
            }
            // From where it comes into the cell to past its far corner.
            Vec3 in = new Vec3(from.x() + way.x() * entered, from.y() + way.y() * entered,
                    from.z() + way.z() * entered);
            BlockHitResult hit = shape.clip(in, in.add(way.x() * 2.0, way.y() * 2.0, way.z() * 2.0), at);
            return hit == null ? OPEN : entered + hit.getLocation().distanceTo(in);
        };
    }

    private static void trace(Picture each, int row, Blocks blocks) {
        Vector3d way = new Vector3d();
        for (int x = 0; x < SIDE; x++) {
            each.far[row * SIDE + x] = (float) march(blocks, each.from, direction(x, row, way), each.reach);
        }
    }

    /** The direction a place in a picture stands for, unit. */
    static Vector3d direction(int column, int row, Vector3d to) {
        double u = (column + 0.5) / SIDE * 2.0 - 1.0;
        double v = (row + 0.5) / SIDE * 2.0 - 1.0;
        double y = 1.0 - Math.abs(u) - Math.abs(v);
        if (y < 0.0) {
            double folded = (1.0 - Math.abs(v)) * (u < 0.0 ? -1.0 : 1.0);
            v = (1.0 - Math.abs(u)) * (v < 0.0 ? -1.0 : 1.0);
            u = folded;
        }
        return to.set(u, y, v).normalize();
    }

    /** Where in a picture a direction is, as the shader works it out: {@code row * SIDE + column}. */
    static int place(Vector3dc way) {
        double sum = Math.abs(way.x()) + Math.abs(way.y()) + Math.abs(way.z());
        double u = way.x() / sum;
        double v = way.z() / sum;
        if (way.y() < 0.0) {
            double folded = (1.0 - Math.abs(v)) * (u < 0.0 ? -1.0 : 1.0);
            v = (1.0 - Math.abs(u)) * (v < 0.0 ? -1.0 : 1.0);
            u = folded;
        }
        int column = Math.min(SIDE - 1, (int) ((u * 0.5 + 0.5) * SIDE));
        int row = Math.min(SIDE - 1, (int) ((v * 0.5 + 0.5) * SIDE));
        return row * SIDE + column;
    }

    /**
     * How far it is to the first solid block, by stepping from cell to cell. The cell it starts in does not count: a
     * nozzle's mouth may lie in its own block.
     */
    static double march(Blocks blocks, Vector3dc from, Vector3dc way, double reach) {
        int x = (int) Math.floor(from.x());
        int y = (int) Math.floor(from.y());
        int z = (int) Math.floor(from.z());
        int stepX = way.x() < 0.0 ? -1 : 1;
        int stepY = way.y() < 0.0 ? -1 : 1;
        int stepZ = way.z() < 0.0 ? -1 : 1;
        double eachX = Math.abs(1.0 / way.x());
        double eachY = Math.abs(1.0 / way.y());
        double eachZ = Math.abs(1.0 / way.z());
        double toX = (stepX > 0 ? x + 1 - from.x() : from.x() - x) * eachX;
        double toY = (stepY > 0 ? y + 1 - from.y() : from.y() - y) * eachY;
        double toZ = (stepZ > 0 ? z + 1 - from.z() : from.z() - z) * eachZ;
        while (true) {
            double at = Math.min(toX, Math.min(toY, toZ));
            if (!(at <= reach)) {
                return OPEN;
            }
            if (at == toX) {
                x += stepX;
                toX += eachX;
            } else if (at == toY) {
                y += stepY;
                toY += eachY;
            } else {
                z += stepZ;
                toZ += eachZ;
            }
            double stopped = blocks.stops(x, y, z, from, way, at);
            if (stopped < OPEN) {
                return stopped;
            }
        }
    }

    /** Whether the light of this engine reaches a place, both in the ship's own blocks: the shader's question. */
    static boolean reaches(Picture each, Vector3dc to) {
        Vector3d way = new Vector3d(to).sub(each.from);
        double far = way.length();
        return far <= each.far[place(way)] + 0.35 + 0.03 * far;
    }

    /** The texture all pictures lie in, or -1 before the first. */
    int texture() {
        return texture;
    }

    /**
     * What the shader needs of one engine, as the eight numbers of its {@code Turn}: the turn from the world to her
     * blocks, then where its light comes from, seen from the camera, and its slot, or -1 for none.
     */
    static float[] packed(Quaternionfc turn, Vector3dc from, int slot) {
        return new float[] {turn.x(), turn.y(), turn.z(), turn.w(), (float) from.x(), (float) from.y(),
            (float) from.z(), slot};
    }

    private void upload(int slot, int row, float[] far, int offset) {
        if (texture == -1) {
            texture = TextureUtil.generateTextureId();
            GlStateManager._bindTexture(texture);
            for (int name : new int[] {GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_TEXTURE_MAG_FILTER}) {
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, name, GL11.GL_NEAREST);
            }
            for (int name : new int[] {GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T}) {
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, name, GL12.GL_CLAMP_TO_EDGE);
            }
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32F, ACROSS * SIDE, MOST / ACROSS * SIDE, 0,
                    GL11.GL_RED, GL11.GL_FLOAT, (FloatBuffer) null);
            line = BufferUtils.createFloatBuffer(SIDE);
        }
        line.clear();
        line.put(far, offset, SIDE).flip();
        GlStateManager._bindTexture(texture);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, slot % ACROSS * SIDE, slot / ACROSS * SIDE + row,
                SIDE, 1, GL11.GL_RED, GL11.GL_FLOAT, line);
    }

    /** A whole picture at once and without a texture, for the tests. */
    static Picture traced(Vector3dc from, double reach, Blocks blocks) {
        Picture each = new Picture(0);
        Arrays.fill(each.far, OPEN);
        each.from.set(from);
        each.reach = reach;
        for (int row = 0; row < SIDE; row++) {
            trace(each, row, blocks);
        }
        each.whole = true;
        return each;
    }
}
