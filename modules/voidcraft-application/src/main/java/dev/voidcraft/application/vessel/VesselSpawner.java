package dev.voidcraft.application.vessel;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.vessel.ArrivalHold;
import dev.voidcraft.domain.vessel.AssembledPlate;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.ShipConstructionException;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.SiteReport;
import dev.voidcraft.domain.vessel.SiteTickets;
import dev.voidcraft.domain.vessel.VesselBindings;
import dev.voidcraft.domain.vessel.VesselBuildPlan;
import dev.voidcraft.domain.vessel.VesselCause;
import dev.voidcraft.domain.vessel.VesselLedger;
import dev.voidcraft.domain.vessel.VesselLog;
import dev.voidcraft.domain.vessel.VesselReconciler;
import dev.voidcraft.domain.vessel.WorldSaver;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLabel;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselSpec;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Builds the ships content declares, once each, one at a time, and finds them again (ADR-0111 D5 to D8).
 *
 * <p>A vessel's life: the ledger says <i>intent</i> (durable, before the world changes); the site is checked and kept
 * resident; the engine assembles a plate and the ship is labelled in the same call; Voidcraft discovers it; the
 * plate's place is checked; the template is committed section by section within a per-tick budget; the ship is told
 * to be whole; the ledger says <i>standing</i> (durable); slice 3's binding tracks it. After that content never
 * rebuilds, repairs, moves or reverts it.
 *
 * <p>What was decided comes from the ledger; which ship is the vessel's comes from the label; the ship's key follows
 * from the label and is never stored. Absence is never evidence of destruction: a vessel the ledger says stands and the
 * world cannot find is reported, and nothing is built (D6, D7).
 *
 * <p>Thread ownership: the server game thread. {@link #tick} runs where the scenario framework's step runs (P3),
 * {@link #commit} where the repair commits run (P8), because {@code ShipBlockPort.commit} is {@code P8_COMMIT}
 * (ADR-0006 D5).
 */
@CalledOn(ThreadRole.GAME)
public final class VesselSpawner {

    /** Ticks after the first {@link #tick} during which nothing that depends on a ship existing is decided. */
    public static final int STARTUP_GRACE_TICKS = 200;

    /** The least ticks between two attempts to assemble. */
    public static final int ATTEMPT_GAP_TICKS = 20;

    /** The most builds begun per vessel per run, or per content reload, before it is given up. */
    public static final int MAX_ATTEMPTS_PER_RUN = 3;

    /** Ticks without progress after which a build is abandoned. */
    public static final int STALL_TICKS = 600;

    /** How often a vessel that has not settled is looked at again. */
    public static final int RECONCILE_PERIOD_TICKS = 200;

    /** Ticks a build waits after finding its site occupied, or its chunks not loaded, before it asks again. */
    public static final int SITE_RETRY_TICKS = 200;

    /** Ticks between the last commit and telling the atmosphere the ship is whole, so discovery has seen it. */
    public static final int SETTLE_TICKS = 2;

    /** The first plan id the spawner mints: far from the scenario framework's, damage's and repair's ranges. */
    public static final long PLAN_ID_BASE = Long.MAX_VALUE - 414_000_000L;

    /** Where vessels are built. */
    public static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    private static final int SITE_MARGIN_METRES = 8;
    private static final double PLATE_CENTRE_TOLERANCE = 0.5;
    private static final BlockTypeId PLATE_BLOCK = new BlockTypeId("minecraft", "stone");

    /** The ship-facing ports and the spawner's own collaborators. */
    public record Deps(
            ShipDirectory directory,
            ShipStatePort state,
            ShipBlockPort blocks,
            ShipConstructionPort yard,
            VesselLedger ledger,
            VesselBindings bindings,
            SiteTickets tickets,
            ArrivalHold arrival,
            WorldSaver saver,
            VesselLog log) {

        public Deps {
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(yard, "yard");
            Objects.requireNonNull(ledger, "ledger");
            Objects.requireNonNull(bindings, "bindings");
            Objects.requireNonNull(tickets, "tickets");
            Objects.requireNonNull(arrival, "arrival");
            Objects.requireNonNull(saver, "saver");
            Objects.requireNonNull(log, "log");
        }
    }

    /**
     * A declaration that asks for a ship to be built, with its template read.
     *
     * @param key the vessel's content key
     * @param spawn what to build, where and under which revision
     * @param template the template the declaration names
     * @param planned the procedural object that reaches the hull and its margin, when one does: such a vessel is not
     *     built, though one already built is found and bound as usual
     */
    public record Declared(CelestialKey key, VesselSpawn spawn, VesselTemplate template, Optional<String> planned) {

        public Declared {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(spawn, "spawn");
            Objects.requireNonNull(template, "template");
            Objects.requireNonNull(planned, "planned");
        }

        /** A declaration whose site is clear. */
        public Declared(CelestialKey key, VesselSpawn spawn, VesselTemplate template) {
            this(key, spawn, template, Optional.empty());
        }
    }

    private static final String WAITING = "WAITING";
    private static final String BUILDING = "BUILDING";
    private static final String STANDING = "STANDING";
    private static final String UNRESOLVED = "UNRESOLVED";
    private static final String REMOVED = "REMOVED";
    private static final String UNDECLARED = "UNDECLARED";

    private Consumer<ShipKey> shipBound = ship -> { };
    private Runnable beforeAssemble = () -> { };
    private Runnable afterAssemble = () -> { };

    /**
     * Told when a declared vessel is bound to a ship key, including one found again after a restart.
     *
     * @param listener the listener
     */
    public void whenShipBound(Consumer<ShipKey> listener) {
        this.shipBound = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Runs around the engine's assemble call, so a synchronous discovery can be marked before it returns.
     *
     * @param before runs immediately before the engine is asked
     * @param after runs when that call has returned, including when it refused
     */
    public void aroundAssemble(Runnable before, Runnable after) {
        this.beforeAssemble = Objects.requireNonNull(before, "before");
        this.afterAssemble = Objects.requireNonNull(after, "after");
    }

    /** One declared vessel, as the catalog stated it when it last changed. */
    private static final class Slot {
        final CelestialKey key;
        final VesselSpawn spawn;
        final VesselTemplate turned;
        final BlockCell centre;
        final BlockRegion hullVolume;
        final String label;
        final long spec;
        final Optional<String> planned;
        String state = WAITING;
        VesselCause cause;
        ShipKey ship;
        boolean drifted;
        boolean settled;
        int attempts;
        long retryAt;

        Slot(Declared declared) {
            this.key = declared.key();
            this.planned = declared.planned();
            this.spawn = declared.spawn();
            this.turned = declared.template().turnedBowToward(spawn.bow());
            this.centre = new BlockCell(Math.toIntExact(spawn.x()), Math.toIntExact(spawn.y()),
                    Math.toIntExact(spawn.z()));
            BlockRegion bounds = turned.bounds();
            this.hullVolume = BlockRegion.between(
                    new BlockCell(centre.x() + bounds.min().x() - SITE_MARGIN_METRES,
                            centre.y() + bounds.min().y() - SITE_MARGIN_METRES,
                            centre.z() + bounds.min().z() - SITE_MARGIN_METRES),
                    new BlockCell(centre.x() + bounds.max().x() + SITE_MARGIN_METRES,
                            centre.y() + bounds.max().y() + SITE_MARGIN_METRES,
                            centre.z() + bounds.max().z() + SITE_MARGIN_METRES));
            this.label = VesselLabel.of(key, spawn.revision());
            this.spec = VesselSpec.fingerprint(declared.template(), spawn);
        }

        String id() {
            return key + "#" + spawn.revision();
        }
    }

    private enum Phase {
        WRITING_INTENT, SITE, DISCOVERING, BUILDING, SETTLING, WRITING_STANDING, STUCK
    }

    /** The one build under way. It holds its own copy of everything, so a content reload cannot change it. */
    private static final class Build {
        final Slot slot;
        final Optional<ShipKey> adopted;
        Phase phase;
        long phaseSince;
        long lastProgress;
        boolean awaitingLedger;
        boolean ledgerFailed;
        long ledgerRetryAt;
        AssembledPlate plate;
        ShipKey ship;
        List<List<BlockMutation>> plans = List.of();
        /** Every cell the plans write, which is held resident while they are committed. */
        BlockRegion footprint;
        int next;
        long settleAt;
        boolean held;
        boolean saveWarned;
        boolean standingWarned;

        Build(Slot slot, Optional<ShipKey> adopted, Phase phase, long tick) {
            this.slot = slot;
            this.adopted = adopted;
            this.phase = phase;
            this.phaseSince = tick;
            this.lastProgress = tick;
        }
    }

    private final Deps deps;
    private final Map<CelestialKey, Slot> slots = new LinkedHashMap<>();
    private final Set<String> durableIntent = new HashSet<>();
    private final List<String> undeclaredLines = new ArrayList<>();
    private int blocksPerTick = 2_048;
    private int maxResident = Integer.MAX_VALUE;
    private Build build;
    private long startedAt = -1L;
    private long lastTick;
    private long nextEvaluation;
    private long lastAttemptTick = Long.MIN_VALUE / 2;
    private long planCounter;
    private int built;
    private boolean ledgerWarned;
    private boolean historyChecked;

    /** @param deps the Ship API ports and the spawner's collaborators */
    public VesselSpawner(Deps deps) {
        this.deps = Objects.requireNonNull(deps, "deps");
    }

    // -----------------------------------------------------------------
    // Content
    // -----------------------------------------------------------------

    /**
     * Takes the vessels the catalog now declares. A build under way is not interrupted, even by a catalog that no
     * longer declares it; every vessel is looked at again, and the count of attempts starts fresh.
     *
     * @param declared the declarations that ask for a ship to be built, in declaration order
     * @param vesselBlocksPerTick the most blocks committed in one tick, all vessels together
     */
    public void catalogChanged(List<Declared> declared, int vesselBlocksPerTick) {
        catalogChanged(declared, vesselBlocksPerTick, Integer.MAX_VALUE);
    }

    /**
     * Takes the vessels the catalog now declares, with the most ships built from content that may stand.
     *
     * @param declared the declarations that ask for a ship to be built, in declaration order
     * @param vesselBlocksPerTick the most blocks committed in one tick, all vessels together; a plan is never larger
     * @param maxStanding the most ships the ledger may hold as standing, every revision of every vessel counted
     *     (a ship stays resident for ever, and a declaration whose revision was raised leaves its old ship standing);
     *     a new ship is not begun past it, and an adopted one, which is not new, is
     */
    public void catalogChanged(List<Declared> declared, int vesselBlocksPerTick, int maxStanding) {
        Objects.requireNonNull(declared, "declared");
        if (vesselBlocksPerTick < 1) {
            throw new IllegalArgumentException("vesselBlocksPerTick is at least 1, got " + vesselBlocksPerTick);
        }
        if (maxStanding < 1) {
            throw new IllegalArgumentException("maxStanding is at least 1, got " + maxStanding);
        }
        blocksPerTick = vesselBlocksPerTick;
        maxResident = maxStanding;
        slots.clear();
        for (Declared one : declared) {
            try {
                slots.put(one.key(), new Slot(one));
            } catch (ArithmeticException outOfRange) {
                deps.log.warn("vessel " + one.key() + " r" + one.spawn().revision()
                        + " is declared at a coordinate no block can have; skipped");
            }
        }
        undeclaredLines.clear();
        historyChecked = false;
        nextEvaluation = 0L;
    }

    // -----------------------------------------------------------------
    // P3
    // -----------------------------------------------------------------

    /**
     * One tick of everything but the block commits: ledger completions, the build's phases, and, when something is
     * unsettled and it is time, a look at the vessels.
     *
     * @param serverTick the server's tick count
     */
    public void tick(long serverTick) {
        lastTick = serverTick;
        if (startedAt < 0) {
            startedAt = serverTick;
            for (VesselLedgerRecord record : deps.ledger.records()) {
                if (record.state() == VesselRecordState.SPAWNING) {
                    durableIntent.add(record.key() + "#" + record.revision());
                }
            }
        }
        deps.ledger.drain();
        if (!deps.ledger.usable()) {
            if (!slots.isEmpty()) {
                if (!ledgerWarned) {
                    ledgerWarned = true;
                    deps.log.warn("vessel ledger unusable (" + deps.ledger.unusableReason()
                            + "): no vessel is built this run");
                }
                for (Slot slot : slots.values()) {
                    slot.state = WAITING;
                    slot.cause = VesselCause.LEDGER_UNAVAILABLE;
                }
            }
            return;
        }
        if (build != null) {
            advance(serverTick);
            return;
        }
        if (serverTick >= nextEvaluation) {
            evaluate(serverTick);
        }
    }

    private boolean graceOver(long serverTick) {
        return serverTick - startedAt >= STARTUP_GRACE_TICKS;
    }

    private void evaluate(long serverTick) {
        boolean graceOver = graceOver(serverTick);
        List<Slot> candidates = new ArrayList<>();
        Map<Slot, Optional<ShipKey>> adopted = new LinkedHashMap<>();
        boolean unsettled = false;
        for (Slot slot : slots.values()) {
            if (slot.settled) {
                continue;
            }
            Optional<VesselLedgerRecord> record = deps.ledger.record(slot.key, slot.spawn.revision());
            // Even a vessel with no record is looked for by its label once the grace is over: a ledger that was lost or
            // restored from before the build must not make a second ship (ADR-0111 D6, D7).
            Labelled labelled = graceOver ? deps.yard.shipsLabelled(slot.label) : new Labelled(List.of(), 0);
            VesselReconciler.Decision decision = VesselReconciler.decide(OptionalLong.of(slot.spec), record,
                    labelled, graceOver);
            if (decision instanceof VesselReconciler.Build && slot.planned.isPresent()) {
                if (slot.cause != VesselCause.SITE_OVERLAPS_PLANNED) {
                    deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " is not built: "
                            + slot.planned.get() + " reaches its hull and the 8 m margin");
                }
                setWaiting(slot, UNRESOLVED, VesselCause.SITE_OVERLAPS_PLANNED);
            } else if (decision instanceof VesselReconciler.Build && standingElsewhere(slot) >= maxResident) {
                setWaiting(slot, WAITING, VesselCause.RESIDENT_CAP);
                unsettled = true;
            } else if (decision instanceof VesselReconciler.Build) {
                candidates.add(slot);
                adopted.put(slot, Optional.empty());
            } else if (decision instanceof VesselReconciler.Adopt adopt) {
                if (record.isPresent() && record.get().specFingerprint() != slot.spec) {
                    // The template, the place or the facing was edited since the intent was written: the ship is half
                    // of the old declaration, and committing the new one over it would make a hull that is neither.
                    if (slot.cause != VesselCause.ADOPT_REFUSED) {
                        deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " ship#"
                                + adopt.ship().value() + " is an unfinished build of a declaration that has since "
                                + "changed; it is left as it is (raise the revision to build the new one)");
                    }
                    setWaiting(slot, UNRESOLVED, VesselCause.ADOPT_REFUSED);
                    slot.settled = true;
                } else if (deps.yard.crewAboard(adopt.ship())) {
                    // An interrupted build whose ship people are now aboard is theirs: nothing is committed to it.
                    if (slot.cause != VesselCause.ADOPT_REFUSED) {
                        deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " ship#"
                                + adopt.ship().value() + " carries the label of an unfinished build and has crew "
                                + "aboard; it is left as it is");
                    }
                    setWaiting(slot, UNRESOLVED, VesselCause.ADOPT_REFUSED);
                    unsettled = true;
                } else {
                    candidates.add(slot);
                    adopted.put(slot, Optional.of(adopt.ship()));
                }
            } else if (decision instanceof VesselReconciler.Bind bind) {
                if (!bindStanding(slot, bind.ship(), bind.drifted())) {
                    unsettled = true;
                }
            } else if (decision instanceof VesselReconciler.Unresolved unresolved) {
                setWaiting(slot, UNRESOLVED, unresolved.cause());
                unsettled = true;
            } else if (decision instanceof VesselReconciler.Nothing nothing) {
                if (nothing.cause().isPresent()) {
                    setWaiting(slot, WAITING, nothing.cause().get());
                    unsettled = true;
                } else {
                    slot.state = REMOVED;
                    slot.cause = null;
                    slot.settled = true;
                }
            }
        }
        if (graceOver && !historyChecked) {
            historyChecked = true;
            checkHistory();
        } else if (!historyChecked) {
            unsettled = true;
        }
        long wake = serverTick + RECONCILE_PERIOD_TICKS;
        if (!candidates.isEmpty()) {
            Slot chosen = null;
            for (Slot slot : candidates) {
                if (slot.attempts >= MAX_ATTEMPTS_PER_RUN) {
                    setWaiting(slot, UNRESOLVED, VesselCause.GAVE_UP);
                } else if (chosen == null && serverTick >= slot.retryAt
                        && serverTick - lastAttemptTick >= ATTEMPT_GAP_TICKS) {
                    chosen = slot;
                } else if (chosen == null) {
                    setWaiting(slot, WAITING, slot.cause);
                    wake = Math.min(wake, Math.max(serverTick + 1,
                            Math.max(slot.retryAt, lastAttemptTick + ATTEMPT_GAP_TICKS)));
                }
            }
            if (chosen != null) {
                for (Slot slot : candidates) {
                    if (slot != chosen && slot.attempts < MAX_ATTEMPTS_PER_RUN) {
                        setWaiting(slot, WAITING, VesselCause.OTHER_VESSEL_BUILDING);
                    }
                }
                begin(chosen, adopted.get(chosen), serverTick);
                return;
            }
            unsettled = true;
        }
        nextEvaluation = unsettled || !candidates.isEmpty() ? wake : Long.MAX_VALUE;
    }

    private void checkHistory() {
        for (VesselLedgerRecord record : deps.ledger.records()) {
            Slot declared = slots.get(record.key());
            if (declared != null && declared.spawn.revision() == record.revision()) {
                continue;
            }
            Labelled labelled = deps.yard.shipsLabelled(VesselLabel.of(record.key(), record.revision()));
            VesselReconciler.Decision decision = VesselReconciler.decide(OptionalLong.empty(), Optional.of(record),
                    labelled, true);
            if (decision instanceof VesselReconciler.Undeclared undeclared) {
                String line = record.key() + " r" + record.revision() + " UNDECLARED ship#"
                        + undeclared.ship().value();
                undeclaredLines.add(line);
                deps.log.warn("vessel " + line + ": the declaration is gone or is at another revision; the ship stays");
            }
        }
    }

    private void setWaiting(Slot slot, String state, VesselCause cause) {
        boolean changed = !state.equals(slot.state) || cause != slot.cause;
        slot.state = state;
        slot.cause = cause;
        if (changed && cause != null && cause != VesselCause.OTHER_VESSEL_BUILDING
                && cause != VesselCause.STARTUP_GRACE) {
            deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " " + state + " " + cause);
        }
    }

    /** How many ships the ledger holds as standing, other than this vessel's own: what a new one would join. */
    private int standingElsewhere(Slot slot) {
        int count = 0;
        for (VesselLedgerRecord record : deps.ledger.records()) {
            if (record.state() == VesselRecordState.STANDING
                    && !(record.key().equals(slot.key) && record.revision() == slot.spawn.revision())) {
                count++;
            }
        }
        return count;
    }

    /** @return whether the vessel is tracked now; false leaves it unresolved, to be tried again */
    private boolean bindStanding(Slot slot, ShipKey ship, boolean drifted) {
        slot.ship = ship;
        slot.drifted = drifted;
        Optional<ShipKey> previous = deps.bindings.boundTo(slot.key);
        if (previous.isPresent() && !previous.get().equals(ship)) {
            deps.bindings.unbind(slot.key);
        }
        if (deps.bindings.bind(slot.key, ship)) {
            slot.state = STANDING;
            slot.cause = null;
            slot.settled = true;
            if (drifted) {
                deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision()
                        + " DRIFTED: the declaration no longer says what was built; the ship stays as it is");
            }
            return true;
        }
        // The binding was refused: put back what was there, so a refusal never costs a vessel the tracking it had.
        if (previous.isPresent() && !previous.get().equals(ship)) {
            deps.bindings.bind(slot.key, previous.get());
        }
        setWaiting(slot, UNRESOLVED, VesselCause.BIND_REFUSED);
        return false;
    }

    private void begin(Slot slot, Optional<ShipKey> adopted, long serverTick) {
        slot.state = BUILDING;
        slot.cause = null;
        lastAttemptTick = serverTick;
        Optional<VesselLedgerRecord> record = deps.ledger.record(slot.key, slot.spawn.revision());
        boolean durable = record.isPresent() && record.get().state() == VesselRecordState.SPAWNING
                && durableIntent.contains(slot.id());
        Build next = new Build(slot, adopted, adopted.isPresent() ? Phase.DISCOVERING : Phase.SITE, serverTick);
        build = next;
        if (adopted.isPresent()) {
            next.ship = adopted.get();
            slot.attempts++;
            deps.log.info("vessel " + slot.key + " r" + slot.spawn.revision() + " adopting ship#"
                    + adopted.get().value() + ", the unfinished build the label found");
        } else if (!durable) {
            next.phase = Phase.WRITING_INTENT;
            writeIntent(next, serverTick);
        }
    }

    private void writeIntent(Build current, long serverTick) {
        Slot slot = current.slot;
        VesselLedgerRecord record = new VesselLedgerRecord(slot.key, slot.spawn.revision(),
                VesselRecordState.SPAWNING, slot.spec, serverTick);
        current.awaitingLedger = true;
        deps.ledger.put(record, () -> {
            durableIntent.add(slot.id());
            current.awaitingLedger = false;
            if (build == current && current.phase == Phase.WRITING_INTENT) {
                deps.log.info("vessel " + slot.key + " r" + slot.spawn.revision() + " SPAWNING");
                current.phase = Phase.SITE;
                current.phaseSince = lastTick;
                current.lastProgress = lastTick;
            }
        }, () -> {
            current.awaitingLedger = false;
            current.ledgerFailed = true;
        });
    }

    private void advance(long serverTick) {
        Build current = build;
        switch (current.phase) {
            case WRITING_INTENT -> writingIntent(current, serverTick);
            case SITE -> site(current, serverTick);
            case DISCOVERING -> discovering(current, serverTick);
            case BUILDING -> {
                if (serverTick - current.lastProgress > STALL_TICKS) {
                    abort(current, VesselCause.BUILD_STALLED, serverTick);
                }
            }
            case SETTLING -> settling(current, serverTick);
            case WRITING_STANDING -> writingStanding(current, serverTick);
            case STUCK -> stuck(current, serverTick);
            default -> throw new IllegalStateException("unknown phase " + current.phase);
        }
    }

    private void writingIntent(Build current, long serverTick) {
        if (current.ledgerFailed && !current.awaitingLedger) {
            current.ledgerFailed = false;
            current.ledgerRetryAt = serverTick + ATTEMPT_GAP_TICKS;
        }
        if (current.ledgerRetryAt != 0 && serverTick >= current.ledgerRetryAt && !current.awaitingLedger) {
            current.ledgerRetryAt = 0;
            writeIntent(current, serverTick);
        }
        if (serverTick - current.phaseSince > STALL_TICKS) {
            release(current, VesselCause.LEDGER_UNAVAILABLE, serverTick);
        }
    }

    private void site(Build current, long serverTick) {
        Slot slot = current.slot;
        deps.tickets.renew(SPACE, slot.hullVolume);
        SiteReport report = deps.yard.inspectSite(SPACE, slot.hullVolume);
        switch (report.kind()) {
            case CLEAR -> assemble(current, serverTick);
            case NOT_RESIDENT -> {
                if (serverTick - current.phaseSince > STALL_TICKS) {
                    release(current, VesselCause.CHUNKS_NOT_RESIDENT, serverTick);
                } else {
                    slot.cause = VesselCause.CHUNKS_NOT_RESIDENT;
                }
            }
            default -> release(current, VesselCause.SITE_OCCUPIED, serverTick);
        }
    }

    private void assemble(Build current, long serverTick) {
        Slot slot = current.slot;
        slot.attempts++;
        lastAttemptTick = serverTick;
        beforeAssemble.run();
        try {
            try {
                current.plate = deps.yard.assemble(SPACE, slot.centre, slot.label);
            } catch (ShipConstructionException refused) {
                deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " the engine declined: "
                        + refused.getMessage());
                release(current, VesselCause.ENGINE_REFUSED, serverTick);
                return;
            }
        } finally {
            afterAssemble.run();
        }
        current.phase = Phase.DISCOVERING;
        current.phaseSince = serverTick;
        current.lastProgress = serverTick;
    }

    private void discovering(Build current, long serverTick) {
        Slot slot = current.slot;
        if (serverTick - current.phaseSince > STALL_TICKS) {
            abort(current, VesselCause.BUILD_STALLED, serverTick);
            return;
        }
        if (current.ship == null) {
            Optional<ShipKey> found = deps.yard.shipOf(current.plate);
            if (found.isEmpty()) {
                return;
            }
            current.ship = found.get();
            shipBound.accept(current.ship);
        }
        ShipResult<ShipHandle> handle = deps.directory.resolve(current.ship);
        if (!handle.isAvailable()) {
            return;
        }
        ShipResult<ShipFrame> frame = deps.state.frameOf(handle.orElseThrow());
        if (!frame.isAvailable()) {
            return;
        }
        BlockCell plateCell = plateCellOf(frame.orElseThrow(), slot);
        // The plate stays in every ship, so its centre block says whether the ship is where the declaration says, for a
        // ship just assembled and for one adopted alike: the template is never committed to a ship that has moved.
        ShipResult<BlockSample> sample = deps.blocks.sample(handle.orElseThrow(), plateCell);
        if (!sample.isAvailable()) {
            return;
        }
        if (!sample.orElseThrow().type().equals(PLATE_BLOCK)) {
            deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " the plate is not at "
                    + slot.centre + ": the block at " + plateCell + " is " + sample.orElseThrow().type());
            if (current.adopted.isPresent()) {
                // Not a ship this build made: it is left exactly as it is, and an operator decides.
                build = null;
                slot.settled = true;
                setWaiting(slot, UNRESOLVED, VesselCause.ADOPT_REFUSED);
                return;
            }
            abort(current, VesselCause.ENGINE_REFUSED, serverTick);
            return;
        }
        current.plans = VesselBuildPlan.of(slot.turned, plateCell, blocksPerTick);
        current.footprint = footprintOf(current.plans);
        current.next = 0;
        deps.arrival.hold(current.ship);
        current.held = true;
        current.phase = Phase.BUILDING;
        current.phaseSince = serverTick;
        current.lastProgress = serverTick;
    }

    /** The least region holding every cell the plans write. */
    private static BlockRegion footprintOf(List<List<BlockMutation>> plans) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (List<BlockMutation> plan : plans) {
            for (BlockMutation mutation : plan) {
                BlockCell cell = mutation.cell();
                minX = Math.min(minX, cell.x());
                minY = Math.min(minY, cell.y());
                minZ = Math.min(minZ, cell.z());
                maxX = Math.max(maxX, cell.x());
                maxY = Math.max(maxY, cell.y());
                maxZ = Math.max(maxZ, cell.z());
            }
        }
        return minX > maxX ? null
                : BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /** The shipyard cell of the plate's centre block, from where the frame puts the declared world block. */
    private static BlockCell plateCellOf(ShipFrame frame, Slot slot) {
        ModelPoint at = frame.toModel(new WorldPoint(slot.centre.x() + 0.5, slot.centre.y() + 0.5,
                slot.centre.z() + 0.5));
        return new BlockCell((int) Math.round(at.x() - PLATE_CENTRE_TOLERANCE),
                (int) Math.round(at.y() - PLATE_CENTRE_TOLERANCE),
                (int) Math.round(at.z() - PLATE_CENTRE_TOLERANCE));
    }

    private void settling(Build current, long serverTick) {
        if (serverTick < current.settleAt) {
            return;
        }
        Slot slot = current.slot;
        if (current.held) {
            deps.arrival.arrived(current.ship);
            current.held = false;
        }
        // The ledger may say STANDING only for a ship the engine has saved: a hard stop between the two would
        // otherwise lose a vessel the ledger knows, and a vessel the ledger knows is never rebuilt (ADR-0111 D6).
        long saveStarted = System.nanoTime();
        try {
            deps.saver.save();
        } catch (RuntimeException failed) {
            if (!current.saveWarned) {
                current.saveWarned = true;
                deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " the world could not be saved ("
                        + failed.getMessage() + "); trying again every second, and the ledger still says SPAWNING");
            }
            slot.cause = VesselCause.WORLD_NOT_SAVED;
            current.settleAt = serverTick + ATTEMPT_GAP_TICKS;
            return;
        }
        deps.log.info("vessel " + slot.key + " r" + slot.spawn.revision() + " the world was saved in "
                + (System.nanoTime() - saveStarted) / 1_000_000L + " ms");
        current.phase = Phase.WRITING_STANDING;
        current.phaseSince = serverTick;
        current.ledgerRetryAt = 0;
        putStanding(current, serverTick);
    }

    private void putStanding(Build current, long serverTick) {
        Slot slot = current.slot;
        VesselLedgerRecord standing = new VesselLedgerRecord(slot.key, slot.spawn.revision(),
                VesselRecordState.STANDING, slot.spec, serverTick);
        current.awaitingLedger = true;
        deps.ledger.put(standing, () -> current.awaitingLedger = false, () -> {
            current.awaitingLedger = false;
            current.ledgerFailed = true;
        });
    }

    private void writingStanding(Build current, long serverTick) {
        if (current.awaitingLedger) {
            return;
        }
        Slot slot = current.slot;
        if (current.ledgerFailed) {
            // The ship is whole and saved; only the record is missing. Say so once, and ask again every second: a
            // full or read-only disk must not make the writer rewrite the file twenty times a second.
            current.ledgerFailed = false;
            current.ledgerRetryAt = serverTick + ATTEMPT_GAP_TICKS;
            slot.cause = VesselCause.LEDGER_UNAVAILABLE;
            if (!current.standingWarned) {
                current.standingWarned = true;
                deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision() + " ship#" + current.ship.value()
                        + " is whole, but STANDING could not be written to the ledger; trying again every second");
            }
            return;
        }
        if (current.ledgerRetryAt != 0) {
            if (serverTick >= current.ledgerRetryAt) {
                current.ledgerRetryAt = 0;
                putStanding(current, serverTick);
            }
            return;
        }
        deps.log.info("vessel " + slot.key + " r" + slot.spawn.revision() + " STANDING ship#"
                + current.ship.value());
        built++;
        build = null;
        Slot live = slots.get(slot.key);
        Slot target = live != null && live.spawn.revision() == slot.spawn.revision() ? live : slot;
        bindStanding(target, current.ship, false);
        nextEvaluation = serverTick;
    }

    private void stuck(Build current, long serverTick) {
        if (serverTick % ATTEMPT_GAP_TICKS != 0) {
            return;
        }
        if (!deps.yard.crewAboard(current.ship)) {
            abort(current, VesselCause.STUCK, serverTick);
        }
    }

    // -----------------------------------------------------------------
    // P8
    // -----------------------------------------------------------------

    /**
     * Commits the next plans of the build under way, within the per-tick budget: whole plans, and only while the next
     * one fits, so a tick commits at most {@code vessel_blocks_per_tick} mutations (plans are cut to that size).
     *
     * @param serverTick the server's tick count
     */
    public void commit(long serverTick) {
        Build current = build;
        if (current == null || current.phase != Phase.BUILDING) {
            return;
        }
        ShipResult<ShipHandle> handle = deps.directory.resolve(current.ship);
        if (!handle.isAvailable()) {
            return;
        }
        // A template may reach further from her plate than the backend keeps resident round her blocks (ADR-0111's
        // "Why 64", ADR-0030's fifth amendment), so its place is held, every tick until it is built: a cell not yet
        // loaded answers REGION_NOT_RESIDENT below, and a later tick tries again.
        if (current.footprint != null) {
            deps.blocks.holdResident(handle.orElseThrow(), current.footprint);
        }
        int committed = 0;
        while (current.next < current.plans.size()) {
            List<BlockMutation> mutations = current.plans.get(current.next);
            // A plan is never larger than the budget it was cut for, so a tick commits at most the budget; a reload
            // that lowers it applies to the next build, and until then the first plan of a tick may run over it.
            if (committed > 0 && committed + mutations.size() > blocksPerTick) {
                break;
            }
            ShipResult<?> result;
            try {
                result = deps.blocks.commit(new BlockMutationPlan(handle.orElseThrow(),
                        new PlanId(PLAN_ID_BASE + planCounter++), mutations));
            } catch (RuntimeException failed) {
                deps.log.warn("vessel " + current.slot.key + " r" + current.slot.spawn.revision()
                        + " a commit threw: " + failed);
                abort(current, VesselCause.ENGINE_REFUSED, serverTick);
                return;
            }
            if (!result.isAvailable()) {
                FaultCode code = result.fault().orElseThrow().code();
                if (code == FaultCode.REGION_NOT_RESIDENT) {
                    return;
                }
                deps.log.warn("vessel " + current.slot.key + " r" + current.slot.spawn.revision()
                        + " a commit was refused: " + code);
                abort(current, VesselCause.ENGINE_REFUSED, serverTick);
                return;
            }
            current.next++;
            committed += mutations.size();
            current.lastProgress = serverTick;
        }
        if (current.next >= current.plans.size()) {
            current.phase = Phase.SETTLING;
            current.settleAt = serverTick + SETTLE_TICKS;
            current.slot.cause = null;
        } else {
            current.slot.cause = VesselCause.BUDGET_BACKLOG;
        }
    }

    // -----------------------------------------------------------------
    // Failure
    // -----------------------------------------------------------------

    /** Ends a build that has made nothing in the world yet, and says when to try again. */
    private void release(Build current, VesselCause cause, long serverTick) {
        Slot slot = current.slot;
        build = null;
        slot.retryAt = serverTick + (cause == VesselCause.ENGINE_REFUSED ? ATTEMPT_GAP_TICKS : SITE_RETRY_TICKS);
        finishFailure(slot, cause, serverTick);
    }

    /**
     * Ends a build that has made a ship. The ship carries the label and has been shown to nobody, so it is deleted,
     * <b>unless anyone is aboard</b>: then it is left, the build waits, and the cause is {@code STUCK}.
     */
    private void abort(Build current, VesselCause cause, long serverTick) {
        Slot slot = current.slot;
        if (current.ship != null && deps.yard.crewAboard(current.ship)) {
            if (current.phase != Phase.STUCK) {
                deps.log.warn("vessel " + slot.key + " r" + slot.spawn.revision()
                        + " the build was abandoned (" + cause + ") with crew aboard; the ship is not deleted");
            }
            current.phase = Phase.STUCK;
            slot.state = BUILDING;
            slot.cause = VesselCause.STUCK;
            return;
        }
        if (current.held) {
            deps.arrival.arrived(current.ship);
            current.held = false;
        }
        if (current.ship != null && current.adopted.isEmpty()) {
            // Only a ship this build made is ever deleted: an adopted one was there before, and may be used.
            deps.yard.delete(current.ship);
        }
        build = null;
        slot.retryAt = serverTick + ATTEMPT_GAP_TICKS;
        finishFailure(slot, current.phase == Phase.STUCK ? VesselCause.STUCK : cause, serverTick);
    }

    private void finishFailure(Slot slot, VesselCause cause, long serverTick) {
        Slot live = slots.get(slot.key);
        Slot target = live != null && live.spawn.revision() == slot.spawn.revision() ? live : slot;
        if (target != slot) {
            target.attempts = slot.attempts;
            target.retryAt = slot.retryAt;
        }
        if (target.attempts >= MAX_ATTEMPTS_PER_RUN) {
            setWaiting(target, UNRESOLVED, VesselCause.GAVE_UP);
        } else {
            setWaiting(target, WAITING, cause);
        }
        nextEvaluation = serverTick + 1;
    }

    // -----------------------------------------------------------------
    // Operator
    // -----------------------------------------------------------------

    /**
     * Deletes the ship a vessel's label finds, writes {@code REMOVED}, and unbinds it; for the declared revision.
     *
     * @param key the vessel's content key
     * @return what was done, as lines
     * @throws VesselRefusal see {@link #despawn(CelestialKey, OptionalInt)}
     */
    public List<String> despawn(CelestialKey key) {
        return despawn(key, OptionalInt.empty());
    }

    /**
     * Deletes the ship a vessel's label finds, writes {@code REMOVED}, and unbinds it. Only a ship that carries the
     * vessel's label is ever deleted, and never one with a player aboard. When no ship carries the label (it was
     * destroyed, or removed with the engine's own tools) there is nothing to delete and the record is closed, so that
     * it no longer counts against the standing-ships cap.
     *
     * @param key the vessel's content key
     * @param requestedRevision the revision to remove: an old one whose declaration was replaced by a raised
     *     revision, or empty for the declared one (or the newest the ledger holds, when it is no longer declared)
     * @return what was done, as lines
     * @throws VesselRefusal when the key has no live record at that revision, a build is under way, the label finds
     *     more than one ship or one that is not yet discovered, or a player is aboard
     */
    public List<String> despawn(CelestialKey key, OptionalInt requestedRevision) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(requestedRevision, "requestedRevision");
        Slot slot = slots.get(key);
        int revision;
        if (requestedRevision.isPresent()) {
            revision = requestedRevision.getAsInt();
        } else if (slot != null) {
            revision = slot.spawn.revision();
        } else {
            revision = 0;
            for (VesselLedgerRecord record : deps.ledger.records()) {
                if (record.key().equals(key)) {
                    revision = Math.max(revision, record.revision());
                }
            }
        }
        Optional<VesselLedgerRecord> record = revision == 0 ? Optional.empty() : deps.ledger.record(key, revision);
        if (record.isEmpty()) {
            throw new VesselRefusal(VesselRefusal.UNKNOWN, key + " r" + revision + " has no ledger record");
        }
        if (record.get().state() == VesselRecordState.REMOVED) {
            throw new VesselRefusal(VesselRefusal.UNKNOWN, key + " r" + revision + " was removed already");
        }
        if (build != null && build.slot.key.equals(key) && build.slot.spawn.revision() == revision) {
            throw new VesselRefusal(VesselRefusal.BUILDING, key + " r" + revision + " is being built");
        }
        Labelled labelled = deps.yard.shipsLabelled(VesselLabel.of(key, revision));
        if (labelled.undiscovered() > 0 || labelled.ships().size() > 1) {
            throw new VesselRefusal(VesselRefusal.NOT_RESOLVED, "the label of " + key + " r" + revision + " finds "
                    + labelled.ships().size() + " ships and " + labelled.undiscovered() + " undiscovered");
        }
        int removedRevision = revision;
        boolean current = slot != null && slot.spawn.revision() == revision;
        String line;
        if (labelled.ships().isEmpty()) {
            if (current) {
                deps.bindings.unbind(key);
            }
            line = "vessel " + key + " r" + revision + " REMOVED (no ship carries its label: the record is closed)";
        } else {
            ShipKey ship = labelled.ships().get(0);
            if (deps.yard.crewAboard(ship)) {
                throw new VesselRefusal(VesselRefusal.OCCUPIED, "a player is aboard ship#" + ship.value());
            }
            if (!deps.yard.delete(ship)) {
                throw new VesselRefusal(VesselRefusal.NOT_RESOLVED, "the engine did not delete ship#" + ship.value());
            }
            // The declared revision's binding is the vessel's, whichever ship it was left naming (a key that a restart
            // re-minted can name another ship); an old revision's ship is not what the key is bound to, and the
            // binding is left unless it is that ship.
            if (current || deps.bindings.boundTo(key).map(ship::equals).orElse(false)) {
                deps.bindings.unbind(key);
            }
            line = "vessel " + key + " r" + revision + " REMOVED ship#" + ship.value();
        }
        deps.ledger.put(record.get().moved(VesselRecordState.REMOVED, lastTick), () -> { },
                () -> deps.log.warn("vessel " + key + " r" + removedRevision
                        + " REMOVED could not be written; a restart will find no ship and report it unresolved"));
        if (current) {
            slot.state = REMOVED;
            slot.cause = null;
            slot.ship = null;
            slot.settled = true;
        }
        deps.log.info(line);
        return List.of(line);
    }

    // -----------------------------------------------------------------
    // Status
    // -----------------------------------------------------------------

    /** @return the vessels this spawner knows, in declaration order */
    public List<VesselView> views() {
        List<VesselView> views = new ArrayList<>();
        for (Slot slot : slots.values()) {
            views.add(viewOf(slot));
        }
        return views;
    }

    /**
     * @param key a vessel's content key
     * @return what the spawner knows about it, if it is declared with a spawn
     */
    public Optional<VesselView> view(CelestialKey key) {
        Slot slot = slots.get(Objects.requireNonNull(key, "key"));
        return slot == null ? Optional.empty() : Optional.of(viewOf(slot));
    }

    private static VesselView viewOf(Slot slot) {
        return new VesselView(slot.key, slot.spawn.revision(), slot.state, Optional.ofNullable(slot.cause),
                Optional.ofNullable(slot.ship), slot.drifted);
    }

    /** Where a ship is now, as the Ship API says, for a status line; empty text when it does not resolve. */
    private String positionOf(ShipKey ship) {
        ShipResult<ShipHandle> handle = deps.directory.resolve(ship);
        if (!handle.isAvailable()) {
            return "";
        }
        ShipResult<ShipFrame> frame = deps.state.frameOf(handle.orElseThrow());
        if (!frame.isAvailable()) {
            return "";
        }
        WorldPoint at = frame.orElseThrow().toWorld(frame.orElseThrow().modelAnchor());
        return String.format(java.util.Locale.ROOT, " at (%.1f, %.1f, %.1f)", at.x(), at.y(), at.z());
    }

    /**
     * How many blocks a ship holds now, counted through the Ship API, for a status line: a hull of more than the
     * port's sample limit is not scanned on the tick thread, and says so.
     */
    private String blocksOf(ShipKey ship) {
        ShipResult<ShipHandle> handle = deps.directory.resolve(ship);
        if (!handle.isAvailable()) {
            return "";
        }
        ShipResult<BlockRegion> extent = deps.blocks.extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return "";
        }
        BlockRegion box = extent.orElseThrow();
        if (box.cellCount() > deps.blocks.maxSampleRegionCells()) {
            return ", too large to count here";
        }
        ShipResult<List<BlockSample>> samples = deps.blocks.sampleRegion(handle.orElseThrow(), box);
        if (!samples.isAvailable()) {
            return "";
        }
        long solid = samples.orElseThrow().stream().filter(sample -> !sample.type().equals(BlockTypeId.AIR)).count();
        return ", " + solid + " blocks now";
    }

    /** @return how many vessels this run has finished building */
    public int built() {
        return built;
    }

    /** @return the vessel being built right now, if any */
    public Optional<CelestialKey> building() {
        return build == null ? Optional.empty() : Optional.of(build.slot.key);
    }

    /** @return the ledger records whose declaration is gone or is at another revision, and whose ship stands */
    public List<String> undeclared() {
        return List.copyOf(undeclaredLines);
    }

    /** @return one line per declared vessel, then the ones that stand with no declaration, then the counters */
    public List<String> status() {
        List<String> lines = new ArrayList<>();
        lines.add("vessels: " + slots.size() + " declared with a spawn, " + built + " built this run, building "
                + building().map(CelestialKey::toString).orElse("none") + ", ledger "
                + (deps.ledger.usable() ? "usable" : "UNUSABLE (" + deps.ledger.unusableReason() + ")"));
        for (VesselView view : views()) {
            Slot slot = slots.get(view.key());
            lines.add("  " + view.key() + " r" + view.revision() + " " + view.state()
                    + view.cause().map(c -> " " + c).orElse("")
                    + view.ship().map(s -> " ship#" + s.value() + positionOf(s) + blocksOf(s)).orElse("")
                    + (slot == null ? "" : ", template " + slot.turned.blockCount() + " blocks")
                    + (view.drifted() ? " DRIFTED" : ""));
        }
        undeclaredLines.forEach(line -> lines.add("  " + line));
        return lines;
    }
}
