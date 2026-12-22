package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FlakCannonRendererTest {

    private static final List<ComponentGrade> BIG = List.of(ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);
    private static final int UP = 1;

    static {
        VanillaRegistries.bootstrap();
    }

    private static final RenderType SOLID = RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS);
    private static final RenderType FLASH = RenderType.eyes(
            new ResourceLocation("voidcraft", "textures/effect/flak_fx_add.png"));
    private static final RenderType SMOKE = RenderType.entityTranslucent(
            new ResourceLocation("voidcraft", "textures/effect/flak_fx.png"));

    private static final AccessibilityConfig SETTINGS = AccessibilityHolder.get();

    @BeforeEach
    void loadTheShippedTurrets() throws IOException {
        FlakCannonRenderer.use(Map.of(ComponentGrade.SUPERCAPITAL, FlakTurretMeshTest.shipped(BIG.get(0)),
                ComponentGrade.STRATEGIC, FlakTurretMeshTest.shipped(BIG.get(1))));
    }

    @AfterEach
    void putThePlayersSettingsBack() {
        accessibility(SETTINGS);
    }

    @Test
    void capitalBarrageKeepsSolidGlowAndMuzzleVerticesInTheirLayers() {
        VanillaRegistries.bootstrap();
        var mount = new FlakTurretClientState.Mount(3, ComponentGrade.CAPITAL);
        var pose = new FlakTurretClientState.Pose(0, 30, new double[] {1, 2, 1}, new double[] {1, 1, 1}, 0.5,
                1, true, new double[] {1, 1, 1});
        var buffers = new HeadlessBuffers();
        var poses = new PoseStack();
        try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
            var sprite = new TestSprite(contents);
            FlakCannonRenderer.draw(mount, pose, poses, buffers, 0xF000F0, 0, FlakTurretLod.NEAR, id -> sprite);
            buffers.endLastBatch();
        }

        assertTrue(poses.clear(), "the renderer restores the caller's pose stack");
        assertEquals(240, buffers.vertices(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS)),
                "housing, two cheeks, mantlet and two parts per barrel");
        assertEquals(144, buffers.vertices(RenderType.lightning()), "three charge strips and three heated barrels");
        RenderType flash = RenderType.eyes(new ResourceLocation("voidcraft", "textures/effect/flak_fx_add.png"));
        RenderType smoke = RenderType.entityTranslucent(
                new ResourceLocation("voidcraft", "textures/effect/flak_fx.png"));
        assertEquals(384, buffers.vertices(flash), "muzzle flash from all three barrels");
        assertEquals(72, buffers.vertices(smoke), "muzzle smoke from all three barrels");
    }

    @Test
    void theTwoBigTurretsAreDrawnFromTheirMeshesAtEveryDistance() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = FlakTurretMeshTest.shipped(grade);
            for (FlakTurretLod lod : FlakTurretLod.values()) {
                var buffers = new HeadlessBuffers();
                var poses = new PoseStack();
                try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
                    var sprite = new TestSprite(contents);
                    FlakCannonRenderer.draw(new FlakTurretClientState.Mount(UP, grade), firing(grade, 60, 1.0, 1.0),
                            poses, buffers, 0xF000F0, 0, lod, id -> sprite);
                    buffers.endLastBatch();
                }
                assertTrue(poses.clear(), "the renderer restores the caller's pose stack");
                assertEquals(4 * mesh.faceCount(lod), buffers.vertices(SOLID), grade + " at " + lod);
                assertEquals(lod.drawsGlow(), buffers.vertices(RenderType.lightning()) > 0, grade + " at " + lod);
                assertEquals(lod.drawsFlashDetail(), buffers.vertices(SMOKE) > 0, grade + "'s smoke at " + lod);
                assertTrue(buffers.vertices(FLASH) > 0, grade + " shows that it fires at " + lod);
            }
        }
    }

    @Test
    void everyClassFlashesAtEachBarrelItFires() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            int barrels = FlakTurretMotion.spec(grade).barrels();
            int all = drawn(grade, firing(grade, 60, 1.0, 0.0), FlakTurretLod.NEAR).of(FLASH).size();
            for (int barrel = 0; barrel < barrels; barrel++) {
                assertEquals(all / barrels, drawn(grade, shot(grade, 60, barrel, 0.0), FlakTurretLod.NEAR).of(FLASH)
                        .size(), grade + "'s barrel " + barrel);
            }
        }
    }

    @Test
    void aShotMovesAndLightsOnlyTheBarrelItLeft() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = FlakTurretMeshTest.shipped(grade);
            long perBarrel = 4 * mesh.faces().get(FlakTurretMesh.Part.BARREL).stream()
                    .filter(face -> face.drawnAt(FlakTurretLod.NEAR)).count();
            Recording still = drawn(grade, firing(grade, 60, -1.0, 0.0), FlakTurretLod.NEAR);
            Set<List<Long>> flashes = new HashSet<>();
            for (int barrel = 0; barrel < mesh.barrels().size(); barrel++) {
                Recording shot = drawn(grade, shot(grade, 60, barrel, 3.0), FlakTurretLod.NEAR);
                long moved = 0;
                for (int i = 0; i < still.of(SOLID).size(); i++) {
                    double back = still.of(SOLID).get(i).to(shot.of(SOLID).get(i));
                    if (back > 1e-5) {
                        assertEquals(3.0 / 16.0, back, 1e-4, "it slides back by its recoil");
                        moved++;
                    }
                }
                assertEquals(perBarrel, moved, grade + "'s barrel " + barrel + " alone recoils");
                assertTrue(shot.of(RenderType.lightning()).size() > still.of(RenderType.lightning()).size(),
                        "the barrel glows");
                double[] at = middle(shot.of(FLASH));
                flashes.add(List.of(Math.round(at[0] * 1000), Math.round(at[1] * 1000), Math.round(at[2] * 1000)));
            }
            assertEquals(mesh.barrels().size(), flashes.size(), "each barrel flashes at its own bore, in both rows");
        }
    }

    @Test
    void theFlashLeavesTheBoreWhereTheBarrelPoints() throws IOException {
        for (ComponentGrade grade : BIG) {
            FlakTurretMesh mesh = FlakTurretMeshTest.shipped(grade);
            for (double elevation : new double[] {FlakTurretMotion.spec(grade).minElevationDegrees(), 90.0}) {
                double up = Math.sin(Math.toRadians(elevation));
                double ahead = Math.cos(Math.toRadians(elevation));
                double[] bore = middle(drawn(grade, firing(grade, elevation, 0.0, 0.0), FlakTurretLod.FAR).of(FLASH));
                double[] axis = {0, 0};
                for (FlakTurretMesh.Barrel barrel : mesh.barrels()) {
                    axis[0] += barrel.x() / mesh.barrels().size();
                    axis[1] += barrel.y() / mesh.barrels().size();
                }
                double y = bore[1] * 16 - 8 - mesh.trunnion().y();
                double z = bore[2] * 16 - 8 - mesh.trunnion().z();
                assertEquals(8 + axis[0], bore[0] * 16, 0.01, "straight ahead of the guns");
                assertEquals(axis[1], y * ahead - z * up, 0.01, "in line with the barrels at " + elevation);
                assertTrue(y * up + z * ahead >= mesh.muzzle(), "past the end of the barrels at " + elevation);
            }
        }
    }

    @Test
    void theCapacitorsFillCellByCellAndTurnAmberOnATarget() {
        for (ComponentGrade grade : BIG) {
            int before = -1;
            for (double charge : new double[] {0.0, 0.2, 0.5, 1.0}) {
                int lit = drawn(grade, pose(grade, 60, charge, false), FlakTurretLod.NEAR).of(RenderType.lightning())
                        .size();
                assertTrue(lit > before, grade + " lights more cells at " + charge);
                before = lit;
            }
            Recording charged = drawn(grade, pose(grade, 60, 1.0, false), FlakTurretLod.NEAR);
            Recording tracking = drawn(grade, pose(grade, 60, 1.0, true), FlakTurretLod.NEAR);
            assertTrue(charged.of(RenderType.lightning()).stream().allMatch(v -> v.blue > v.red), "blue at rest");
            assertTrue(tracking.of(RenderType.lightning()).stream().allMatch(v -> v.red > v.blue), "amber on a target");
            assertTrue(tracking.of(RenderType.lightning()).size() > charged.of(RenderType.lightning()).size(),
                    grade + "'s sensor lights while it follows a target");
        }
    }

    @Test
    void reducedFlashingDimsEveryClassesMuzzleFlash() {
        AccessibilityConfig d = AccessibilityConfig.defaults();
        for (ComponentGrade grade : ComponentGrade.values()) {
            accessibility(d);
            int full = brightness(drawn(grade, firing(grade, 60, 0.5, 0.0), FlakTurretLod.NEAR));
            accessibility(new AccessibilityConfig(d.motionReduced(), true, d.shakeReduced(), d.volumeScale(),
                    d.colorSafePalette(), d.textAlternatives()));
            int reduced = brightness(drawn(grade, firing(grade, 60, 0.5, 0.0), FlakTurretLod.NEAR));
            assertEquals(0.45, (double) reduced / full, 0.02, grade.toString());
        }
    }

    @Test
    void theBigClassesFlashInTheirOwnColours() {
        Set<List<Integer>> colours = new HashSet<>();
        for (ComponentGrade grade : List.of(ComponentGrade.CAPITAL, BIG.get(0), BIG.get(1))) {
            Set<Integer> flash = new HashSet<>();
            drawn(grade, firing(grade, 60, 0.0, 0.0), FlakTurretLod.NEAR).of(FLASH)
                    .forEach(v -> flash.add(v.red << 16 | v.green << 8 | v.blue));
            assertTrue(colours.add(flash.stream().sorted().toList()), grade + " has a flash of its own");
        }
    }

    @Test
    void aTurretWhoseFileIsMissingIsNotDrawnAndHarmsNothing() {
        FlakCannonRenderer.use(Map.of());
        for (ComponentGrade grade : BIG) {
            assertEquals(Map.of(), drawn(grade, firing(grade, 60, 0.0, 1.0), FlakTurretLod.NEAR).vertices);
        }
    }

    @Test
    void theItemShowsTheWholeGunAtRest() throws IOException {
        for (ComponentGrade grade : BIG) {
            var recording = new Recording();
            var poses = new PoseStack();
            try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
                var sprite = new TestSprite(contents);
                FlakCannonRenderer.drawItemTurret(grade, poses, recording, 0xF000F0, 0, id -> sprite);
            }
            assertTrue(poses.clear());
            assertEquals(4 * FlakTurretMeshTest.shipped(grade).faceCount(FlakTurretLod.NEAR),
                    recording.of(SOLID).size(), grade + "'s item has its gun, every barrel of it");
            assertEquals(Set.of(SOLID), recording.vertices.keySet(), "nothing glows or fires in a slot");
        }
    }

    @Test
    void aTurretIsDrawnOnceInAPassAndAgainFromAnotherCamera() {
        var poses = new PoseStack();
        poses.translate(3.0, 4.0, 5.0);
        assertTrue(FlakCannonRenderer.firstTime(7L, poses));
        assertFalse(FlakCannonRenderer.firstTime(7L, poses), "Minecraft draws it for its section and for the level");
        assertTrue(FlakCannonRenderer.firstTime(8L, poses), "another turret");
        poses.translate(0.0, 0.0, 1.0);
        assertTrue(FlakCannonRenderer.firstTime(7L, poses), "a viewscreen's camera");
    }

    @Test
    void onlyTheTurretsThatReachPastTheirBlockAreMeshes() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(BIG.contains(grade), FlakCannonRenderer.isMesh(grade), grade.toString());
        }
    }

    private static FlakTurretClientState.Pose pose(ComponentGrade grade, double elevation, double charge,
            boolean tracking) {
        double[] none = new double[FlakTurretMotion.spec(grade).barrels()];
        double[] never = new double[none.length];
        Arrays.fill(never, -1.0);
        return new FlakTurretClientState.Pose(0, elevation, none, none, 0.0, charge, tracking, never);
    }

    /** Every barrel fired the same time ago, a full charge aside. */
    private static FlakTurretClientState.Pose firing(ComponentGrade grade, double elevation, double since,
            double heat) {
        double[] shots = new double[FlakTurretMotion.spec(grade).barrels()];
        double[] hot = new double[shots.length];
        Arrays.fill(shots, since);
        Arrays.fill(hot, heat);
        return new FlakTurretClientState.Pose(0, elevation, new double[shots.length], hot, 0.0, 0.5, false, shots);
    }

    /** One barrel has just fired. */
    private static FlakTurretClientState.Pose shot(ComponentGrade grade, double elevation, int barrel,
            double recoil) {
        FlakTurretClientState.Pose pose = firing(grade, elevation, -1.0, 0.0);
        pose.sinceShot()[barrel] = 0.5;
        pose.recoil()[barrel] = recoil;
        pose.heat()[barrel] = 1.0;
        return pose;
    }

    private static Recording drawn(ComponentGrade grade, FlakTurretClientState.Pose pose, FlakTurretLod lod) {
        var recording = new Recording();
        try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
            var sprite = new TestSprite(contents);
            FlakCannonRenderer.draw(new FlakTurretClientState.Mount(UP, grade), pose, new PoseStack(), recording,
                    0xF000F0, 0, lod, id -> sprite);
        }
        return recording;
    }

    private static double[] middle(List<Vertex> vertices) {
        double[] sum = new double[3];
        for (Vertex v : vertices) {
            sum[0] += v.x / vertices.size();
            sum[1] += v.y / vertices.size();
            sum[2] += v.z / vertices.size();
        }
        return sum;
    }

    private static int brightness(Recording recording) {
        return recording.of(FLASH).stream().mapToInt(v -> v.red + v.green + v.blue).sum();
    }

    /** Sets the player's settings without writing them to the config folder. */
    private static void accessibility(AccessibilityConfig config) {
        try {
            Field current = AccessibilityHolder.class.getDeclaredField("current");
            current.setAccessible(true);
            current.set(null, config);
        } catch (ReflectiveOperationException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private record Vertex(double x, double y, double z, int red, int green, int blue) {
        double to(Vertex other) {
            return Math.sqrt((x - other.x) * (x - other.x) + (y - other.y) * (y - other.y)
                    + (z - other.z) * (z - other.z));
        }
    }

    /** Keeps every vertex by layer. */
    private static final class Recording implements MultiBufferSource {
        private final Map<RenderType, List<Vertex>> vertices = new HashMap<>();

        List<Vertex> of(RenderType type) {
            return vertices.getOrDefault(type, List.of());
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            return new VertexConsumer() {
                private double x;
                private double y;
                private double z;
                private int rgb;

                @Override
                public VertexConsumer vertex(double atX, double atY, double atZ) {
                    x = atX;
                    y = atY;
                    z = atZ;
                    return this;
                }

                @Override
                public VertexConsumer color(int red, int green, int blue, int alpha) {
                    rgb = red << 16 | green << 8 | blue;
                    return this;
                }

                @Override
                public VertexConsumer uv(float u, float v) {
                    return this;
                }

                @Override
                public VertexConsumer overlayCoords(int u, int v) {
                    return this;
                }

                @Override
                public VertexConsumer uv2(int u, int v) {
                    return this;
                }

                @Override
                public VertexConsumer normal(float nx, float ny, float nz) {
                    return this;
                }

                @Override
                public void endVertex() {
                    vertices.computeIfAbsent(type, layer -> new ArrayList<>())
                            .add(new Vertex(x, y, z, rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF));
                }

                @Override
                public void defaultColor(int red, int green, int blue, int alpha) {
                    // No layer of a turret has one.
                }

                @Override
                public void unsetDefaultColor() {
                    // No layer of a turret has one.
                }
            };
        }
    }

    private static final class TestSprite extends TextureAtlasSprite {
        TestSprite(SpriteContents contents) {
            super(InventoryMenu.BLOCK_ATLAS, contents, 16, 16, 0, 0);
        }
    }

    /** Uses Minecraft's shared builder and format switching, and collects vertices before the OpenGL upload. */
    private static final class HeadlessBuffers extends MultiBufferSource.BufferSource {
        private final Map<RenderType, Integer> vertices = new HashMap<>();

        HeadlessBuffers() {
            super(new BufferBuilder(1024), Map.of());
        }

        @Override
        public void endBatch(RenderType type) {
            if (lastState.filter(type::equals).isPresent() && startedBuffers.remove(builder)) {
                BufferBuilder.RenderedBuffer rendered = builder.end();
                vertices.merge(type, rendered.drawState().vertexCount(), Integer::sum);
                rendered.release();
                lastState = Optional.empty();
            }
        }

        int vertices(RenderType type) {
            return vertices.getOrDefault(type, 0);
        }
    }
}
