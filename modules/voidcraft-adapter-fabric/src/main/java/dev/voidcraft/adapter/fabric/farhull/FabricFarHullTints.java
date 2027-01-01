package dev.voidcraft.adapter.fabric.farhull;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.material.MapColor;

/**
 * Issue #999: how a block looks from kilometres away: its map colour (the small palette vanilla's maps already use),
 * and whether it glows: it emits light, it is glass or a window, or it is an engine or thruster nozzle. An invisible
 * block (air, barrier, light, structure void) is not drawn. Read-only registry lookups, cached by id.
 */
public final class FabricFarHullTints {

    /** Palette bit for a glowing colour; equal to {@code FarHullLevel.LIT}. */
    public static final int LIT = 1 << 24;
    /** The answer for a block that is not drawn. */
    public static final int INVISIBLE = -1;
    private static final int GLASS = 0x8fb8d8;
    private static final String COLOURS = "/voidcraft/far-hull-colours.properties";
    private static final Map<String, Integer> SEEN = seen();
    private static final Map<String, Integer> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> SEE_THROUGH = new ConcurrentHashMap<>();

    private FabricFarHullTints() {
    }

    /**
     * @param namespace the block id's namespace
     * @param path the block id's path
     * @return {@code 0x00RRGGBB}, with {@link #LIT} when it glows, or {@link #INVISIBLE}
     */
    public static int tint(String namespace, String path) {
        return CACHE.computeIfAbsent(namespace + ":" + path, ignored -> compute(namespace, path));
    }

    /**
     * ADR-0182 Amendment 2: whether a kind of block shows what is behind it, so that a hull's blocks are sent one
     * deeper there: glass, panes, slabs, doors, consoles, anything whose default state does not fill its cube for
     * the renderer. An id the registry does not know is drawn as plain hull ({@link #tint}), so shows nothing.
     * Safe off the server thread: the registry is frozen, and the answer kept.
     *
     * @param namespace the block's namespace
     * @param path its path
     * @return whether it is see-through
     */
    public static boolean seeThrough(String namespace, String path) {
        return SEE_THROUGH.computeIfAbsent(namespace + ":" + path, ignored -> {
            ResourceLocation id = ResourceLocation.tryBuild(namespace, path);
            if (id == null) {
                return false;
            }
            Block block = BuiltInRegistries.BLOCK.get(id);
            if (block == Blocks.AIR && !"air".equals(path)) {
                return false;
            }
            var state = block.defaultBlockState();
            return state.isAir() || state.getRenderShape() == RenderShape.INVISIBLE || !state.canOcclude();
        });
    }

    /** @return whether the colour of its texture is known, so that the map's rough one is not needed */
    static boolean textured(String namespace, String path) {
        return SEEN.containsKey(namespace + ":" + path);
    }

    /** What each block's textures come to, seen from too far off to tell them apart; empty when it cannot be read. */
    private static Map<String, Integer> seen() {
        Properties lines = new Properties();
        try (InputStream file = FabricFarHullTints.class.getResourceAsStream(COLOURS)) {
            if (file != null) {
                lines.load(file);
            }
        } catch (IOException unreadable) {
            lines.clear();
        }
        Map<String, Integer> colours = new HashMap<>();
        for (String id : lines.stringPropertyNames()) {
            colours.put(id, Integer.parseInt(lines.getProperty(id), 16));
        }
        return Map.copyOf(colours);
    }

    private static int compute(String namespace, String path) {
        ResourceLocation id = ResourceLocation.tryBuild(namespace, path);
        if (id == null) {
            return INVISIBLE;
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        if (block == Blocks.AIR && !"air".equals(path)) {
            // An id the registry does not know: draw it as plain hull rather than leave a hole.
            return 0x707070;
        }
        var state = block.defaultBlockState();
        if (state.isAir() || state.getRenderShape() == RenderShape.INVISIBLE) {
            return INVISIBLE;
        }
        // Coloured glass keeps its colour; a plain window is seen by the light behind it.
        boolean stained = path.contains("stained_glass");
        boolean glass = path.contains("glass") || path.contains("window") || path.contains("canopy");
        boolean engine = "voidcraft".equals(namespace) && (path.contains("thruster") || path.contains("engine")
                || path.contains("nozzle"));
        boolean lit = state.getLightEmission() > 0 || glass || engine;
        MapColor map = block.defaultMapColor();
        int rough = map == null || map.col == 0 ? 0x707070 : map.col & 0xffffff;
        int rgb = glass && !stained ? GLASS : SEEN.getOrDefault(namespace + ":" + path, rough);
        return rgb | (lit ? LIT : 0);
    }
}
