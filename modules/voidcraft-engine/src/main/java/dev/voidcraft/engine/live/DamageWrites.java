package dev.voidcraft.engine.live;

import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.live.DamageBatch.Edit;
import java.util.List;

/** World writes waiting for the server thread. A seal identifies the frozen copy that the solver read. */
public final class DamageWrites {

    public interface Blocks {
        boolean unchanged(long seal, Edit edit);

        boolean allowed(Edit edit);

        void write(Edit edit);
    }

    public record Result(int written, int waiting, List<Edit> stale, List<Edit> refused) {
        public Result {
            stale = List.copyOf(stale);
            refused = List.copyOf(refused);
        }
    }

    public DamageWrites(int limit) {
    }

    public void enqueue(long seal, TickResult tick) {
    }

    public Result apply(Blocks blocks) {
        return new Result(0, 0, List.of(), List.of());
    }
}
