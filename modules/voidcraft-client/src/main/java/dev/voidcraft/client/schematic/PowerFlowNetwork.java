package dev.voidcraft.client.schematic;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The paths power takes through a ship's conduits, for the Master Systems Display's flow overlay:
 * outward from every live source — a running reactor, a working generator — along every connected
 * power block, step by step, so the display can run pulses down each path in the direction power
 * actually travels and leave dark whatever no live source reaches.
 *
 * <p>Which sources are live and which conduits are broken are the server's to say (the systems
 * projection's reactor modes and component conditions); which blocks are power blocks is the hull
 * the client holds. A core that scrams therefore darkens exactly the runs only it was feeding, and a
 * destroyed conduit cuts the flow beyond it. The walk visits each power block once and is bounded by
 * {@link #MAX_LINKS}, and it is redone only when the hull or the projection changes, never per frame.
 */
public final class PowerFlowNetwork {

    /** The most links the walk records; a network past this is drawn in part. */
    public static final int MAX_LINKS = 4_096;

    private static final BlockFacing[] SIDES = BlockFacing.values();

    private final List<Link> links;
    private final List<BlockCell> dark;
    private final int deepest;
    private final boolean truncated;

    /**
     * One step power takes from one block to the next.
     *
     * @param from the block it comes from
     * @param to the block it reaches
     * @param depth how many steps {@code to} lies from its source
     * @param source which source feeds it, as an index into the sources given
     * @param doubtful whether the path to it runs through a block whose condition the server did not
     *     say, so power reaching it is the blocks' shape rather than the server's word
     */
    public record Link(BlockCell from, BlockCell to, int depth, int source, boolean doubtful) {

        public Link {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    private PowerFlowNetwork(List<Link> links, List<BlockCell> dark, int deepest, boolean truncated) {
        this.links = List.copyOf(links);
        this.dark = List.copyOf(dark);
        this.deepest = deepest;
        this.truncated = truncated;
    }

    /** A network with nothing in it. */
    public static final PowerFlowNetwork EMPTY = new PowerFlowNetwork(List.of(), List.of(), 0, false);

    /**
     * Walks a ship's power blocks out from its live sources.
     *
     * @param conductors every power block on the ship, sources included
     * @param sources the live sources, in the order their index is reported; one not among the
     *     conductors is ignored
     * @param broken power blocks that carry nothing — destroyed or offline — which the walk does not
     *     enter
     * @return the paths
     */
    public static PowerFlowNetwork of(Set<BlockCell> conductors, List<BlockCell> sources,
            Collection<BlockCell> broken) {
        return of(conductors, sources, broken, Set.of());
    }

    /**
     * Walks a ship's power blocks out from its live sources, through blocks whose condition is unknown.
     *
     * @param conductors every power block on the ship, sources included
     * @param sources the live sources, in the order their index is reported
     * @param broken power blocks that carry nothing, which the walk does not enter
     * @param unknown power blocks whose condition the server did not describe — past its list's
     *     ceiling — which the walk enters, marking everything beyond them {@link Link#doubtful}
     * @return the paths
     */
    public static PowerFlowNetwork of(Set<BlockCell> conductors, List<BlockCell> sources,
            Collection<BlockCell> broken, Set<BlockCell> unknown) {
        Objects.requireNonNull(conductors, "conductors");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(broken, "broken");
        Objects.requireNonNull(unknown, "unknown");
        Map<BlockCell, Integer> reached = new HashMap<>();
        Set<BlockCell> doubtful = new HashSet<>();
        Set<BlockCell> blocked = Set.copyOf(broken);
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        Map<BlockCell, Integer> depth = new HashMap<>();
        for (int index = 0; index < sources.size(); index++) {
            BlockCell source = sources.get(index);
            if (conductors.contains(source) && !blocked.contains(source) && !reached.containsKey(source)) {
                reached.put(source, index);
                depth.put(source, 0);
                queue.add(source);
            }
        }
        List<Link> links = new ArrayList<>();
        int deepest = 0;
        while (!queue.isEmpty() && links.size() < MAX_LINKS) {
            BlockCell at = queue.poll();
            int source = reached.get(at);
            int steps = depth.get(at) + 1;
            boolean inDoubt = doubtful.contains(at);
            for (BlockFacing side : SIDES) {
                BlockCell next = new BlockCell(at.x() + side.stepX(), at.y() + side.stepY(), at.z() + side.stepZ());
                if (!conductors.contains(next) || blocked.contains(next) || reached.containsKey(next)) {
                    continue;
                }
                reached.put(next, source);
                depth.put(next, steps);
                queue.add(next);
                boolean nextInDoubt = inDoubt || unknown.contains(next);
                if (nextInDoubt) {
                    doubtful.add(next);
                }
                links.add(new Link(at, next, steps, source, nextInDoubt));
                deepest = Math.max(deepest, steps);
                if (links.size() >= MAX_LINKS) {
                    break;
                }
            }
        }
        // A walk cut short by the cap never reached some blocks it could have: those are unknown, not
        // unpowered, so a truncated walk names nothing dark.
        boolean truncated = !queue.isEmpty();
        List<BlockCell> dark = new ArrayList<>();
        if (!truncated) {
            for (BlockCell cell : conductors) {
                if (!reached.containsKey(cell) && dark.size() < MAX_LINKS) {
                    dark.add(cell);
                }
            }
        }
        dark.sort(PowerFlowNetwork::order);
        return new PowerFlowNetwork(links, dark, deepest, truncated);
    }

    /**
     * Walks a ship's power blocks as the systems display draws them: out from every running reactor and
     * every working generator the projection lists, through the power blocks the hull holds, entering
     * none the projection reports destroyed or offline. Pure, and cheap enough to run on a worker thread
     * against a frozen hull and an immutable projection, which is where the hologram runs it (ADR-0084):
     * a capital hull holds tens of thousands of power blocks.
     *
     * @param projection the Captain's systems projection
     * @param powerCells every power block the hull holds
     * @param complete whether {@code powerCells} is every power block the hull holds; a walk over part of
     *     them names nothing dark, since an unreached block may only be unread
     * @return the paths
     */
    public static PowerFlowNetwork ofShip(ShipSystemsProjection projection, Set<BlockCell> powerCells,
            boolean complete) {
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(powerCells, "powerCells");
        Set<BlockCell> conductors = new HashSet<>(powerCells);
        Set<BlockCell> reactors = new HashSet<>();
        List<BlockCell> sources = new ArrayList<>();
        for (SystemsReactorRow reactor : projection.reactors()) {
            if (reactor.mode() == ReactorMode.RUNNING) {
                sources.add(reactor.cell());
            }
            conductors.add(reactor.cell());
            reactors.add(reactor.cell());
        }
        Set<BlockCell> listed = new HashSet<>();
        List<BlockCell> broken = new ArrayList<>();
        for (SystemsComponentRow row : projection.components()) {
            listed.add(row.cell());
            String type = projection.typeOf(row);
            if (SystemsDisplayPresentation.familyOfType(type) != SchematicPalette.Family.POWER) {
                continue;
            }
            conductors.add(row.cell());
            SystemsDisplayPresentation.Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == SystemsDisplayPresentation.Condition.DESTROYED
                    || condition == SystemsDisplayPresentation.Condition.OFFLINE) {
                broken.add(row.cell());
            } else if (SystemsDisplayPresentation.typeKey(type).equals("voidcraft.systems.type.power.generator")
                    && !reactors.contains(row.cell())) {
                sources.add(row.cell());
            }
        }
        // Past the component list's ceiling a conduit's condition is not the server's to have said:
        // power reaching beyond one is the blocks' shape, drawn in doubt rather than as fact.
        Set<BlockCell> unknown = new HashSet<>();
        if (projection.omittedComponents() > 0) {
            for (BlockCell cell : powerCells) {
                if (!listed.contains(cell) && !reactors.contains(cell)) {
                    unknown.add(cell);
                }
            }
        }
        PowerFlowNetwork network = of(conductors, sources, broken, unknown);
        return complete || network.dark.isEmpty() ? network
                : new PowerFlowNetwork(network.links, List.of(), network.deepest, network.truncated);
    }

    private static int order(BlockCell a, BlockCell b) {
        int x = Integer.compare(a.x(), b.x());
        if (x != 0) {
            return x;
        }
        int y = Integer.compare(a.y(), b.y());
        return y != 0 ? y : Integer.compare(a.z(), b.z());
    }

    /** @return every step power takes, nearest the sources first */
    public List<Link> links() {
        return links;
    }

    /**
     * @return the power blocks no live source reaches, which the display draws dark; empty when the
     *     walk was {@link #truncated()}, because then an unreached block may simply be unwalked
     */
    public List<BlockCell> dark() {
        return dark;
    }

    /** @return whether the walk stopped at {@link #MAX_LINKS} with blocks still to visit */
    public boolean truncated() {
        return truncated;
    }

    /** @return the most steps any block lies from its source */
    public int deepest() {
        return deepest;
    }
}
