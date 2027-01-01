package dev.voidcraft.adapter.engine.client.draw;

import dev.voidcraft.adapter.engine.client.draw.HullStepGate.Section;
import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** One camera pass. The ship level supplies geometry, never the camera's chunk visibility. */
public final class HullVisibility {
    public record View(List<Section> opaque, List<Section> translucent) {
        public View {
            opaque = List.copyOf(opaque);
            translucent = List.copyOf(translucent);
        }
    }

    private record Visible(Section section, double squared) {
    }

    private static final Comparator<Visible> DISTANCE = Comparator.comparingDouble(Visible::squared);
    private static final Comparator<Visible> IDENTITY = Comparator
            .comparing((Visible item) -> item.section().ship()).thenComparingInt(item -> item.section().number());

    private final RegionId region;
    private final WorldPoint camera;
    private final Predicate<WorldAabb> frustum;
    private final List<Visible> visible = new ArrayList<>();

    public HullVisibility(RegionId region, WorldPoint camera, Predicate<WorldAabb> frustum) {
        this.region = Objects.requireNonNull(region);
        this.camera = Objects.requireNonNull(camera);
        this.frustum = Objects.requireNonNull(frustum);
    }

    /** Visit each installed section at its drawn step, including a section whose centre is behind the camera. */
    public void visit(Section section, HullPose pose, CellBox cells) {
        if (!region.equals(pose.region())) {
            return;
        }
        var box = bounds(pose, cells);
        if (frustum.test(box)) {
            double dx = (box.min().x() + box.max().x()) * 0.5 - camera.x();
            double dy = (box.min().y() + box.max().y()) * 0.5 - camera.y();
            double dz = (box.min().z() + box.max().z()) * 0.5 - camera.z();
            visible.add(new Visible(section, dx * dx + dy * dy + dz * dz));
        }
    }

    public View finish() {
        // Reverse only depth. Equal keys must keep stable ship and section order in both passes.
        visible.sort(DISTANCE.thenComparing(IDENTITY));
        var solids = visible.stream().map(Visible::section).toList();
        visible.sort(DISTANCE.reversed().thenComparing(IDENTITY));
        return new View(solids, visible.stream().map(Visible::section).toList());
    }

    /** Project the three rotated half axes. Include the outer face of the last cell on each axis. */
    static WorldAabb bounds(HullPose pose, CellBox cells) {
        double hx = (cells.maxX() + 1.0 - cells.minX()) / 2;
        double hy = (cells.maxY() + 1.0 - cells.minY()) / 2;
        double hz = (cells.maxZ() + 1.0 - cells.minZ()) / 2;
        var local = new ModelPoint(cells.minX() + hx, cells.minY() + hy, cells.minZ() + hz);
        var centre = pose.toWorld(local);
        // The rotated centre and half axes round independently. Bound that error in local
        // metres and round the final world coordinates outwards, even near a region edge.
        double reach = local.minus(ShipBand.PIVOT).length() + hx + hy + hz;
        double margin = 16 * Math.ulp(reach);
        var rotation = pose.rotation();
        var a = rotation.rotate(new ModelVector(hx, 0, 0));
        var b = rotation.rotate(new ModelVector(0, hy, 0));
        var c = rotation.rotate(new ModelVector(0, 0, hz));
        double x = Math.abs(a.x()) + Math.abs(b.x()) + Math.abs(c.x());
        double y = Math.abs(a.y()) + Math.abs(b.y()) + Math.abs(c.y());
        double z = Math.abs(a.z()) + Math.abs(b.z()) + Math.abs(c.z());
        var min = new WorldPoint(Math.nextDown(centre.x() - x - margin), Math.nextDown(centre.y() - y - margin),
                Math.nextDown(centre.z() - z - margin));
        var max = new WorldPoint(Math.nextUp(centre.x() + x + margin), Math.nextUp(centre.y() + y + margin),
                Math.nextUp(centre.z() + z + margin));
        return new WorldAabb(pose.region().world(), min, max);
    }
}
