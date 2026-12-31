package dev.voidcraft.adapter.fabric.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine.DrawnShipVisitor;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The camera boom against the world and against whatever ships are drawn, whichever engine draws them. */
class ChaseCameraShipSweepTest {

    private static final Vec3 ANCHOR = new Vec3(0.5, 0.5, 0.5);
    private static final Vec3 EYE = new Vec3(0.5, 0.5, 40.5);
    private static final double RADIUS = 0.2;
    private static final Function<BlockPos, VoxelShape> NOTHING = pos -> Shapes.empty();

    private final List<String> visited = new ArrayList<>();

    @BeforeEach
    void reset() {
        visited.clear();
    }

    @Test
    @DisplayName("nothing in the way leaves the boom at full length")
    void clear() {
        assertEquals(1.0, fraction(NOTHING, wall("far to the side", 100, 10)));
        assertEquals(List.of("far to the side"), visited);
    }

    @Test
    @DisplayName("the nearest ship stops the boom, whichever order the engine shows them in")
    void nearestShipWins() {
        double near = fraction(NOTHING, wall("near", 0, 10), wall("far", 0, 25));
        assertEquals(near, fraction(NOTHING, wall("far", 0, 25), wall("near", 0, 10)));
        assertEquals((10 - RADIUS - ANCHOR.z) / 40, near, 1e-9);
        assertEquals(List.of("near", "far", "far", "near"), visited);
    }

    @Test
    @DisplayName("the world's own blocks and the ships' count against the same boom")
    void worldAndShips() {
        assertEquals((6 - RADIUS - ANCHOR.z) / 40, fraction(block(0, 6), wall("ship", 0, 10)), 1e-9);
        assertEquals((10 - RADIUS - ANCHOR.z) / 40, fraction(block(0, 20), wall("ship", 0, 10)), 1e-9);
    }

    @Test
    @DisplayName("a covered anchor refuses the eye at once and looks no further")
    void coveredAnchor() {
        assertEquals(0.0, fraction(NOTHING, wall("over the anchor", 0, 0), wall("next", 0, 10)));
        assertEquals(List.of("over the anchor"), visited);

        visited.clear();
        assertEquals(0.0, fraction(block(0, 0), wall("next", 0, 10)));
        assertEquals(List.of(), visited);
    }

    @Test
    @DisplayName("one frame's work is shared by the world and every ship, and running out refuses the eye")
    void oneBudgetForTheFrame() {
        AABB hull = new AABB(-1, -1, 0, 2, 2, 2_000);
        assertEquals(1.0, sweep(new Vec3(0.5, 0.5, 700.5), NOTHING, new Drawn("empty hull", 0, hull, NOTHING)));
        assertEquals(1.0, sweep(new Vec3(0.5, 0.5, 1_400.5), NOTHING));
        assertEquals(0.0, sweep(new Vec3(0.5, 0.5, 1_400.5), NOTHING, new Drawn("empty hull", 0, hull, NOTHING)));
    }

    private double fraction(Function<BlockPos, VoxelShape> world, Drawn... ships) {
        return sweep(EYE, world, ships);
    }

    private double sweep(Vec3 eye, Function<BlockPos, VoxelShape> world, Drawn... ships) {
        return ChaseCameraCollision.clearFraction(drawing(ships), world, ANCHOR, eye, RADIUS);
    }

    /** One drawn ship: her model space is the world moved east by an offset, so a transform is really applied. */
    private record Drawn(String name, double eastOfModel, AABB bounds, Function<BlockPos, VoxelShape> shapes) {
    }

    /** A ship that is one block, drawn {@code east} metres to the side and {@code ahead} metres along the boom. */
    private static Drawn wall(String name, int east, int ahead) {
        int model = 1_000;
        return new Drawn(name, east - model, new AABB(model, 0, ahead, model + 1, 1, ahead + 1), block(model, ahead));
    }

    private static Function<BlockPos, VoxelShape> block(int x, int z) {
        BlockPos solid = new BlockPos(x, 0, z);
        return pos -> pos.equals(solid) ? Shapes.block() : Shapes.empty();
    }

    /** What {@code ClientShipEngine.visitDrawnShips} promises, for these ships in this order. */
    private Consumer<DrawnShipVisitor> drawing(Drawn... ships) {
        return visitor -> {
            for (Drawn ship : ships) {
                visited.add(ship.name());
                if (!visitor.visit(new Matrix4d().translation(ship.eastOfModel(), 0, 0), ship.bounds(),
                        ship.shapes())) {
                    return;
                }
            }
        };
    }
}
