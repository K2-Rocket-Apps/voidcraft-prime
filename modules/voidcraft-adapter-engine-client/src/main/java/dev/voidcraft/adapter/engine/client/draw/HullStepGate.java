package dev.voidcraft.adapter.engine.client.draw;

import dev.voidcraft.model.hull.ShipId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** One client-thread publication barrier per contact group. Time is monotonic nanoseconds. */
public final class HullStepGate {
    public record Section(ShipId ship, int number) {
    }

    /** Each ticket covers all render layers of one section. Old completions cannot satisfy a newer request. */
    public record Ticket(Section section, long step) {
    }

    /** Apply these changes at one frame boundary before displaying poses and effects at this step. */
    public record Frame(long step, Set<Ticket> install, Set<Section> hide, boolean missed) {
        public Frame {
            install = Set.copyOf(install);
            hide = Set.copyOf(hide);
        }
    }

    public List<Ticket> begin(long step, List<HullMeshPlan> plans, long now) {
        return List.of();
    }

    public boolean ready(Ticket ticket) {
        return false;
    }

    public Optional<Frame> frame(long now) {
        return Optional.empty();
    }

    public long drawnStep() {
        return -1;
    }

    public long misses() {
        return 0;
    }
}
