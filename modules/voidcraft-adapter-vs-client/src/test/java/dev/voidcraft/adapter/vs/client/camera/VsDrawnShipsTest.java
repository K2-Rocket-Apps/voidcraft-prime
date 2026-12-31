package dev.voidcraft.adapter.vs.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/** Which ships the chase camera is swept against, and whatever else asks what is drawn. */
class VsDrawnShipsTest {

    private static final String SPACE = "minecraft:dimension:voidcraft:space";

    /** A ship told apart by where her blocks begin: her id. */
    private static ClientShip ship(long id, String dimension) {
        ShipTransform drawn = answering(ShipTransform.class, Map.of("getShipToWorld", new Matrix4d()));
        return answering(ClientShip.class, Map.of("getId", id, "getChunkClaimDimension", dimension, "getShipAABB",
                new AABBi((int) id, 0, 0, 100, 1, 1), "getRenderTransform", drawn));
    }

    private static <T> T answering(Class<T> type, Map<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            if (!answers.containsKey(method.getName())) {
                throw new AssertionError("asked for " + method.getName());
            }
            return answers.get(method.getName());
        }));
    }

    private static List<Long> shown(ClientShip... ships) {
        List<Long> shown = new ArrayList<>();
        VsDrawnShips.visit(List.of(ships), SPACE, pos -> Shapes.empty(), (drawn, bounds, shapes) ->
                shown.add((long) bounds.minX));
        return shown;
    }

    @AfterEach
    void nobodyIsHidden() {
        VsShipHide.install(id -> false, () -> false);
    }

    @Test
    @DisplayName("every ship of this dimension is shown, and none of another")
    void theShipsHere() {
        assertEquals(List.of(7L, 8L), shown(ship(7, SPACE), ship(8, SPACE), ship(9, "minecraft:overworld")));
    }

    @Test
    @DisplayName("a ship kept out of this player's frame is not drawn: a camera stopped by her would give her away")
    void aHiddenShipIsNotShown() {
        VsShipHide.install(id -> id == 7, () -> true);
        assertEquals(List.of(8L), shown(ship(7, SPACE), ship(8, SPACE)));
    }
}
