package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FireFeedbackPresentationTest {

    private static FireResult shieldHit(FireTargetRelation relation) {
        return new FireResult(9L, FireMount.WEAPON, 1, FireOutcome.HIT_SHIELD, Optional.empty(), 0, relation,
                relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT
                        ? Optional.of(new ContactToken(7L)) : Optional.empty(),
                Optional.of(ShieldRegion.AFT), 240, false, 0, 0, 0, Optional.empty(), -1, -1, 128);
    }

    /** Every key in a text, nested ones included, in order. */
    private static List<String> keys(ConsoleText text) {
        List<String> keys = new ArrayList<>();
        keys.add(text.key());
        for (Object arg : text.args()) {
            if (arg instanceof ConsoleText nested) {
                keys.addAll(keys(nested));
            }
        }
        return keys;
    }

    @Test
    @DisplayName("a shield hit on the designated contact names the slot, the outcome, the token and the face")
    void designatedShieldHit() {
        FireFeedbackPresentation.Line line = FireFeedbackPresentation.lineOf(
                Optional.of(shieldHit(FireTargetRelation.DESIGNATED)), 20L);
        List<String> keys = keys(line.text());
        assertTrue(keys.contains("voidcraft.fire.mount.weapon"), keys.toString());
        assertTrue(keys.contains("voidcraft.fire.outcome.hit_shield"), keys.toString());
        assertTrue(keys.contains("voidcraft.fire.relation.designated"), keys.toString());
        assertTrue(keys.contains("voidcraft.fire.detail.shield_held"), keys.toString());
        assertTrue(keys.contains("voidcraft.fire.face.aft"), keys.toString());
        assertEquals(ConsoleState.NORMAL, line.state());
        assertEquals(ConsoleText.of("voidcraft.fire.age", 1L), line.age().orElseThrow());
    }

    @Test
    @DisplayName("a hit on anything but the designated contact is a warning, and says so")
    void undesignatedHitWarns() {
        FireFeedbackPresentation.Line other = FireFeedbackPresentation.lineOf(
                Optional.of(shieldHit(FireTargetRelation.OTHER_CONTACT)), 0L);
        assertEquals(ConsoleState.WARNING, other.state());
        assertTrue(keys(other.text()).contains("voidcraft.fire.relation.other"));
        assertTrue(keys(FireFeedbackPresentation.lineOf(Optional.of(shieldHit(FireTargetRelation.UNIDENTIFIED)), 0L)
                .text()).contains("voidcraft.fire.relation.unidentified"));
    }

    @Test
    @DisplayName("a terrain strike is a resolved warning with a distinct Tactical headline")
    void worldBlockHitIsVisible() {
        FireResult terrain = FireResult.plain(10L, FireMount.WEAPON, 1, FireOutcome.HIT_WORLD_BLOCK,
                FireTargetRelation.NONE, Optional.empty(), 128);
        FireFeedbackPresentation.Line line = FireFeedbackPresentation.lineOf(Optional.of(terrain), 0L);
        assertEquals(ConsoleState.WARNING, line.state());
        assertTrue(keys(line.text()).contains("voidcraft.fire.outcome.hit_world_block"));
    }

    @Test
    @DisplayName("a refusal is critical and names its reason; a cooldown carries its seconds")
    void refusals() {
        FireFeedbackPresentation.Line cooldown = FireFeedbackPresentation.lineOf(Optional.of(
                FireResult.refused(3L, FireMount.WEAPON, 2, FireRefusal.COOLDOWN, 4)), 0L);
        assertEquals(ConsoleState.CRITICAL, cooldown.state());
        assertTrue(line(cooldown).contains("voidcraft.fire.refused_cooldown"));
        FireFeedbackPresentation.Line lock = FireFeedbackPresentation.lineOf(Optional.of(
                FireResult.refused(4L, FireMount.LAUNCHER, 1, FireRefusal.LOCK_REQUIRED, 0)), 0L);
        assertTrue(line(lock).contains("voidcraft.fire.refusal.lock_required"), line(lock).toString());
    }

    @Test
    @DisplayName("a miss says which way the mount faces and how far off its axis the designated contact is")
    void missExplainsItself() {
        FireResult miss = new FireResult(5L, FireMount.WEAPON, 1, FireOutcome.MISS, Optional.empty(), 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0,
                Optional.of(ShieldRegion.PORT), 88, 90, 128);
        List<String> keys = line(FireFeedbackPresentation.lineOf(Optional.of(miss), 0L));
        assertTrue(keys.contains("voidcraft.fire.detail.miss_axis"), keys.toString());
        assertTrue(keys.contains("voidcraft.fire.face.port"), keys.toString());
        FireResult far = new FireResult(6L, FireMount.WEAPON, 1, FireOutcome.MISS, Optional.empty(), 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0,
                Optional.of(ShieldRegion.FORWARD), 1, 300, 128);
        assertTrue(line(FireFeedbackPresentation.lineOf(Optional.of(far), 0L))
                .contains("voidcraft.fire.detail.miss_range"));
    }

    @Test
    @DisplayName("a result dims after a few seconds and is gone after a minute; nothing pressed reads as idle")
    void agesOut() {
        Optional<FireResult> hit = Optional.of(shieldHit(FireTargetRelation.DESIGNATED));
        assertEquals(ConsoleState.STALE,
                FireFeedbackPresentation.lineOf(hit, FireFeedbackPresentation.FRESH_TICKS + 1).state());
        assertEquals("voidcraft.fire.idle",
                FireFeedbackPresentation.lineOf(hit, FireFeedbackPresentation.SHOWN_TICKS + 1).text().key());
        assertEquals("voidcraft.fire.idle", FireFeedbackPresentation.lineOf(Optional.empty(), 0L).text().key());
    }

    private static List<String> line(FireFeedbackPresentation.Line line) {
        return keys(line.text());
    }
}
