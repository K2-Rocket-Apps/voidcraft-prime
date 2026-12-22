package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlock;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlockEntity;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponRegistrations;
import dev.voidcraft.client.weapon.FlakBurstPlan;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every flak cannon the mod registers is drawn with a turret of its own class.
 *
 * <p>The supercapital and strategic cannons (ADR-0174) were registered, fired and had turret shapes, but the renderer
 * found a block's class in a list of three comparisons that nobody added them to, so both stood in the game as a bare
 * base with no gun. This test reads the blocks from the registry the production registration fills, not from a list of
 * its own, so a sixth class fails here by itself. It reopens the built-in registries as
 * {@code ConsoleBlockEntityRegistrationTest} does and so runs in {@code ./gradlew registryTest}, in its own JVM.
 */
@Tag("registry")
class FlakCannonRegistrationTest {

    /** Every flak cannon in the block registry, by its path. */
    private static final Map<String, Block> CANNONS = new TreeMap<>();

    @BeforeAll
    static void registerIntoTheRealRegistries() {
        VanillaRegistries.bootstrap();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            setField(registry, "frozen", false);
        }
        setField(BuiltInRegistries.BLOCK, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
        WeaponRegistrations.registerAll();
        for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
            registry.freeze();
        }
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof FlakCannonBlock) {
                CANNONS.put(BuiltInRegistries.BLOCK.getKey(block).getPath(), block);
            }
        }
        // Fabric's own registry callback does this in the game: it is how a block finds its item.
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof BlockItem blockItem) {
                blockItem.registerBlocks(Item.BY_BLOCK, item);
            }
        }
        FlakCannonRenderer.registerAll();
    }

    private static void setField(Object registry, String name, Object value) {
        try {
            Field field = MappedRegistry.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(registry, value);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("cannot reopen " + registry + " (" + name + ")", exception);
        }
    }

    @Test
    @DisplayName("every registered flak cannon resolves to the class its id names")
    void everyRegisteredFlakCannonResolvesToItsClass() {
        Map<String, ComponentGrade> expected = new TreeMap<>();
        Map<String, ComponentGrade> resolved = new TreeMap<>();
        for (ComponentGrade grade : ComponentGrade.values()) {
            expected.put(grade == ComponentGrade.STANDARD ? "flak_cannon"
                    : "flak_cannon_" + grade.name().toLowerCase(Locale.ROOT), grade);
        }
        CANNONS.forEach((path, block) -> resolved.put(path, FlakCannonRenderer.gradeOf(block)));
        assertEquals(expected, resolved, "a cannon with no class here has no turret in the game");
    }

    @Test
    @DisplayName("every registered flak cannon gives the renderer a mount in every facing")
    void everyFacingOfEveryCannonHasAMount() {
        List<String> missing = new ArrayList<>();
        CANNONS.forEach((path, block) -> {
            for (Direction facing : Direction.values()) {
                FlakTurretClientState.Mount mount = FlakCannonRenderer.mountOf(
                        block.defaultBlockState().setValue(WeaponMountBlock.FACING, facing));
                if (mount == null || mount.facing() != facing.get3DDataValue()
                        || FlakTurretMotion.spec(mount.grade()).grade() != mount.grade()) {
                    missing.add(path + " facing " + facing + ": " + mount);
                }
            }
        });
        assertEquals(List.of(), missing);
    }

    @Test
    @DisplayName("a block that is no flak cannon has no flak class, even one of a class")
    void otherBlocksHaveNoFlakClass() {
        assertNull(FlakCannonRenderer.gradeOf(Blocks.STONE));
        assertNull(FlakCannonRenderer.gradeOf(WeaponRegistrations.PHASER_ARRAY_CAPITAL_BLOCK));
        assertNull(FlakCannonRenderer.mountOf(Blocks.STONE.defaultBlockState()));
    }

    @Test
    @DisplayName("the items of the two classes whose turrets are meshes are drawn with their guns")
    void theBigCannonsItemsHaveTheirOwnRenderer() {
        CANNONS.forEach((path, block) -> assertEquals(FlakCannonRenderer.isMesh(FlakCannonRenderer.gradeOf(block)),
                BuiltinItemRendererRegistry.INSTANCE.get(block) != null, path));
        assertNotNull(BuiltinItemRendererRegistry.INSTANCE.get(CANNONS.get("flak_cannon_supercapital")));
        assertNotNull(BuiltinItemRendererRegistry.INSTANCE.get(CANNONS.get("flak_cannon_strategic")));
    }

    @Test
    @DisplayName("only the turrets that reach past their block are drawn while their section is out of view")
    void theBigCannonsAreDrawnOffScreen() {
        FlakCannonRenderer renderer = new FlakCannonRenderer();
        Map<String, Boolean> offScreen = new TreeMap<>();
        CANNONS.forEach((path, block) -> offScreen.put(path, renderer.shouldRenderOffScreen(entity(block))));
        assertEquals(new TreeMap<>(Map.of("flak_cannon", false, "flak_cannon_light", false, "flak_cannon_capital",
                false, "flak_cannon_supercapital", true, "flak_cannon_strategic", true)), offScreen);
    }

    /** Drives the handlers {@link FlakCannonRenderer#registerAll} gave Fabric, in the order a world pass calls them. */
    @Test
    @DisplayName("a turret's light waits for the event after its guns' layer is drawn")
    void lightArrivesOnlyWhenThePassCloses() throws IOException {
        loadTheShippedTurrets();
        double[] four = {1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0};
        FlakTurretClientState.Mount mount = FlakCannonRenderer.mountOf(
                CANNONS.get("flak_cannon_strategic").defaultBlockState());
        FlakTurretClientState.Pose firing =
                new FlakTurretClientState.Pose(0, 60, new double[8], four, 0.0, 1.0, true, four);
        Layers buffers = new Layers();
        WorldRenderContext context = pass(buffers);
        WorldRenderEvents.START.invoker().onStart(context);
        WorldRenderEvents.AFTER_ENTITIES.invoker().afterEntities(context);
        try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
            TextureAtlasSprite sprite = new Sprite(contents);
            FlakCannonRenderer.drawInPass(1L, mount, firing, new PoseStack(), buffers, 0xF000F0, 0, FlakTurretLod.NEAR,
                    id -> sprite);
        }
        assertEquals(Set.of(solid()), buffers.vertices.keySet(), "the guns alone, while the pass is open");
        assertTrue(WorldRenderEvents.BEFORE_BLOCK_OUTLINE.invoker().beforeBlockOutline(context, null),
                "the block outline is still drawn");
        assertTrue(buffers.count(RenderType.lightning()) > 0, "its light, once the guns' layer is on the screen");
        assertEquals(4, buffers.vertices.size(), "guns, glow, smoke and flash: " + buffers.vertices.keySet());
    }

    @Test
    @DisplayName("a big turret Minecraft draws for its section and for the level is drawn once in a pass")
    void aTurretIsDrawnOnceInAWorldPass() throws IOException {
        loadTheShippedTurrets();
        FlakCannonRenderer renderer = new FlakCannonRenderer();
        try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
            TextureAtlasSprite sprite = new Sprite(contents);
            for (String path : List.of("flak_cannon_supercapital", "flak_cannon_strategic")) {
                FlakCannonBlockEntity cannon = entity(CANNONS.get(path));
                int once = FlakTurretMeshTest.shipped(FlakCannonRenderer.gradeOf(CANNONS.get(path)))
                        .faceCount(FlakTurretLod.NEAR) * 4;
                for (int frame = 0; frame < 2; frame++) {
                    Layers buffers = new Layers();
                    WorldRenderEvents.START.invoker().onStart(pass(buffers));
                    for (int time = 0; time < 2; time++) {
                        renderer.render(cannon, 0f, new PoseStack(), buffers, 0xF000F0, 0, FlakBurstPlan.Quality.HIGH,
                                id -> sprite);
                    }
                    assertEquals(once, buffers.count(solid()), path + " in frame " + frame);
                }
            }
        }
    }

    /** The guns' layer: no constant, because its class reads the registries, which are not there until they are filled. */
    private static RenderType solid() {
        return RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS);
    }

    private static void loadTheShippedTurrets() throws IOException {
        FlakCannonRenderer.use(Map.of(
                ComponentGrade.SUPERCAPITAL, FlakTurretMeshTest.shipped(ComponentGrade.SUPERCAPITAL),
                ComponentGrade.STRATEGIC, FlakTurretMeshTest.shipped(ComponentGrade.STRATEGIC)));
    }

    private static FlakCannonBlockEntity entity(Block block) {
        return new FlakCannonBlockEntity(BlockPos.ZERO, block.defaultBlockState());
    }

    /** A world pass as Fabric hands it to the handlers, with these buffers and nothing else. */
    private static WorldRenderContext pass(MultiBufferSource buffers) {
        return (WorldRenderContext) Proxy.newProxyInstance(FlakCannonRegistrationTest.class.getClassLoader(),
                new Class<?>[] {WorldRenderContext.class}, (proxy, method, arguments) -> {
                    assertEquals("consumers", method.getName(), "the renderer needs only the pass's buffers");
                    return buffers;
                });
    }

    /** Counts the vertices each layer gets. */
    private static final class Layers implements MultiBufferSource {
        private final Map<RenderType, Integer> vertices = new HashMap<>();

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            BufferBuilder builder = new BufferBuilder(1 << 16) {
                @Override
                public void endVertex() {
                    super.endVertex();
                    vertices.merge(type, 1, Integer::sum);
                }
            };
            builder.begin(type.mode(), type.format());
            return builder;
        }

        int count(RenderType type) {
            return vertices.getOrDefault(type, 0);
        }
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents contents) {
            super(InventoryMenu.BLOCK_ATLAS, contents, 16, 16, 0, 0);
        }
    }
}
