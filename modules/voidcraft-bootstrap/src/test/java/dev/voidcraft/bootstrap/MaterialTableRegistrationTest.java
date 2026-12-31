package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.MaterialTables;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Walks the real block registry, with every Voidcraft block in it, and holds the ship engine's material table against
 * what the game says today: ADR-0175's strengths through the catalog the game uses, and the weight files. It changes
 * the registries of its JVM, so it runs in {@code ./gradlew registryTest}.
 */
@Tag("registry")
class MaterialTableRegistrationTest {

    private static final List<String> WEIGHT_FILES = List.of("voidcraft_five_class.json",
            "voidcraft_breach_field.json");
    private static final double UNBREAKABLE = 1e12;

    private final MaterialTable today = MaterialTables.named(MaterialTables.TODAY);

    @TempDir
    static Path configDirectory;

    @BeforeAll
    static void registerEverything() throws ReflectiveOperationException {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                open(registry, "frozen", false);
            }
            for (Registry<?> held : List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM,
                    BuiltInRegistries.ENTITY_TYPE, BuiltInRegistries.FLUID, BuiltInRegistries.GAME_EVENT)) {
                open(held, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            }
            new VoidcraftBootstrap().initialize(configDirectory);
            BuiltInRegistries.REGISTRY.forEach(Registry::freeze);
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    private static void open(Object registry, String name, Object value) throws ReflectiveOperationException {
        Field field = MappedRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(registry, value);
    }

    private static List<ResourceLocation> blocks(String namespace) {
        return BuiltInRegistries.BLOCK.keySet().stream().filter(id -> id.getNamespace().equals(namespace)).sorted()
                .toList();
    }

    @Test
    @DisplayName("no Voidcraft block falls to the named default")
    void everyVoidcraftBlockHasARow() {
        List<ResourceLocation> ours = blocks("voidcraft");
        assertTrue(ours.size() > 100, "the registry holds " + ours.size() + " Voidcraft blocks");
        List<String> missing = ours.stream().filter(id -> today.find(type(id), Place.HULL).isEmpty())
                .map(ResourceLocation::toString).toList();
        assertEquals(List.of(), missing, "blocks without a row in materials.csv");
    }

    @Test
    @DisplayName("every row has the strengths of ADR-0175")
    void strengthsAreThoseOfTheGame() {
        MechanicalMaterialCatalog catalog = new MechanicalMaterialCatalog(LabShips.components());
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (String namespace : List.of("voidcraft", "minecraft")) {
            for (ResourceLocation id : blocks(namespace)) {
                Optional<Integer> number = today.find(type(id), Place.HULL);
                if (number.isEmpty()) {
                    continue;
                }
                checked++;
                String expected = expected(catalog, BuiltInRegistries.BLOCK.get(id), type(id));
                String found = numbers(today.row(number.get()));
                if (!expected.equals(found)) {
                    wrong.add(id + ": the table says " + found + ", the game says " + expected);
                }
            }
        }
        assertTrue(checked > 1_000, "only " + checked + " blocks have a row");
        assertEquals(List.of(), wrong);
    }

    private static String expected(MechanicalMaterialCatalog catalog, Block block, BlockTypeId type) {
        BlockState state = block.defaultBlockState();
        boolean solid = !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
        var found = catalog.resolve(new Sample(type, solid, block.defaultDestroyTime(), block.getExplosionResistance()),
                false);
        if (found instanceof MechanicalMaterialCatalog.Deformable known) {
            var profile = known.profile();
            return "yes " + (double) profile.staticYieldPa() + " " + (double) profile.impactYieldPa() + " "
                    + (double) profile.shearYieldPa() + " " + (double) profile.crushWork().value() + " "
                    + (double) profile.shearWork().value() + " " + profile.frictionBasisPoints() / 1e4;
        }
        return found == MechanicalMaterialCatalog.Barrier.RIGID ? "never breaks" : "touches nothing";
    }

    private static String numbers(MaterialRow row) {
        if (!row.touches()) {
            return "touches nothing";
        }
        return row.crushWork() >= UNBREAKABLE ? "never breaks" : "yes " + row.staticStrength() + " "
                + row.impactStrength() + " " + row.shearStrength() + " " + row.crushWork() + " " + row.tearWork() + " "
                + row.grip();
    }

    @Test
    @DisplayName("today's weights are those of our weight files, and 1,000 kg without one")
    void weightsAreThoseOfTheGame() throws IOException {
        Map<String, Double> given = new HashMap<>();
        for (String file : WEIGHT_FILES) {
            try (InputStream in = VoidcraftBootstrap.class.getResourceAsStream("/data/valkyrienskies/vs_mass/" + file);
                    Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                for (JsonElement entry : JsonParser.parseReader(reader).getAsJsonArray()) {
                    JsonObject object = entry.getAsJsonObject();
                    given.put(object.get("block").getAsString(), object.get("mass").getAsDouble());
                }
            }
        }
        assertTrue(given.size() > 50, "the weight files name " + given.size() + " blocks");
        List<String> wrong = new ArrayList<>();
        for (ResourceLocation id : blocks("voidcraft")) {
            double game = given.getOrDefault(id.toString(), 1_000.0);
            double table = today.find(type(id), Place.HULL).map(number -> today.row(number).kilograms()).orElse(-1.0);
            if (game != table) {
                wrong.add(id + " weighs " + game + " kg in the game and " + table + " in the table");
            }
        }
        assertEquals(List.of(), wrong);
    }

    private static BlockTypeId type(ResourceLocation id) {
        return new BlockTypeId(id.getNamespace(), id.getPath());
    }
}
