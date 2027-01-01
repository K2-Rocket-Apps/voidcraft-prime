package dev.voidcraft.adapter.fabric.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.math.Axis;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import javax.tools.ToolProvider;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Which ground the Issue #267 TNT check's observer asks about before it takes its baseline.
 *
 * <p>The observer and its ground rule are live-run harness files ({@code verification/issue-267-shield-boundary-tnt/}),
 * installed only while {@code scripts/shield-boundary-tnt-smoke.sh} runs. The rule is compiled here from its
 * {@code .java.txt} and fed the game's own culling frustum, built as 1.20.1's {@code GameRenderer.renderLevel} builds
 * it for the camera of CI run 53026913708: at (20.50, -32.22, 26.50), yaw -225, pitch 25.748281, fov 70, 1280x720. That
 * run waited 60 s on {@code ground=13/14}: chunk (2,2), behind the camera, is outside the frustum, and 1.20.1 builds
 * only the sections in it ({@code LevelRenderer.applyFrustum}, {@code compileChunks}).
 */
final class ShieldBoundaryGroundTest {

    private static final Path SOURCE = Path.of("verification", "issue-267-shield-boundary-tnt",
            "ShieldBoundaryGround.java.txt");
    /** The observer's eye in run 53026913708 (its VIEW line) and the point inside the ship it looks at. */
    private static final Vec3 EYE = new Vec3(20.500121719133723, -32.22249871506519, 26.499908120465697);
    private static final Vec3 TARGET = new Vec3(2.5001217191337233, -47.499998629234504, 8.4999081204657);
    private static final float YAW = -225.0F;
    private static final float PITCH = 25.748281F;
    private static final double FOV = 70.0;
    /** The flat world's grass is at y = -61; the observer asks about the block under its heightmap's top. */
    private static final int SURFACE = -61;
    private static final long BEHIND = ChunkPos.asLong(2, 2);

    @TempDir
    static Path work;
    private static Method ground;
    private static Method asTheGameCulls;

    @BeforeAll
    static void compileTheHarness() throws Exception {
        Path source = repoRoot().resolve(SOURCE);
        assertTrue(Files.isRegularFile(source), "no harness ground rule at " + source);
        Path java = work.resolve("src/dev/voidcraft/adapter/fabric/client/ShieldBoundaryGround.java");
        Files.createDirectories(java.getParent());
        Files.copy(source, java);
        Path classes = Files.createDirectories(work.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-classpath",
                classpath(), "-d", classes.toString(), java.toString()), "the harness ground rule does not compile");
        URLClassLoader loader = new URLClassLoader(new URL[] {classes.toUri().toURL()},
                ShieldBoundaryGroundTest.class.getClassLoader());
        Class<?> rule = loader.loadClass("dev.voidcraft.adapter.fabric.client.ShieldBoundaryGround");
        ground = rule.getMethod("ground", Vec3.class, Vec3.class, LongPredicate.class, IntBinaryOperator.class,
                Predicate.class, Predicate.class);
        asTheGameCulls = rule.getMethod("asTheGameCulls", Frustum.class);
    }

    @Test
    @DisplayName("run 53026913708's view: the chunk behind the camera is not asked about, and the 13 in view are")
    void theChunkBehindTheCameraIsNotAskedAbout() throws Exception {
        Ground seen = ground(chunk -> true, built(everyChunkBut(BEHIND)), theGameCulls(frustum(FOV)));

        assertEquals(14, seen.near());
        assertEquals(14, seen.present());
        assertEquals(13, seen.asked());
        assertEquals(13, seen.built());
        assertEquals(Set.of(BEHIND), seen.outOfView());
        assertTrue(seen.complete(), "what the client had built in run 53026913708 is the whole view");
    }

    @Test
    @DisplayName("a chunk in view that is not built still leaves the ground unfinished")
    void aChunkInViewNotBuiltStillFails() throws Exception {
        // (2,1) and (1,2) are the chunks in view nearest its edge: 3.15 m inside the bottom plane.
        for (long unbuilt : new long[] {ChunkPos.asLong(2, 1), ChunkPos.asLong(1, 2), ChunkPos.asLong(0, 0),
                ChunkPos.asLong(1, 1), ChunkPos.asLong(-1, -1)}) {
            Ground seen = ground(chunk -> true, built(everyChunkBut(BEHIND, unbuilt)), theGameCulls(frustum(FOV)));
            assertEquals(13, seen.asked(), ChunkPos.getX(unbuilt) + "," + ChunkPos.getZ(unbuilt));
            assertEquals(12, seen.built());
            assertFalse(seen.complete());
        }
    }

    @Test
    @DisplayName("before the first frame there is no frustum, and every chunk is asked about, as before")
    void noFrustumAsksAboutEveryChunk() throws Exception {
        Ground seen = ground(chunk -> true, built(everyChunkBut(BEHIND)), theGameCulls(null));

        assertEquals(14, seen.asked());
        assertEquals(13, seen.built());
        assertEquals(Set.of(), seen.outOfView());
        assertFalse(seen.complete());
    }

    @Test
    @DisplayName("a frustum that sees nothing still asks about the target's own ground")
    void theTargetsChunkIsAlwaysAsked() throws Exception {
        Ground unbuilt = ground(chunk -> true, pos -> false, box -> false);
        assertEquals(1, unbuilt.asked());
        assertEquals(13, unbuilt.outOfView().size());
        assertFalse(unbuilt.complete());

        Ground built = ground(chunk -> true, pos -> true, box -> false);
        assertEquals(1, built.asked());
        assertTrue(built.complete());
    }

    @Test
    @DisplayName("a chunk the client does not have is asked about, in view or not, and is not built")
    void aMissingChunkIsAskedAbout() throws Exception {
        Ground seen = ground(chunk -> chunk != BEHIND, pos -> true, theGameCulls(frustum(FOV)));

        assertEquals(13, seen.present());
        assertEquals(14, seen.asked());
        assertEquals(13, seen.built());
        assertFalse(seen.complete());
    }

    @Test
    @DisplayName("the game culls by the section's whole cube, moved back to take in the camera's own 8-block cube")
    void theGameCullsLikeApplyFrustum() throws Exception {
        @SuppressWarnings("unchecked")
        Predicate<AABB> culls = (Predicate<AABB>) asTheGameCulls.invoke(null, frustum(FOV));
        // Only applyFrustum's moved-back camera sees a cube just behind the eye: the bare frustum starts at the eye.
        AABB behindTheEye = new AABB(24, -34, 30, 26, -32, 32);
        assertTrue(culls.test(behindTheEye));
        assertFalse(frustum(FOV).isVisible(behindTheEye));
        assertFalse(culls.test(new AABB(32, -64, 32, 48, -48, 48)), "chunk (2,2)'s surface section");
        assertTrue(culls.test(new AABB(32, -64, 16, 48, -48, 32)), "chunk (2,1)'s surface section");
    }

    /** The culling frustum as 1.20.1's {@code GameRenderer.renderLevel} and {@code prepareCullFrustum} build it. */
    private static Frustum frustum(double fov) {
        Matrix4f pose = new Matrix4f().rotate(Axis.XP.rotationDegrees(PITCH))
                .rotate(Axis.YP.rotationDegrees(YAW + 180.0F));
        Matrix4f projection = new Matrix4f().setPerspective((float) (fov * 0.01745329238474369), 1280.0F / 720.0F,
                0.05F, 12 * 16 * 4.0F);
        Frustum frustum = new Frustum(pose, projection);
        frustum.prepare(EYE.x, EYE.y, EYE.z);
        return frustum;
    }

    @SuppressWarnings("unchecked")
    private static Predicate<AABB> theGameCulls(Frustum frustum) throws Exception {
        return (Predicate<AABB>) asTheGameCulls.invoke(null, frustum);
    }

    private static Predicate<BlockPos> built(Set<Long> chunks) {
        return pos -> chunks.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
    }

    private static Set<Long> everyChunkBut(long... left) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (int x = -1; x <= 2; x++) {
            for (int z = -1; z <= 2; z++) {
                chunks.add(ChunkPos.asLong(x, z));
            }
        }
        for (long chunk : left) {
            chunks.remove(chunk);
        }
        return chunks;
    }

    private static Ground ground(LongPredicate present, Predicate<BlockPos> built, Predicate<AABB> inView)
            throws Exception {
        IntBinaryOperator surface = (x, z) -> SURFACE;
        Object seen = ground.invoke(null, EYE, TARGET, present, surface, built, inView);
        Class<?> type = seen.getClass();
        @SuppressWarnings("unchecked")
        Set<Long> outOfView = (Set<Long>) type.getMethod("outOfView").invoke(seen);
        return new Ground((int) type.getMethod("near").invoke(seen), (int) type.getMethod("present").invoke(seen),
                (int) type.getMethod("asked").invoke(seen), (int) type.getMethod("built").invoke(seen), outOfView,
                (boolean) type.getMethod("complete").invoke(seen));
    }

    private record Ground(int near, int present, int asked, int built, Set<Long> outOfView, boolean complete) {
    }

    /** The test's own classpath and the jars of the game classes the rule names, wherever Loom put them. */
    private static String classpath() throws IOException {
        List<String> entries = new ArrayList<>(
                List.of(System.getProperty("java.class.path").split(File.pathSeparator)));
        for (Class<?> named : new Class<?>[] {Frustum.class, AABB.class, Vec3.class, BlockPos.class, ChunkPos.class,
                Matrix4f.class}) {
            try {
                entries.add(Path.of(named.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
            } catch (java.net.URISyntaxException unreadable) {
                throw new IOException(unreadable);
            }
        }
        return String.join(File.pathSeparator, entries);
    }

    private static Path repoRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && candidate != null; i++) {
            if (Files.isRegularFile(candidate.resolve("settings.gradle"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException(
                "could not locate the repository root (settings.gradle) from " + Path.of("").toAbsolutePath());
    }
}
