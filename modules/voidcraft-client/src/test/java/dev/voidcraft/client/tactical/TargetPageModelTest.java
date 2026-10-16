package dev.voidcraft.client.tactical;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.OverlayFixtures;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0134 Amendment 1: the Target page's values are folded from this seat's own report, locks and eye, and nothing
 * the report did not disclose is drawn. An absent field reads as unknown with its reason, never as a default; a decoy
 * wearing a hull's fields reads exactly as that hull does.
 */
class TargetPageModelTest {

    private static final TargetStatus.Viewpoint ORIGIN = new TargetStatus.Viewpoint(0, 0, 0, true, 0, 0, 0);

    private static TargetPageModel of(ScienceProjection report, Optional<TargetStatus.Viewpoint> eye) {
        return TargetPageModel.of(Optional.of(report), TargetStatusTest.readouts(report), eye, 0);
    }

    private static TargetPageModel of(ScienceProjection report) {
        return of(report, Optional.of(ORIGIN));
    }

    /** A classified hostile half a kilometre north with everything a Tactical seat may be told at DEEP. */
    private static OverlayFixtures.Contact analysed(long token) {
        return contact(token).grants(CommandDomain.WEAPONS, CommandDomain.SENSORS)
                .bearing(0, 16).range(4, 16).position(0, 0, -500).velocity(0, 0, 0).relation(IffRelation.HOSTILE)
                .field(KnowledgeField.HULL_INTEGRITY_BAND, new DisclosedValue.Bucket(11, 16))
                .field(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT)
                .field(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(9, 16))
                .field(KnowledgeField.SHIELD_REGION_CHARGE, new DisclosedValue.Exact(900))
                .field(KnowledgeField.SHIELD_REGION_CHARGE, new DisclosedValue.Exact(400))
                .field(KnowledgeField.SHIELD_REGION_CHARGE, new DisclosedValue.Exact(650))
                .field(KnowledgeField.STRUCTURAL_WEAKNESS, new DisclosedValue.Vector(3, 64, -2, 1))
                .field(KnowledgeField.STRUCTURAL_WEAKNESS, new DisclosedValue.Vector(4, 64, -2, 1))
                .field(KnowledgeField.WEAPON_MOUNT_CELLS, new DisclosedValue.Vector(1, 65, 0, 1))
                .field(KnowledgeField.WEAPON_MOUNT_CELLS, new DisclosedValue.Vector(-1, 65, 0, 1))
                .field(KnowledgeField.WEAPON_MOUNT_CELLS, new DisclosedValue.Vector(0, 66, 4, 1))
                .field(KnowledgeField.SUBSYSTEM_INVENTORY, new DisclosedValue.Exact(1))
                .field(KnowledgeField.SUBSYSTEM_INVENTORY, new DisclosedValue.Exact(5))
                .field(KnowledgeField.SUBSYSTEM_INVENTORY, new DisclosedValue.Exact(6))
                .field(KnowledgeField.SUBSYSTEM_HEALTH, new DisclosedValue.Exact(0))
                .field(KnowledgeField.SUBSYSTEM_HEALTH, new DisclosedValue.Exact(40))
                .field(KnowledgeField.SUBSYSTEM_HEALTH, new DisclosedValue.Exact(12));
    }

    private static ConsoleText text(TacticalReading reading) {
        return assertInstanceOf(TacticalReading.Known.class, reading, "expected a known reading").text();
    }

    private static UnknownReason reason(TacticalReading reading) {
        return assertInstanceOf(TacticalReading.Unknown.class, reading, "expected an unknown reading").reason();
    }

    @Test
    @DisplayName("no report: every value unknown for that reason, no contact, no lock")
    void noReport() {
        TargetPageModel model = TargetPageModel.of(Optional.empty(), List.of(), Optional.of(ORIGIN), 0);
        TargetPageModel.Readings readings = model.readings();
        assertTrue(model.contact().isEmpty());
        assertEquals(UnknownReason.NO_REPORT, reason(readings.range()));
        assertEquals(UnknownReason.NO_REPORT, reason(readings.closing()));
        assertEquals(UnknownReason.NO_REPORT, reason(readings.relation()));
        assertEquals(TargetPageModel.Shield.Presence.UNKNOWN, readings.shield().presence());
        assertFalse(readings.shield().drawsShell());
        assertEquals(UnknownReason.NO_REPORT, reason(readings.hull().reading()));
        assertFalse(readings.damage().anyKnown());
        assertEquals(TargetPageModel.Keys.LOCK_NONE, text(readings.lock()).key());
        assertTrue(readings.lockBarPermille().isEmpty());
    }

    @Test
    @DisplayName("a designation the report no longer holds: no contact to draw, every fact about it unknown")
    void lostDesignation() {
        TargetPageModel model = of(report().with(OverlayFixtures.hostileAt(3, 0, 0, -500)).select(9).build());
        assertTrue(model.contact().isEmpty());
        assertEquals(UnknownReason.NO_DATA, reason(model.readings().range()));
        assertFalse(model.readings().shield().drawsShell());
        assertFalse(model.readings().damage().anyKnown());
    }

    @Test
    @DisplayName("a bare detection: what its depth does not disclose reads as needing a scan, never invented")
    void absentFieldsReadAsUnknown() {
        ContactProjection basic = contact(5).tier(ScanTier.BASIC).grants(CommandDomain.WEAPONS, CommandDomain.SENSORS)
                .bearing(1, 4).range(1, 4).build();
        TargetPageModel.Readings readings = of(report().with(basic).select(5).build()).readings();
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_BAND, List.of(2, 4)), text(readings.range()),
                "no believed position: the disclosed band, not a distance");
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.closing()));
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.relation()));
        assertEquals(TargetPageModel.Shield.Presence.UNKNOWN, readings.shield().presence());
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.shield().reading()));
        assertEquals(0.0, readings.shield().shellStrength());
        assertTrue(readings.hull().index().isEmpty());
        assertEquals(0, readings.hull().lit());
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.hull().reading()));
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.damage().weakPoints()));
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.damage().mounts()));
        assertEquals(UnknownReason.NEEDS_SCAN, reason(readings.damage().subsystems()));
    }

    @Test
    @DisplayName("a deep contact this role may not analyse: the gated fields read as not this role's")
    void roleGatedFieldsReadAsNotEntitled() {
        ContactProjection deep = contact(6).bearing(0, 16).range(4, 16).position(0, 0, -500).build();
        TargetPageModel.Readings readings = of(report().with(deep).select(6).build()).readings();
        assertEquals(UnknownReason.NOT_ENTITLED, reason(readings.damage().weakPoints()));
        assertEquals(UnknownReason.NOT_ENTITLED, reason(readings.damage().mounts()));
        assertEquals(UnknownReason.NOT_ENTITLED, reason(readings.damage().subsystems()));
        assertEquals(UnknownReason.NO_DATA, reason(readings.hull().reading()), "disclosed at DEEP, but not sent");
        assertEquals(UnknownReason.NO_DATA, reason(readings.closing()), "a position with no velocity");
    }

    @Test
    @DisplayName("shields not reported at a depth that tells them: none detected, and no shell")
    void noShieldsAtADepthThatTellsThem() {
        ContactProjection better = contact(7).tier(ScanTier.BETTER).bearing(0, 16).range(4, 16).build();
        TargetPageModel.Shield shield = of(report().with(better).select(7).build()).readings().shield();
        assertEquals(TargetPageModel.Shield.Presence.NONE_DETECTED, shield.presence());
        assertEquals(TargetPageModel.Keys.SHIELDS_NONE, text(shield.reading()).key());
        assertFalse(shield.drawsShell());
        assertTrue(shield.faces().isEmpty());
    }

    @Test
    @DisplayName("raised shields: a shell lit by the band, and the faces counted with no face named")
    void raisedShields() {
        TargetPageModel.Shield shield = of(report().with(analysed(8).build()).select(8).build()).readings().shield();
        assertEquals(TargetPageModel.Shield.Presence.RAISED, shield.presence());
        assertTrue(shield.drawsShell());
        assertEquals(OptionalInt.of(9), shield.bandIndex());
        assertEquals(16, shield.bandCount());
        assertEquals(10, shield.litSegments());
        assertEquals(new ConsoleText(TargetPageModel.Keys.SHIELDS_BAND, List.of(10, 16)), text(shield.reading()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.SHIELDS_FACES, List.of(3, 40L)),
                text(shield.faces().orElseThrow()), "three faces raised, the weakest at 40%");
        assertEquals(0.2 + 0.6 * 10 / 16.0, shield.shellStrength(), 1e-9);
    }

    @Test
    @DisplayName("a brighter band draws a brighter shell; raised with no band disclosed draws the dimmest one")
    void theShellFollowsTheBand() {
        ContactProjection weak = contact(1).tier(ScanTier.BETTER)
                .field(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT)
                .field(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(1, 16)).build();
        ContactProjection strong = contact(1).tier(ScanTier.BETTER)
                .field(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT)
                .field(KnowledgeField.SHIELD_STRENGTH_BAND, new DisclosedValue.Bucket(15, 16)).build();
        ContactProjection unbanded = contact(1).tier(ScanTier.BETTER).grants(CommandDomain.SENSORS)
                .field(KnowledgeField.SHIELD_PRESENCE, DisclosedValue.Existence.PRESENT).build();
        TargetPageModel.Shield low = of(report().with(weak).select(1).build()).readings().shield();
        TargetPageModel.Shield high = of(report().with(strong).select(1).build()).readings().shield();
        TargetPageModel.Shield bare = of(report().with(unbanded).select(1).build()).readings().shield();
        assertTrue(high.shellStrength() > low.shellStrength());
        assertTrue(bare.drawsShell());
        assertEquals(0, bare.litSegments(), "no band: no segment claims a strength");
        assertEquals(0.2, bare.shellStrength(), 1e-9);
        assertTrue(low.shellStrength() > bare.shellStrength());
        assertEquals(TargetPageModel.Keys.SHIELDS_UP, text(bare.reading()).key());
        assertEquals(UnknownReason.NEEDS_SCAN, reason(bare.faces().orElseThrow()),
                "per-face charge is a DEEP disclosure");
    }

    @Test
    @DisplayName("damage is counted from the disclosed fields; subsystems at zero points are counted, never a percent")
    void damageIsCounted() {
        TargetPageModel.Readings readings = of(report().with(analysed(8).build()).select(8).build()).readings();
        assertEquals(new ConsoleText(TargetPageModel.Keys.DAMAGE_WEAK_POINTS, List.of(2)),
                text(readings.damage().weakPoints()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.DAMAGE_MOUNTS, List.of(3)),
                text(readings.damage().mounts()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.DAMAGE_SUBSYSTEMS_ZERO, List.of(3, 1)),
                text(readings.damage().subsystems()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.BAND, List.of(12, 16)), text(readings.hull().reading()));
        assertEquals(12, readings.hull().lit());
        assertEquals(16, readings.hull().count());
    }

    @Test
    @DisplayName("the large numbers: range in metres from the eye, the band without one, closing and opening")
    void rangeAndClosing() {
        ScienceProjection near = report().with(analysed(8).build()).select(8).build();
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_METRES, List.of(500L)),
                text(of(near).readings().range()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_BAND, List.of(5, 16)),
                text(of(near, Optional.empty()).readings().range()), "no eye: the band");
        ScienceProjection far = report().with(contact(2).bearing(0, 16).range(9, 16).position(0, 0, -4260)
                .velocity(0, 0, 15).relation(IffRelation.HOSTILE).build()).select(2).build();
        TargetPageModel.Readings closing = of(far).readings();
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_KILOMETRES, List.of(4.3)), text(closing.range()));
        assertEquals(TargetPageModel.Keys.LABEL_CLOSING, closing.closingLabelKey());
        assertEquals(new ConsoleText(TargetPageModel.Keys.CLOSING_VALUE, List.of(15L)), text(closing.closing()));
        ScienceProjection away = report().with(contact(2).bearing(0, 16).range(9, 16).position(0, 0, -4260)
                .velocity(0, 0, -9).relation(IffRelation.HOSTILE).build()).select(2).build();
        TargetPageModel.Readings opening = of(away).readings();
        assertEquals(TargetPageModel.Keys.LABEL_OPENING, opening.closingLabelKey());
        assertEquals(new ConsoleText(TargetPageModel.Keys.CLOSING_VALUE, List.of(9L)), text(opening.closing()));
    }

    @Test
    @DisplayName("a range is never finer than its fix: twenty metres on the tightest, two hundred on a loose one")
    void rangeFollowsTheFix() {
        ContactProjection target = contact(4).bearing(0, 16).range(4, 16).position(0, 0, -523).velocity(0, 0, 0)
                .relation(IffRelation.HOSTILE).build();
        ScienceProjection tight = report().with(target).band(4, 0).select(4).build();
        ScienceProjection loose = report().with(target).band(4, 4).select(4).build();
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_METRES, List.of(520L)),
                text(of(tight).readings().range()));
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_METRES, List.of(600L)),
                text(of(loose).readings().range()), "a loose fix's 128 m error is not told to the ten metres");
        assertEquals(600.0, of(loose).status().rangeMetres().getAsDouble(), 1e-9,
                "the read-out under it agrees");
    }

    @Test
    @DisplayName("a range rate under half a metre a second is steady, in large type and in the read-out alike")
    void steadyRange() {
        ScienceProjection still = report().with(analysed(8).build()).select(8).build();
        TargetPageModel model = of(still);
        assertEquals(TargetPageModel.Keys.LABEL_RANGE_RATE, model.readings().closingLabelKey());
        assertEquals(TargetPageModel.Keys.STEADY, text(model.readings().closing()).key());
        ConsoleText geometry = model.status().lines().stream()
                .filter(line -> line.key().equals(TargetStatus.Keys.GEOMETRY)).findFirst().orElseThrow();
        assertEquals(new ConsoleText(dev.voidcraft.client.hud.OverlayKeys.TAG_STEADY, List.of()),
                geometry.args().get(2), "never \"opening 0 m/s\" beside \"closing\"");
    }

    @Test
    @DisplayName("with the operator's own velocity unknown, the closing rate is unknown, not zero")
    void closingNeedsTheOperatorsVelocity() {
        ScienceProjection report = report().with(analysed(8).build()).select(8).build();
        TargetStatus.Viewpoint drifting = new TargetStatus.Viewpoint(0, 0, 0, false, 0, 0, 0);
        TargetPageModel.Readings readings = of(report, Optional.of(drifting)).readings();
        assertEquals(UnknownReason.NO_DATA, reason(readings.closing()));
        assertEquals(TargetPageModel.Keys.LABEL_CLOSING, readings.closingLabelKey());
        assertEquals(new ConsoleText(TargetPageModel.Keys.RANGE_METRES, List.of(500L)), text(readings.range()));
    }

    @Test
    @DisplayName("the lock: one word, its progress or quality beside it, and the bar under it")
    void theLock() {
        ScienceProjection acquiring = report().with(analysed(8).build()).lock(8, LockState.ACQUIRING, 450)
                .select(8).build();
        TargetPageModel.Readings readings = of(acquiring).readings();
        assertEquals(TargetPageModel.Keys.LOCK_PREFIX + "acquiring", text(readings.lock()).key());
        assertEquals(new ConsoleText(TargetPageModel.Keys.LOCK_PROGRESS, List.of(45)),
                text(readings.lockDetail().orElseThrow()));
        assertEquals(OptionalInt.of(450), readings.lockBarPermille());
        ScienceProjection locked = report().with(analysed(8).build()).lock(8, LockState.LOCKED, 1000)
                .select(8).build();
        TargetPageModel.Readings held = of(locked).readings();
        assertEquals(TargetPageModel.Keys.LOCK_PREFIX + "locked", text(held.lock()).key());
        assertEquals(OptionalInt.of(800), held.lockBarPermille(), "the guidance quality, once locked");
        TargetPageModel.Readings none = of(report().with(analysed(8).build()).select(8).build()).readings();
        assertEquals(TargetPageModel.Keys.LOCK_NONE, text(none.lock()).key());
        assertTrue(none.lockDetail().isEmpty());
        assertTrue(none.lockBarPermille().isEmpty());
        ScienceProjection other = report().with(analysed(8).build(), analysed(9).build())
                .lock(9, LockState.LOCKED, 1000).select(8).build();
        assertEquals(TargetPageModel.Keys.LOCK_NONE, text(of(other).readings().lock()).key(),
                "a lock on another contact is not this target's lock");
    }

    @Test
    @DisplayName("a decoy with a hull's disclosed fields reads exactly as the hull does")
    void aDecoyWithIdenticalFieldsReadsTheSame() {
        ScienceProjection hull = report().with(analysed(8).build(), analysed(21).build())
                .lock(8, LockState.LOCKED, 1000).lock(21, LockState.LOCKED, 1000).select(8).build();
        ScienceProjection decoy = report().with(analysed(8).build(), analysed(21).build())
                .lock(8, LockState.LOCKED, 1000).lock(21, LockState.LOCKED, 1000).select(21).build();
        TargetPageModel hullModel = of(hull);
        TargetPageModel decoyModel = of(decoy);
        assertEquals(hullModel.readings(), decoyModel.readings());
        assertNotEquals(hullModel.status().target(), decoyModel.status().target(), "only the token differs");
        assertEquals(hullModel.contact().orElseThrow().sizeBucket(), decoyModel.contact().orElseThrow().sizeBucket());
        assertEquals(hullModel.contact().orElseThrow().relation(), decoyModel.contact().orElseThrow().relation());
    }

    @Test
    @DisplayName("every key the page draws has an English string, and the language file names no key twice")
    void everyKeyHasOneString() throws IOException {
        String raw;
        try (InputStream stream = getClass().getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream);
            raw = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        var lang = JsonParser.parseString(raw).getAsJsonObject();
        List<String> keys = new ArrayList<>(TargetPageModel.Keys.ALL);
        for (TargetViewportCaption caption : TargetViewportCaption.values()) {
            keys.add(caption.key());
        }
        for (String key : keys) {
            assertTrue(lang.has(key), key + " has no English string");
        }
        // A key named twice is shown as whichever comes last: the caption NO TARGET DESIGNATED once read "none".
        Set<String> seen = new HashSet<>();
        List<String> twice = new ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(?m)^\\s*\"([^\"]+)\"\\s*:").matcher(raw);
        while (matcher.find()) {
            if (!seen.add(matcher.group(1))) {
                twice.add(matcher.group(1));
            }
        }
        assertEquals(List.of(), twice, "keys defined twice in en_us.json");
    }
}
