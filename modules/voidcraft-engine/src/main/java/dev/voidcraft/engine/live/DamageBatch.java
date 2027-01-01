package dev.voidcraft.engine.live;

import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Final cell writes for a completed server tick, before moving any ship sections. */
public record DamageBatch(List<Edit> edits, List<Address> cancelled) {

    public DamageBatch {
        edits = List.copyOf(edits);
        cancelled = List.copyOf(cancelled);
    }

    /** The body at seal time, or the body that hit the ground for a ground edit. */
    public record Edit(BodyId body, BlockCell cell, Change change) {
        public boolean ground() {
            return change instanceof Change.GroundDamaged || change instanceof Change.GroundLost;
        }

        private int kind() {
            return change instanceof Change.CellDamaged ? 0 : change instanceof Change.CellLost ? 1
                    : change instanceof Change.GroundDamaged ? 2 : change instanceof Change.GroundLost ? 3 : 4;
        }
    }

    static final Comparator<Edit> ORDER = Comparator.comparingInt(Edit::kind).thenComparing(Edit::body)
            .thenComparingInt(edit -> edit.cell().y()).thenComparingInt(edit -> edit.cell().z())
            .thenComparingInt(edit -> edit.cell().x());

    public record Address(BodyId body, BlockCell cell) {
    }

    /** Preserve the full history in the recording even when several steps changed one block. */
    public static DamageBatch from(TickResult tick) {
        var batch = new Builder();
        for (var step : tick.steps()) {
            if (!step.unfinished().isEmpty()) {
                throw new IllegalArgumentException("collect partial steps before writing blocks");
            }
            for (Change change : step.changes()) {
                batch.accept(change);
            }
        }
        return batch.finish();
    }

    /** Share the same mapping between the last-write pass and reconciliation of rejected writes. */
    static final class Sealed {
        private final Map<BodyId, Change.Split> pieces = new HashMap<>();

        void split(Change.Split split) {
            pieces.put(split.child(), split);
        }

        Address address(BodyId body, BlockCell cell) {
            // A split preserves local coordinates. Follow just the changed blocks back to the sealed hull.
            Change.Split split = pieces.get(body);
            while (split != null && split.cells().contains(cell)) {
                body = split.parent();
                split = pieces.get(body);
            }
            return new Address(body, cell);
        }
    }

    private static final class Builder {
        private final Sealed sealed = new Sealed();
        private final List<Address> cancelled = new ArrayList<>();
        private final Map<Address, Edit> hulls = new HashMap<>();
        private final Map<BlockCell, Edit> ground = new HashMap<>();

        void accept(Change change) {
            if (change instanceof Change.Split split) {
                sealed.split(split);
            } else if (change instanceof Change.CellPlaced placed) {
                cancel(sealed.address(placed.body(), placed.cell()));
            } else if (change instanceof Change.CellLost loss && loss.cause() == LossCause.TAKEN) {
                cancel(sealed.address(loss.body(), loss.cell()));
            } else if (change instanceof Change.CellLost loss) {
                hull(loss, loss.cell());
            } else if (change instanceof Change.CellDamaged damage) {
                hull(damage, damage.cell());
            } else if (change instanceof Change.Debris debris) {
                for (BlockCell cell : debris.cells().cells()) {
                    hull(debris, cell);
                }
            } else if (change instanceof Change.GroundLost loss) {
                ground.put(loss.cell(), new Edit(loss.by(), loss.cell(), loss));
            } else if (change instanceof Change.GroundDamaged damage) {
                ground.put(damage.cell(), new Edit(damage.by(), damage.cell(), damage));
            }
        }

        private void cancel(Address address) {
            cancelled.add(address);
            hulls.remove(address);
        }

        private void hull(Change change, BlockCell cell) {
            Address address = sealed.address(change.body(), cell);
            hulls.put(address, new Edit(address.body(), cell, change));
        }

        DamageBatch finish() {
            List<Edit> edits = new ArrayList<>(hulls.size() + ground.size());
            edits.addAll(hulls.values());
            edits.addAll(ground.values());
            edits.sort(ORDER);
            return new DamageBatch(edits, cancelled);
        }
    }
}
