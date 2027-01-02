package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.farhull.FabricFarHullTints;
import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.farhull.FarHullGrid;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * How many far-hull colours the game's own ships need, with Voidcraft's blocks registered as the game registers them:
 * the palette holds {@value FarHullLevel#MAX_PALETTE}, and a hull past that has colours folded into others. Since the
 * far hulls wear their textures' colours (1,260 blocks, 832 colours) rather than the map's 61, the Cosco needs 63 and
 * the Tempest 62 (measured on 1 January 2027; the Endeavour 35, the Strake 33). Each is drawn in her own colours
 * exactly, and a refit of sixteen more (every concrete) shares the nearest ones, moving none by more than
 * {@value #SHARED_MOVE} of 255 nor any light. It changes the JVM's registries, so it is tagged {@code registry} and
 * runs in a JVM of its own.
 */
@Tag("registry")
class FarHullPaletteRegistrationTest {

    /** The most a colour may move in any channel when a refit makes her share. */
    private static final int SHARED_MOVE = 8;
    private static final List<String> CONCRETE = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime",
            "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    @TempDir
    static Path configDirectory;

    @BeforeAll
    static void registerVoidcraftsBlocks() throws Exception {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            for (Registry<?> intrusive : List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM,
                    BuiltInRegistries.ENTITY_TYPE, BuiltInRegistries.FLUID, BuiltInRegistries.GAME_EVENT)) {
                setField(intrusive, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            }
            new VoidcraftBootstrap().initialize(configDirectory);
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                registry.freeze();
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    private static void setField(Object registry, String name, Object value) throws ReflectiveOperationException {
        Field field = MappedRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(registry, value);
    }

    private static Set<Integer> tints(Set<BlockTypeId> types) {
        return types.stream().map(type -> FabricFarHullTints.tint(type.namespace(), type.path()))
                .filter(tint -> tint != FabricFarHullTints.INVISIBLE).collect(Collectors.toSet());
    }

    private static Set<BlockTypeId> types(Blueprint blueprint) {
        return blueprint.blocks().values().stream().map(Blueprint.Placement::type).collect(Collectors.toSet());
    }

    private static Set<BlockTypeId> types(HullProfile profile) {
        return new CoscoHull(profile).blockCounts().keySet().stream().map(CoscoBlocks.Block::id)
                .collect(Collectors.toSet());
    }

    /** @return each tint as drawn by a far hull of one block of each, in the list's order */
    private static List<Integer> drawn(List<Integer> tints) {
        FarHullGrid grid = new FarHullGrid(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 15, 15)),
                type -> Integer.parseInt(type.path(), 16));
        List<BlockSection.Entry> palette = new ArrayList<>();
        palette.add(BlockSection.Entry.AIR);
        short[] indices = new short[BlockSection.CELLS];
        for (int i = 0; i < tints.size(); i++) {
            palette.add(new BlockSection.Entry(new BlockTypeId("test", Integer.toHexString(tints.get(i))), true,
                    Optional.empty()));
            indices[BlockSection.index(i % 16, i / 256, i / 16 % 16)] = (short) (i + 1);
        }
        grid.accept(BlockSection.of(new BlockCell(0, 0, 0), palette, indices));
        FarHullGrid.Sealed sealed = grid.seal();
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < tints.size(); i++) {
            out.add(sealed.palette()[sealed.at(i % 16, i / 256, i / 16 % 16)]);
        }
        return out;
    }

    private static int move(int a, int b) {
        int move = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            move = Math.max(move, Math.abs((a >> shift & 255) - (b >> shift & 255)));
        }
        return move;
    }

    private static void fits(String ship, Set<BlockTypeId> types) {
        List<Integer> tints = new ArrayList<>(new TreeSet<>(tints(types)));
        System.out.println("FAR-HULL-PALETTE " + ship + ": " + types.size() + " kinds of block, " + tints.size()
                + " colours, " + tints.stream().filter(t -> (t & FabricFarHullTints.LIT) != 0).count() + " lit: "
                + tints.stream().map(Integer::toHexString).collect(Collectors.joining(" ")));
        assertTrue(tints.size() <= FarHullLevel.MAX_PALETTE, ship + " needs " + tints.size() + " colours");
        assertEquals(tints, drawn(tints), ship + " is drawn in her own colours exactly");
        List<Integer> refit = new ArrayList<>(tints);
        for (String colour : CONCRETE) {
            int tint = FabricFarHullTints.tint("minecraft", colour + "_concrete");
            if (!refit.contains(tint)) {
                refit.add(tint);
            }
        }
        List<Integer> seen = drawn(refit);
        int worst = 0;
        for (int i = 0; i < refit.size(); i++) {
            assertEquals(refit.get(i) & FabricFarHullTints.LIT, seen.get(i) & FabricFarHullTints.LIT,
                    ship + " " + Integer.toHexString(refit.get(i)) + " keeps its light");
            worst = Math.max(worst, move(refit.get(i), seen.get(i)));
        }
        System.out.println("FAR-HULL-PALETTE " + ship + " refitted: " + refit.size() + " colours, worst move "
                + worst);
        assertTrue(worst <= SHARED_MOVE, ship + " refitted moves a colour by " + worst);
    }

    @Test
    @DisplayName("the Cosco is drawn in her own colours, and a refit moves them little")
    void cosco() {
        fits("Cosco", types(HullProfile.COSCO));
    }

    @Test
    @DisplayName("the Tempest is drawn in her own colours, and a refit moves them little")
    void tempest() {
        fits("Tempest", types(HullProfile.TEMPEST));
    }

    @Test
    @DisplayName("the Endeavour is drawn in her own colours, and a refit moves them little")
    void endeavour() {
        fits("Endeavour", types(EndeavourHull.blueprint()));
    }

    @Test
    @DisplayName("the Strake is drawn in her own colours, and a refit moves them little")
    void strake() {
        fits("Strake", types(StrakeHull.blueprint()));
    }
}
