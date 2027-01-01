package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpScan;
import dev.voidcraft.domain.warp.WarpWakes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * ADR-0186: what each player is told by their own ship's warp scanner. Every pass reads, for each ship with a scanner,
 * every other ship whose field is forming in range ({@link WarpScan}), reduced to the scanner's class, and builds each
 * crew member's picture from those her stealth does not hide from them (ADR-0148 D5): a cloaked ship is not in it, and
 * no handle is made for a ship hidden from everyone aboard. Handles are the reading ship's own (1, 2, 3 in the order
 * fields were first read), never a ship key, and are let go {@link #FORGET_TICKS} after a field was last read.
 * INTERCEPT resolves only a handle read in the latest pass.
 *
 * <p>Pure apart from its handle book; the server thread's. Bounded by the ships online with a scanner times those
 * forming a field; each picture by {@link WarpScanProjection#MAX_ROWS}.
 */
final class WarpScanService {

    /** How long a handle outlives the last reading of its field: long enough for a field read on and off. */
    static final long FORGET_TICKS = 20L * 60L;

    /** How long the answer to an INTERCEPT is shown: a minute. */
    static final long ANSWER_TICKS = 20L * 60L;

    /** A stand-in for "nobody in particular" when a ship has no crew to decide her stealth for. */
    private static final UUID NOBODY = new UUID(0L, 0L);

    /**
     * One ship that may read.
     *
     * @param ship the ship
     * @param at where she is
     * @param status whether her scanner reads, and if not why
     * @param grade the class that reads (or the largest blind one); empty with no scanner
     * @param crew who is told: those aboard her
     */
    record Observer(ShipKey ship, WorldPoint at, WarpScanProjection.Status status, Optional<ComponentGrade> grade,
            Collection<UUID> crew) {
        Observer {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(grade, "grade");
            crew = List.copyOf(Objects.requireNonNull(crew, "crew"));
        }
    }

    /**
     * One ship whose field is forming, as the server holds it.
     *
     * @param ship the ship
     * @param at where she is
     * @param field her drive
     */
    record Target(ShipKey ship, WorldPoint at, WarpScan.Field field) {
        Target {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(field, "field");
        }
    }

    /**
     * What one ship read of another in the latest pass: the server's own, for INTERCEPT. Never sent as it is.
     *
     * @param ship the ship read
     * @param handle her handle to the reading ship
     * @param reading what was read of her
     * @param at where she was
     * @param distanceMetres how far she was
     * @param tick when
     * @param laneMetres what is left of her lane, for INTERCEPT's earliest arrival; 0 unless the reading names her lane
     *     (a fact of the chart, not of her, once her lane is read)
     * @param inSystem whether her lane is a jump within one system, whose transit has a floor of its own
     * @param wholeLaneMetres her whole lane's length, which Transwarp's speed is read from; 0 unless her lane is read
     */
    record Read(ShipKey ship, int handle, WarpFieldReading reading, WorldPoint at, double distanceMetres,
            long tick, double laneMetres, boolean inSystem, double wholeLaneMetres) {
    }

    private static final class Book {
        final Map<ShipKey, Integer> handles = new LinkedHashMap<>();
        final Map<ShipKey, Long> lastRead = new HashMap<>();
        final Map<Integer, Read> now = new HashMap<>();
        final Map<WarpWakes.Wake, Integer> wakeHandles = new HashMap<>();
        final Map<Integer, WarpWakes.Wake> wakesNow = new HashMap<>();
        WarpScanProjection.Intercept answer;
        long answeredAt;
        WarpScanProjection latest;
        List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> traces = List.of();
    }

    private final Map<ShipKey, Book> books = new HashMap<>();
    /**
     * The next field handle and wake handle, one count for every book: a book is let go for a pass its ship did not
     * read, and a crew member moves from one ship to another, while their client still holds a handle (the scanner
     * screen keeps a crew's own choice), so no handle is given twice for as long as the server runs.
     */
    private int nextHandle = 1;
    private int nextWake = 1;

    /**
     * One pass.
     *
     * @param observers every ship that may read, and her crew
     * @param targets every ship whose field is forming
     * @param hiddenFrom whether a ship's stealth hides her from a player
     * @param tick the server tick
     * @return each crew member's picture
     */
    Map<UUID, WarpScanProjection> pictures(List<Observer> observers, List<Target> targets,
            BiPredicate<ShipKey, UUID> hiddenFrom, long tick) {
        return pictures(observers, targets, new WarpWakes(), hiddenFrom, tick);
    }

    /**
     * One pass, with the wakes a supercapital or strategic scanner reads.
     *
     * @param observers every ship that may read, and her crew
     * @param targets every ship whose field is forming
     * @param wakes the server's wakes
     * @param hiddenFrom whether a ship's stealth hides her (and so her wake) from a player
     * @param tick the server tick, on the clock the wakes were left by
     * @return each crew member's picture
     */
    Map<UUID, WarpScanProjection> pictures(List<Observer> observers, List<Target> targets, WarpWakes wakes,
            BiPredicate<ShipKey, UUID> hiddenFrom, long tick) {
        Objects.requireNonNull(wakes, "wakes");
        Objects.requireNonNull(observers, "observers");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(hiddenFrom, "hiddenFrom");
        Map<UUID, WarpScanProjection> pictures = new HashMap<>();
        java.util.Set<ShipKey> reading = new java.util.HashSet<>();
        for (Observer observer : observers) {
            reading.add(observer.ship());
            Book book = books.computeIfAbsent(observer.ship(), ignored -> new Book());
            book.now.clear();
            List<Read> read = new ArrayList<>();
            if (observer.status() == WarpScanProjection.Status.READING) {
                for (Target target : targets) {
                    if (target.ship().equals(observer.ship()) || hiddenFromAll(target.ship(), observer, hiddenFrom)) {
                        continue;
                    }
                    double distance = observer.at().distanceTo(target.at());
                    Optional<WarpFieldReading> field = WarpScan.read(observer.grade(), distance, target.field());
                    if (field.isEmpty()) {
                        continue;
                    }
                    boolean lane = field.get().lane().isPresent();
                    WarpLeg leg = target.field().leg();
                    read.add(new Read(target.ship(), 0, field.get(), target.at(), distance, tick,
                            lane ? leg.remainingMetres() : 0, lane && leg.inSystem(),
                            lane ? leg.distanceMetres() : 0));
                }
            }
            read.sort(Comparator.comparingDouble(Read::distanceMetres)
                    .thenComparingLong(each -> each.ship().value()));
            List<Read> named = new ArrayList<>(read.size());
            for (Read each : read) {
                Integer handle = book.handles.get(each.ship());
                if (handle == null) {
                    handle = nextHandle++;
                    book.handles.put(each.ship(), handle);
                }
                book.lastRead.put(each.ship(), tick);
                if (named.size() == WarpScanProjection.MAX_ROWS) {
                    // Beyond what a picture shows: kept by its handle, but not resolvable, so a typed INTERCEPT
                    // cannot name a field the crew were never shown.
                    continue;
                }
                Read held = new Read(each.ship(), handle, each.reading(), each.at(), each.distanceMetres(), tick,
                        each.laneMetres(), each.inSystem(), each.wholeLaneMetres());
                book.now.put(handle, held);
                named.add(held);
            }
            forget(book, tick);
            List<WarpWakes.Wake> wakesRead = new ArrayList<>();
            if (observer.status() == WarpScanProjection.Status.READING && observer.grade().isPresent()) {
                for (WarpWakes.Wake wake : wakes.readable(observer.at(), observer.grade().get(), tick)) {
                    if (!wake.ship().equals(observer.ship()) && !hiddenFromAll(wake.ship(), observer, hiddenFrom)) {
                        wakesRead.add(wake);
                    }
                }
            }
            book.wakeHandles.keySet().retainAll(new java.util.HashSet<>(wakesRead));
            book.wakesNow.clear();
            for (WarpWakes.Wake wake : wakesRead) {
                int handle = book.wakeHandles.computeIfAbsent(wake, ignored -> nextWake++);
                book.wakesNow.put(handle, wake);
            }
            for (UUID player : observer.crew()) {
                pictures.put(player, picture(observer, named, book, player, hiddenFrom, tick));
            }
            book.latest = picture(observer, named, book, NOBODY, hiddenFrom, tick);
            book.traces = traces(observer, named, book, hiddenFrom, tick);
        }
        books.keySet().retainAll(reading);
        return pictures;
    }

    /**
     * @param observer a reading ship
     * @param handle a handle she was told
     * @return what it named in the latest pass, if it was read then
     */
    Optional<Read> resolve(ShipKey observer, int handle) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        return book == null ? Optional.empty() : Optional.ofNullable(book.now.get(handle));
    }

    /**
     * ADR-0187: the handle a reading ship's latest picture shows a ship under, as a crew reads it off the screen; for a
     * server seat (a scenario's crew) choosing the row it means. Never told to anybody as a ship.
     *
     * @param observer a reading ship
     * @param target the ship read
     * @return the handle she was read under in the latest pass; empty when she was not read in it
     */
    java.util.OptionalInt readNow(ShipKey observer, ShipKey target) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        Integer handle = book == null ? null : book.handles.get(Objects.requireNonNull(target, "target"));
        return handle != null && book.now.containsKey(handle) ? java.util.OptionalInt.of(handle)
                : java.util.OptionalInt.empty();
    }

    /**
     * ADR-0187 D20: what a crew orders SLIPSTREAM on: her field while it forms, else her departed wake, both as read in
     * the latest pass, and never a wake whose number a field's row also shows (SLIPSTREAM resolves a field first).
     *
     * @param observer the reading ship
     * @param target the ship to chase
     * @return the handle; empty when her scanner shows neither
     */
    java.util.OptionalInt chaseHandle(ShipKey observer, ShipKey target) {
        java.util.OptionalInt field = readNow(observer, target);
        if (field.isPresent()) {
            return field;
        }
        return seenOf(observer, target).flatMap(Seen::wake).map(wake -> java.util.OptionalInt.of(wake.handle()))
                .orElse(java.util.OptionalInt.empty());
    }

    /**
     * @param observer a reading ship
     * @return the handles she holds, by the ship each names (for inspection and tests)
     */
    Map<ShipKey, Integer> handles(ShipKey observer) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        return book == null ? Map.of() : Map.copyOf(book.handles);
    }

    private static boolean hiddenFromAll(ShipKey target, Observer observer, BiPredicate<ShipKey, UUID> hiddenFrom) {
        if (observer.crew().isEmpty()) {
            return hiddenFrom.test(target, NOBODY);
        }
        for (UUID player : observer.crew()) {
            if (!hiddenFrom.test(target, player)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param observer a reading ship
     * @param handle a wake handle she was told
     * @return the wake it named in the latest pass, if it was read then
     */
    Optional<WarpWakes.Wake> resolveWake(ShipKey observer, int handle) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        return book == null ? Optional.empty() : Optional.ofNullable(book.wakesNow.get(handle));
    }

    /**
     * ADR-0187 D18: one of her departed wakes, under the handle her crew were shown it.
     *
     * @param handle the wake's handle in her latest picture
     * @param wake the wake
     */
    record SeenWake(int handle, WarpWakes.Wake wake) {
        SeenWake {
            Objects.requireNonNull(wake, "wake");
        }
    }

    /**
     * ADR-0187 D18: what one reading ship's latest picture shows of one other ship, for a follow through warp.
     *
     * @param status her scanner as the pass found it
     * @param field the row of the other ship's forming field, by the handle it was shown under
     * @param wake the other ship's youngest departed wake that the picture shows
     */
    record Seen(WarpScanProjection.Status status, Optional<Read> field, Optional<SeenWake> wake) {
        Seen {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(wake, "wake");
        }
    }

    /**
     * ADR-0187 D18: what a reading ship's own scanner showed of one other ship in its latest pass, for PURSUE's and
     * ENGAGE ALL's follow through warp: only rows her crew were shown, nothing of her route. A departed wake whose
     * handle a field's row also shows is left out, because SLIPSTREAM resolves a field's handle first and the press
     * would chase that field's ship instead.
     *
     * @param observer a reading ship
     * @param target the ship followed
     * @return what her picture shows of her; empty when she has made no pass (a ship with no scanner and no crew)
     */
    Optional<Seen> seenOf(ShipKey observer, ShipKey target) {
        Objects.requireNonNull(target, "target");
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        if (book == null || book.latest == null) {
            return Optional.empty();
        }
        java.util.Set<Integer> rows = new java.util.HashSet<>();
        book.latest.rows().forEach(row -> rows.add(row.handle()));
        java.util.Set<Integer> wakeRows = new java.util.HashSet<>();
        book.latest.wakes().forEach(row -> wakeRows.add(row.handle()));
        Optional<Read> field = Optional.empty();
        Integer handle = book.handles.get(target);
        if (handle != null && rows.contains(handle)) {
            field = Optional.ofNullable(book.now.get(handle));
        }
        Optional<SeenWake> wake = Optional.empty();
        for (Map.Entry<Integer, WarpWakes.Wake> entry : book.wakesNow.entrySet()) {
            WarpWakes.Wake each = entry.getValue();
            if (!each.ship().equals(target) || each.end() != WarpWakes.End.DEPARTED
                    || !wakeRows.contains(entry.getKey()) || rows.contains(entry.getKey())) {
                continue;
            }
            if (wake.isEmpty() || each.tick() > wake.get().wake().tick()) {
                wake = Optional.of(new SeenWake(entry.getKey(), each));
            }
        }
        return Optional.of(new Seen(book.latest.status(), field, wake));
    }

    /**
     * @param observer a reading ship
     * @return her latest picture as nobody aboard would be shown it, for inspection
     */
    Optional<WarpScanProjection> latest(ShipKey observer) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        return book == null ? Optional.empty() : Optional.ofNullable(book.latest);
    }

    /**
     * The star map's warp layer (the master plan's section 8): each field and wake her latest picture shows, placed
     * from the rounded bearing, elevation and range her crew were shown, never from the hull itself; with its lane
     * only where the class reads it. One map serves the whole crew, so a ship hidden from any of them is on none.
     *
     * @param observer a reading ship
     * @return what her map's warp layer holds; empty when she reads nothing
     */
    List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> traces(ShipKey observer) {
        Book book = books.get(Objects.requireNonNull(observer, "observer"));
        return book == null ? List.of() : book.traces;
    }

    private static List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> traces(Observer observer,
            List<Read> named, Book book, BiPredicate<ShipKey, UUID> hiddenFrom, long tick) {
        if (observer.status() != WarpScanProjection.Status.READING || observer.grade().isEmpty()) {
            return List.of();
        }
        ComponentGrade sensor = observer.grade().get();
        List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> out = new ArrayList<>();
        for (Read each : named) {
            if (hiddenFromAny(each.ship(), observer, hiddenFrom)) {
                continue;
            }
            WarpScanProjection.Row row = row(observer.at(), each);
            out.add(new dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace(
                    dev.voidcraft.contract.navigation.NavMapView.WarpTraceKind.FIELD,
                    placed(observer.at(), row.bearingDegrees(), row.elevationDegrees(), row.rangeMetres()),
                    each.reading().lane(), each.reading().to(), 0, sensor, each.reading().kind()));
        }
        List<Map.Entry<Integer, WarpWakes.Wake>> wakes = new ArrayList<>(book.wakesNow.entrySet());
        wakes.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Integer, WarpWakes.Wake> entry : wakes) {
            WarpWakes.Wake wake = entry.getValue();
            if (hiddenFromAny(wake.ship(), observer, hiddenFrom)) {
                continue;
            }
            WarpScanProjection.WakeRow row = wakeRow(observer.at(), entry.getKey(), wake, tick);
            boolean departed = wake.end() == WarpWakes.End.DEPARTED;
            out.add(new dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace(departed
                    ? dev.voidcraft.contract.navigation.NavMapView.WarpTraceKind.DEPARTED
                    : dev.voidcraft.contract.navigation.NavMapView.WarpTraceKind.ARRIVED,
                    placed(observer.at(), row.bearingDegrees(), row.elevationDegrees(), row.rangeMetres()),
                    Optional.of(wake.leg().lane()), Optional.of(wake.leg().to()), row.ageTicks(), sensor,
                    Optional.of(wake.kind())));
        }
        return List.copyOf(out);
    }

    /** Where the crew were told it lies: whole degrees and the nearest 100 m, from her own place. */
    private static WorldPoint placed(WorldPoint from, int bearing, int elevation, int range) {
        double up = Math.toRadians(elevation);
        double round = Math.toRadians(bearing);
        double flat = range * Math.cos(up);
        return new WorldPoint(from.x() + flat * Math.sin(round), from.y() + range * Math.sin(up),
                from.z() - flat * Math.cos(round));
    }

    private static boolean hiddenFromAny(ShipKey target, Observer observer, BiPredicate<ShipKey, UUID> hidden) {
        for (UUID player : observer.crew()) {
            if (hidden.test(target, player)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Keeps the answer to her crew's INTERCEPT, shown in their picture for {@link #ANSWER_TICKS}.
     *
     * @param observer the ship that asked
     * @param answer what it was answered
     * @param tick when
     */
    void answered(ShipKey observer, WarpScanProjection.Intercept answer, long tick) {
        Book book = books.computeIfAbsent(Objects.requireNonNull(observer, "observer"), ignored -> new Book());
        book.answer = Objects.requireNonNull(answer, "answer");
        book.answeredAt = tick;
    }

    private static WarpScanProjection picture(Observer observer, List<Read> named, Book book, UUID player,
            BiPredicate<ShipKey, UUID> hiddenFrom, long tick) {
        if (observer.status() == WarpScanProjection.Status.NO_SCANNER) {
            return WarpScanProjection.none();
        }
        List<WarpScanProjection.Row> rows = new ArrayList<>();
        for (Read each : named) {
            if (rows.size() == WarpScanProjection.MAX_ROWS) {
                break;
            }
            if (hiddenFrom.test(each.ship(), player)) {
                continue;
            }
            rows.add(row(observer.at(), each));
        }
        List<Map.Entry<Integer, WarpWakes.Wake>> read = new ArrayList<>(book.wakesNow.entrySet());
        read.sort(Comparator.comparingDouble((Map.Entry<Integer, WarpWakes.Wake> e) -> observer.at()
                .distanceTo(e.getValue().at())).thenComparingInt(Map.Entry::getKey));
        List<WarpScanProjection.WakeRow> wakes = new ArrayList<>();
        for (Map.Entry<Integer, WarpWakes.Wake> entry : read) {
            if (wakes.size() == WarpScanProjection.MAX_WAKES) {
                break;
            }
            if (!hiddenFrom.test(entry.getValue().ship(), player)) {
                wakes.add(wakeRow(observer.at(), entry.getKey(), entry.getValue(), tick));
            }
        }
        Optional<WarpScanProjection.Intercept> answer = book.answer != null && tick - book.answeredAt < ANSWER_TICKS
                ? Optional.of(book.answer) : Optional.empty();
        return new WarpScanProjection(observer.status(), observer.grade(),
                observer.status() == WarpScanProjection.Status.READING ? rows : List.of(),
                observer.status() == WarpScanProjection.Status.READING ? wakes : List.of(), answer);
    }

    /** Where a wake lies and which way it points, never whose it is. */
    private static WarpScanProjection.WakeRow wakeRow(WorldPoint from, int handle, WarpWakes.Wake wake, long tick) {
        boolean departed = wake.end() == WarpWakes.End.DEPARTED;
        String other = departed ? wake.leg().toName() : wake.leg().fromName();
        if (other.isBlank()) {
            other = (departed ? wake.leg().to() : wake.leg().from()).path();
        }
        int age = (int) Math.max(0, Math.min(WarpScanProjection.MAX_WAKE_AGE_TICKS, tick - wake.tick()));
        return new WarpScanProjection.WakeRow(handle, bearing(from, wake.at()), elevation(from, wake.at()),
                (int) Math.min(1_000_000L, Math.round(from.distanceTo(wake.at()) / 100.0) * 100L),
                departed ? WarpScanProjection.WakeEnd.DEPARTED : WarpScanProjection.WakeEnd.ARRIVED,
                WarpFieldReading.fit(other), age, wake.kind());
    }

    /** Where she lies, in whole degrees, and how far, to the nearest 100 m: never a coordinate. */
    private static WarpScanProjection.Row row(WorldPoint from, Read read) {
        return WarpScanProjection.Row.of(read.handle(), bearing(from, read.at()), elevation(from, read.at()),
                (int) Math.min(1_000_000L, Math.round(read.distanceMetres() / 100.0) * 100L), read.reading());
    }

    /** 0 north (-Z), 90 east (+X), to 359. */
    private static int bearing(WorldPoint from, WorldPoint to) {
        double degrees = Math.toDegrees(Math.atan2(to.x() - from.x(), from.z() - to.z()));
        return (int) Math.floorMod(Math.round(degrees), 360L);
    }

    private static int elevation(WorldPoint from, WorldPoint to) {
        double dx = to.x() - from.x();
        double dz = to.z() - from.z();
        double degrees = Math.toDegrees(Math.atan2(to.y() - from.y(), Math.sqrt(dx * dx + dz * dz)));
        return (int) Math.max(-90, Math.min(90, Math.round(degrees)));
    }

    private static void forget(Book book, long tick) {
        for (Iterator<Map.Entry<ShipKey, Long>> it = book.lastRead.entrySet().iterator(); it.hasNext();) {
            Map.Entry<ShipKey, Long> entry = it.next();
            if (tick - entry.getValue() >= FORGET_TICKS) {
                it.remove();
                book.handles.remove(entry.getKey());
            }
        }
    }
}
