package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteCodec;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouette;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Decides which contact shells one observer is sent, and when (ADR-0134).
 *
 * <p><b>Gated by the report, not beside it.</b> Only a contact the observer's own report carries with
 * {@link KnowledgeField#HULL_SILHOUETTE} is a candidate, so the disclosure matrix alone decides who may be told; the
 * resolution is the contact's tier in that report, 16 cells at {@code BETTER} and 32 at {@code DEEP}. A 32-cell shell
 * too long for the wire is sent at 16 instead.
 *
 * <p><b>Knowledge, not live truth (ADR-0031 D3).</b> A shell is sent only from a scan that started after this observer
 * began asking about the contact and finished no later than the observer last saw it. A contact gone out of sight is
 * not sent its hull's later changes, and one designated only after it was lost is sent nothing at all. Because every
 * subject asks for a scan of its own, when a shell arrives depends on the scan and nothing earlier: not on whether
 * somebody else had looked, and not on whether a decoy's launcher had been scanned already.
 *
 * <p><b>Few, and once.</b> The subjects are the designated contact and the two nearest others by range band. A shell
 * is sent no sooner than {@link #SETTLE_TICKS} after its contact became a subject, once per (token, resolution, scan),
 * at most one a {@link #MIN_INTERVAL_TICKS} per observer and {@link #MAX_SENDS_PER_TICK} across the server. A contact
 * that stops being a subject and becomes one again is sent its shell again, so a client that has let it go gets it
 * back.
 *
 * <p><b>Decoys.</b> {@code shapeOf} maps the ship behind a token to the hull whose shape it wears: itself for a hull,
 * its launcher for a decoy. That is the only place a decoy is told apart, and it is server-side. The mapping is kept
 * for as long as the contact is, so a decoy whose projection has expired goes on wearing its launcher's last-seen
 * shape and stops changing, exactly as a hull that has gone out of sight does.
 */
@CalledOn(ThreadRole.GAME)
public final class HullSilhouetteReplicator {

    /** How long a contact is a subject before its first shell is sent: three seconds. */
    public static final int SETTLE_TICKS = 60;
    /** The least time between two shells sent to one observer: one second. */
    public static final int MIN_INTERVAL_TICKS = 20;
    /** The most shells sent in one tick, across every observer. */
    public static final int MAX_SENDS_PER_TICK = 8;
    /** The designated contact and this many more. */
    public static final int NEAREST = 2;

    private final HullSilhouetteService shells;
    private final HullSilhouetteCodec codec = new HullSilhouetteCodec();
    private final Map<ObserverId, Seat> seats = new HashMap<>();
    private long tick = Long.MIN_VALUE;
    private int sentThisTick;

    /** @param shells every hull's shell */
    public HullSilhouetteReplicator(HullSilhouetteService shells) {
        this.shells = Objects.requireNonNull(shells, "shells");
    }

    private static final class Seat {
        final Map<ContactToken, Long> subjectSince = new HashMap<>();
        final Map<ContactToken, Sent> sent = new HashMap<>();
        final Map<ContactToken, ShipKey> shapes = new HashMap<>();
        long lastSend = Long.MIN_VALUE / 2;
    }

    private record Sent(int resolution, ShipKey shape, long generation,
            List<HullSilhouetteProjection.Marker> markers) {
    }

    /**
     * What one observer is sent this tick, if anything.
     *
     * @param knowledge the observer's own knowledge, which maps a token back to the ship behind it
     * @param report the report this observer was just built
     * @param shapeOf the hull whose shape a ship wears: itself, or a decoy's launcher
     * @param now this tick
     * @return the shells to send now, at most one
     */
    public List<HullSilhouetteProjection> due(
            ObserverKnowledge knowledge,
            ScienceProjection report,
            Function<ShipKey, Optional<ShipKey>> shapeOf,
            TickStamp now) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(shapeOf, "shapeOf");
        if (now.tick() != tick) {
            tick = now.tick();
            sentThisTick = 0;
        }
        Seat seat = seats.computeIfAbsent(knowledge.context().id(), id -> new Seat());
        List<ContactProjection> subjects = subjects(report);
        Set<ContactToken> current = new HashSet<>();
        for (ContactProjection contact : subjects) {
            current.add(contact.token());
            seat.subjectSince.putIfAbsent(contact.token(), now.tick());
        }
        seat.subjectSince.keySet().retainAll(current);
        seat.sent.keySet().retainAll(current);
        Set<ContactToken> reported = new HashSet<>();
        for (ContactProjection contact : report.knowledge().contacts()) {
            reported.add(contact.token());
        }
        seat.shapes.keySet().retainAll(reported);
        List<HullSilhouetteProjection> out = new ArrayList<>(1);
        for (ContactProjection contact : subjects) {
            Optional<ContactRecord> record = knowledge.byToken(contact.token());
            if (record.isEmpty()) {
                continue;
            }
            ShipKey shape = seat.shapes.get(contact.token());
            if (shape == null) {
                Optional<ShipKey> mapped = shapeOf.apply(record.get().target());
                if (mapped.isEmpty()) {
                    continue;
                }
                shape = mapped.get();
                seat.shapes.put(contact.token(), shape);
            }
            long since = seat.subjectSince.get(contact.token());
            boolean detail = contact.tier() == ScanTier.DEEP
                    && knowledge.context().grants().contains(CommandDomain.WEAPONS)
                    && report.solution().filter(s -> s.contact().equals(contact.token())
                            && s.tier() == ScanTier.DEEP).isPresent();
            shells.demand(shape, since, now, detail);
            if (!out.isEmpty() || sentThisTick >= MAX_SENDS_PER_TICK
                    || now.tick() - seat.lastSend < MIN_INTERVAL_TICKS
                    || now.tick() - since < SETTLE_TICKS) {
                continue;
            }
            Optional<HullSilhouetteService.Shells> built =
                    shells.shells(shape, since, record.get().lastObserved().tick());
            if (built.isEmpty()) {
                continue;
            }
            var snapshot = built.orElseThrow();
            int resolution = detail && snapshot.detail().isPresent() ? HullSilhouetteService.TACTICAL_RESOLUTION
                    : contact.tier() == ScanTier.DEEP ? HullSilhouetteService.FINE_RESOLUTION
                    : HullSilhouetteService.COARSE_RESOLUTION;
            HullSilhouetteProjection projection = projectionOf(contact, snapshot, resolution);
            // Cache the requested quality even when its body needs fallback. Do not recompress on idle ticks.
            Sent next = new Sent(resolution, shape, snapshot.generation(), projection.markers());
            if (next.equals(seat.sent.get(contact.token()))) {
                continue;
            }
            if (resolution == HullSilhouetteService.TACTICAL_RESOLUTION && !codec.fits(projection)) {
                projection = projectionOf(contact, snapshot, HullSilhouetteService.FINE_RESOLUTION);
            }
            if (projection.resolution() == HullSilhouetteService.FINE_RESOLUTION && !codec.fits(projection)) {
                projection = projectionOf(contact, snapshot, HullSilhouetteService.COARSE_RESOLUTION);
            }
            seat.sent.put(contact.token(), next);
            seat.lastSend = now.tick();
            sentThisTick++;
            out.add(projection);
        }
        return out;
    }

    /**
     * Forgets an observer whose seat closed.
     *
     * @param observer the observer
     */
    public void forget(ObserverId observer) {
        seats.remove(observer);
    }

    /**
     * Forgets every observer not in a set: those whose seats closed since the last publish.
     *
     * @param live the observers still holding knowledge
     */
    public void retain(Set<ObserverId> live) {
        seats.keySet().retainAll(live);
    }

    /** @return observers with state held */
    public int seats() {
        return seats.size();
    }

    static HullSilhouetteProjection projectionOf(ContactProjection contact, HullSilhouetteService.Shells built,
            int resolution) {
        HullSilhouette shell = built.at(resolution);
        List<HullSilhouetteProjection.Marker> markers = new ArrayList<>();
        if (contact.tier() == ScanTier.DEEP) {
            // Consume only what this seat was told, not the registry of the hull whose shape it wears.
            // In particular a decoy never gets to borrow a launcher's undisclosed component list.
            Set<BlockCell> seen = new HashSet<>();
            for (DisclosedField field : contact.fields()) {
                if (field.field() != KnowledgeField.SUBSYSTEM_CELLS
                        || !(field.value() instanceof DisclosedValue.Vector v) || !v.isFullResolution()
                        || v.x() != (int) v.x() || v.y() != (int) v.y() || v.z() != (int) v.z()) {
                    continue;
                }
                BlockCell cell = new BlockCell((int) v.x(), (int) v.y(), (int) v.z());
                if (built.extent().contains(cell) && seen.add(cell)) {
                    BlockCell min = built.extent().min();
                    double step = built.cellSize(resolution);
                    markers.add(new HullSilhouetteProjection.Marker(cell.x(), cell.y(), cell.z(),
                            axis(cell.x(), min.x(), shell.sizeX(), step, shell.resolution()),
                            axis(cell.y(), min.y(), shell.sizeY(), step, shell.resolution()),
                            axis(cell.z(), min.z(), shell.sizeZ(), step, shell.resolution())));
                }
            }
        }
        return new HullSilhouetteProjection(contact.token(), shell.sizeX(), shell.sizeY(), shell.sizeZ(),
                shell.shell(), markers);
    }

    /** HullOccupancy lays the grid from its minimum. BoxMesh centres each padded axis at half its cell count. */
    private static float axis(int cell, int min, int count, double step, int resolution) {
        return (float) (((cell + 0.5 - min) / step - count / 2.0) * 2.0 / resolution);
    }

    /**
     * The designated contact first, then the nearest others by range band (ties by token), among contacts whose
     * report carries {@link KnowledgeField#HULL_SILHOUETTE}.
     *
     * @param report an observer's report
     * @return at most {@code 1 + NEAREST} contacts
     */
    static List<ContactProjection> subjects(ScienceProjection report) {
        Optional<ContactToken> designated = report.solution().map(TargetSolutionProjection::contact);
        List<ContactProjection> eligible = new ArrayList<>();
        for (ContactProjection contact : report.knowledge().contacts()) {
            if (has(contact, KnowledgeField.HULL_SILHOUETTE)
                    && (contact.tier() == ScanTier.BETTER || contact.tier() == ScanTier.DEEP)) {
                eligible.add(contact);
            }
        }
        List<ContactProjection> chosen = new ArrayList<>(1 + NEAREST);
        designated.flatMap(token -> eligible.stream().filter(c -> c.token().equals(token)).findFirst())
                .ifPresent(chosen::add);
        eligible.stream()
                .filter(contact -> !chosen.contains(contact))
                .sorted(Comparator.comparingInt(HullSilhouetteReplicator::rangeOrder)
                        .thenComparingLong(contact -> contact.token().value()))
                .limit(NEAREST)
                .forEach(chosen::add);
        return chosen;
    }

    private static boolean has(ContactProjection contact, KnowledgeField field) {
        for (DisclosedField disclosed : contact.fields()) {
            if (disclosed.field() == field) {
                return true;
            }
        }
        return false;
    }

    private static int rangeOrder(ContactProjection contact) {
        for (DisclosedField disclosed : contact.fields()) {
            if (disclosed.field() == KnowledgeField.RANGE_BAND
                    && disclosed.value() instanceof DisclosedValue.Bucket b) {
                // Two band counts (coarse and banded) are compared by where in the range they fall.
                return (int) ((long) b.index() * 1024 / b.bucketCount());
            }
        }
        return Integer.MAX_VALUE;
    }
}
