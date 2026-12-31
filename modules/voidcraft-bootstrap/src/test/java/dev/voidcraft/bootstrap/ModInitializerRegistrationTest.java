package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.transporter.TransporterCondition;
import dev.voidcraft.adapter.fabric.transporter.TransporterIds;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The mod initializer runs to the end against Minecraft's real registries, and every block it registers is one the
 * game can build and draw.
 *
 * <p>PR #592 crashed every client and server at start: {@code TransporterRegistrations} gave the transporter inhibitor,
 * a plain block with no {@code condition} state, the same properties as the transporter machines, whose light reads
 * {@code condition}. Minecraft computes every state's light in the block's constructor, so building the block threw
 * ({@code Cannot get property condition as it does not exist in Block{minecraft:air}}) and the mod's initializer
 * never finished. No test ran that registration: the in-process suites never build Minecraft blocks, and
 * {@code ConsoleBlockEntityRegistrationTest} registers only the bridge consoles.
 *
 * <p>This test bootstraps vanilla, reopens the built-in registries as they stand while Fabric runs a mod's
 * initializer, runs the production {@link VoidcraftBootstrap#onInitialize()} into them, and freezes them again, which
 * also proves every block and item made was registered. Then it checks each transporter block's look and light, and
 * every {@code voidcraft:} block state against its blockstate file in both directions: a file naming a property the
 * block lacks, and a state no variant draws. It changes the JVM's registries, so it is tagged {@code registry} and
 * runs in a JVM of its own in {@code ./gradlew registryTest}.
 */
@Tag("registry")
class ModInitializerRegistrationTest {

    private static Throwable initializerFailure;

    @TempDir
    static Path configDirectory;

    @BeforeAll
    static void runTheModInitializer() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            // Every registry whose entries Minecraft gives intrusive holders, as Fabric's launch leaves them while
            // mods initialize: Voidcraft makes blocks, items and entity types (the seat), and the others are reopened
            // so a registration added later is not refused by the harness rather than by the game.
            for (Registry<?> intrusive : List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM,
                    BuiltInRegistries.ENTITY_TYPE, BuiltInRegistries.FLUID, BuiltInRegistries.GAME_EVENT)) {
                setField(intrusive, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            }
            try {
                new VoidcraftBootstrap().initialize(configDirectory);
            } catch (Throwable failure) {
                initializerFailure = failure;
            }
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                registry.freeze();
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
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
    @DisplayName("the mod initializer runs to the end")
    void theInitializerFinishes() {
        if (initializerFailure != null) {
            throw new AssertionError("VoidcraftBootstrap.onInitialize threw", initializerFailure);
        }
        long blocks = BuiltInRegistries.BLOCK.keySet().stream().filter(id -> id.getNamespace().equals("voidcraft"))
                .count();
        assertTrue(blocks > 100, "the initializer registered Voidcraft's blocks, saw " + blocks);
    }

    @Test
    void projectorUsesOneServedArmorySlotAndPreservesItemHistory() {
        assertInitialized();
        var id = new ResourceLocation("voidcraft", "personal_shield_projector");
        var item = new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.get(id));
        assertTrue(item.getItem() instanceof dev.voidcraft.adapter.fabric.personal.ProjectorItem);
        assertEquals(1, item.getMaxStackSize());
        var tag = item.getOrCreateTagElement("voidcraft_aegis");
        tag.putUUID("id", new java.util.UUID(23, 71));
        tag.putLong("lock", 200);
        tag.putInt("field", 3500);
        var before = item.copy();
        var rack = new dev.voidcraft.adapter.fabric.personal.ArmoryRackBlockEntity(
                net.minecraft.core.BlockPos.ZERO, BuiltInRegistries.BLOCK.get(
                        new ResourceLocation("voidcraft", "phaser_armory")).defaultBlockState());
        assertTrue(rack.canPlaceItem(0, item));
        rack.setItem(0, item);
        rack.setItem(1, new net.minecraft.world.item.ItemStack(item.getItem()));
        assertEquals(2, rack.demandWatts(10));
        rack.deliver(0, 10);
        assertEquals(0, tag.getInt("charge"));
        rack.deliver(1, 11);
        assertEquals(500, tag.getInt("charge"));
        assertEquals(3500, tag.getInt("field"));
        assertEquals(200, tag.getLong("lock"));
        assertTrue(dev.voidcraft.adapter.fabric.personal.ProjectorItem.sameEquipment(before, item));
        assertTrue(rack.getItem(1).getTagElement("voidcraft_aegis") == null);
        tag.putInt("charge", 299900);
        rack.deliver(1, 12);
        assertEquals(300000, tag.getInt("charge"));
        assertEquals(1, rack.demandWatts(13));
        var restored = net.minecraft.world.item.ItemStack.of(item.save(new net.minecraft.nbt.CompoundTag()));
        assertTrue(dev.voidcraft.adapter.fabric.personal.ProjectorItem.sameEquipment(item, restored));
        restored.getOrCreateTagElement("voidcraft_aegis").putUUID("id", new java.util.UUID(42, 171));
        assertTrue(!dev.voidcraft.adapter.fabric.personal.ProjectorItem.sameEquipment(item, restored));
    }

    @Test
    @DisplayName("the AX-07 sound registry and sounds.json contain exactly the same events")
    void everyAxSoundIsRegistered() {
        assertInitialized();
        Set<String> declared = jsonAsset("assets/voidcraft/sounds.json").orElseThrow().keySet().stream()
                .filter(path -> path.startsWith("ax07.")).collect(Collectors.toSet());
        Set<String> registered = BuiltInRegistries.SOUND_EVENT.keySet().stream()
                .filter(id -> id.getNamespace().equals("voidcraft") && id.getPath().startsWith("ax07."))
                .map(ResourceLocation::getPath).collect(Collectors.toSet());
        assertFalse(declared.isEmpty(), "no AX-07 sounds declared");
        assertEquals(declared, registered);
    }

    @Test
    @DisplayName("every transporter id names a registered block with its item, or an item (communicator, scrambler)")
    void everyTransporterIdIsRegistered() throws IllegalAccessException {
        assertInitialized();
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (Field field : TransporterIds.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != ResourceLocation.class) {
                continue;
            }
            ResourceLocation id = (ResourceLocation) field.get(null);
            checked++;
            if (id.equals(TransporterIds.COMMUNICATOR) || id.equals(TransporterIds.SCRAMBLER)) {
                if (BuiltInRegistries.ITEM.get(id) == Items.AIR) {
                    failures.add(id + ": the item is not registered");
                }
                if (BuiltInRegistries.BLOCK.containsKey(id)) {
                    failures.add(id + ": an item-only id names a block too");
                }
                continue;
            }
            Block block = BuiltInRegistries.BLOCK.get(id);
            if (block == Blocks.AIR) {
                failures.add(id + ": not a registered block");
                continue;
            }
            if (id.equals(TransporterIds.BRIG_FIELD)) {
                // The cage is raised by its receiver, never placed by hand: a block with no item.
                if (BuiltInRegistries.ITEM.containsKey(id)) {
                    failures.add(id + ": the brig field must not have an item");
                }
                continue;
            }
            Item item = BuiltInRegistries.ITEM.get(id);
            if (!(item instanceof BlockItem held) || held.getBlock() != block) {
                failures.add(id + ": no block item places it");
            }
        }
        if (!failures.isEmpty()) {
            fail("transporter registrations missing:\n  " + String.join("\n  ", failures));
        }
        assertTrue(checked >= 9, "the transporter ids were read, saw " + checked);
    }

    @Test
    @DisplayName("a transporter block's light follows its condition, and the inhibitor has neither")
    void transporterLightFollowsCondition() {
        assertInitialized();
        List<String> failures = new ArrayList<>();
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!id.getNamespace().equals("voidcraft") || !id.getPath().startsWith("transporter_")
                    && !id.getPath().startsWith("pattern_buffer")) {
                continue;
            }
            if (id.getPath().equals("transporter_console")) {
                // The console is a bridge station (BridgeRegistrations): its light is its alert level's.
                continue;
            }
            Block block = BuiltInRegistries.BLOCK.get(id);
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                int expected = state.hasProperty(TransporterCondition.PROPERTY)
                        ? state.getValue(TransporterCondition.PROPERTY).light() : 0;
                if (state.getLightEmission() != expected) {
                    failures.add(state + ": light " + state.getLightEmission() + ", expected " + expected);
                }
            }
        }
        if (!failures.isEmpty()) {
            fail("transporter states with the wrong light:\n  " + String.join("\n  ", failures));
        }
        Block inhibitor = BuiltInRegistries.BLOCK.get(TransporterIds.INHIBITOR);
        assertNotEquals(Blocks.AIR, inhibitor, "the inhibitor is registered");
        assertTrue(inhibitor.defaultBlockState().hasProperty(TransporterCondition.PROPERTY),
                "the inhibitor is lit while it is on and served (ADR-0152 Amendment 15), so it has a condition");
        assertEquals(TransporterCondition.OFFLINE, BuiltInRegistries.BLOCK.get(TransporterIds.CORE).defaultBlockState()
                .getValue(TransporterCondition.PROPERTY), "a placed core starts dark");
    }

    @Test
    @DisplayName("every voidcraft block state is drawn by its blockstate file, which names only its properties")
    void blockstateFilesMatchTheirBlocks() {
        assertInitialized();
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!id.getNamespace().equals("voidcraft")) {
                continue;
            }
            Block block = BuiltInRegistries.BLOCK.get(id);
            Optional<JsonObject> file = blockstateFile(id);
            if (file.isEmpty()) {
                failures.add(id + ": no blockstates/" + id.getPath() + ".json");
                continue;
            }
            checked++;
            Map<String, Property<?>> properties = new HashMap<>();
            for (Property<?> property : block.getStateDefinition().getProperties()) {
                properties.put(property.getName(), property);
            }
            if (file.get().has("variants")) {
                List<Map<String, String>> variants = new ArrayList<>();
                for (String key : file.get().getAsJsonObject("variants").keySet()) {
                    Map<String, String> condition = parse(key);
                    for (Map.Entry<String, String> part : condition.entrySet()) {
                        Property<?> property = properties.get(part.getKey());
                        if (property == null) {
                            failures.add(id + ": variant '" + key + "' names '" + part.getKey()
                                    + "', which the block does not have (it has " + properties.keySet() + ")");
                        } else if (property.getValue(part.getValue()).isEmpty()) {
                            failures.add(id + ": variant '" + key + "' gives " + part.getKey() + " the value '"
                                    + part.getValue() + "', which it cannot take");
                        }
                    }
                    variants.add(condition);
                }
                for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                    if (variants.stream().noneMatch(variant -> matches(state, variant))) {
                        failures.add(id + ": no variant draws " + state);
                        break;
                    }
                }
            } else if (file.get().has("multipart")) {
                for (JsonElement part : file.get().getAsJsonArray("multipart")) {
                    JsonObject when = part.getAsJsonObject().getAsJsonObject("when");
                    if (when == null) {
                        continue;
                    }
                    for (String name : names(when)) {
                        if (!properties.containsKey(name)) {
                            failures.add(id + ": a multipart case names '" + name
                                    + "', which the block does not have");
                        }
                    }
                }
            } else {
                failures.add(id + ": its blockstate file has neither variants nor multipart");
            }
        }
        if (!failures.isEmpty()) {
            fail("blockstate files that do not match their blocks:\n  " + String.join("\n  ", failures));
        }
        assertTrue(checked > 100, "every voidcraft block's file was read, saw " + checked);
    }

    private static void assertInitialized() {
        if (initializerFailure != null) {
            throw new AssertionError("the mod initializer did not finish, so nothing it registers can be checked",
                    initializerFailure);
        }
    }

    private static Optional<JsonObject> blockstateFile(ResourceLocation id) {
        return jsonAsset("assets/" + id.getNamespace() + "/blockstates/" + id.getPath() + ".json");
    }

    private static Optional<JsonObject> jsonAsset(String path) {
        InputStream stream = ModInitializerRegistrationTest.class.getClassLoader().getResourceAsStream(path);
        if (stream == null) {
            return Optional.empty();
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return Optional.of(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("cannot read " + path, failure);
        }
    }

    /** A variant key, {@code a=1,b=2}, or {@code ""} for none. */
    private static Map<String, String> parse(String key) {
        Map<String, String> condition = new HashMap<>();
        if (key.isEmpty()) {
            return condition;
        }
        for (String part : key.split(",")) {
            String[] pair = part.split("=", 2);
            condition.put(pair[0], pair.length > 1 ? pair[1] : "");
        }
        return condition;
    }

    private static boolean matches(BlockState state, Map<String, String> variant) {
        for (Map.Entry<String, String> part : variant.entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(part.getKey());
            if (property == null || !valueName(state, property).equals(part.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    /** The property names a multipart {@code when} reads, through {@code OR} and {@code AND} lists. */
    private static List<String> names(JsonObject when) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : when.entrySet()) {
            if ((entry.getKey().equals("OR") || entry.getKey().equals("AND")) && entry.getValue().isJsonArray()) {
                for (JsonElement inner : entry.getValue().getAsJsonArray()) {
                    names.addAll(names(inner.getAsJsonObject()));
                }
            } else {
                names.add(entry.getKey());
            }
        }
        return names;
    }
}
