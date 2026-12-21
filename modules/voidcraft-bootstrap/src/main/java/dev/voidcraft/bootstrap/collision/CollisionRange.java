package dev.voidcraft.bootstrap.collision;

import com.google.gson.Gson;
import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.domain.collision.CollisionCommand;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One developer range per server; no work between recording cases. The engine alone integrates motion. */
public final class CollisionRange {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-collision-range");
    private final CollisionBodyPort port;
    private final Path directory;
    private final Supplier<CollisionWitnessTracker.Report> witnesses;
    private CollisionWitnessTracker.Report lastWitnessReport;
    private final Gson gson = new Gson();
    private final List<CompletableFuture<Path>> reports = new ArrayList<>();
    private CollisionReportWriter writer;
    private ModelPoint reference;
    private List<CollisionBodyPort.Body> bodies = List.of();
    private int duration = 400;
    private int ticks;
    private int runs;
    private long cost;
    private long maxCost;
    private long startedNanos;
    private String last = "none";
    private java.util.function.BiFunction<dev.voidcraft.model.ship.ShipHandle, Boolean, String> shields =
            (ship, up) -> { throw new IllegalStateException("no shield system on this server"); };

    public CollisionRange(CollisionBodyPort port, Path directory,
            Supplier<CollisionWitnessTracker.Report> witnesses) {
        this.port = port;
        this.directory = directory;
        this.witnesses = witnesses;
    }

    /** Who stands a range ship's shield down or raises it: the server's shield system, as Tactical's control. */
    public void shieldControl(
            java.util.function.BiFunction<dev.voidcraft.model.ship.ShipHandle, Boolean, String> control) {
        this.shields = java.util.Objects.requireNonNull(control, "control");
    }

    public List<String> execute(String text, DimensionKey dimension) {
        CollisionCommand command = CollisionCommand.parse(text);
        if (command instanceof CollisionCommand.Simple simple) {
            return switch (simple.verb()) {
                case "status" -> {
                    List<String> status = new ArrayList<>();
                    status.add("collision recording=" + (writer != null) + " tick=" + ticks
                            + " duration=" + duration + " last=" + last);
                    status.addAll(port.ownedShips());
                    yield status;
                }
                case "stop" -> { finish("stopped"); yield List.of("collision stopped"); }
                case "reset" -> { finish("reset"); yield List.of(port.reset()); }
                default -> throw new IllegalArgumentException("unknown collide verb");
            };
        }
        if (command instanceof CollisionCommand.Where where) {
            var at = port.body(where.ship()).frame().worldAnchor();
            return List.of(String.format(java.util.Locale.ROOT, "collision where ship=%s at %.3f %.3f %.3f",
                    where.ship(), at.x(), at.y(), at.z()));
        }
        if (command instanceof CollisionCommand.Carve carve) {
            // Allowed while a case records: B8 measures the body's motion across the change, step by step.
            int removed = port.carve(port.body(carve.ship()), carve.count(), carve.face());
            if (writer != null) {
                writer.offer(gson.toJson(Map.of("type", "carve", "tick", ticks, "ship", carve.ship(),
                        "face", carve.face(), "requested", carve.count(), "removed", removed)));
            }
            return List.of("collision carve ship=" + carve.ship() + " face=" + carve.face() + " removed=" + removed);
        }
        if (writer != null) { throw new IllegalStateException("a collision case is running; stop or wait first"); }
        if (command instanceof CollisionCommand.Shields request) {
            return List.of("collision shields ship=" + request.ship() + " "
                    + shields.apply(port.body(request.ship()).ship(), request.up()));
        }
        if (command instanceof CollisionCommand.Record record) {
            duration = record.ticks();
            return List.of("collision recording duration=" + duration + " ticks for the next case");
        }
        if (command instanceof CollisionCommand.Fixture fixture) { return List.of(port.fixture(fixture, dimension)); }
        if (command instanceof CollisionCommand.Target target) {
            var body = port.body(target.ship());
            WorldVector velocity = switch (target.mode()) {
                case "away" -> new WorldVector(0, 0, target.speed());
                case "toward", "opposing" -> new WorldVector(0, 0, -target.speed());
                default -> WorldVector.ZERO;
            };
            WorldVector spin = target.mode().equals("spin") ? new WorldVector(0, target.speed(), 0) : WorldVector.ZERO;
            WorldPoint at = body.frame().worldAnchor();
            if (target.mode().equals("raise")) { at = at.plus(new WorldVector(0, target.speed(), 0)); }
            port.move(body, at, velocity, spin, target.mode().equals("opposing"));
            return List.of("collision target=" + target.ship() + " mode=" + target.mode() + " value=" + target.speed());
        }
        if (command instanceof CollisionCommand.Drop drop) {
            var body = port.body(drop.ship());
            double support = port.supportHeight(body);
            double bottomOffset = body.extent().min().y() - body.frame().modelAnchor().y();
            WorldPoint anchor = body.frame().worldAnchor();
            WorldPoint start = new WorldPoint(anchor.x(), support - bottomOffset + drop.height(), anchor.z());
            begin(text, "drop", List.of(body), 0, support, "y", -1);
            launch(body, start, new WorldVector(0, drop.vy(), 0), WorldVector.ZERO);
        } else if (command instanceof CollisionCommand.Rest rest) {
            var body = port.body(rest.ship());
            // Rest observes the ship as she stands: it does not pin, teleport or zero her measured motion.
            begin(text, "rest", List.of(body), 0, 0, "y", 0);
        } else if (command instanceof CollisionCommand.Ram ram) {
            ram(text, ram, null);
        } else if (command instanceof CollisionCommand.Graze graze) {
            ram(text, new CollisionCommand.Ram(graze.ship(), graze.target(), null, graze.speed(), WorldVector.ZERO,
                    WorldVector.ZERO), graze.angle());
        }
        return List.of("collision started report=" + last + " ticks=" + duration);
    }

    private void ram(String text, CollisionCommand.Ram ram, Double graze) {
        var body = port.body(ram.ship());
        var target = ram.target() == null ? null : port.body(ram.target());
        if (target != null && (!body.frame().dimension().equals(target.frame().dimension())
                || body.ship().equals(target.ship()))) {
            throw new IllegalArgumentException("collision target must be another ship in the same dimension");
        }
        WorldPoint aim = target == null ? ram.point() : target.frame().worldAnchor();
        WorldPoint origin = body.frame().worldAnchor();
        WorldVector direction = aim.minus(origin);
        if (direction.length() < 0.01) { throw new IllegalArgumentException("collision run-up has zero length"); }
        direction = direction.scaled(1.0 / direction.length());
        if (graze != null) {
            var angled = dev.voidcraft.domain.collision.CollisionLaunch.graze(origin, aim, ram.speed(), graze);
            origin = angled.origin();
            direction = ram.speed() == 0 ? direction : angled.velocity().scaled(1.0 / ram.speed());
        }
        boolean miss = ram.offset().length() > 0;
        String axis = dev.voidcraft.domain.collision.CollisionLaunch.axis(direction);
        double plane = axis.equals("x") ? aim.x() : axis.equals("y") ? aim.y() : aim.z();
        double along = axis.equals("x") ? direction.x() : axis.equals("y") ? direction.y() : direction.z();
        begin(text, miss ? "miss" : "speed", target == null ? List.of(body) : List.of(body, target), ram.speed(),
                plane, axis, Math.signum(along));
        launch(body, origin.plus(ram.offset()), direction.scaled(ram.speed()), ram.spin());
    }

    private void launch(CollisionBodyPort.Body body, WorldPoint point, WorldVector velocity, WorldVector spin) {
        try { port.move(body, point, velocity, spin, false); }
        catch (RuntimeException failure) { finish("launch-refused: " + failure.getMessage()); throw failure; }
    }

    private void begin(String command, String kind, List<CollisionBodyPort.Body> selected, double speed,
            double plane, String axis, double direction) {
        if (++runs > 64) { throw new IllegalStateException("range report limit (64) reached for this server"); }
        startedNanos = System.nanoTime();
        port.observe(selected.stream().map(CollisionBodyPort.Body::ship).toList());
        try {
            // Count/index once; subsequent ticks consume bounded dirty regions plus a <=729-cell digest.
            for (int i = 0; i < selected.size(); i++) {
                port.struckFace(selected.get(i), axis, i == 0 ? direction : -direction);
                port.blocks(selected.get(i));
            }
            reference = null;
            if (kind.equals("rest")) {
                BlockCell cell = port.referenceCell(selected.get(0));
                reference = new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
            }
            last = "range-" + Instant.now().toEpochMilli() + "-" + runs + ".jsonl";
            writer = new CollisionReportWriter(directory.resolve(last));
        } catch (IOException | RuntimeException failure) {
            port.observe(List.of());
            throw new IllegalStateException("cannot start collision recorder", failure);
        }
        bodies = List.copyOf(selected);
        ticks = 0;
        lastWitnessReport = witnesses.get();
        cost = 0;
        maxCost = 0;
        Map<String, Object> start = new LinkedHashMap<>();
        start.put("type", "start"); start.put("schema", 3); start.put("case", kind); start.put("command", command);
        start.put("speed", speed);
        start.put("plane", plane);
        start.put("alignedCrushTicks", true);
        start.put("axis", axis);
        start.put("direction", direction);
        start.put("ticks", duration); start.put("bodies", selected.stream().map(b -> b.ship().ship().value()).toList());
        // Schema 3 (#644, ADR-0166) adds "contact" rows: what the engine's @VsBeta collision events reported for the
        // recorded bodies. They are evidence to be judged, not a production witness; the judge's proxy is unchanged.
        start.put("witness", "engine contact events recorded raw (VsBeta); judge contact remains the geometric proxy");
        start.put("dimension", selected.get(0).frame().dimension().toString());
        start.put("java", System.getProperty("java.version"));
        start.put("jvm", java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
        writer.offer(gson.toJson(start));
    }

    /** Called only after the damage transaction has committed. No extra world reads on the commit path. */
    public void committed(dev.voidcraft.model.damage.DamagePlan plan,
            dev.voidcraft.domain.damage.ContactDamageRequest contact) {
        if (writer == null) { return; }
        var selected = bodies.stream().filter(body -> body.ship().equals(plan.ship())).findFirst();
        if (selected.isEmpty()) { return; }
        port.damaged(plan);
        if (contact == null) { return; }
        var crush = contact.plan();
        int bow = selected.get().extent().max().z();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("type", "crush");
        row.put("ship", plan.ship().ship().value());
        // Damage is committed before tick() increments the counter for this server tick.
        row.put("tick", ticks + 1);
        row.put("episode", crush.slice().episode().text());
        row.put("slice", crush.slice().slice());
        row.put("spent", crush.spent().value());
        row.put("stop", crush.stop());
        row.put("area", crush.patch().areaSquareMetres());
        row.put("pressure", crush.patch().pressurePa());
        row.put("scanned", crush.scannedCells());
        row.put("units", crush.mutationUnits());
        row.put("cells", crush.crushedCells().size());
        row.put("destroyed", crush.openedCells().stream().map(CollisionRange::cell).toList());
        row.put("changes", crush.changes().stream().map(c -> Map.of("cell", cell(c.integrity().cell()),
                "before", c.integrity().before(), "after", c.integrity().after(), "work", c.work().value(),
                "material", c.integrity().type().toString())).toList());
        row.put("shockJ", crush.shocks().stream().mapToLong(s -> s.work().value()).sum());
        row.put("scrape", crush.patch().scrape());
        row.put("opened", crush.openedCells().size());
        row.put("bowDepth", crush.openedCells().stream().mapToInt(c -> bow - c.z() + 1).max().orElse(0));
        row.put("components", plan.componentStrikes().stream().map(strike -> Map.of(
                "key", strike.key().toString(), "before", strike.healthBefore().current(),
                "after", strike.healthAfter().current(), "cell", cell(strike.cell()))).toList());
        writer.offer(gson.toJson(row));
    }

    public void timing(long whole, long collision) {
        if (writer != null) {
            writer.offer(gson.toJson(Map.of("type", "timing", "tick", ticks, "wholeNs", whole,
                    "collisionNs", collision)));
            if (ticks >= duration) { finish("complete"); }
        }
    }

    public void tick() {
        if (writer == null) { return; }
        long began = System.nanoTime();
        ticks++;
        try {
            for (var observation : port.drain()) {
                ShipKinematics sample = observation.kinematics();
                var body = bodies.stream().filter(b -> b.ship().equals(sample.ship())).findFirst().orElseThrow();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("type", "physics"); row.put("tick", ticks); row.put("step", sample.physTickIndex());
                row.put("globalStep", observation.globalStep()); row.put("deltaSeconds", observation.deltaSeconds());
                row.put("elapsedNanos", observation.capturedNanos() - startedNanos);
                row.put("sourceTick", sample.sourceTick().tick()); row.put("ship", sample.ship().ship().value());
                row.put("epoch", sample.ship().epoch().value());
                var at = sample.frame().worldAnchor();
                row.put("position", new double[] {at.x(), at.y(), at.z()});
                if (reference != null) {
                    WorldPoint fixed = sample.frame().toWorld(reference);
                    row.put("reference", new double[] {fixed.x(), fixed.y(), fixed.z()});
                    row.put("referenceModel", new double[] {reference.x(), reference.y(), reference.z()});
                }
                var rotation = sample.frame().rotation();
                row.put("rotation", new double[] {rotation.x(), rotation.y(), rotation.z(), rotation.w()});
                var v = sample.linearVelocityMetresPerSecond();
                var w = sample.angularVelocityRadiansPerSecond();
                row.put("velocity", new double[] {v.x(), v.y(), v.z()});
                row.put("spin", new double[] {w.x(), w.y(), w.z()});
                row.put("mass", sample.mass().massKg());
                row.put("bounds", bounds(body, sample));
                writer.offer(gson.toJson(row));
            }
            writeContacts();
            writeWitnesses();
            for (var body : bodies) {
                var live = port.body(Long.toString(body.ship().ship().value()));
                if (!live.ship().equals(body.ship())) {
                    throw new IllegalStateException("recorded ship incarnation changed");
                }
                var blocks = port.blocks(body);
                writer.offer(gson.toJson(Map.of("type", "blocks", "ship", body.ship().ship().value(), "tick", ticks,
                        "fullCensus", blocks.count() >= 0, "count", blocks.count(), "digest", blocks.digest(),
                        "regionCells", blocks.regionCells(), "regionDigest", blocks.regionDigest())));
            }
        } catch (RuntimeException failure) {
            finish("observation-refused: " + failure.getMessage());
            LOGGER.error("collision observation refused", failure);
            return;
        }
        long elapsed = System.nanoTime() - began;
        cost += elapsed;
        maxCost = Math.max(maxCost, elapsed);
    }

    private void writeWitnesses() {
        var report = witnesses.get();
        if (report == lastWitnessReport) {
            return;
        }
        lastWitnessReport = report;
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("type", "witnessStats");
        stats.put("tick", ticks);
        stats.put("cells", report.cellsRead());
        stats.put("pairs", report.candidatePairs());
        stats.put("tests", report.sweptTests());
        stats.put("maxAgeNanos", report.maxAgeNanos());
        stats.put("gameNanos", report.gameNanos());
        stats.put("ringHighWater", report.ringHighWater());
        stats.put("ringDropped", report.ringDropped());
        stats.put("physicsCaptureNanos", report.physicsCaptureCostsNanos());
        stats.put("counts", report.counts());
        writer.offer(gson.toJson(stats));
        for (var result : report.results()) {
            boolean selected = bodies.stream().anyMatch(body -> body.ship().equals(result.bodyA())
                    || result.shipB().filter(body.ship()::equals).isPresent());
            if (!selected || result.classification() == CollisionWitnessTracker.Classification.NEAR_MISS) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", "collisionWitness");
            row.put("tick", ticks);
            row.put("globalStep", result.callback());
            row.put("ship", result.bodyA().ship().value());
            row.put("classification", result.classification());
            row.put("reason", result.reason());
            result.shipB().ifPresent(ship -> row.put("shipB", ship.ship().value()));
            result.witness().ifPresent(witness -> {
                var point = witness.point();
                var normal = witness.normal();
                row.put("worldPoint", point(point.x(), point.y(), point.z()));
                row.put("worldNormal", point(normal.x(), normal.y(), normal.z()));
                row.put("closingSpeed", witness.closingSpeed());
                row.put("fraction", witness.stepFraction());
                row.put("geometry", witness.bodyB().geometry());
                row.put("engine", Map.of("configuredBackend", witness.engine().configuredBackend(),
                        "version", witness.engine().version()));
                row.put("provenance", witness.provenance());
                row.put("separationMetres", witness.separationMetres());
                row.put("bodyA", bodyTrace(witness.bodyA()));
                if (witness.bodyB() instanceof CollisionWitness.Body other) {
                    row.put("bodyB", bodyTrace(other));
                } else if (witness.bodyB() instanceof CollisionWitness.Terrain terrain) {
                    row.put("terrain", Map.of("cell", cell(terrain.cell()), "stateId", terrain.stateId()));
                }
            });
            writer.offer(gson.toJson(row));
        }
    }

    private static Map<String, Object> bodyTrace(CollisionWitness.Body body) {
        Map<String, Object> row = new LinkedHashMap<>();
        var local = body.point();
        var normal = body.normal();
        var velocity = body.preContactPointVelocity();
        row.put("modelPoint", point(local.x(), local.y(), local.z()));
        row.put("modelNormal", point(normal.x(), normal.y(), normal.z()));
        row.put("cell", cell(body.cell()));
        row.put("prePointVelocity", point(velocity.x(), velocity.y(), velocity.z()));
        row.put("preStep", body.before().kinematics().physTickIndex());
        row.put("preResponseStep", body.beforeResponse().kinematics().physTickIndex());
        row.put("postStep", body.after().kinematics().physTickIndex());
        row.put("preFrameVersion", body.before().frameVersion());
        row.put("postFrameVersion", body.after().frameVersion());
        row.put("epoch", body.before().kinematics().ship().epoch().value());
        row.put("sourceTick", body.before().kinematics().sourceTick().tick());
        row.put("beforeNanos", body.before().capturedNanos());
        row.put("afterNanos", body.after().capturedNanos());
        return row;
    }

    private static Map<String, Double> point(double x, double y, double z) {
        return Map.of("x", x, "y", y, "z", z);
    }

    private static Map<String, Integer> cell(BlockCell cell) {
        return Map.of("x", cell.x(), "y", cell.y(), "z", cell.z());
    }

    private void writeContacts() {
        for (var contact : port.drainContacts()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", "contact"); row.put("phase", contact.phase()); row.put("tick", ticks);
            row.put("globalStep", contact.globalStep());
            row.put("elapsedNanos", contact.capturedNanos() - startedNanos);
            row.put("dimension", contact.dimension().toString());
            row.put("a", contact.bodyA()); row.put("b", contact.bodyB());
            row.put("pointCount", contact.pointCount());
            List<Map<String, Object>> points = new ArrayList<>();
            for (var point : contact.points()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("position", new double[] {point.position().x(), point.position().y(), point.position().z()});
                p.put("normal", new double[] {point.normal().x(), point.normal().y(), point.normal().z()});
                p.put("separation", point.separation());
                var v = point.relativeVelocity();
                p.put("velocity", new double[] {v.x(), v.y(), v.z()});
                points.add(p);
            }
            row.put("points", points);
            writer.offer(gson.toJson(row));
        }
    }

    private static double[] bounds(CollisionBodyPort.Body body, ShipKinematics sample) {
        double[] box = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        var min = body.extent().min(); var max = body.extent().max();
        for (int x : new int[] {min.x(), max.x() + 1}) {
            for (int y : new int[] {min.y(), max.y() + 1}) {
                for (int z : new int[] {min.z(), max.z() + 1}) {
                    WorldPoint p = sample.frame().toWorld(new ModelPoint(x, y, z));
                    double[] v = {p.x(), p.y(), p.z()};
                    for (int i = 0; i < 3; i++) {
                        box[i] = Math.min(box[i], v[i]);
                        box[i + 3] = Math.max(box[i + 3], v[i]);
                    }
                }
            }
        }
        return box;
    }

    public void finish(String reason) {
        if (writer == null) { return; }
        try { writeContacts(); }
        catch (RuntimeException failure) { LOGGER.error("collision contact drain refused", failure); }
        Map<String, Object> end = new LinkedHashMap<>();
        end.put("type", "end"); end.put("reason", reason); end.put("ticks", ticks); end.put("dropped", port.dropped());
        end.put("contactsDropped", port.contactsDropped());
        end.put("contactsUnselected", port.contactsUnselected());
        end.put("writerDropped", writer.dropped()); end.put("costNanos", cost); end.put("maxCostNanos", maxCost);
        end.put("elapsedNanos", System.nanoTime() - startedNanos);
        writer.offer(gson.toJson(end));
        var report = writer.finish();
        reports.add(report);
        report.whenComplete((path, failure) -> {
            if (failure == null) { LOGGER.info("COLLISION-REPORT {} reason={}", path, reason); }
            else { LOGGER.error("COLLISION-REPORT failed", failure); }
        });
        writer = null;
        bodies = List.of();
        port.observe(List.of());
    }

    public void shutdown() {
        finish("shutdown");
        try { port.reset(); }
        catch (RuntimeException failure) { LOGGER.error("collision range cleanup failed", failure); }
        for (var report : reports) {
            try { report.get(10, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception failure) { LOGGER.error("collision report did not settle at shutdown", failure); }
        }
    }
}
