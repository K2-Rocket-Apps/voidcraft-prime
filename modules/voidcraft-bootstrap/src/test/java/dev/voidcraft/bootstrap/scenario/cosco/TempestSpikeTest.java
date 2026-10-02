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
                Map<CoscoRooms.Kind, Integer> roomKinds = new EnumMap<>(CoscoRooms.Kind.class);
                for (CoscoLayout.Room r : layout.rooms()) {
                    roomKinds.merge(r.kind(), 1, Integer::sum);
                }
                System.out.println("SPIKE L=" + length + " roomKinds=" + roomKinds);
                System.out.println("SPIKE L=" + length + " plants=" + layout.rooms().stream()
                        .filter(r -> r.kind() == CoscoRooms.Kind.REACTOR_PLANT).map(r -> r.name() + "@d" + r.deck()
                                + "/" + r.region()).toList());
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
        HullProfile profile = HullProfile.valueOf(env("SPIKE_WALK", "TEMPEST"));
        int length = profile.length();
        CoscoRaster raster = CoscoRaster.of(profile);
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
        for (CoscoLayout.Room room : layout.rooms()) {
            if (!walk.reached(room.anchor())) {
                System.out.println("WALK unreached " + room.kind() + " '" + room.name() + "' deck " + room.deck()
                        + " " + room.region() + " at " + room.anchor());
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
            System.out.println("UNPLACED L=" + length + " " + f[1] + " " + hull.layout().unplacedRooms());
            System.out.println("ADAPTED L=" + length + " " + f[1] + " " + hull.layout().adaptations());
            System.out.println("REFUSALS first: " + hull.layout().refusals().stream().limit(6).toList());
            System.out.println("DUPES L=" + length + " " + f[1] + " reservations=" + hull.layout().reservations().size()
                    + " cellsWithDuplicates=" + cells);
            classes.forEach((k, v) -> System.out.println("DUPES   " + v + " x " + k + "  e.g. " + example.get(k)));
        }
    }

    /** Plan view around a nacelle airlock: S standable, i interior not standable, # hull, . outside, T/P lock marks. */
    @Test
    void nacellePlan() {
        CoscoHull hull = new CoscoHull(HullProfile.valueOf(env("SPIKE_NACELLE", "TEMPEST")));
        CoscoLayout layout = hull.layout();
        CoscoShape shape = hull.shape();
        for (AirlockModule lock : layout.airlocks()) {
            if (!lock.name().startsWith("Port nacelle")) {
                continue;
            }
            dev.voidcraft.model.space.BlockCell t = lock.innerThreshold();
            dev.voidcraft.model.space.BlockCell pad = lock.padStanding();
            System.out.println("NAC lock " + lock.name() + " threshold " + t + " pad " + pad + " out=" + lock.out()
                    + " nacelle capsule cx=" + shape.portNacelle().cx() + " cy=" + shape.portNacelle().cy() + " r="
                    + shape.portNacelle().radius() + " z " + shape.portNacelle().rearZ() + ".." + shape.portNacelle().frontZ());
            int y = t.y();
            for (int z = t.z() + 14; z >= t.z() - 14; z--) {
                StringBuilder row = new StringBuilder(String.format("%4d ", z));
                for (int x = t.x() - 8; x <= t.x() + 22; x++) {
                    char c;
                    if (x == t.x() && z == t.z()) {
                        c = 'T';
                    } else if (x == pad.x() && z == pad.z()) {
                        c = 'P';
                    } else if (!shape.inside(x, y, z)) {
                        c = '.';
                    } else if (layout.standable(x, y, z)) {
                        c = 'S';
                    } else if (layout.interiorAt(x, y, z)) {
                        c = 'i';
                    } else {
                        c = '#';
                    }
                    row.append(c);
                }
                System.out.println("NAC " + row);
            }
            System.out.println("NAC      x from " + (t.x() - 8) + " to " + (t.x() + 22) + " at y=" + y);
        }
    }

    /** For each airlock: which of its cells the walk from the bow lock reaches. */
    @Test
    void lockCells() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_WALK", "TEMPEST"));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        for (AirlockModule lock : layout.airlocks()) {
            StringBuilder b = new StringBuilder("LOCK " + lock.name() + " threshold " + lock.innerThreshold()
                    + " reached=" + walk.reached(lock.innerThreshold()));
            for (int u = -4; u <= 3; u++) {
                dev.voidcraft.model.space.BlockCell c = lock.at(u, 0, 1);
                b.append(" u").append(u).append(':').append(raster.at(c) == null ? "air" : raster.at(c).name())
                        .append(walk.reached(c) ? "+" : "-");
            }
            System.out.println(b);
        }
    }

    /** The emitted blocks round the port nacelle airlock: W wall, D door, B blast door, H plate, A armour, L liner. */
    @Test
    void lockBlocks() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_WALK", "TEMPEST"));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        for (AirlockModule lock : layout.airlocks()) {
            if (!lock.name().equals("Port nacelle airlock")) {
                continue;
            }
            dev.voidcraft.model.space.BlockCell t = lock.innerThreshold();
            for (int y : new int[] {t.y() + 1, t.y(), t.y() - 1}) {
                System.out.println("BLK y=" + y + " (x from " + (t.x() - 10) + " to " + (t.x() + 8) + ", z down from "
                        + (t.z() + 10) + ")");
                for (int z = t.z() + 10; z >= t.z() - 10; z--) {
                    StringBuilder row = new StringBuilder(String.format("%4d ", z));
                    for (int x = t.x() - 10; x <= t.x() + 8; x++) {
                        CoscoBlocks.Block b = raster.at(x, y, z);
                        char c = b == null ? '.' : switch (b) {
                            case WALL_PANEL -> 'W';
                            case PRESSURE_DOOR -> 'D';
                            case BLAST_DOOR -> 'B';
                            case HULL_PLATE -> 'H';
                            case ARMOUR -> 'A';
                            case SPALL_LINER -> 'L';
                            case CONDUIT -> 'c';
                            case CATWALK -> '_';
                            default -> 'o';
                        };
                        if (x == t.x() && z == t.z()) {
                            c = Character.toLowerCase(c) == '.' ? 'T' : c == 'W' ? 'w' : c;
                        }
                        row.append(c);
                    }
                    System.out.println("BLK " + row);
                }
            }
        }
    }

    /** The transom: how far each (x, y) of the stern's face lies forward of the stern row; '.' = at it, digits = cells in. */
    @Test
    void transom() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_TRANSOM", "TEMPEST"));
        CoscoHull hull = new CoscoHull(profile);
        CoscoShape shape = hull.shape();
        int stern = hull.layout().secondary.stern();
        CoscoShape.Ellipsoid sec = shape.secondary();
        int bayFloor = CoscoSpec.nearestFloor(sec.centreYAt(-1.0) - 6.5);
        System.out.println("TRANSOM " + profile + " stern=" + stern + " bayFloor=" + bayFloor + " transomY="
                + sec.centreYAt(-1.0) + " rx=" + sec.rx() + " ry=" + sec.ry() + " cy=" + sec.cy());
        for (int y = (int) Math.ceil(sec.cy() + sec.ry()); y >= 1; y--) {
            StringBuilder row = new StringBuilder(String.format("%4d ", y));
            boolean any = false;
            for (int x = -22; x <= 21; x++) {
                int z = stern - 10;
                while (z < stern + 14 && !shape.inside(x, y, z)) {
                    z++;
                }
                char c = z >= stern + 14 ? ' ' : z - stern <= 0 ? '.' : (char) ('0' + Math.min(9, z - stern));
                any |= c != ' ';
                row.append(c);
            }
            if (any) {
                System.out.println("TRANSOM " + row);
            }
        }
        System.out.println("TRANSOM      x from -22 to 21");
    }

    /** Each shield emitter with the face of her field it is assigned to. */
    @Test
    void emitters() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_EMITTERS", "TEMPEST"));
        CoscoHull hull = new CoscoHull(profile);
        dev.voidcraft.model.shield.ShieldFieldGeometry field = dev.voidcraft.model.shield.ShieldFieldGeometry
                .fittedTo(hull.bounds(), dev.voidcraft.model.shield.ShieldFieldGeometry.standard());
        System.out.println("EMIT bounds " + hull.bounds());
        for (CoscoLayout.Reservation r : hull.layout().reservations(CoscoLayout.ReservationKind.SHIELD_EMITTER)) {
            var region = dev.voidcraft.model.shield.ShieldClassifier.classifyLocalPoint(field,
                    new dev.voidcraft.model.space.ModelPoint(r.cell().x() + 0.5, r.cell().y() + 0.5,
                            r.cell().z() + 0.5)).map(Enum::name).orElse("NONE");
            System.out.println("EMIT " + region + " " + r.label() + " " + r.cell() + " facing " + r.facing().get());
        }
        System.out.println("EMIT refusals " + hull.layout().refusals().stream()
                .filter(x -> x.contains("shield emitter")).toList());
    }

    /** Emitted blocks in plan at given levels over the secondary hull's frames: W wall, B blast door, D door, c conduit. */
    @Test
    void framePlan() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_FRAME", "TEMPEST"));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(raster.hull.layout().airlocks().get(0).padStanding());
        int stern = raster.hull.layout().secondary.stern();
        for (String ys : env("SPIKE_Y", "18,23").split(",")) {
            int y = Integer.parseInt(ys.trim());
            int zhi = Integer.parseInt(env("SPIKE_ZHI", String.valueOf(stern + 70)));
            int zlo = Integer.parseInt(env("SPIKE_ZLO", String.valueOf(stern - 2)));
            System.out.println("FRAME y=" + y + " (x -13..13, z from " + zhi + " down to " + zlo
                    + "; ~ = air not reached on foot)");
            for (int z = zhi; z >= zlo; z--) {
                StringBuilder row = new StringBuilder(String.format("%4d ", z));
                for (int x = -13; x <= 13; x++) {
                    CoscoBlocks.Block b = raster.at(x, y, z);
                    char c;
                    if (b == null) {
                        c = walk.reached(new dev.voidcraft.model.space.BlockCell(x, y, z)) ? ' ' : '~';
                    } else {
                        c = switch (b) {
                            case WALL_PANEL -> 'W';
                            case PRESSURE_DOOR -> 'P';
                            case BLAST_DOOR -> 'B';
                            case SPALL_LINER -> 'L';
                            case HULL_PLATE -> 'H';
                            case ARMOUR -> 'A';
                            case CONDUIT -> 'c';
                            case CATWALK -> '_';
                            default -> 'o';
                        };
                    }
                    row.append(c);
                }
                System.out.println("FRAME " + row);
            }
        }
    }

    /** Along the spine: the zone, passage flag and block at each row, for a deck, near given rows. */
    @Test
    void bandProbe() {
        CoscoRaster raster = CoscoRaster.of(HullProfile.TEMPEST);
        CoscoLayout layout = raster.hull.layout();
        int y = Integer.parseInt(env("SPIKE_PY", "23"));
        for (String rows : env("SPIKE_ROWS", "15:26,-10:0,38:48").split(",")) {
            String[] f = rows.split(":");
            for (int z = Integer.parseInt(f[0]); z <= Integer.parseInt(f[1]); z++) {
                StringBuilder row = new StringBuilder("BAND z=" + z + " y=" + y);
                for (int x : new int[] {-2, -1, 0, 1}) {
                    CoscoBlocks.Block b = raster.at(x, y, z);
                    row.append(String.format("  x%d[zone %d %s %s]", x, layout.zoneOf(x, y, z),
                            layout.passage(x, y, z) ? "passage" : "-", b == null ? "air" : b.name()));
                }
                System.out.println(row);
            }
        }
    }

    /** Paints the section holding (-1, 23, 19) so the temporary door debug prints. */
    @Test
    void doorDebug() {
        CoscoHull hull = new CoscoHull(HullProfile.TEMPEST);
        hull.fillSection(HullSource.SectionKey.containing(-1, 23, 19), (x, y, z, type, facing) -> { });
    }

    /** Every box room with its extents. */
    @Test
    void boxRooms() {
        CoscoHull hull = new CoscoHull(HullProfile.valueOf(env("SPIKE_BOXES", "TEMPEST")));
        for (BoxRoom room : hull.layout().boxRooms) {
            System.out.println("BOX " + room.name() + " x " + room.x0() + ".." + room.x1() + " z " + room.z0() + ".."
                    + room.z1() + " floors " + room.lowFloor() + ".." + room.highFloor());
        }
    }

    /** For a column (x,z): which heights are inside, interior, standable and kept out. */
    @Test
    void column() {
        String spec = env("SPIKE_COLUMN", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] parts = spec.split(":");
        HullProfile profile = HullProfile.valueOf(parts[0]);
        int x = Integer.parseInt(parts[1]);
        int z = Integer.parseInt(parts[2]);
        CoscoHull hull = new CoscoHull(profile);
        CoscoLayout layout = hull.layout();
        StringBuilder b = new StringBuilder("COLUMN " + spec + " floors=[");
        for (int y = 0; y <= 140; y++) {
            boolean in = layout.shape().inside(x, y, z);
            if (!in) {
                continue;
            }
            b.append(y).append(layout.interiorAt(x, y, z) ? "I" : "i").append(layout.keptOut(x, y, z) ? "K" : "")
                    .append(layout.standable(x, y, z) ? "S" : "").append(' ');
        }
        System.out.println(b.append(']'));
    }

    /** The saucer's bands and merges, per profile. */
    @Test
    void saucerBands() {
        for (String name : env("SPIKE_BANDS", "TEMPEST,COSCO").split(",")) {
            HullProfile profile = HullProfile.valueOf(name);
            CoscoHull hull = new CoscoHull(profile);
            SaucerPlan plan = hull.layout().saucer;
            CoscoShape shape = hull.layout().shape();
            System.out.println("BANDS " + name + " keel=" + shape.keelDeckFloor() + " rim=" + shape.rimDeckFloor()
                    + " crown=" + shape.crownDeckFloor() + " zoneRadius=" + plan.zoneRadius());
            for (SaucerPlan.Band band : plan.bands()) {
                System.out.println("BANDS   " + band.index() + " " + band.type() + " r " + band.r0() + ".." + band.r1()
                        + " slots=" + band.slots());
            }
            for (SaucerPlan.Merge merge : hull.layout().fit.saucerMerges) {
                System.out.println("BANDS   merge floors=" + merge.floors() + " bands " + merge.firstBand() + ".."
                        + merge.lastBand() + " sector " + merge.sector() + " half " + merge.half());
            }
        }
    }

    /** The secondary hull's half width at a deck, along z, against the plan's columns. */
    @Test
    void secondaryWidth() {
        for (String name : env("SPIKE_WIDTH", "TEMPEST,COSCO").split(",")) {
            HullProfile profile = HullProfile.valueOf(name);
            CoscoHull hull = new CoscoHull(profile);
            CoscoLayout layout = hull.layout();
            SecondaryPlan plan = layout.secondary;
            int equator = CoscoSpec.nearestFloor(layout.shape().secondary().cy() - 2.5);
            StringBuilder b = new StringBuilder("WIDTH " + name + " equator=" + equator + " SIDE_OUTER="
                    + SecondaryPlan.SIDE_OUTER + " zones=" + plan.zoneCount());
            for (int z = -80; z <= 260; z += 10) {
                int w = -1;
                for (int x = 0; x < 80; x++) {
                    if (layout.shape().regionOf(x, equator + 1, z) == CoscoShape.Region.SECONDARY) {
                        w = x;
                    }
                }
                if (w >= 0) {
                    b.append(" z").append(z).append(':').append(w);
                }
            }
            System.out.println(b);
            for (int zone = 0; zone < plan.zoneCount(); zone++) {
                System.out.println("WIDTH   zone " + zone + " rooms=" + plan.roomsIn(zone) + " rows="
                        + java.util.Arrays.toString(plan.roomRows(zone)));
            }
        }
    }
}
