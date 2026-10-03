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
            String[] parts = s.trim().split(":");
            int length = Integer.parseInt(parts[0]);
            CoscoHull hull = parts.length > 1 ? new CoscoHull(length, HullProfile.valueOf(parts[1]))
                    : new CoscoHull(length);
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
        CoscoHull hull = new CoscoHull(Integer.parseInt(env("SPIKE_TRANSOM_LEN", String.valueOf(profile.length()))),
                profile);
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
            CoscoLayout layout = hull.layout();
            int best = 0;
            int bestDistance = Integer.MAX_VALUE;
            for (int dx = -6; dx <= 6; dx++) {
                for (int dy = -6; dy <= 6; dy++) {
                    for (int dz = -6; dz <= 6; dz++) {
                        int zone = layout.zoneOf(r.cell().x() + dx, r.cell().y() + dy, r.cell().z() + dz);
                        int distance = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                        if (zone != 0 && distance < bestDistance) {
                            best = zone;
                            bestDistance = distance;
                        }
                    }
                }
            }
            System.out.println("EMIT " + region + " " + r.label() + " " + r.cell() + " facing " + r.facing().get()
                    + " zoneBehind " + best);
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

    /** Which bus's conduit sits in each cell round a point (reflection into the systems pass). */
    @Test
    void netProbe() throws Exception {
        CoscoHull hull = new CoscoHull(HullProfile.valueOf(env("SPIKE_NET", "TEMPEST")));
        CoscoSystems systems = hull.systems();
        java.lang.reflect.Method inNet = CoscoSystems.class.getDeclaredMethod("inNet", int.class, int.class);
        inNet.setAccessible(true);
        java.lang.reflect.Field baseField = CoscoSystems.class.getDeclaredField("base");
        baseField.setAccessible(true);
        Object base = baseField.get(systems);
        java.lang.reflect.Method index = base.getClass().getDeclaredMethod("index", int.class, int.class, int.class);
        index.setAccessible(true);
        java.lang.reflect.Method atMethod = base.getClass().getDeclaredMethod("at", int.class, int.class, int.class);
        atMethod.setAccessible(true);
        java.lang.reflect.Field claimField = CoscoSystems.class.getDeclaredField("claim");
        claimField.setAccessible(true);
        long[][] claim = (long[][]) claimField.get(systems);
        String[] at = env("SPIKE_NETAT", "0,30,-29").split(",");
        int cx = Integer.parseInt(at[0]);
        int cy = Integer.parseInt(at[1]);
        int cz = Integer.parseInt(at[2]);
        int radius = Integer.parseInt(env("SPIKE_NETR", "4"));
        for (int y = cy + 2; y >= cy - 2; y--) {
            System.out.println("NET y=" + y + " (x " + (cx - radius) + ".." + (cx + radius) + ", z " + (cz + 3) + " down to " + (cz - 3) + "): A/B conduit, a/b = claim, # other block");
            for (int z = cz + 3; z >= cz - 3; z--) {
                StringBuilder row = new StringBuilder(String.format("%4d ", z));
                for (int x = cx - radius; x <= cx + radius; x++) {
                    int i = (int) index.invoke(base, x, y, z);
                    boolean a = (boolean) inNet.invoke(systems, 0, i);
                    boolean b = (boolean) inNet.invoke(systems, 1, i);
                    boolean ca = (claim[0][i >>> 6] & (1L << i)) != 0;
                    boolean cb = (claim[1][i >>> 6] & (1L << i)) != 0;
                    CoscoBlocks.Block blk = (CoscoBlocks.Block) atMethod.invoke(base, x, y, z);
                    char c = a ? 'A' : b ? 'B' : ca ? 'a' : cb ? 'b' : blk == null ? '.' : '#';
                    row.append(c);
                }
                System.out.println("NET " + row);
            }
        }
    }

    /** Family proportions of each hull, for choosing the invariant tolerances from measurement. */
    @Test
    void ratios() {
        for (HullProfile profile : HullProfile.values()) {
            CoscoShape sh = new CoscoShape(profile.length(), profile.tuning());
            double len = sh.length();
            CoscoShape.Saucer sa = sh.saucer();
            CoscoShape.Ellipsoid se = sh.secondary();
            CoscoShape.Capsule pn = sh.portNacelle();
            CoscoShape.Capsule sn = sh.starboardNacelle();
            CoscoShape.Neck ne = sh.neck();
            CoscoShape.Pylon py = sh.portPylon();
            CoscoShape.BridgeModule bm = sh.bridgeModule();
            BlockRegion b = sh.bounds();
            System.out.printf(java.util.Locale.ROOT, "RATIO %s len=%.0f saucerR/len=%.4f saucerZ=%.3f secLen/len=%.4f secRx/saucerR=%.4f secRy/len=%.4f "
                    + "nacR/len=%.4f nacLen/len=%.4f nacX/saucerR=%.4f nacGap/nacR=%.3f nacY-secY=%.3f/len pylonT/len=%.4f pylonChord/len=%.4f "
                    + "bridgeR/saucerR=%.4f bridgeH/len=%.4f neckHW/saucerR=%.4f neckChord/len=%.4f saucerCz/len=%.3f secCz/len=%.3f "
                    + "boundsX/len=%.4f boundsY/len=%.4f boundsZ/len=%.4f saucerRise=%.4f keelDrop=%.4f%n",
                    profile, len, sa.radius() / len, sa.cz() / len, 2 * se.rz() / len, se.rx() / sa.radius(), se.ry() / len,
                    pn.radius() / len, (pn.frontZ() - pn.rearZ()) / len, Math.abs(pn.cx()) / sa.radius(),
                    (2 * Math.abs(pn.cx()) - 2 * pn.radius()) / pn.radius(), (pn.cy() - se.cy()) / len, py.thickness() / len, py.chord() / len,
                    bm.radius() / sa.radius(), (bm.topY() - bm.bottomY()) / len, ne.topHalfWidth() / sa.radius(), ne.topChord() / len,
                    sa.cz() / len, se.cz() / len,
                    (b.max().x() - b.min().x() + 1) / len, (b.max().y() - b.min().y() + 1) / len,
                    (b.max().z() - b.min().z() + 1) / len, sa.crownRise() / len, sa.keelDrop() / len);
        }
    }

    /** Rooms placed, unplaced and adaptations for each hull. */
    @Test
    void roomKinds() {
        for (HullProfile profile : HullProfile.values()) {
            CoscoLayout layout = new CoscoHull(profile).layout();
            java.util.Map<CoscoRooms.Kind, Integer> kinds = new java.util.TreeMap<>();
            for (CoscoLayout.Room room : layout.rooms()) {
                kinds.merge(room.kind(), 1, Integer::sum);
            }
            System.out.println("ROOMKINDS " + profile + " " + kinds);
            System.out.println("ROOMKINDS " + profile + " unplaced=" + layout.unplacedRooms());
            System.out.println("ROOMKINDS " + profile + " adaptations=" + layout.adaptations());
            System.out.println("ROOMKINDS " + profile + " omissions=" + layout.omissions());
        }
    }

    /** Everything docs/uss-tempest.md quotes, from the generator's own output. */
    @Test
    void docNumbers() {
        for (HullProfile profile : HullProfile.values()) {
            CoscoHull hull = new CoscoHull(profile);
            CoscoLayout layout = hull.layout();
            BlockRegion b = hull.bounds();
            System.out.println("DOC " + profile + " bounds x " + b.min().x() + ".." + b.max().x() + " y " + b.min().y()
                    + ".." + b.max().y() + " z " + b.min().z() + ".." + b.max().z() + " size "
                    + (b.max().x() - b.min().x() + 1) + " x " + (b.max().y() - b.min().y() + 1) + " x "
                    + (b.max().z() - b.min().z() + 1) + " blocks=" + hull.blockCount() + " sections="
                    + hull.sections().size());
            long components = hull.componentCounts().values().stream().mapToLong(Long::longValue).sum();
            System.out.println("DOC " + profile + " components=" + components + " byType=" + hull.componentCounts());
            System.out.println("DOC " + profile + " summary=" + layout.summary());
            for (CoscoLayout.Deck deck : layout.decks()) {
                System.out.println("DOC " + profile + " deck " + deck.number() + " floor " + deck.floor() + " parts "
                        + deck.parts());
            }
            java.util.Map<CoscoRooms.Kind, java.util.List<Integer>> where = new java.util.TreeMap<>();
            for (CoscoLayout.Room room : layout.rooms()) {
                where.computeIfAbsent(room.kind(), k -> new java.util.ArrayList<>()).add(room.deck());
            }
            where.forEach((kind, decks) -> System.out.println("DOC " + profile + " rooms " + kind + " decks="
                    + new java.util.TreeSet<>(decks) + " count=" + decks.size()));
            System.out.println("DOC " + profile + " airlocks=" + layout.airlocks().stream().map(AirlockModule::name)
                    .toList());
            System.out.println("DOC " + profile + " doors=" + layout.reservations(CoscoLayout.ReservationKind.CONSOLE)
                    .size() + " consoles");
        }
    }

    /** Where the drydock pylons stand against the centre of mass. */
    @Test
    void supports() {
        for (HullProfile profile : HullProfile.values()) {
            CoscoHull hull = new CoscoHull(profile);
            BlockRegion b = hull.bounds();
            System.out.println("SUPPORT " + profile + " bounds y " + b.min().y() + ".." + b.max().y() + " z "
                    + b.min().z() + ".." + b.max().z() + " centreOfMass=" + java.util.Arrays.toString(hull.centreOfMass()));
            for (CoscoHull.SupportColumn column : hull.supportColumns()) {
                System.out.println("SUPPORT " + profile + " " + column.bearing() + " top " + column.top());
            }
            CoscoShape shape = hull.shape();
            System.out.println("SUPPORT " + profile + " saucer cz=" + shape.saucer().cz() + " radius="
                    + shape.saucer().radius() + " secondary cz=" + shape.secondary().cz() + " rz="
                    + shape.secondary().rz());
        }
    }

    /** Whether each drydock pylon's top meets a block of the hull that was actually emitted. */
    @Test
    void supportContact() {
        for (HullProfile profile : HullProfile.values()) {
            CoscoRaster raster = CoscoRaster.of(profile);
            for (CoscoHull.SupportColumn column : raster.hull.supportColumns()) {
                int x = column.top().x();
                int z = column.top().z();
                int lowestSolid = Integer.MIN_VALUE;
                for (int y = raster.minY; y < raster.minY + raster.sizeY; y++) {
                    if (raster.at(x, y, z) != null) {
                        lowestSolid = y;
                        break;
                    }
                }
                System.out.println("CONTACT " + profile + " " + column.bearing() + " (" + x + "," + z + ") pylon top y="
                        + column.top().y() + " -> first hull block above it at y=" + lowestSolid + " ("
                        + (lowestSolid == Integer.MIN_VALUE ? "none" : (lowestSolid - column.top().y() - 1) + " cells of air")
                        + ")");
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

    /** Each lift bank with the decks its pads reach, and the stairwells with their floors. */
    @Test
    void lifts() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_LIFTS", "TEMPEST"));
        CoscoHull hull = new CoscoHull(profile);
        CoscoLayout layout = hull.layout();
        for (CoscoLayout.LiftBank bank : layout.liftBanks()) {
            java.util.TreeSet<Integer> ys = new java.util.TreeSet<>();
            bank.pads().forEach(p -> ys.add(p.cell().y()));
            System.out.println("LIFT " + bank.name() + " floors=" + ys + " first=" + bank.pads().get(0).cell());
        }
        for (CoscoLayout.StairwellView well : layout.stairwells()) {
            System.out.println("STAIR " + well.name() + " floors " + well.lowFloor() + ".." + well.highFloor()
                    + " landings=" + well.landings().stream().limit(2).toList());
        }
        System.out.println("DECKS " + layout.decks().stream().map(d -> d.number() + ":" + d.floor()).toList());
    }

    /** A horizontal slice round a cell: block initials, then zone ids, then the reservations within the window. */
    @Test
    void slice() {
        String spec = env("SPIKE_SLICE", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] f = spec.split(":");
        HullProfile profile = HullProfile.valueOf(f[0]);
        int cx = Integer.parseInt(f[1]);
        int y = Integer.parseInt(f[2]);
        int cz = Integer.parseInt(f[3]);
        int radius = Integer.parseInt(f[4]);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        System.out.println("SLICE " + spec + " rows are z descending, columns x ascending from " + (cx - radius)
                + " ('r' = air a player reaches from the bow airlock)");
        for (int z = cz + radius; z >= cz - radius; z--) {
            StringBuilder blocks = new StringBuilder(String.format("SLICE z=%4d ", z));
            StringBuilder zones = new StringBuilder("   ");
            for (int x = cx - radius; x <= cx + radius; x++) {
                CoscoBlocks.Block b = raster.at(x, y, z);
                blocks.append(b == null ? (walk.reached(new dev.voidcraft.model.space.BlockCell(x, y, z)) ? 'r' : '.')
                        : initial(b));
                int zone = layout.zoneOf(x, y, z);
                zones.append(String.format("%3d", zone));
            }
            System.out.println(blocks + zones.toString());
        }
        for (CoscoLayout.Reservation r : layout.reservations()) {
            if (Math.abs(r.cell().x() - cx) <= radius && Math.abs(r.cell().z() - cz) <= radius
                    && Math.abs(r.cell().y() - y) <= 1) {
                System.out.println("SLICE   " + r.kind() + " " + r.label() + " " + r.cell() + " zone " + r.zone() + " "
                        + r.group());
            }
        }
    }

    private static char initial(CoscoBlocks.Block b) {
        String n = b.name();
        return switch (n) {
            case "LIFE_SUPPORT" -> 'L';
            case "GRATE" -> '#';
            case "BREAKER" -> 'B';
            case "BLAST_DOOR", "DOOR" -> 'D';
            case "CONDUIT" -> 'c';
            case "LIGHT_STRIP" -> 'l';
            case "GRAVITY_GENERATOR" -> 'G';
            default -> n.charAt(0);
        };
    }

    /** Floods a zone's air from its seed as the zones test does, and reports what the flood holds near a cell. */
    @Test
    void zoneAir() {
        String spec = env("SPIKE_ZONEAIR", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] f = spec.split(":");
        HullProfile profile = HullProfile.valueOf(f[0]);
        int zoneId = Integer.parseInt(f[1]);
        dev.voidcraft.model.space.BlockCell probe = new dev.voidcraft.model.space.BlockCell(Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoLayout.Zone zone = layout.zones().stream().filter(z -> z.id() == zoneId).findFirst().orElseThrow();
        System.out.println("ZONEAIR " + zone.name() + " seed " + zone.seed() + " lifeSupport " + zone.lifeSupport());
        java.util.Set<dev.voidcraft.model.space.BlockCell> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<dev.voidcraft.model.space.BlockCell> queue = new java.util.ArrayDeque<>();
        seen.add(zone.seed());
        queue.add(zone.seed());
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            dev.voidcraft.model.space.BlockCell c = queue.poll();
            for (int[] st : steps) {
                dev.voidcraft.model.space.BlockCell n = new dev.voidcraft.model.space.BlockCell(c.x() + st[0], c.y() + st[1], c.z() + st[2]);
                if (!raster.inGrid(n.x(), n.y(), n.z()) || seen.contains(n)
                        || !CoscoZonesTest.conducts(raster, layout, n.x(), n.y(), n.z())) {
                    continue;
                }
                seen.add(n);
                queue.add(n);
            }
        }
        System.out.println("ZONEAIR flood=" + seen.size() + " probe " + probe + " in=" + seen.contains(probe));
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                dev.voidcraft.model.space.BlockCell n = probe.offset(dx, 0, dz);
                System.out.println("ZONEAIR   " + n + " block=" + raster.at(n) + " conducts="
                        + CoscoZonesTest.conducts(raster, layout, n.x(), n.y(), n.z()) + " in=" + seen.contains(n)
                        + " zone=" + layout.zoneOf(n.x(), n.y(), n.z()));
            }
        }
    }

    /** Per secondary frame: the stair that exists, the range a stair could have climbed, the neck's low floor. */
    @Test
    void frameTops() {
        for (String name : env("SPIKE_TOPS", "TEMPEST,COSCO").split(",")) {
            HullProfile profile = HullProfile.valueOf(name);
            CoscoHull hull = new CoscoHull(profile);
            CoscoLayout layout = hull.layout();
            SecondaryPlan plan = layout.secondary;
            System.out.println("TOPS " + name + " eng=" + LayoutFit.engineeringZone(plan) + " zones="
                    + plan.zoneCount());
            for (int zone = 0; zone < plan.zoneCount(); zone++) {
                int[] rows = plan.roomRows(zone);
                int z0 = rows[0] + 2;
                int[] natural = layout.stairRange(-5, z0, 2, 80);
                System.out.println("TOPS   frame " + (zone + 1) + " rows " + java.util.Arrays.toString(rows)
                        + " stair range at z0=" + z0 + ": " + java.util.Arrays.toString(natural));
            }
            System.out.println("TOPS   neck bottomY=" + layout.shape().neck().bottomY() + " topY="
                    + layout.shape().neck().topY());
        }
    }

    /** The keep-out boxes that contain a cell, and the box rooms and features that made them. */
    @Test
    void keepers() {
        String spec = env("SPIKE_KEEP", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] f = spec.split(":");
        CoscoHull hull = new CoscoHull(HullProfile.valueOf(f[0]));
        CoscoLayout layout = hull.layout();
        int x = Integer.parseInt(f[1]);
        int y = Integer.parseInt(f[2]);
        int z = Integer.parseInt(f[3]);
        for (dev.voidcraft.model.space.BlockRegion region : layout.keepOut) {
            if (CoscoLayout.contains(region, x, y, z)) {
                System.out.println("KEEP " + region.min() + " .. " + region.max());
            }
        }
        for (BoxRoom room : layout.boxRooms) {
            System.out.println("KEEP   box " + room.name() + " x " + room.x0() + ".." + room.x1() + " z " + room.z0()
                    + ".." + room.z1() + " box " + room.box().min() + ".." + room.box().max());
        }
    }

    /** Each stairwell's landings and whether a walk from the bow airlock reaches each. */
    @Test
    void stairReach() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_STAIRS", "TEMPEST"));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        for (CoscoLayout.StairwellView well : layout.stairwells()) {
            StringBuilder b = new StringBuilder("STAIRREACH " + well.name() + " floors " + well.lowFloor() + ".."
                    + well.highFloor() + ":");
            for (dev.voidcraft.model.space.BlockCell landing : well.landings()) {
                b.append(' ').append(landing.y()).append(walk.reached(landing) ? '+' : '-');
            }
            System.out.println(b);
        }
    }

    /** A vertical slice at fixed x: rows are y descending, columns z ascending. */
    @Test
    void vslice() {
        String spec = env("SPIKE_VSLICE", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] f = spec.split(":");
        HullProfile profile = HullProfile.valueOf(f[0]);
        int x = Integer.parseInt(f[1]);
        int y0 = Integer.parseInt(f[2]);
        int y1 = Integer.parseInt(f[3]);
        int z0 = Integer.parseInt(f[4]);
        int z1 = Integer.parseInt(f[5]);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        System.out.println("VSLICE x=" + x + " columns z from " + z0 + " to " + z1 + " ('r' reached air)");
        for (int y = y1; y >= y0; y--) {
            StringBuilder b = new StringBuilder(String.format("VSLICE y=%3d ", y));
            for (int z = z0; z <= z1; z++) {
                CoscoBlocks.Block blk = raster.at(x, y, z);
                b.append(blk == null ? (walk.reached(new dev.voidcraft.model.space.BlockCell(x, y, z)) ? 'r' : '.')
                        : initial(blk));
            }
            System.out.println(b);
        }
    }

    /** What stands in front of the lettering on a face: the first block a viewer's ray meets where it is not ink. */
    @Test
    void decalProbe() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_DECAL", "TEMPEST"));
        String faceName = env("SPIKE_FACE", "STERN");
        CoscoRaster raster = CoscoRaster.of(profile);
        for (HullLettering.Decal decal : raster.hull.layout().decals()) {
            if (decal.face().name().equals(faceName) && (decal.part() == CoscoShape.Region.SAUCER || !faceName.equals("STERN"))) {
                System.out.println("DECAL " + decal.text() + " face " + decal.face() + " left " + decal.left()
                        + " top " + decal.top() + " width " + decal.width() + " scale " + decal.scale());
                int[] r = decal.face().rightStep();
                int[] u = decal.face().upStep();
                int[] n = {decal.face().nx(), decal.face().ny(), decal.face().nz()};
                int far = Math.max(Math.max(Math.abs(raster.minX), Math.abs(raster.maxX())),
                        Math.max(raster.maxY(), Math.max(Math.abs(raster.minZ), Math.abs(raster.maxZ())))) + 2;
                java.util.Map<String, Integer> blockers = new java.util.TreeMap<>();
                for (int row = 0; row < HullLettering.GLYPH_HEIGHT * decal.scale(); row++) {
                    StringBuilder line = new StringBuilder("DECAL   v" + row + " ");
                    for (int col = 0; col < decal.width(); col++) {
                        int right = decal.left() + col;
                        int up = decal.top() - row;
                        char mark = '.';
                        for (int depth = far; depth >= -far; depth--) {
                            int x = r[0] * right + u[0] * up + n[0] * depth;
                            int y = r[1] * right + u[1] * up + n[1] * depth;
                            int z = r[2] * right + u[2] * up + n[2] * depth;
                            CoscoBlocks.Block b = raster.at(x, y, z);
                            if (b != null) {
                                if (b == CoscoBlocks.Block.MARKING) {
                                    mark = 'M';
                                } else {
                                    mark = 'x';
                                    blockers.merge(b.name() + " at depth " + depth + " first x=" + x + " y=" + y
                                            + " z=" + z, 1, Integer::sum);
                                }
                                break;
                            }
                        }
                        line.append(mark);
                    }
                    System.out.println(line);
                }
                blockers.entrySet().stream().limit(12).forEach(e -> System.out.println("DECAL   blocker "
                        + e.getKey() + " x" + e.getValue()));
            }
        }
    }

    /** Every airlock's box and facing, and the saucer's stern numbers the lettering uses. */
    @Test
    void locks() {
        for (String name : env("SPIKE_LOCKS", "TEMPEST,COSCO").split(",")) {
            CoscoHull hull = new CoscoHull(HullProfile.valueOf(name));
            CoscoLayout layout = hull.layout();
            CoscoShape.Saucer sa = layout.shape().saucer();
            System.out.println("LOCKS " + name + " saucer cy=" + sa.cy() + " rimHalf=" + sa.rimHalf() + " r="
                    + sa.radius() + " cz=" + sa.cz() + " sternTop=" + (int) Math.floor(sa.cy() + sa.rimHalf() - 2));
            for (AirlockModule lock : layout.airlocks()) {
                System.out.println("LOCKS   " + lock.name() + " out " + lock.out() + " box " + lock.box().min()
                        + " .. " + lock.box().max());
            }
            for (HullLettering.Decal d : layout.decals()) {
                if (d.face() == HullLettering.Face.STERN) {
                    System.out.println("LOCKS   decal " + d.text() + " left " + d.left() + " top " + d.top()
                            + " width " + d.width() + " scale " + d.scale());
                }
            }
        }
    }

    /** What the systems pass could not feed or repair. */
    @Test
    void power() {
        for (String name : env("SPIKE_POWER", "TEMPEST").split(",")) {
            CoscoRaster raster = CoscoRaster.of(HullProfile.valueOf(name));
            System.out.println("POWER " + name + " unfed=" + raster.hull.systems().unfed());
            System.out.println("POWER " + name + " unrepaired=" + raster.hull.systems().unrepaired());
        }
    }

    /** The blocks in a small box round a cell, by name. */
    @Test
    void blocksAt() {
        String spec = env("SPIKE_BLOCKS", "");
        if (spec.isEmpty()) {
            return;
        }
        String[] f = spec.split(":");
        CoscoRaster raster = CoscoRaster.of(HullProfile.valueOf(f[0]));
        int cx = Integer.parseInt(f[1]);
        int cy = Integer.parseInt(f[2]);
        int cz = Integer.parseInt(f[3]);
        for (int y = cy + 3; y >= cy - 3; y--) {
            StringBuilder b = new StringBuilder("BLOCKS y=" + y + ":");
            for (int dz = -2; dz <= 2; dz++) {
                CoscoBlocks.Block blk = raster.at(cx, y, cz + dz);
                b.append(' ').append(blk == null ? "-" : blk.name());
            }
            System.out.println(b);
        }
    }

    /** For each pressure zone: its decks (from its rooms) and the stairwells that stand in it. */
    @Test
    void zoneDecks() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_ZONEDECKS", "TEMPEST"));
        CoscoHull hull = new CoscoHull(profile);
        CoscoLayout layout = hull.layout();
        java.util.Map<Integer, java.util.TreeMap<Integer, Integer>> byZone = new java.util.TreeMap<>();
        for (CoscoLayout.Room room : layout.rooms()) {
            byZone.computeIfAbsent(room.zone(), z -> new java.util.TreeMap<>())
                    .merge(CoscoSpec.floorOf(room.anchor().y()), 1, Integer::sum);
        }
        byZone.forEach((zone, floors) -> System.out.println("ZONEDECKS " + zone + " " + CoscoZones.nameOf(zone)
                + " rooms by floor " + floors));
        for (CoscoLayout.StairwellView well : layout.stairwells()) {
            dev.voidcraft.model.space.BlockCell l = well.landings().get(0);
            System.out.println("ZONEDECKS   stair " + well.name() + " in zone " + layout.zoneOf(l.x(), l.y(), l.z())
                    + " floors " + well.lowFloor() + ".." + well.highFloor());
        }
    }

    /** Interior air no zone's flood from its seed reaches, by zone and deck. */
    @Test
    void pockets() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_POCKETS", "TEMPEST"));
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        java.util.Set<dev.voidcraft.model.space.BlockCell> seen = new java.util.HashSet<>();
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (CoscoLayout.Zone zone : layout.zones()) {
            java.util.ArrayDeque<dev.voidcraft.model.space.BlockCell> queue = new java.util.ArrayDeque<>();
            if (seen.add(zone.seed())) {
                queue.add(zone.seed());
            }
            while (!queue.isEmpty()) {
                dev.voidcraft.model.space.BlockCell c = queue.poll();
                for (int[] st : steps) {
                    dev.voidcraft.model.space.BlockCell n = new dev.voidcraft.model.space.BlockCell(c.x() + st[0],
                            c.y() + st[1], c.z() + st[2]);
                    if (!raster.inGrid(n.x(), n.y(), n.z()) || seen.contains(n)
                            || !CoscoZonesTest.conducts(raster, layout, n.x(), n.y(), n.z())) {
                        continue;
                    }
                    seen.add(n);
                    queue.add(n);
                }
            }
        }
        java.util.Map<String, Integer> pockets = new java.util.TreeMap<>();
        long total = 0;
        for (int x = raster.minX; x <= raster.maxX(); x++) {
            for (int y = raster.minY; y <= raster.maxY(); y++) {
                for (int z = raster.minZ; z <= raster.maxZ(); z++) {
                    if (CoscoZonesTest.conducts(raster, layout, x, y, z) && layout.zoneOf(x, y, z) != 0
                            && !seen.contains(new dev.voidcraft.model.space.BlockCell(x, y, z))) {
                        total++;
                        pockets.merge("zone " + layout.zoneOf(x, y, z) + " floor " + CoscoSpec.floorOf(y), 1,
                                Integer::sum);
                    }
                }
            }
        }
        System.out.println("POCKETS total=" + total + " " + pockets);
    }

    /** The zone behind the keel's skin at each station along the secondary hull. */
    @Test
    void keelZones() {
        HullProfile profile = HullProfile.valueOf(env("SPIKE_KEEL", "TEMPEST"));
        CoscoHull hull = new CoscoHull(profile);
        CoscoLayout layout = hull.layout();
        int x = Integer.parseInt(env("SPIKE_KEELX", "-3"));
        StringBuilder b = new StringBuilder("KEELZONES x=" + x + ":");
        for (int z = -52; z <= 92; z += 4) {
            int y = 0;
            while (y < 60 && !layout.shape().inside(x, y, z)) {
                y++;
            }
            int best = 0;
            int bestDistance = Integer.MAX_VALUE;
            for (int dx = -6; dx <= 6; dx++) {
                for (int dy = -6; dy <= 6; dy++) {
                    for (int dz = -6; dz <= 6; dz++) {
                        int zone = layout.zoneOf(x + dx, y + dy, z + dz);
                        int distance = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                        if (zone != 0 && distance < bestDistance) {
                            best = zone;
                            bestDistance = distance;
                        }
                    }
                }
            }
            b.append(" z").append(z).append(":y").append(y).append('=').append(best);
        }
        System.out.println(b);
    }

    /** Blocks by region and by block, for a profile at a length. */
    @Test
    void breakdown() {
        for (String spec : env("SPIKE_BREAKDOWN", "TEMPEST:266").split(",")) {
            String[] f = spec.split(":");
            HullProfile profile = HullProfile.valueOf(f[0]);
            CoscoHull hull = new CoscoHull(Integer.parseInt(f[1]), profile);
            CoscoShape shape = hull.shape();
            Map<String, Long> byRegion = new java.util.TreeMap<>();
            Map<String, Long> byBlock = new java.util.TreeMap<>();
            long[] total = new long[1];
            for (HullSource.SectionKey key : hull.sections()) {
                hull.fillSection(key, (x, y, z, type, facing) -> {
                    total[0]++;
                    byRegion.merge(String.valueOf(shape.regionOf(x, y, z)), 1L, Long::sum);
                    CoscoBlocks.Block b = CoscoBlocks.of(type);
                    byBlock.merge(b == null ? type.toString() : b.name(), 1L, Long::sum);
                });
            }
            System.out.println("BREAKDOWN " + spec + " total=" + total[0] + " byRegion=" + byRegion);
            System.out.println("BREAKDOWN " + spec + " byBlock=" + byBlock.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(16).toList());
        }
    }

    /** Reactor core reservations by plant and bank. */
    @Test
    void cores() {
        CoscoHull hull = new CoscoHull(HullProfile.valueOf(env("SPIKE_CORES", "TEMPEST")));
        Map<String, Integer> byPlant = new java.util.TreeMap<>();
        for (CoscoLayout.Reservation r : hull.layout().reservations(CoscoLayout.ReservationKind.REACTOR_CORE)) {
            byPlant.merge(r.group() + " / " + r.label(), 1, Integer::sum);
        }
        for (CoscoLayout.Reservation r : hull.layout().reservations(CoscoLayout.ReservationKind.WARP_CORE)) {
            byPlant.merge(r.group() + " / warp", 1, Integer::sum);
        }
        System.out.println("CORES " + byPlant);
    }
}
