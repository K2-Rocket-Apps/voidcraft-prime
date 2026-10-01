package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.bootstrap.scenario.HullSource;
import java.util.EnumMap;
import java.util.zip.CRC32;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** THROWAWAY calibration spike for the Tempest (Issue #337): prints, never asserts. Deleted before commit. */
class TempestSpikeTest {

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @Test
    void probeLengths() {
        for (String s : env("SPIKE_LENGTHS", "255,264,266,275,280").split(",")) {
            int length = Integer.parseInt(s.trim());
            long t0 = System.nanoTime();
            try {
                CoscoHull hull = new CoscoHull(length, HullProfile.TEMPEST);
                BlockRegion b = hull.bounds();
                CoscoLayout layout = hull.layout();
                Map<CoscoLayout.ReservationKind, Integer> kinds = new EnumMap<>(CoscoLayout.ReservationKind.class);
                for (CoscoLayout.Reservation r : layout.reservations()) {
                    kinds.merge(r.kind(), 1, Integer::sum);
                }
                long x = (long) b.max().x() - b.min().x() + 1;
                long y = (long) b.max().y() - b.min().y() + 1;
                long z = (long) b.max().z() - b.min().z() + 1;
                System.out.println("SPIKE L=" + length + " OK in " + (System.nanoTime() - t0) / 1_000_000 + " ms"
                        + " blocks=" + hull.blockCount() + " bounds=" + x + "x" + y + "x" + z
                        + " voxels=" + (x * y * z) + " decks=" + layout.decks().size()
                        + " zones=" + layout.zones().size() + " rooms=" + layout.rooms().size()
                        + " airlocks=" + layout.airlocks().size() + " hullDoors=" + layout.hullDoors().size()
                        + " liftBanks=" + layout.liftBanks().size() + " stairwells=" + layout.stairwells().size());
                System.out.println("SPIKE L=" + length + " reservations=" + kinds);
                System.out.println("SPIKE L=" + length + " omissions(" + layout.omissions().size() + ")="
                        + layout.omissions());
                System.out.println("SPIKE L=" + length + " summary=" + layout.summary());
            } catch (Throwable e) {
                System.out.println("SPIKE L=" + length + " FAILED in " + (System.nanoTime() - t0) / 1_000_000
                        + " ms: " + e);
                StackTraceElement[] st = e.getStackTrace();
                for (int i = 0; i < Math.min(8, st.length); i++) {
                    System.out.println("SPIKE L=" + length + "   at " + st[i]);
                }
            }
        }
    }

    /** CRC over every emitted block of a hull, in emission order: proves a Cosco is byte-identical. */
    @Test
    void digest() {
        for (String s : env("SPIKE_DIGEST", "200,520").split(",")) {
            int length = Integer.parseInt(s.trim());
            CoscoHull hull = new CoscoHull(length);
            CRC32 crc = new CRC32();
            long[] n = new long[1];
            for (HullSource.SectionKey key : hull.sections()) {
                hull.fillSection(key, (x, y, z, type, facing) -> {
                    crc.update(x);
                    crc.update(y);
                    crc.update(z);
                    crc.update(type.toString().hashCode());
                    crc.update(facing.map(f -> f.ordinal() + 1).orElse(0));
                    n[0]++;
                });
            }
            CoscoLayout layout = hull.layout();
            Map<CoscoLayout.ReservationKind, Integer> kinds = new EnumMap<>(CoscoLayout.ReservationKind.class);
            for (CoscoLayout.Reservation r : layout.reservations()) {
                kinds.merge(r.kind(), 1, Integer::sum);
            }
            System.out.println("DIGEST L=" + length + " blocks=" + n[0] + " reported=" + hull.blockCount() + " crc="
                    + Long.toHexString(crc.getValue()) + " " + layout.summary() + " omissions=" + layout.omissions()
                    + " kinds=" + kinds);
        }
    }

    /** Where the walk stops: stairwells, decks and the rooms no airlock reaches, grouped. */
    @Test
    void walk() {
        int length = Integer.parseInt(env("SPIKE_WALK", "266"));
        String[] knobs = env("SPIKE_WALK_KNOBS", "0/0/2").split("/");
        CoscoShape.TEMP_NACELLE_MIN = Double.parseDouble(knobs[0]);
        CoscoShape.TEMP_PYLON_MIN = Double.parseDouble(knobs[1]);
        SecondaryPlan.TEMP_MIN_ZONES = Integer.parseInt(knobs[2]);
        CoscoShape.TEMP_MODULE_MIN = Double.parseDouble(env("SPIKE_MODULE_FIXED", "10"));
        CoscoLayout.TEMP_SCALE_STAIRS = Boolean.parseBoolean(env("SPIKE_SCALED", "false"));
        System.out.println("WALK knobs " + String.join("/", knobs) + " scaled=" + CoscoLayout.TEMP_SCALE_STAIRS);
        CoscoRaster raster = CoscoRaster.of(length);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        System.out.println("WALK L=" + length + " decks=" + layout.decks().stream()
                .map(d -> d.number() + "@" + d.floor() + d.parts()).toList());
        for (CoscoLayout.StairwellView well : layout.stairwells()) {
            long reached = well.landings().stream().filter(walk::reached).count();
            System.out.println("WALK stair " + well.name() + " floors " + well.lowFloor() + ".." + well.highFloor()
                    + " landings " + well.landings().size() + " reached " + reached);
        }
        java.util.Map<String, Integer> missed = new java.util.TreeMap<>();
        java.util.Map<String, Integer> total = new java.util.TreeMap<>();
        for (CoscoLayout.Room room : layout.rooms()) {
            String k = "deck" + String.format("%02d", room.deck()) + " " + room.region();
            total.merge(k, 1, Integer::sum);
            if (!walk.reached(room.anchor())) {
                missed.merge(k, 1, Integer::sum);
            }
        }
        total.forEach((k, v) -> System.out.println("WALK rooms " + k + " " + missed.getOrDefault(k, 0) + "/" + v
                + " unreached"));
        for (AirlockModule lock : layout.airlocks()) {
            System.out.println("WALK airlock " + lock.name() + " pad " + lock.padStanding() + " reached "
                    + walk.reached(lock.padStanding()));
        }
    }

    /** Side profile of the hull along x = -1 around the aft rim, for a length. */
    @Test
    void profile() {
        for (String s : env("SPIKE_PROFILE", "264,266").split(",")) {
            int length = Integer.parseInt(s.trim());
            CoscoShape shape = new CoscoShape(length);
            int cz = (int) Math.floor(shape.saucer().cz());
            int floor = shape.rimDeckFloor();
            int zTop = (int) Math.floor(cz - shape.saucer().radius() - 4);
            System.out.println("PROFILE L=" + length + " rimDeckFloor=" + floor + " startZ=" + zTop + " saucer cz="
                    + cz + " r=" + shape.saucer().radius());
            for (int y = floor + 9; y >= floor - 7; y--) {
                StringBuilder row = new StringBuilder(String.format("%4d ", y));
                for (int z = zTop - 3; z <= zTop + 22; z++) {
                    CoscoShape.Region r = shape.regionOf(-1, y, z);
                    row.append(r == null ? '.' : r == CoscoShape.Region.SAUCER ? '#' : 'o');
                }
                System.out.println("PROFILE " + row);
            }
            System.out.println("PROFILE      z from " + (zTop - 3) + " (aft, left) to " + (zTop + 22));
        }
    }

    /** Plan view of the aft rim deck: S standable, i interior but not standable, # hull, . outside. */
    @Test
    void aftPlan() {
        for (String s : env("SPIKE_AFT", "264,266").split(",")) {
            int length = Integer.parseInt(s.trim());
            CoscoHull hull = new CoscoHull(length, HullProfile.TEMPEST);
            CoscoLayout layout = hull.layout();
            CoscoShape shape = hull.shape();
            int y = shape.rimDeckFloor() + 1;
            System.out.println("AFT L=" + length + " y=" + y + " (rows z, aft at top; columns x -12..10)");
            for (int z = 38; z <= 70; z++) {
                StringBuilder row = new StringBuilder(String.format("%4d ", z));
                for (int x = -12; x <= 10; x++) {
                    boolean in = shape.inside(x, y, z);
                    char c = !in ? '.' : layout.standable(x, y, z) ? 'S' : layout.interiorAt(x, y, z) ? 'i' : '#';
                    row.append(c);
                }
                System.out.println("AFT " + row);
            }
        }
    }

    /** Sweep bridge module radius and stair scaling; print the core stairwells' reach. */
    @Test
    void bridgeKnobs() {
        for (boolean scaled : new boolean[] {false, true}) {
            for (String r : env("SPIKE_MODULE", "10,14,16,18,20,22").split(",")) {
                CoscoShape.TEMP_MODULE_MIN = Double.parseDouble(r.trim());
                CoscoLayout.TEMP_SCALE_STAIRS = scaled;
                try {
                    CoscoHull hull = new CoscoHull(266, HullProfile.TEMPEST);
                    CoscoLayout layout = hull.layout();
                    StringBuilder core = new StringBuilder();
                    for (CoscoLayout.StairwellView w : layout.stairwells()) {
                        if (w.name().startsWith("Core")) {
                            core.append(w.name().substring(15)).append(" ").append(w.lowFloor()).append("..")
                                    .append(w.highFloor()).append(" ");
                        }
                    }
                    System.out.println("KNOB scaled=" + scaled + " moduleMin=" + r + " bridgeFloor="
                            + hull.shape().bridgeFloor() + " moduleR=" + hull.shape().bridgeModule().radius()
                            + " core: " + core + " notes=" + layout.omissions());
                } catch (Throwable e) {
                    System.out.println("KNOB scaled=" + scaled + " moduleMin=" + r + " FAILED " + e);
                }
            }
        }
        CoscoShape.TEMP_MODULE_MIN = 10.0;
        CoscoLayout.TEMP_SCALE_STAIRS = false;
    }

    /** Sweep nacelle radius, pylon thickness and secondary frame count; print notes, zones and counts. */
    @Test
    void shapeKnobs() {
        String[] combos = env("SPIKE_SHAPE", "0/0/2,9/0/2,10/0/2,11/0/2,0/11/2,0/13/2,11/13/2,11/13/6,12/14/6")
                .split(",");
        for (String combo : combos) {
            String[] f = combo.split("/");
            CoscoShape.TEMP_NACELLE_MIN = Double.parseDouble(f[0]);
            CoscoShape.TEMP_PYLON_MIN = Double.parseDouble(f[1]);
            SecondaryPlan.TEMP_MIN_ZONES = Integer.parseInt(f[2]);
            CoscoShape.TEMP_MODULE_MIN = Double.parseDouble(env("SPIKE_MODULE_FIXED", "10"));
            CoscoLayout.TEMP_SCALE_STAIRS = Boolean.parseBoolean(env("SPIKE_SCALED", "false"));
            try {
                CoscoHull hull = new CoscoHull(266, HullProfile.TEMPEST);
                CoscoLayout layout = hull.layout();
                Map<CoscoLayout.ReservationKind, Integer> kinds = new EnumMap<>(CoscoLayout.ReservationKind.class);
                for (CoscoLayout.Reservation r : layout.reservations()) {
                    kinds.merge(r.kind(), 1, Integer::sum);
                }
                System.out.println("SHAPE nacelle>=" + f[0] + " pylon>=" + f[1] + " frames>=" + f[2] + " blocks="
                        + hull.blockCount() + " " + layout.summary() + " notes=" + layout.omissions());
                System.out.println("SHAPE   " + kinds);
            } catch (Throwable e) {
                System.out.println("SHAPE nacelle>=" + f[0] + " pylon>=" + f[1] + " frames>=" + f[2] + " FAILED " + e);
            }
        }
        CoscoShape.TEMP_NACELLE_MIN = 0.0;
        CoscoShape.TEMP_PYLON_MIN = 0.0;
        CoscoShape.TEMP_MODULE_MIN = 10.0;
        SecondaryPlan.TEMP_MIN_ZONES = 2;
        CoscoLayout.TEMP_SCALE_STAIRS = false;
    }

    /** Classify every cell reserved more than once: same kind, same label, same group, same access. */
    @Test
    void duplicates() {
        for (String s : env("SPIKE_DUPES", "200:COSCO,266:TEMPEST,520:COSCO").split(",")) {
            String[] f = s.split(":");
            int length = Integer.parseInt(f[0]);
            CoscoHull hull = new CoscoHull(length, HullProfile.valueOf(f[1]));
            Map<dev.voidcraft.model.space.BlockCell, java.util.List<CoscoLayout.Reservation>> byCell =
                    new java.util.HashMap<>();
            for (CoscoLayout.Reservation r : hull.layout().reservations()) {
                byCell.computeIfAbsent(r.cell(), k -> new java.util.ArrayList<>()).add(r);
            }
            Map<String, Integer> classes = new java.util.TreeMap<>();
            Map<String, String> example = new java.util.TreeMap<>();
            int cells = 0;
            for (var e : byCell.entrySet()) {
                if (e.getValue().size() < 2) {
                    continue;
                }
                cells++;
                CoscoLayout.Reservation a = e.getValue().get(0);
                for (int i = 1; i < e.getValue().size(); i++) {
                    CoscoLayout.Reservation b = e.getValue().get(i);
                    String k = a.kind() + "/" + b.kind() + " sameLabel=" + a.label().equals(b.label())
                            + " sameGroup=" + a.group().equals(b.group()) + " sameFacing="
                            + a.facing().equals(b.facing()) + " sameAccess=" + a.access().equals(b.access());
                    classes.merge(k, 1, Integer::sum);
                    example.putIfAbsent(k, e.getKey() + " [" + a.label() + " | " + a.group() + "] vs [" + b.label()
                            + " | " + b.group() + "]");
                }
            }
            java.util.Map<String, Integer> refused = new java.util.TreeMap<>();
            for (String r : hull.layout().refusals()) {
                refused.merge(r.replaceAll(" [0-9]+ at .*| at .*| [0-9]+:.*|: none.*", ""), 1, Integer::sum);
            }
            System.out.println("REFUSALS L=" + length + " " + f[1] + " total=" + hull.layout().refusals().size()
                    + " byLabel=" + refused);
            System.out.println("REFUSALS first: " + hull.layout().refusals().stream().limit(6).toList());
            System.out.println("DUPES L=" + length + " " + f[1] + " reservations=" + hull.layout().reservations().size()
                    + " cellsWithDuplicates=" + cells);
            classes.forEach((k, v) -> System.out.println("DUPES   " + v + " x " + k + "  e.g. " + example.get(k)));
        }
    }
}
