package dev.voidcraft.engine.live;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.hull.Activity;
import dev.voidcraft.model.hull.EngineView;
import dev.voidcraft.model.hull.HullState;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.ShipRest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/** Commands collected on the region owner while the last completed publication is visible. */
public final class RegionRest implements ShipRest {

    private record Pair(ShipId first, ShipId second) {
        Pair {
            if (first.equals(second)) {
                throw new IllegalArgumentException("a ship cannot tow itself");
            }
            if (first.compareTo(second) > 0) {
                ShipId swap = first;
                first = second;
                second = swap;
            }
        }
    }

    private final Thread owner = Thread.currentThread();
    private final Supplier<EngineView> view;
    private record Wake(String reason) {
    }

    private final Map<ShipId, Wake> requested = new HashMap<>();
    private final Set<Pair> linked = new HashSet<>();

    public RegionRest(Supplier<EngineView> view) {
        this.view = Objects.requireNonNull(view);
    }

    @Override
    public void requestWake(ShipId ship, String reason) {
        checkOwner();
        if (reason.isBlank()) {
            throw new IllegalArgumentException("missing wake reason");
        }
        requested.put(Objects.requireNonNull(ship), new Wake(reason));
    }

    @Override
    public void blockRest(ShipId ship, String reason) {
        requestWake(ship, reason);
    }

    @Override
    public int stepsPassed(ShipId ship) {
        HullState state = view.get().hulls().get(ship);
        if (state == null) {
            return 0;
        }
        return switch (state.activity()) {
            case AWAKE -> state.stepsDone();
            case COASTING, RESTING -> 3;
            case STORED -> 0;
        };
    }

    @Override
    public void link(ShipId first, ShipId second) {
        checkOwner();
        if (linked.add(new Pair(first, second))) {
            requestWake(first, "linked");
            requestWake(second, "linked");
        }
    }

    @Override
    public void unlink(ShipId first, ShipId second) {
        checkOwner();
        if (linked.remove(new Pair(first, second))) {
            requestWake(first, "unlinked");
            requestWake(second, "unlinked");
        }
    }

    /** Freeze all requests against one view. A skipped tick or rejected submission does not spend them. */
    public void seal(LiveRegion region, StepInput input, boolean advance) {
        seal(region, region.nextSeal(), input, advance);
    }

    public void seal(LiveRegion region, long seal, StepInput input, boolean advance) {
        checkOwner();
        if (!advance || requested.isEmpty() && linked.isEmpty()) {
            region.seal(seal, input, advance);
            return;
        }
        Map<ShipId, HullState> hulls = view.get().hulls();
        var awake = new TreeMap<>(input.keepAwake());
        var submitted = Map.copyOf(requested);
        submitted.forEach((ship, wake) -> {
            BodyId body = active(hulls.get(ship));
            if (body != null) {
                awake.putIfAbsent(body, wake.reason());
            }
        });
        var links = new ArrayList<>(input.links());
        Set<Pair> retired = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Pair pair : linked) {
            BodyId one = active(hulls.get(pair.first()));
            BodyId two = active(hulls.get(pair.second()));
            if (one == null || two == null) {
                retired.add(pair);
                if (one != null || two != null) {
                    awake.putIfAbsent(one == null ? two : one, "lost link");
                }
            } else {
                links.add(new StepInput.Link(one, two));
            }
        }
        links.sort(Comparator.comparing(StepInput.Link::first).thenComparing(StepInput.Link::second));
        region.seal(seal, new StepInput(input.forces(), input.rules(), input.faces(), input.nobodyNear(), awake,
                input.joints(), links), true, () -> {
                    // Leave a new request or a reconnected link alone, even with exactly the same name.
                    linked.removeIf(retired::contains);
                    requested.entrySet().removeIf(entry -> submitted.get(entry.getKey()) == entry.getValue());
                });
    }

    private static BodyId active(HullState state) {
        return state == null || state.activity() == Activity.STORED ? null : new BodyId(state.view().number());
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("only the region owner can change rest requests");
        }
    }
}
