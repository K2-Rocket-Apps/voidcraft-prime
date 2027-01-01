package dev.voidcraft.engine.live;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Remove the entire history behind a rejected write, up to the last caller replacement of that cell. */
final class RejectedWrites {

    private final DamageBatch.Sealed sealed = new DamageBatch.Sealed();
    private final Set<DamageBatch.Address> hulls = new HashSet<>();
    private final Set<BlockCell> ground = new HashSet<>();

    void add(DamageBatch.Edit edit) {
        if (edit.ground()) {
            ground.add(edit.cell());
        } else {
            hulls.add(new DamageBatch.Address(edit.body(), edit.cell()));
        }
    }

    private record Restored(long step, BodyId owner, BlockCell cell, double kilograms) {
    }

    private final List<Restored> restored = new ArrayList<>();

    void restored(DamageBatch.Edit edit, BlockTypeId block, MaterialTable table) {
        double kilograms = table.row(table.number(block, Place.HULL)).kilograms();
        restored.add(new Restored(edit.change().step(), edit.change().body(), edit.cell(), kilograms));
    }

    private RegionView restoredView(RegionView view, RegionView finalView) {
        if (restored.isEmpty()) {
            return view;
        }
        var bodies = new TreeMap<>(view.bodies());
        for (var cell : restored) {
            if (cell.step() > view.step()) {
                continue;
            }
            if (!view.bodies().containsKey(cell.owner())) {
                // A consumed body had no later motion. Its recovered shell already includes the other refusals.
                bodies.put(cell.owner(), finalView.body(cell.owner()));
            } else {
                var body = bodies.get(cell.owner());
                bodies.put(cell.owner(), EngineBody.withRestoredCell(body, cell.cell(), cell.kilograms()));
            }
        }
        return new RegionView(view.step(), bodies, view.hooked());
    }

    TickResult filter(TickResult tick, Set<BodyId> retained, RegionView finalView) {
        for (var step : tick.steps()) {
            for (var change : step.changes()) {
                if (change instanceof Change.Split split) {
                    sealed.split(split);
                }
            }
        }
        // The final edit replaced all prior dents at its sealed address, including those on a parent.
        var steps = new ArrayList<>(tick.steps());
        for (int at = steps.size() - 1; at >= 0; at--) {
            var step = steps.get(at);
            var changes = step.changes().toArray(Change[]::new);
            for (int i = changes.length - 1; i >= 0; i--) {
                changes[i] = accepted(changes[i], retained);
            }
            List<Change> kept = new ArrayList<>();
            var origins = new HashMap<Integer, StepResult.Origin>();
            for (int i = 0; i < changes.length; i++) {
                if (changes[i] != null) {
                    var origin = step.origins().get(i);
                    if (origin != null) {
                        origins.put(kept.size(), origin);
                    }
                    kept.add(changes[i]);
                }
            }
            // LiveRegion.refresh publishes the final view from the actual solver, including its exact integer sums.
            var view = at == steps.size() - 1 ? step.view() : restoredView(step.view(), finalView);
            steps.set(at, new StepResult(view, kept, step.groups(), step.faces(), step.unfinished(), origins));
        }
        return new TickResult(steps, tick.work());
    }

    private Change accepted(Change change, Set<BodyId> retained) {
        if (change instanceof Change.CellPlaced placed) {
            hulls.remove(sealed.address(placed.body(), placed.cell()));
        } else if (change instanceof Change.CellLost lost) {
            var address = sealed.address(lost.body(), lost.cell());
            if (lost.cause() == LossCause.TAKEN) {
                hulls.remove(address);
            } else if (hulls.contains(address)) {
                return null;
            }
        } else if (change instanceof Change.CellDamaged dent) {
            return hulls.contains(sealed.address(dent.body(), dent.cell())) ? null : dent;
        } else if (change instanceof Change.GroundDamaged dent) {
            return ground.contains(dent.cell()) ? null : dent;
        } else if (change instanceof Change.GroundLost lost) {
            return ground.contains(lost.cell()) ? null : lost;
        } else if (change instanceof Change.Removed gone && retained.contains(gone.body())) {
            return null;
        } else if (change instanceof Change.Debris debris && !hulls.isEmpty()) {
            var kept = debris.cells().cells().stream()
                    .filter(cell -> !hulls.contains(sealed.address(debris.body(), cell))).toList();
            if (kept.isEmpty()) {
                return null;
            }
            if (kept.size() != debris.cells().count()) {
                return new Change.Debris(debris.step(), debris.body(), debris.brokenBy(),
                        CellMask.of(kept), debris.velocity(), debris.spin());
            }
        }
        return change;
    }
}
