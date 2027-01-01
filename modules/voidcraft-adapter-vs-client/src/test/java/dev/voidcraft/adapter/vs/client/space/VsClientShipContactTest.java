package dev.voidcraft.adapter.vs.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/** ADR-0079 Amendment 8: what a crew member held by one ship meets of the others. */
class VsClientShipContactTest {

    private static final String SPACE = "minecraft:dimension:voidcraft:space";
    /** A hull of 4 x 1 x 4 blocks in the shipyard, drawn turned a quarter round world y at x 100. */
    private static final Matrix4dc PLACED = new Matrix4d().translate(100, 64, 0).rotateY(Math.PI / 2)
            .translate(-1002, -65, -2002);
    private static final AABBi BLOCKS = new AABBi(1000, 65, 2000, 1003, 65, 2003);
    /** Somebody at her middle, a metre across. */
    private static final AABB THERE = new AABB(99.5, 63.5, -0.5, 100.5, 65.5, 0.5);

    private static Ship ship(long id, String dimension, Matrix4dc placed) {
        ShipTransform transform = answering(ShipTransform.class, Map.of("getShipToWorld", placed, "getWorldToShip",
                new Matrix4d(placed).invert()));
        return answering(Ship.class, Map.of("getId", id, "getChunkClaimDimension", dimension, "getShipAABB", BLOCKS,
                "getTransform", transform));
    }

    private static <T> T answering(Class<T> type, Map<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            if (!answers.containsKey(method.getName())) {
                throw new AssertionError("asked for " + method.getName());
            }
            return answers.get(method.getName());
        }));
    }

    private static List<Vector3d> met(Ship ship, long except, AABB box) {
        List<Vector3d> centres = new ArrayList<>();
        VsClientShipContact.solidsOfOthers(List.of(ship), SPACE, except, box, inShipyard -> {
            Vector3d middle = new Vector3d(inShipyard.getCenter().x, inShipyard.getCenter().y,
                    inShipyard.getCenter().z);
            assertEquals(0, middle.distance(1002, 65.5, 2002), 1e-6, "her blocks are asked for where they are stored");
            return List.of(Shapes.box(1001, 65, 2001, 1002, 65.5, 2002));
        }, (shipToWorld, solid) -> centres.add(shipToWorld.transformPosition(new Vector3d(solid.getCenter().x,
                solid.getCenter().y, solid.getCenter().z), new Vector3d())));
        return centres;
    }

    @Test
    @DisplayName("another ship's block is told in her frame, with the transform that puts it where it is drawn")
    void anotherShipsBlockIsMet() {
        List<Vector3d> centres = met(ship(8, SPACE, PLACED), 7, THERE);
        assertEquals(1, centres.size());
        assertEquals(0, centres.get(0).distance(99.5, 64.25, 0.5), 1e-6, "the half slab a quarter turn moved");
    }

    @Test
    @DisplayName("the ship that holds them, one in another dimension and one out of reach are not asked for blocks")
    void nothingElseIs() {
        assertEquals(List.of(), met(ship(7, SPACE, PLACED), 7, THERE), "the ship that holds them");
        assertEquals(List.of(), met(ship(8, "minecraft:dimension:minecraft:overworld", PLACED), 7, THERE));
        assertEquals(List.of(), met(ship(8, SPACE, PLACED), 7, THERE.move(20, 0, 0)), "20 m off");
    }
}
