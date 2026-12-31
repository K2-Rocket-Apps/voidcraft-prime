package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloPage;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.client.tactical.holo.WeaponsBoard;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import dev.voidcraft.model.weapon.WeaponKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0135 Amendment 3: every word the Tactical holo console shows is a translation key that has a string.
 *
 * <p>The pages are read from source, as {@link ConsoleScreenLiteralsTest} reads the classic screens: a quoted literal
 * in them is a whole key, a key prefix an enum's name is appended to, a format conversion, or glue with no letters.
 * Every whole key must be in {@code en_us.json}, every prefix must begin at least one key there, and every key built
 * from an enum must be there for each of its constants.
 */
class TacticalHoloWordsTest {

    @Test
    void shieldWindowsWaitForThisMenuAndExpireWithTheirReport() {
        var windows = new BridgeTactical.Windows();
        var status = new TransporterShipStatus(List.of(
                new TransporterShipStatus.Window(ShieldRegion.PORT, 21, false),
                new TransporterShipStatus.Window(ShieldRegion.DORSAL, 20, true)), List.of(), true, List.of());
        windows.read(true, 100, 3, 0, Optional.of(status));
        assertTrue(windows.status.isEmpty());
        windows.read(true, 100, 4, 500, Optional.of(status));
        assertEquals(0, windows.opened);
        assertEquals(2, windows.seconds(2));
        assertEquals(1, windows.seconds(4));
        assertEquals(0, windows.seconds(3));
        assertTrue(windows.manual(2));
        assertFalse(windows.manual(4));
        windows.read(true, 100, 4, 2600, Optional.of(status));
        assertEquals(0, windows.seconds(2));
        windows.read(true, 101, 5, 2700, Optional.of(status));
        assertTrue(windows.status.isEmpty());
        windows.read(true, 101, 6, 3200, Optional.of(status));
        assertTrue(windows.manual(2));
        windows.read(true, 101, 7, 3700, Optional.of(TransporterShipStatus.NONE));
        assertEquals(0, windows.seconds(2));
        windows.read(true, 101, 8, 4200, Optional.of(status));
        assertEquals((1 << 2) | (1 << 4), windows.opened);
        windows.read(true, 101, 8, 4250, Optional.of(status));
        assertEquals(0, windows.opened);
        windows.read(false, 101, 9, 4300, Optional.of(status));
        assertTrue(windows.status.isEmpty());
        assertEquals(0, windows.seconds(4));
    }

    @Test
    void gunLampsDimOnlyTheSideWhoseEntireBankIsUnavailable() {
        var barrels = new TacticalBarrels();
        var port = new BankReadiness(new WeaponBank(BankFamily.PHASER, BankSector.PORT),
                2, 0, 2, 0, ComponentGrade.STANDARD, BankHold.COOLING, 0, 3, 0);
        var mixed = new BankReadiness(new WeaponBank(BankFamily.PHASER, BankSector.STARBOARD),
                2, 1, 2, 1, ComponentGrade.STANDARD, BankHold.COOLING, 0, 2, 0);
        int left = TacticalBarrels.bankIndex(WeaponFamily.PHASERS, BlockFacing.EAST);
        int right = TacticalBarrels.bankIndex(WeaponFamily.PHASERS, BlockFacing.WEST);
        int beam = TacticalBarrels.bankIndex(WeaponFamily.BEAMS, BlockFacing.EAST);
        barrels.readBanks(List.of(port, mixed));
        assertTrue(barrels.unavailable(left));
        assertFalse(barrels.unavailable(right));
        assertFalse(barrels.unavailable(beam));
        assertEquals(-1, TacticalBarrels.bankIndex(WeaponFamily.NULLSTAR, BlockFacing.SOUTH));
        barrels.readBanks(List.of());
        assertFalse(barrels.unavailable(left));
    }

    @Test
    void contactHeaderKeepsThreeUnitGapsAndReservesTheLiveRangeBeforeTyping() {
        double k = 4. / 3;
        var header = BridgeGlass.ContactStrip.place(0, 368 * k, k);
        assertEquals(9, header.previous().x() * 2.25, 1e-8);
        assertEquals(75, header.name().y() * 2.25, 1e-8);
        assertEquals(942, header.name().w() * 2.25, 1e-8);
        assertEquals(3 * k, header.name().x() - header.previous().x() - header.previous().w(), 1e-8);
        assertEquals(3 * k, header.next().x() - header.name().x() - header.name().w(), 1e-8);
        assertEquals(365 * k, header.next().x() + header.next().w(), 1e-8);
        assertEquals(55.5 * k, header.capabilitiesY(), 1e-8);
        String label = "#4 HOSTILE";
        int room = BridgeGlass.length("#4.") - 1;
        assertEquals("#4.", BridgeTactical.fittedContact(label, room, 999, false));
        assertEquals("#4", BridgeTactical.fittedContact(label, room, 60, false));
        assertEquals(label, BridgeTactical.fittedContact(label, BridgeGlass.length(label) - 1, 0, true));
    }

    @Test
    void theAlertMultiplierUsesTheSameInkAndAdvanceAsTheDemoCount() {
        assertEquals(BridgeGlass.length("x37"), BridgeGlass.length("\u00d737"));
        assertEquals(List.of(BridgeGlass.strokes('x')), List.of(BridgeGlass.strokes('\u00d7')));
        assertFalse(List.of(BridgeGlass.strokes('?')).equals(List.of(BridgeGlass.strokes('\u00d7'))));
    }

    @Test
    void fightAllUsesTheExactPanelCentreAndReversesTheStripeMotionOnHold() {
        var rail = BridgeGlass.Rail.place(800, 450, 4. / 3, 0);
        var guns = rail.actionRow(2 * 34 + 34 + 24, 31);
        assertEquals(485.333333, guns.y() * 2, 1e-5);
        assertEquals(1293.333333, (guns.x() + guns.w() * .5 + rail.k()) * 2, 1e-5);
        assertEquals(5, BridgeGlass.stripeOffset(.25, false), 1e-8);
        assertEquals(6.5, BridgeGlass.stripeOffset(.25, true), 1e-8);
        assertEquals(0, BridgeGlass.stripeOffset(.75, false), 1e-8);
    }

    @Test
    void contactRowsKeepTwoUnitsBetweenShipsAndMatchTheCameraAndFleetEdges() {
        var rail = BridgeGlass.Rail.place(800, 450, 4. / 3, 0);
        var last = rail.contact(4, 18);
        assertEquals(rail.controls() + 80 * rail.k(), last.y(), 1e-8);
        assertEquals(rail.tile(0, 4, 31).x(), last.x(), 1e-8);
        var fleet = rail.tile(1, 2, 20);
        assertEquals(fleet.x() + fleet.w(), last.x() + last.w(), 1e-8);
        assertEquals(rail.controls() + 23 * rail.k(), rail.contact(1, 21).y(), 1e-8);
    }

    @Test
    void gunTilesUseScaledGuttersAndExactRowPitch() {
        for (double k : new double[]{1, 4. / 3, 2.25}) {
            var rail = BridgeGlass.Rail.place(600 * k, 340 * k, k, 0);
            for (int columns = 1; columns <= 3; columns++) {
                var first = rail.tile(0, columns, 31);
                var last = rail.tile(columns - 1, columns, 31);
                assertEquals(rail.x(), first.x(), 1e-8);
                assertEquals(rail.x() + rail.width(), last.x() + last.w(), 1e-8);
                assertEquals(rail.controls() + 34 * k, rail.tile(columns, columns, 31).y(), 1e-8);
                assertEquals(rail.controls() + 28 * k, rail.tile(columns, columns, 25).y(), 1e-8);
                if (columns > 1) {
                    assertEquals(3 * k, rail.tile(1, columns, 31).x() - first.x() - first.w(), 1e-8);
                }
            }
        }
    }

    @Test
    void gunMetersUseReportedReservesAndKeepACompleteCountForTruncatedLists() {
        var magazine = new MagazineReadiness(MunitionKind.TORPEDO, 2, 6, 1, true);
        var tube = new LauncherReadiness(1, MunitionKind.TORPEDO, Optional.empty(), PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 0, 0, Optional.of(magazine), ComponentGrade.STANDARD, BankSector.BOW, true);
        var phaser = new WeaponMountReadiness(1, WeaponKind.PHASER_ARRAY, Optional.empty(), 750, 200, PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 0, 0);
        var tubes = List.of(tube);
        var guns = List.of(phaser);
        var fullBank = new WeaponsBoard.Card(WeaponFamily.TUBES, 1, 1);
        assertEquals(1. / 3, BridgeTactical.reserve(fullBank, tubes, guns), 1e-8);
        assertEquals(.75, BridgeTactical.reserve(new WeaponsBoard.Card(WeaponFamily.PHASERS, 1, 1), tubes, guns));
        assertEquals(.5, BridgeTactical.reserve(new WeaponsBoard.Card(WeaponFamily.PHASERS, 1, 2), tubes, guns));
        assertEquals(.5, BridgeTactical.reserve(new WeaponsBoard.Card(WeaponFamily.TUBES, 1, 2), tubes, guns));
    }

    @Test
    void desktopRailUsesOneBaselineAndOneFirstRowForAllSixPages() {
        var rail = BridgeGlass.Rail.place(800, 450, 4. / 3, 0);
        assertEquals(992, rail.panel().x() * 2, 1e-8);
        assertEquals(224 * 3, rail.panel().w() * 2.25, 1e-8);
        assertEquals(96, rail.titleCentre(1.5) * 2.25 - 3.5 * 4.5, 1e-8);
        assertEquals(136.5, rail.hintCentre() * 2.25 - 3.5 * 3, 1e-8);
        assertEquals(168, rail.controls() * 2.25, 1e-8);
        assertEquals(rail.x(), rail.targetTab(0).x(), 1e-8);
        var last = rail.targetTab(4);
        assertEquals(rail.x() + rail.width(), last.x() + last.w(), 1e-8);
        assertEquals(2 * rail.k(), rail.targetTab(1).x() - rail.x() - rail.targetTab(0).w(), 1e-8);
        assertEquals(233, BridgeGlass.Rail.place(640, 360, 1, 0).panel().w(), 1e-8);
        assertEquals(290, BridgeGlass.Rail.place(960, 540, 1, 0).panel().w(), 1e-8);
    }

    @Test
    void tabPaintingKeepsTheFractionalCentreWhileHitBoundsMeetAtTheSamePixel() {
        double k = 4. / 3;
        var key = new BridgeGlass.KeyRect(262 * k, 3 * k, 54 * k, 16 * k);
        assertEquals(33, (key.y() + key.h() * .5) * 2.25, 1e-8);
        var command = new BridgeGlass.KeyRect(10.4, 7.4, 40.4, 18.4);
        assertEquals(51, command.bounds().right());
        assertEquals(26, command.bounds().bottom());
    }

    @Test
    void fractionalDeskUsesIntegerSamplesWithoutMovingTheControls() {
        var size = TacticalCanvas.size(1600, 900);
        assertEquals(1800, size.width());
        assertEquals(1013, size.height());
        assertEquals(1.125, size.scale(), 1e-8);
        assertEquals(1, TacticalCanvas.size(1920, 1080).scale(), 1e-8);
        assertEquals(1, TacticalCanvas.size(1280, 720).scale(), 1e-8);
        assertEquals(1, TacticalCanvas.size(720, 1280).scale(), 1e-8);
        assertEquals(1, TacticalCanvas.size(3840, 2160).scale(), 1e-8);
    }

    @Test
    void nestedTableClipsUseTargetPixelsAndIntersectEvenWhenEmpty() {
        var clip = new TacticalCanvas.Clip(3, 12, 37, 50);
        assertEquals(new TacticalCanvas.Clip(10, 12, 37, 19),
                clip.intersect(new TacticalCanvas.Clip(10, 0, 80, 19)));
        assertEquals(0, clip.intersect(new TacticalCanvas.Clip(40, 0, 80, 19)).width());
        assertEquals(0, clip.intersect(new TacticalCanvas.Clip(5, 51, 80, 65)).height());
    }

    @Test
    void hullLightComesFromTheUpperLeftEvenAsTheDisabledShipRolls() {
        var view = HoloCam.orbit(0, 0, 980, 728, 2.81, .36, 3.5, 0, 0, 0, 1);
        for (var eye : List.of(view, view.inHull(.09, .26))) {
            var light = TacticalSurface.sun(eye);
            assertEquals(.42, light.dot(eye.left()), 1e-8);
            assertEquals(.78, light.dot(eye.up()), 1e-8);
            assertEquals(-.46, light.dot(eye.forward()), 1e-8);
        }
    }

    @Test
    void bridgePassesAreCompleteAndUseTheBatchedVertexFormat() throws IOException {
        Path root = Path.of("modules/voidcraft-adapter-fabric-client/src/main/resources/assets/voidcraft/shaders/core");
        for (String pass : List.of("glass", "table", "voxels", "hull", "edges", "scan", "parts", "parts_back",
                "lock", "shield", "polar", "signal", "projection", "rise")) {
            String name = "bridge_" + pass;
            JsonObject program = JsonParser.parseString(Files.readString(root.resolve(name + ".json")))
                    .getAsJsonObject();
            assertTrue(program.has("blend"), "opaque overlay masks the console " + name);
            JsonObject blend = program.getAsJsonObject("blend");
            // Premultiplied light must not be attenuated a second time.
            String src = pass.equals("voxels") || pass.equals("shield") || pass.equals("edges")
                    || pass.equals("rise") || pass.startsWith("parts")
                    ? "1" : "srcalpha";
            assertTrue(src.equals(blend.get("srcrgb").getAsString()), name);
            if (pass.equals("voxels") || pass.equals("parts")) {
                assertTrue("1-srcalpha".equals(blend.get("dstrgb").getAsString()));
            } else if (pass.equals("shield") || pass.equals("parts_back")) {
                assertTrue("1-srccolor".equals(blend.get("dstrgb").getAsString()));
            } else if (pass.equals("edges") || pass.equals("rise")) {
                // The brightest fold wins at a corner. Projector rays and motes add their light.
                String equation = pass.equals("edges") ? "max" : "add";
                assertTrue(equation.equals(blend.get("func").getAsString()), name);
                assertTrue("1".equals(blend.get("dstrgb").getAsString()), name);
            }
            if (pass.equals("parts_back")) {
                name = "bridge_parts";
            }
            for (String stage : List.of("vertex", "fragment")) {
                assertTrue(program.get(stage).getAsString().equals("voidcraft:" + name));
            }
            String vertex = Files.readString(root.resolve(name + ".vsh"));
            assertTrue(vertex.contains("in vec3 Position") && vertex.contains("in vec4 Color"));
            String fragment = Files.readString(root.resolve(name + ".fsh"));
            assertTrue(fragment.contains("void main()") && fragment.contains("fragColor"));
            if (pass.equals("voxels")) {
                assertTrue(fragment.contains("uniform vec3 Sun;"));
                assertTrue(program.getAsJsonArray("uniforms").asList().stream().map(e -> e.getAsJsonObject())
                        .anyMatch(u -> u.get("name").getAsString().equals("Sun") && u.get("count").getAsInt() == 3));
                for (int i = 0; i < 8; i++) {
                    String glow = "Glow" + i;
                    assertTrue(vertex.contains("uniform vec4 " + glow + ";"));
                    assertTrue(program.getAsJsonArray("uniforms").asList().stream().map(e -> e.getAsJsonObject())
                            .anyMatch(u -> u.get("name").getAsString().equals(glow) && u.get("count").getAsInt() == 4));
                }
            }
            if (List.of("voxels", "edges", "parts", "parts_back", "shield").contains(pass)) {
                for (String axis : List.of("ViewLeft", "ViewUp")) {
                    boolean bound = false;
                    for (var item : program.getAsJsonArray("uniforms")) {
                        var field = item.getAsJsonObject();
                        if (field.get("name").getAsString().equals(axis)) {
                            bound = field.get("count").getAsInt() == 3;
                        }
                    }
                    assertTrue(bound && (vertex + fragment).contains("uniform vec3 " + axis + ";"), pass);
                }
            }
        }
    }

    private static final String BRIDGE = "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter"
            + "/fabric/client/bridge/";
    private static final String MODEL = "modules/voidcraft-client/src/main/java/dev/voidcraft/client/tactical/holo/";

    /** The files held to the no-literal rule. */
    private static final List<String> PAGES = List.of(BRIDGE + "HoloBattlespace.java", BRIDGE + "HoloTargetPage.java",
            BRIDGE + "HoloWeaponsPage.java", BRIDGE + "HoloDefensePage.java", BRIDGE + "HoloViewPage.java",
            BRIDGE + "HoloReticle.java", BRIDGE + "HoloPen.java", BRIDGE + "TacticalHoloFrame.java",
            BRIDGE + "HoloExteriorView.java", MODEL + "HoloPage.java");

    /** The screen itself, whose keys are checked; its harness line is not a player's to read. */
    private static final String SCREEN = BRIDGE + "TacticalHoloScreen.java";

    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern KEY = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$");
    private static final Pattern PREFIX = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+\\.$");
    private static final Pattern FORMAT_SPEC = Pattern.compile("^%[-+0-9.]*[a-zA-Z]$");
    private static final Pattern GLUE = Pattern.compile("^[^A-Za-z0-9]{0,2}$");
    private static final Pattern NULL_CHECK =
            Pattern.compile("(requireNonNull\\([^\"\\n]*,\\s*)\"(?:[^\"\\\\]|\\\\.)*\"");
    private static final Pattern THROWN = Pattern.compile("(Exception\\()\"(?:[^\"\\\\]|\\\\.)*\"");

    private static Path root() {
        Path at = Path.of("").toAbsolutePath();
        while (at != null && !Files.exists(at.resolve("settings.gradle"))) {
            at = at.getParent();
        }
        assertTrue(at != null, "the repository root is above the working directory");
        return at;
    }

    private static JsonObject lang() throws IOException {
        return JsonParser.parseString(Files.readString(root().resolve(
                "modules/voidcraft-client/src/main/resources/assets/voidcraft/lang/en_us.json"))).getAsJsonObject();
    }

    private static List<String> literals(String relative) throws IOException {
        String source = Files.readString(root().resolve(relative));
        source = THROWN.matcher(NULL_CHECK.matcher(source).replaceAll("$1null")).replaceAll("$1null");
        List<String> found = new ArrayList<>();
        Matcher matcher = STRING_LITERAL.matcher(source);
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    @Test
    @DisplayName("every holo console string's placeholders are the game's own, never an upper-cased %S")
    void placeholdersIntact() throws IOException {
        for (var entry : lang().entrySet()) {
            if (!entry.getKey().startsWith("voidcraft.tactical.holo.")) {
                continue;
            }
            String value = entry.getValue().getAsString();
            // Every % is the game's own placeholder (%s, %1$s) or a literal %%: nothing upper-cased or mangled.
            int at = 0;
            while (at < value.length()) {
                int next = value.indexOf('%', at);
                if (next < 0) {
                    break;
                }
                Matcher token = Pattern.compile("%(\\d+\\$)?s|%%").matcher(value);
                assertTrue(token.find(next) && token.start() == next,
                        entry.getKey() + " has a placeholder the game does not read: " + value);
                at = token.end();
            }
        }
    }

    @Test
    @DisplayName("no page of the holo console carries a raw player-visible literal")
    void noLiterals() throws IOException {
        for (String page : PAGES) {
            List<String> raw = new ArrayList<>();
            for (String literal : literals(page)) {
                if (!KEY.matcher(literal).matches() && !PREFIX.matcher(literal).matches()
                        && !FORMAT_SPEC.matcher(literal).matches() && !GLUE.matcher(literal).matches()) {
                    raw.add(literal);
                }
            }
            assertTrue(raw.isEmpty(), page + " carries literal(s): " + raw);
        }
    }

    @Test
    @DisplayName("every key the holo console names has a string, and every prefix begins one")
    void keysHaveStrings() throws IOException {
        JsonObject lang = lang();
        List<String> files = new ArrayList<>(PAGES);
        files.add(SCREEN);
        // WeaponFamily also names block registry paths, which no player reads; only its keys are checked.
        files.add(MODEL + "WeaponFamily.java");
        List<String> missing = new ArrayList<>();
        for (String file : files) {
            for (String literal : literals(file)) {
                if (KEY.matcher(literal).matches() && literal.startsWith("voidcraft.") && !lang.has(literal)) {
                    missing.add(file.substring(file.lastIndexOf('/') + 1) + ": " + literal);
                }
                if (PREFIX.matcher(literal).matches() && literal.startsWith("voidcraft.")
                        && lang.keySet().stream().noneMatch(key -> key.startsWith(literal))) {
                    missing.add(file.substring(file.lastIndexOf('/') + 1) + ": prefix " + literal);
                }
            }
        }
        assertTrue(missing.isEmpty(), "no string for: " + missing);
    }

    @Test
    @DisplayName("every key built from an enum has a string for each constant")
    void enumKeysHaveStrings() throws IOException {
        JsonObject lang = lang();
        List<String> keys = new ArrayList<>();
        for (HoloPage page : HoloPage.values()) {
            keys.add(page.nameKey());
        }
        for (WeaponFamily family : WeaponFamily.values()) {
            keys.add(family.nameKey());
            keys.add(family.noteKey());
        }
        for (BankSector sector : BankSector.values()) {
            keys.add("voidcraft.tactical.holo.side." + sector.name().toLowerCase(Locale.ROOT));
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            keys.add("voidcraft.shields.region." + region.name().toLowerCase(Locale.ROOT));
            keys.add("voidcraft.tactical.holo.face." + region.name().toLowerCase(Locale.ROOT));
        }
        for (InterferenceBand band : InterferenceBand.values()) {
            if (band != InterferenceBand.NONE) {
                keys.add("voidcraft.tactical.holo.interference." + band.name().toLowerCase(Locale.ROOT));
            }
        }
        for (int mode = 0; mode < 4; mode++) {
            keys.add("voidcraft.tactical.holo.key.camera." + mode);
        }
        List<String> missing = keys.stream().filter(key -> !lang.has(key)).toList();
        assertTrue(missing.isEmpty(), "no string for: " + missing);
    }

    @Test
    void contactReadinessUsesTheBadgeColourEvenWithALock() {
        assertTrue(BridgeTactical.FightBadge.assessed(false, false).ink() == BridgeGlass.GREEN);
        assertTrue(BridgeTactical.FightBadge.assessed(false, true).ink() == BridgeGlass.GOLD);
        assertTrue(BridgeTactical.FightBadge.assessed(true, true).ink() == BridgeGlass.RED);
        assertTrue(BridgeTactical.FightBadge.assessed(true, false).ink() == BridgeGlass.RED);
    }

    @Test
    void bridgeLabelsHaveTranslationsAndPixelWidths() throws IOException {
        String page = Files.readString(root().resolve(BRIDGE + "BridgeTactical.java"));
        Matcher labels = Pattern.compile("\\bt\\(\"([a-z0-9_]+)\"[),]").matcher(page);
        JsonObject english = lang();
        for (String state : List.of("ready_to_fight", "hurt_fighting", "cant_fight", "guns_online")) {
            assertTrue(english.has("voidcraft.tactical.bridge." + state), state);
        }
        int seen = 0;
        while (labels.find()) {
            String key = "voidcraft.tactical.bridge." + labels.group(1);
            assertTrue(english.has(key), key);
            String text = english.get(key).getAsString();
            assertTrue(!text.isBlank() && BridgeGlass.length(text) > 0, key);
            seen++;
        }
        assertTrue(seen > 60, "the bridge page should be covered");
        for (String hint : List.of("side_down", "sides_down_charging")) {
            assertTrue(page.contains("t(\"" + hint + "\", down)"), hint);
            assertTrue(english.get("voidcraft.tactical.bridge." + hint).getAsString().contains("%s"), hint);
        }
        for (int i = 32; i < 127; i++) {
            assertTrue(BridgeGlass.length(Character.toString((char) i)) > 0);
        }
    }

    @Test
    void cutTrackPaintAndInputUseTheSameFractionalTableBounds() {
        double k = 4. / 3;
        var bar = BridgeGlass.CutTrack.place(368 * k, 450, k);
        assertEquals(349 * k, bar.x(), 1e-8);
        assertEquals(78 * k, bar.y(), 1e-8);
        assertEquals(450 - 136 * k, bar.h(), 1e-8);
        assertEquals(450 - 58 * k, bar.knob(0), 1e-8);
        assertEquals(.58, bar.read(bar.knob(.58)), 1e-8);
        assertEquals(.08, bar.read(bar.knob(0)), 1e-8);
        assertEquals(1, bar.read(bar.knob(.961)), 1e-8);
        assertTrue(bar.holds(bar.x() - 5 * k, 66 * k));
        assertFalse(bar.holds(bar.x() + 15 * k, bar.y()));
        assertFalse(bar.holds(349 * k, bar.knob(0) + 6.1 * k));
        assertEquals(178, BridgeGlass.CutTrack.place(368, 300, 1).h(), 1e-8);
        assertFalse(BridgeGlass.CutTrack.place(368, 162, 1).visible());
    }

    @Test
    void buildStartsAfterTheCameraAndStaggersNeighboursWithinOneLayer() {
        assertEquals(.001, TacticalSurface.build(0), 1e-8);
        assertEquals(.001, TacticalSurface.build(.12), 1e-8);
        assertTrue(Math.abs(TacticalSurface.build(.945) - .5) < .000001);
        assertTrue(TacticalSurface.build(1.78) == 1);
        for (int rows : new int[] {1, 8, 32, 96}) {
            assertTrue(TacticalSurface.front(TacticalSurface.build(.12), rows, 0) < .5);
            assertTrue(TacticalSurface.front(0, rows, 0) < .5);
            assertTrue(TacticalSurface.front(1, rows, 1) > rows - .5);
            assertTrue(TacticalSurface.front(.5, rows, .1) > rows * .5);
            assertTrue(TacticalSurface.front(.5, rows, .9) < rows * .5);
        }
    }

    @Test
    void bridgeUsesItsOwnRenderingPath() throws IOException {
        for (String type : List.of(
                "BridgeTactical", "BridgeGlass", "BridgeTable", "TacticalSurface", "TacticalWaves")) {
            String source = Files.readString(root().resolve(BRIDGE + type + ".java"));
            for (String legacy : List.of("HoloChrome.", "HologramShaders.", "HoloSolids.", "hologram_hull")) {
                assertTrue(!source.contains(legacy), type + " references " + legacy);
            }
        }
        String surface = Files.readString(root().resolve(BRIDGE + "TacticalSurface.java"));
        assertTrue(surface.contains("BridgePrograms.VOXELS"));
        String table = Files.readString(root().resolve(BRIDGE + "BridgeTable.java"));
        for (String pass : List.of("TABLE", "HULL", "SHIELD", "SCAN", "LOCK", "PARTS")) {
            assertTrue(table.contains("BridgePrograms." + pass), pass);
        }
    }
}
