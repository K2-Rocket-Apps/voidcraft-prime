package dev.voidcraft.domain.sensor.silhouette;

import dev.voidcraft.domain.navigation.HullOutlines;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * ADR-0095 Amendment 1: a Helm seat's outline of a hull, from the same silhouette Tactical's target glass is sent
 * (ADR-0134): the coarse shell at {@code BETTER}, the fine one at {@code DEEP}, nothing below. A decoy wears its
 * launcher's shell, laid about the decoy's own box, as its glass does. Asking demands the hull's scan, so the
 * service builds it within its own budget; each outline is kept per shell and box and reused until the hull is
 * scanned again.
 */
@CalledOn(ThreadRole.GAME)
public final class SilhouetteOutlines implements HullOutlines {

    /** How many outlines are kept at once; the one asked about least recently is let go. */
    public static final int MAX_KEPT = 64;

    private final HullSilhouetteService shells;
    private final BiFunction<ObserverId, ShipKey, Optional<ShipKey>> shapeOf;
    private final Map<Key, HullOutline> kept = new LinkedHashMap<>(16, 0.75f, true);

    /**
     * @param shells the silhouette service
     * @param shapeOf for a seat and a ship, the hull whose shell it shows that seat: itself, or for a decoy its
     *     launcher
     */
    public SilhouetteOutlines(HullSilhouetteService shells,
            BiFunction<ObserverId, ShipKey, Optional<ShipKey>> shapeOf) {
        this.shells = Objects.requireNonNull(shells, "shells");
        this.shapeOf = Objects.requireNonNull(shapeOf, "shapeOf");
    }

    @Override
    public Optional<HullOutline> outlineOf(ObserverId observer, ShipKey target, HullBox box, ScanTier tier,
            long observedTick,
            TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(now, "now");
        if (tier != ScanTier.BETTER && tier != ScanTier.DEEP) {
            return Optional.empty();
        }
        Optional<ShipKey> shape = shapeOf.apply(observer, target);
        if (shape.isEmpty()) {
            return Optional.empty();
        }
        shells.demand(shape.get(), now);
        // The newest shell finished by the seat's last return. Unlike the replication, no start is required: the
        // seat holds the field now, so the shape is its to fly by; when it was first told decides only when a client
        // is sent the shell (ADR-0134), not whether the Helm may use it.
        Optional<HullSilhouetteService.Shells> built = shells.shells(shape.get(), Long.MIN_VALUE, observedTick);
        if (built.isEmpty()) {
            return Optional.empty();
        }
        int resolution = tier == ScanTier.DEEP
                ? HullSilhouetteService.FINE_RESOLUTION : HullSilhouetteService.COARSE_RESOLUTION;
        HullSilhouetteService.Shells found = built.get();
        // About the box's centre in her model space; a decoy's borrowed shell is centred on its own box.
        double scale = box.axes().scale();
        ModelPoint centre = shape.get().equals(target)
                ? box.axes().toModel(box.centre())
                : middle(found.extent());
        // Keyed on the scan itself (a hull forgotten and scanned again counts its generations from 1 again) and on
        // the centre to a millimetre, which the round trip through a moving frame does not keep exactly.
        centre = new ModelPoint(millimetre(centre.x()), millimetre(centre.y()), millimetre(centre.z()));
        Key key = new Key(shape.get(), found.generation(), found.startedTick(), found.finishedTick(), resolution,
                centre, scale);
        HullOutline outline = kept.get(key);
        if (outline == null) {
            outline = outline(found, resolution, centre, scale);
            kept.put(key, outline);
            while (kept.size() > MAX_KEPT) {
                kept.remove(kept.keySet().iterator().next());
            }
        }
        return Optional.of(outline);
    }

    private static HullOutline outline(HullSilhouetteService.Shells shells, int resolution, ModelPoint centre,
            double scale) {
        HullSilhouette shell = shells.at(resolution);
        double cell = shells.cellSize(resolution);
        BlockRegion extent = shells.extent();
        double[] offsets = new double[3 * shell.cells()];
        int at = 0;
        for (int x = 0; x < shell.sizeX(); x++) {
            for (int y = 0; y < shell.sizeY(); y++) {
                for (int z = 0; z < shell.sizeZ(); z++) {
                    if (!shell.occupied(x, y, z)) {
                        continue;
                    }
                    offsets[at++] = (extent.min().x() + (x + 0.5) * cell - centre.x()) * scale;
                    offsets[at++] = (extent.min().y() + (y + 0.5) * cell - centre.y()) * scale;
                    offsets[at++] = (extent.min().z() + (z + 0.5) * cell - centre.z()) * scale;
                }
            }
        }
        return new HullOutline(cell * scale, offsets);
    }

    private static ModelPoint middle(BlockRegion extent) {
        return new ModelPoint((extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0, (extent.min().z() + extent.max().z() + 1) / 2.0);
    }

    private static double millimetre(double metres) {
        return Math.rint(metres * 1000.0) / 1000.0;
    }

    private record Key(ShipKey shape, long generation, long startedTick, long finishedTick, int resolution,
            ModelPoint centre, double scale) {
    }
}
