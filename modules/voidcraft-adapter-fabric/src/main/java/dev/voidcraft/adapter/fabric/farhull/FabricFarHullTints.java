package dev.voidcraft.adapter.fabric.farhull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.material.MapColor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #999: how a block looks from kilometres away: the mean colour of its textures (its map colour without one),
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
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");
    /** Declared after {@link #LOG}, which reading it may use. */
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

    /**
     * What each block's textures come to, seen from too far off to tell them apart; empty when it cannot be read. What
     * fell back to the map's colours is logged once, here.
     */
    private static Map<String, Integer> seen() {
        List<String> fellBack = new ArrayList<>();
        Map<String, Integer> colours = colours(FabricFarHullTints.class.getResourceAsStream(COLOURS), fellBack);
        if (!fellBack.isEmpty()) {
            LOG.warn("far hulls use the map's colour for what {} could not give: {}", COLOURS,
                    String.join("; ", fellBack.subList(0, Math.min(8, fellBack.size())))
                            + (fellBack.size() > 8 ? "; and " + (fellBack.size() - 8) + " more lines" : ""));
        }
        return colours;
    }

    /**
     * Reads the block colour file a line at a time: {@code namespace\:path=RRGGBB}, {@code #} comments and blank
     * lines left out. A damaged line is skipped, so only its block falls back to the map's colour; a colour is kept to
     * its 24 bits, so a long one cannot light a block. A file that is missing or cannot be read gives nothing, so every
     * block falls back together rather than some of them. Never throws.
     *
     * @param file the file, closed here; null when it is missing
     * @param fellBack where each line or file that fell back is named
     * @return block id to {@code 0xRRGGBB}
     */
    static Map<String, Integer> colours(InputStream file, List<String> fellBack) {
        if (file == null) {
            fellBack.add("the file is missing");
            return Map.of();
        }
        Map<String, Integer> colours = new HashMap<>();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8))) {
            String line;
            int number = 0;
            while ((line = lines.readLine()) != null) {
                number++;
                String text = line.strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                int equals = text.indexOf('=');
                String id = equals < 0 ? "" : text.substring(0, equals).strip().replace("\\:", ":");
                String value = equals < 0 ? "" : text.substring(equals + 1).strip();
                int colon = id.indexOf(':');
                if (colon < 1 || colon == id.length() - 1 || id.indexOf('\\') >= 0 || !hex(value)) {
                    fellBack.add("line " + number + " (" + text + ")");
                    continue;
                }
                colours.put(id, (int) (Long.parseLong(value, 16) & 0xffffff));
            }
        } catch (IOException | RuntimeException unreadable) {
            fellBack.add("the file could not be read: " + unreadable);
            return Map.of();
        }
        return Map.copyOf(colours);
    }

    private static boolean hex(String value) {
        if (value.isEmpty() || value.length() > 8) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.digit(value.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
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
