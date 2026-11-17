package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.ship.surface.HullSurfaceIndex;
import dev.voidcraft.domain.ship.surface.SurfaceBounds;
import dev.voidcraft.domain.ship.surface.SurfaceCellState;
import dev.voidcraft.domain.ship.surface.SurfaceQuery;
import dev.voidcraft.domain.ship.surface.SurfaceStatus;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /voidcraftdev surface <ship> demand|query} and {@code inspect surface <ship>} (Issue #661, ADR-0164): the hull
 * surface index's coverage, staleness, memory and cost for one hull, and a 16-cube query's counts. Interior layout, so
 * it stays behind the developer flag and permission level 4 like the rest of the suite; it prints counts, never cells.
 */
final class DevSurface {

    private DevSurface() {
    }

    static String run(DevCommandContext ctx, ShipHandle ship, String verb, String arguments) {
        HullSurfaceIndex index = index(ctx);
        String[] words = arguments == null || arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        return switch (verb.toLowerCase(Locale.ROOT)) {
            case "demand" -> {
                if (words.length == 0) {
                    index.demand(ship.ship(), ctx.tick());
                    yield "surface index demanded " + ship.ship() + " for " + HullSurfaceIndex.FORGET_TICKS
                            + " ticks; `inspect surface` shows it fill";
                }
                BlockRegion box = boxAround(cell(words));
                index.demand(ship.ship(), box, ctx.tick());
                yield "surface index demanded " + ship.ship() + ", sections round " + box + " first";
            }
            case "query" -> query(ctx, index, ship.ship(), boxAround(cell(words)));
            default -> throw new DevCommandException("expected demand [x y z] or query x y z, got '" + verb + "'");
        };
    }

    static List<String> inspect(DevCommandContext ctx, ShipKey ship) {
        HullSurfaceIndex index = index(ctx);
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "surface index: %d hulls held, %.1f of %d MiB, %d refused, %d evicted, "
                        + "%d queries, %d sections read", index.held(), index.totalBytes() / 1048576.0,
                HullSurfaceIndex.MAX_BYTES >> 20, index.refusals(), index.evictions(), index.queries(),
                index.sectionsRead()));
        SurfaceStatus status = index.status(ship).orElse(null);
        if (status == null) {
            lines.add(ship + ": not held (nobody demanded her in the last " + HullSurfaceIndex.FORGET_TICKS
                    + " ticks); `voidcraftdev surface <ship> demand` holds her");
            return lines;
        }
        long now = ctx.tick().tick();
        double coverage = status.boxSections() == 0 ? 0 : 100.0 * status.readSections() / status.boxSections();
        lines.add(String.format(Locale.ROOT, "coverage: %d of %d sections read (%.1f%%), %d unread, %d not resident, "
                        + "%d dirty", status.readSections(), status.boxSections(), coverage, status.unreadSections(),
                status.absentSections(), status.dirtySections()));
        lines.add(String.format(Locale.ROOT, "staleness: revision %d of %d%s; demanded %d ticks ago, held %d ticks%s",
                status.revision(), status.observedRevision(),
                status.revision() < status.observedRevision() ? " (STALE: a committed change is being read)" : "",
                now - status.lastDemand(), now - status.heldSince(),
                status.completedTick() < 0 ? ", not read through yet"
                        : ", read through " + (status.completedTick() - status.heldSince())
                                + " ticks after first demand"));
        lines.add(String.format(Locale.ROOT, "air: %d pockets, %d not yet proven inside or outside", status.airNodes(),
                status.openNodes()));
        lines.add(String.format(Locale.ROOT, "memory: %d bytes (%.2f MiB)", status.bytes(),
                status.bytes() / 1048576.0));
        lines.add(String.format(Locale.ROOT, "cost: last tick %.3f ms, worst %.3f ms; %d sections read for her; "
                        + "%d air-graph rebuilds (last %.3f ms), %d grown in place", status.lastTickNanos() / 1e6,
                status.maxTickNanos() / 1e6, status.sectionsRead(), status.rebuilds(),
                status.lastRebuildNanos() / 1e6, status.reopens()));
        index.bounds(ship).ifPresent(bounds -> lines.add(bounds(bounds)));
        return lines;
    }

    private static String bounds(SurfaceBounds bounds) {
        return String.format(Locale.ROOT, "bounds: %s, %s, %d section boxes, %d sections unread",
                bounds.freshness(), bounds.occupied().map(Object::toString).orElse("nothing occupied read"),
                bounds.sections().size(), bounds.unreadSections());
    }

    private static String query(DevCommandContext ctx, HullSurfaceIndex index, ShipKey ship, BlockRegion box) {
        ShipResult<SurfaceQuery> result = index.query(ship, box, ctx.tick());
        if (!result.isAvailable()) {
            throw new DevCommandException("surface query refused: " + result.fault().orElseThrow());
        }
        SurfaceQuery answer = result.orElseThrow();
        StringBuilder counts = new StringBuilder();
        for (SurfaceCellState state : SurfaceCellState.values()) {
            counts.append(' ').append(state.name().toLowerCase(Locale.ROOT)).append('=').append(answer.count(state));
        }
        return String.format(Locale.ROOT, "surface %s %s: %s, revision %d of %d;%s", ship, box, answer.freshness(),
                answer.revision(), answer.observedRevision(), counts);
    }

    private static HullSurfaceIndex index(DevCommandContext ctx) {
        return ctx.surfaceIndex()
                .orElseThrow(() -> new DevCommandException("the hull surface index is not composed on this server"));
    }

    private static BlockCell cell(String[] words) {
        if (words.length != 3) {
            throw new DevCommandException("expected a ship-local cell x y z");
        }
        try {
            return new BlockCell(Integer.parseInt(words[0]), Integer.parseInt(words[1]), Integer.parseInt(words[2]));
        } catch (NumberFormatException bad) {
            throw new DevCommandException("expected integers x y z, got '" + String.join(" ", words) + "'");
        }
    }

    private static BlockRegion boxAround(BlockCell cell) {
        return BlockRegion.between(cell.offset(-8, -8, -8), cell.offset(7, 7, 7));
    }
}
