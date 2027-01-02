package dev.voidcraft.adapter.fabric.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.application.economy.EconomyDesk;
import dev.voidcraft.model.economy.PriceSource;
import dev.voidcraft.model.economy.PriceTable;
import dev.voidcraft.model.economy.RecipeBook;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every vanilla item priced from the game's real recipes and item tags, read from the Minecraft jar exactly as a data
 * pack load reads them. It binds the item tags into the JVM's registry, so it is tagged {@code registry} and runs in
 * a JVM of its own.
 */
@Tag("registry")
class VanillaPricesRegistrationTest {

    private static final Set<String> HAND_ITEMS_WITH_A_RECIPE = Set.of(
            // Raw as found (sheared, mined), though a recipe also makes them; the hand price is the cheaper one.
            "minecraft:white_wool", "minecraft:coal", "minecraft:raw_iron", "minecraft:raw_copper",
            "minecraft:raw_gold", "minecraft:redstone", "minecraft:lapis_lazuli", "minecraft:diamond",
            "minecraft:emerald", "minecraft:wheat", "minecraft:slime_ball", "minecraft:honeycomb",
            "minecraft:dirt", "minecraft:clay_ball", "minecraft:glowstone_dust", "minecraft:quartz",
            "minecraft:prismarine_shard", "minecraft:prismarine_crystals", "minecraft:melon_slice",
            "minecraft:snowball", "minecraft:ice", "minecraft:nether_wart", "minecraft:blackstone",
            "minecraft:basalt", "minecraft:leather", "minecraft:bone", "minecraft:string",
            "minecraft:ancient_debris", "minecraft:cobblestone", "minecraft:cobbled_deepslate", "minecraft:flint",
            "minecraft:sand", "minecraft:red_sand", "minecraft:gravel", "minecraft:end_stone", "minecraft:pumpkin",
            "minecraft:amethyst_shard", "minecraft:netherrack", "minecraft:soul_sand", "minecraft:kelp",
            "minecraft:bamboo", "minecraft:cactus", "minecraft:sugar_cane");

    private static PriceTable table;
    private static RecipeBook book;

    @BeforeAll
    static void priceVanilla() throws Exception {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        Path jar = Path.of(RecipeManager.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Recipe<?>> recipes = new ArrayList<>();
        Map<ResourceLocation, JsonObject> tagFiles = new HashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName();
                if (!name.endsWith(".json")) {
                    continue;
                }
                if (name.startsWith("data/minecraft/recipes/")) {
                    String path = name.substring("data/minecraft/recipes/".length(), name.length() - 5);
                    recipes.add(RecipeManager.fromJson(new ResourceLocation("minecraft", path), read(zip, entry)));
                } else if (name.startsWith("data/minecraft/tags/items/")) {
                    String path = name.substring("data/minecraft/tags/items/".length(), name.length() - 5);
                    tagFiles.put(new ResourceLocation("minecraft", path), read(zip, entry));
                }
            }
        }
        bindItemTags(tagFiles);
        book = RecipeReader.read(recipes, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        table = EconomyDesk.derivePrices(book, EconomyDesk.Settings.defaults(),
                RecipeReader.serverExcluded());
    }

    private static JsonObject read(ZipFile zip, ZipEntry entry) throws Exception {
        try (InputStreamReader reader = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static void bindItemTags(Map<ResourceLocation, JsonObject> files) {
        Map<ResourceLocation, Set<Item>> resolved = new HashMap<>();
        for (ResourceLocation tag : files.keySet()) {
            resolve(tag, files, resolved, new HashSet<>());
        }
        Map<TagKey<Item>, List<Holder<Item>>> bound = new HashMap<>();
        resolved.forEach((tag, items) -> bound.put(TagKey.create(Registries.ITEM, tag), items.stream()
                .map(item -> (Holder<Item>) BuiltInRegistries.ITEM.wrapAsHolder(item)).toList()));
        ((MappedRegistry<Item>) BuiltInRegistries.ITEM).bindTags(bound);
    }

    private static Set<Item> resolve(ResourceLocation tag, Map<ResourceLocation, JsonObject> files,
            Map<ResourceLocation, Set<Item>> done, Set<ResourceLocation> seen) {
        if (done.containsKey(tag)) {
            return done.get(tag);
        }
        Set<Item> items = new HashSet<>();
        JsonObject file = files.get(tag);
        if (file != null && seen.add(tag)) {
            for (JsonElement value : file.getAsJsonArray("values")) {
                String id = value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString()
                        : value.getAsString();
                if (id.startsWith("#")) {
                    items.addAll(resolve(new ResourceLocation(id.substring(1)), files, done, seen));
                } else {
                    BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).ifPresent(items::add);
                }
            }
        }
        done.put(tag, items);
        return items;
    }

    private static long price(String item) {
        return table.unitPrice("minecraft:" + item);
    }

    @Test
    @DisplayName("every vanilla item the server buys has a price; only the excluded ones are refused")
    void everythingSells() {
        List<String> unpriced = book.items().stream().filter(id -> !table.sellable(id)).sorted().toList();
        assertTrue(book.items().size() > 1_100, book.items().size() + " items");
        assertTrue(book.recipes().size() > 1_000, book.recipes().size() + " recipes read");
        for (String id : unpriced) {
            assertTrue(id.endsWith("_spawn_egg") || RecipeReader.serverExcluded().contains(id)
                    || EconomyDesk.standardExclusions().contains(id),
                    id + " has no price and is not excluded");
        }
        assertTrue(!table.sellable("minecraft:pig_spawn_egg"));
        assertTrue(!table.sellable("minecraft:bedrock"));
    }

    @Test
    @DisplayName("crafted goods cost their ingredients and a little more")
    void craftedGoods() {
        assertTrue(price("oak_planks") * 4 > price("oak_log"));
        assertTrue(price("oak_planks") * 4 < price("oak_log") * 1.1);
        assertTrue(price("diamond_pickaxe") > 3 * price("diamond") + 2 * price("stick"));
        assertTrue(price("iron_ingot") > price("raw_iron"));
        assertTrue(price("iron_block") > 9 * price("iron_ingot"));
        assertTrue(price("netherite_ingot") > 4 * price("netherite_scrap") + 4 * price("gold_ingot"));
        assertTrue(price("netherite_sword") > price("diamond_sword") + price("netherite_ingot"),
                "the smithing table's recipes are read");
        assertTrue(price("cake") > 0 && price("beacon") > price("nether_star"));
        assertEquals(PriceSource.RECIPE, table.source("minecraft:netherite_sword"));
        assertEquals(PriceSource.SALVAGE, table.source("minecraft:iron_ore"));
        assertEquals(PriceSource.SALVAGE, table.source("minecraft:deepslate_diamond_ore"));
        assertEquals(PriceSource.HAND, table.source("minecraft:spruce_log"), "a log tag entry prices every log");
    }

    @Test
    @DisplayName("items made the same way still come out at different prices")
    void pricesDiffer() {
        Set<Long> planks = Set.of(price("oak_planks"), price("spruce_planks"), price("birch_planks"),
                price("jungle_planks"), price("acacia_planks"), price("dark_oak_planks"));
        assertTrue(planks.size() >= 5, "plank prices " + planks);
        Map<Long, Long> byPrice = table.prices().values().stream()
                .collect(Collectors.groupingBy(p -> p, Collectors.counting()));
        assertTrue(byPrice.size() > table.size() / 3, byPrice.size() + " distinct prices for " + table.size());
    }

    @Test
    @DisplayName("the hand table names only raw goods: each hand item a recipe makes is one found raw")
    void handTableIsRaw() {
        Set<String> crafted = book.recipes().stream().map(r -> r.output()).collect(Collectors.toSet());
        for (String id : book.items()) {
            if (table.source(id) == PriceSource.HAND && crafted.contains(id)
                    && !id.endsWith("_log") && !id.endsWith("_stem") && !id.endsWith("_wood")
                    && !id.endsWith("_hyphae")
                    // Found in structures; their one recipe copies a template already held.
                    && !id.endsWith("_smithing_template")) {
                assertTrue(HAND_ITEMS_WITH_A_RECIPE.contains(id), id + " is crafted but hand-priced");
            }
        }
    }
}
