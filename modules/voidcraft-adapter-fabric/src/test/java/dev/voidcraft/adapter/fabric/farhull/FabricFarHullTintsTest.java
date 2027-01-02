package dev.voidcraft.adapter.fabric.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The live run of 1 January 2027: a Tempest's dark blue engine sides went white where her far hull took over. */
@DisplayName("a far hull's colours")
class FabricFarHullTintsTest {

    private static final int WINDOW = 0x8fb8d8;

    @BeforeAll
    static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static int tint(String path) {
        return FabricFarHullTints.tint("minecraft", path);
    }

    @Test
    @DisplayName("coloured glass keeps its own colour and glows")
    void colouredGlass() {
        assertEquals(0x334cb2 | FabricFarHullTints.LIT, tint("blue_stained_glass"));
        assertEquals(0x6699d8 | FabricFarHullTints.LIT, tint("light_blue_stained_glass"));
        assertEquals(0x993333 | FabricFarHullTints.LIT, tint("red_stained_glass"));
    }

    @Test
    @DisplayName("a plain window is a lit window")
    void windows() {
        assertEquals(WINDOW | FabricFarHullTints.LIT, tint("glass"));
        assertEquals(WINDOW | FabricFarHullTints.LIT, tint("tinted_glass"));
    }

    @Test
    @DisplayName("hull is the colour of its texture, not the map's")
    void hull() {
        assertEquals(0xcfd5d6, tint("white_concrete"));
        assertEquals(0x7d7d73, tint("light_gray_concrete"));
    }

    @Test
    @DisplayName("nearly every block of the game has its texture's colour")
    void coverage() {
        List<String> without = BuiltInRegistries.BLOCK.keySet().stream()
                .filter(id -> id.getNamespace().equals("minecraft"))
                .filter(id -> FabricFarHullTints.tint("minecraft", id.getPath()) != FabricFarHullTints.INVISIBLE)
                .map(id -> id.getPath()).filter(path -> !FabricFarHullTints.textured("minecraft", path)).toList();
        assertTrue(without.size() <= 3, "without one: " + without);
    }

    @Test
    @DisplayName("a block no one knows is plain hull")
    void unknown() {
        assertEquals(0x707070, FabricFarHullTints.tint("somemod", "strange_plate"));
    }
}
