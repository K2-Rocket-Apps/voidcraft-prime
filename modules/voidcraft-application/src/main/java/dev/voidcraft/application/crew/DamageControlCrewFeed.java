package dev.voidcraft.application.crew;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.domain.repair.DamageControlWork;
import dev.voidcraft.domain.repair.RepairTaskSource;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Posts a ship's damage-control work to her crew's task board (ADR-0112 D6).
 *
 * <p>The work is exactly what her Damage Control console lists: {@link DamageControlWork#merge} of the
 * decompression, hazard and repair systems' own tasks. Each becomes one crew task under the source key
 * {@code dc:<kind>:<x>,<y>,<z>[:p<path>][:c<component>]}, so the same work re-reported is the same task, and work
 * no longer listed is withdrawn. Nothing here completes anything: a task leaves the board when its owning system
 * stops listing it, which happens only when that system's own state says it is done.
 *
 * <p>Repair work orders carry the tool their recipe needs, and become the physical repair action a player's tool
 * would start. Decompression and hazard tasks carry none: no crew action for them exists yet, and the planner
 * says so rather than inventing one.
 *
 * <p><b>Urgency is banded.</b> A venting breach's severity follows its pressure gradient, which moves every tick
 * while a room empties. Its urgency is posted in steps of {@value #URGENCY_BAND} permille, so the board, the
 * journal and the crew file change when the work becomes meaningfully more or less pressing, not every tick.
 *
 * <p><b>Cost.</b> Change-driven: a ship is re-read only when one of the three systems' versions for her moved,
 * or her crew first needs her work. Per re-read, one bounded merge and one bounded sync.
 */
@CalledOn(ThreadRole.GAME)
public final class DamageControlCrewFeed {

    /** Every damage-control source key starts with this. */
    public static final String PREFIX = "dc:";

    /** The step a task's posted urgency moves in, in permille. */
    static final int URGENCY_BAND = 100;

    private static final Map<DamageControlTaskKind, Integer> CONSEQUENCE = consequences();

    private final Function<ShipKey, Optional<DecompressionShipView>> decompression;
    private final Function<ShipKey, Optional<HazardShipView>> hazards;
    private final RepairTaskSource repairs;
    private final Map<ShipKey, Versions> seen = new LinkedHashMap<>();

    /**
     * @param decompression each ship's last decompression view
     * @param hazards each ship's last hazard view
     * @param repairs the repair system's work orders
     */
    public DamageControlCrewFeed(Function<ShipKey, Optional<DecompressionShipView>> decompression,
            Function<ShipKey, Optional<HazardShipView>> hazards, RepairTaskSource repairs) {
        this.decompression = Objects.requireNonNull(decompression, "decompression");
        this.hazards = Objects.requireNonNull(hazards, "hazards");
        this.repairs = Objects.requireNonNull(repairs, "repairs");
    }

    /**
     * Brings one ship's damage-control tasks up to date when her sources changed.
     *
     * @param crew the crew framework
     * @param ship the ship
     * @param tick the tick
     * @return how many tasks were posted, updated or withdrawn; zero when nothing changed
     */
    public int sync(CrewSystem crew, ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<DecompressionShipView> vented = decompression.apply(ship);
        Optional<HazardShipView> burning = hazards.apply(ship);
        Versions now = new Versions(vented.map(DecompressionShipView::stateVersion).orElse(-1L),
                burning.map(HazardShipView::stateVersion).orElse(-1L), repairs.taskVersion(ship));
        if (now.equals(seen.get(ship))) {
            return 0;
        }
        seen.put(ship, now);
        List<DamageControlTask> repairWork = repairs.damageControlTasks(ship);
        Set<DamageControlTask> fromRepair = new HashSet<>(repairWork);
        Set<DamageControlTask> fromDecompression = vented.<Set<DamageControlTask>>map(view -> new HashSet<>(
                view.tasks())).orElse(Set.of());
        List<CrewTaskReport> reports = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (DamageControlTask task : DamageControlWork.merge(vented, burning, repairWork)) {
            boolean repair = fromRepair.contains(task);
            long version = repair ? now.repair : fromDecompression.contains(task) ? now.decompression : now.hazard;
            CrewTaskReport report = reportOf(task, repair, version);
            if (keys.add(report.sourceKey())) {
                reports.add(report);
            }
        }
        return crew.sync(ship, PREFIX, reports, tick);
    }

    /**
     * Forgets a ship's versions, so her work is read again the next time it is asked for.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        seen.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * One damage-control task as crew work.
     *
     * @param task the task
     * @param repair whether it is a repair work order, whose tool names the physical action
     * @param version its source's version
     * @return the report
     */
    static CrewTaskReport reportOf(DamageControlTask task, boolean repair, long version) {
        Optional<RepairToolId> tool = repair ? toolOf(task.context()) : Optional.empty();
        CrewWork.DamageControl work = new CrewWork.DamageControl(task.kind(), task.cell(), task.connection(),
                task.component(), tool);
        int urgency = (int) Math.round(task.severity() * 1_000.0 / URGENCY_BAND) * URGENCY_BAND;
        CrewPriority priority = CrewPriority.of(urgency, CONSEQUENCE.getOrDefault(task.kind(), 500));
        return new CrewTaskReport(keyOf(task), StationRoles.DAMAGE_CONTROL, work, priority,
                Optional.of(task.cell()), reachability(task.context()), version);
    }

    static String keyOf(DamageControlTask task) {
        BlockCell cell = task.cell();
        StringBuilder key = new StringBuilder(PREFIX).append(task.kind().name()).append(':')
                .append(cell.x()).append(',').append(cell.y()).append(',').append(cell.z());
        task.connection().ifPresent(path -> key.append(":p").append(path.value()));
        task.component().ifPresent(component -> key.append(":c").append(component.value()));
        return key.toString();
    }

    private static Optional<RepairToolId> toolOf(DamageControlTaskContext context) {
        for (String named : context.equipment()) {
            int colon = named.indexOf(':');
            if (colon > 0 && colon < named.length() - 1 && !named.endsWith("~")) {
                return Optional.of(new RepairToolId(named.substring(0, colon), named.substring(colon + 1)));
            }
        }
        return Optional.empty();
    }

    private static CrewReachability reachability(DamageControlTaskContext context) {
        return switch (context.accessibility()) {
            case ACCESSIBLE -> CrewReachability.REACHABLE;
            case BLOCKED -> CrewReachability.BLOCKED;
            case UNKNOWN -> CrewReachability.UNKNOWN;
        };
    }

    /** How much leaving each kind of work undone costs the ship, 0 to 1000. */
    private static Map<DamageControlTaskKind, Integer> consequences() {
        Map<DamageControlTaskKind, Integer> table = new EnumMap<>(DamageControlTaskKind.class);
        table.put(DamageControlTaskKind.SEAL_BREACH, 950);
        table.put(DamageControlTaskKind.SUPPRESS_HAZARD, 900);
        table.put(DamageControlTaskKind.ISOLATE_PRESSURE_PATH, 850);
        table.put(DamageControlTaskKind.REPAIR_BULKHEAD, 700);
        table.put(DamageControlTaskKind.RESTORE_BULKHEAD_POWER, 650);
        table.put(DamageControlTaskKind.CLEAR_BULKHEAD, 600);
        table.put(DamageControlTaskKind.REPAIR_COMPONENT, 600);
        table.put(DamageControlTaskKind.REPAIR_CONDUIT, 550);
        table.put(DamageControlTaskKind.REPAIR_COOLANT_PATH, 550);
        table.put(DamageControlTaskKind.REPAIR_CONSOLE, 450);
        table.put(DamageControlTaskKind.REPAIR_HULL, 350);
        table.put(DamageControlTaskKind.MAINTAIN_EMERGENCY_CABLE, 300);
        return table;
    }

    private record Versions(long decompression, long hazard, long repair) {
    }
}
