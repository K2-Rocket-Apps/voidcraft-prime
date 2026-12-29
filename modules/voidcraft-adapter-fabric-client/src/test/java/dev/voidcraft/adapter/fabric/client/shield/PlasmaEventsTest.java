package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlasmaEventsTest {

    private static final long SHIP = 7L;
    private static final ShieldBubbleShape SHAPE = ShieldBubbleShape.around(ShieldFieldGeometry.standard());
    private static final float CLOSE = 1.0e-4f;
    private static final double FRAME = 1.0 / 60;

    private final PlasmaEvents events = new PlasmaEvents();

    private static ShieldBubbleSpec spec(ShieldBubbleSpec.Kind kind, ModelPoint at, double intensity) {
        boolean whole = kind == ShieldBubbleSpec.Kind.COLLAPSE || kind == ShieldBubbleSpec.Kind.RECOVERY;
        return new ShieldBubbleSpec(kind, ShieldRegion.PORT, at, 0.1, whole ? 1.0 : 0.27, intensity, 0, 0,
                0xFFFF8040, 0xFF4080FF);
    }

    private static ShieldBubbleSpec hit(double intensity) {
        return spec(ShieldBubbleSpec.Kind.IMPACT, SHAPE.surface(1, 0, 0), intensity);
    }

    private static ShieldBubbleSpec weapon(ShieldHitSource source, double energy) {
        return new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.PORT, SHAPE.surface(1, 0, 0), 0.1, 0.27,
                0.8, 0, 0, 0xFFFF8040, 0xFF4080FF, source, energy);
    }

    /** The store's own hit: bright when it lands, gone 1.3 seconds later. */
    private void shot(double landed, double from, double to) {
        for (double now = from; now < to; now += FRAME) {
            double left = 1.0 - (now - landed) / 1.3;
            events.observe(SHIP, SHAPE, left > 0 ? List.of(hit(0.8 * left)) : List.of(), now);
        }
    }

    @Test
    @DisplayName("a hit's matrix holds its place, its age, its reach in metres, its power and its colours")
    void packsAHit() {
        events.observe(SHIP, SHAPE, List.of(hit(0.8)), 10.0);
        Matrix4f packed = events.live(SHIP, 10.5).get(0);

        assertEquals(1.0f, packed.m00(), CLOSE);
        assertEquals(0.0f, packed.m01(), CLOSE);
        assertEquals(0.0f, packed.m02(), CLOSE);
        assertEquals(0.0f, packed.m03(), "a hit is kind 0");
        assertEquals(0.5f, packed.m10(), CLOSE);
        assertEquals((float) (0.27 * 1.3 * PlasmaEvents.girth(SHAPE)), packed.m11(), 1.0e-2f);
        assertEquals(0.8f, packed.m12(), CLOSE);
        assertEquals(0.0f, packed.m13(), "one shot holds nothing open");
        assertEquals(1.0f, packed.m20(), CLOSE);
        assertEquals(128 / 255.0f, packed.m21(), CLOSE);
        assertEquals(64 / 255.0f, packed.m22(), CLOSE);
        assertEquals(64 / 255.0f, packed.m30(), CLOSE);
        assertEquals(128 / 255.0f, packed.m31(), CLOSE);
        assertEquals(1.0f, packed.m32(), CLOSE);
        assertEquals(1.0f, packed.m33(), CLOSE);
    }

    @Test
    @DisplayName("a hit outlives the store's, goes out softly, and then nothing is held")
    void runsToItsEnd() {
        shot(0, 0, 2.0);
        assertEquals(1, events.live(SHIP, 2.0).size(), "the store let it go at 1.3 s");
        shot(0, 2.0, 2.4);
        assertTrue(events.live(SHIP, 2.4).get(0).m33() < 0.4f, "it is going out");
        shot(0, 2.4, 2.8);
        assertTrue(events.live(SHIP, 2.8).isEmpty());
        assertTrue(events.ships().isEmpty());
    }

    @Test
    @DisplayName("a second shot after a rest begins a hit of its own and does not cut the first one off")
    void secondShotIsItsOwn() {
        shot(0, 0, 1.0);
        shot(1.0, 1.0, 1.1);
        List<Matrix4f> live = events.live(SHIP, 1.1);
        assertEquals(2, live.size());
        assertEquals(1.1f, live.get(0).m10(), 0.02f);
        assertEquals(0.1f, live.get(1).m10(), 0.03f);
        assertNotEquals(live.get(0).m23(), live.get(1).m23(), "each has its own pattern");
    }

    @Test
    @DisplayName("a beam is one wound held open, which closes when it stops")
    void beamHoldsOneWound() {
        double now = 0;
        for (int pulse = 0; pulse < 8; pulse++) {
            shot(now, now, now + 0.25);
            now += 0.25;
        }
        assertEquals(1, events.live(SHIP, now).size());
        assertTrue(events.live(SHIP, now).get(0).m13() > 0.8f, "held");
        shot(now - 0.25, now, now + 2.0);
        assertTrue(events.live(SHIP, now + 2.0).get(0).m13() < 0.05f, "let go");
    }

    @Test
    @DisplayName("a beam walking along the hull takes its wound with it; a shot far off is another hit")
    void nearIsTheSameSpot() {
        events.observe(SHIP, SHAPE, List.of(hit(0.8)), 0);
        events.observe(SHIP, SHAPE,
                List.of(spec(ShieldBubbleSpec.Kind.IMPACT, SHAPE.surface(1, 0.05, 0), 0.8)), 0.1);
        assertEquals(1, events.live(SHIP, 0.1).size());
        assertTrue(events.live(SHIP, 0.1).get(0).m01() > 0.03f, "it moved");
        events.observe(SHIP, SHAPE,
                List.of(spec(ShieldBubbleSpec.Kind.IMPACT, SHAPE.surface(0.2, 0, 1), 0.8)), 0.2);
        assertEquals(2, events.live(SHIP, 0.2).size());
    }

    @Test
    @DisplayName("a fall flickers in the store and is still one fall, shown once")
    void fallsOnce() {
        for (int frame = 0; frame < 180; frame++) {
            events.observe(SHIP, SHAPE, frame / 6 % 2 == 0
                    ? List.of(spec(ShieldBubbleSpec.Kind.COLLAPSE, SHAPE.surface(1, 0, 0), 0.5)) : List.of(),
                    frame * FRAME);
        }
        List<Matrix4f> live = events.live(SHIP, 3.0);
        assertEquals(1, live.size());
        assertEquals(1.0f, live.get(0).m03());
        assertEquals(3.0f, live.get(0).m10(), CLOSE);
        assertEquals((float) PlasmaEvents.girth(SHAPE), live.get(0).m11(), 1.0e-3f,
                "a fall reaches half way round, so the hull is lit by it");
        assertTrue(live.get(0).m11() > 0.0f, "shield_light divides by a fall's reach");
        events.observe(SHIP, SHAPE, List.of(), 3.9);
        assertTrue(events.live(SHIP, 3.9).isEmpty());
    }

    @Test
    @DisplayName("a recovery, too, reaches half way round")
    void recoveryHasAReach() {
        events.observe(SHIP, SHAPE, List.of(spec(ShieldBubbleSpec.Kind.RECOVERY, SHAPE.surface(1, 0, 0), 0.5)), 0);
        Matrix4f live = events.live(SHIP, 0.5).get(0);
        assertEquals(2.0f, live.m03());
        assertEquals((float) PlasmaEvents.girth(SHAPE), live.m11(), 1.0e-3f);
    }

    @Test
    @DisplayName("a ship forgotten has nothing left to show, and no other ship loses anything")
    void forgetsOneShip() {
        events.observe(SHIP, SHAPE, List.of(hit(0.8)), 0);
        events.observe(SHIP + 1, SHAPE, List.of(hit(0.8)), 0);
        events.forget(SHIP);
        assertTrue(events.live(SHIP, 0.1).isEmpty());
        assertEquals(Set.of(SHIP + 1), events.ships());
        events.forget(SHIP);
        assertEquals(Set.of(SHIP + 1), events.ships(), "forgetting her twice is harmless");
    }

    @Test
    @DisplayName("past the shader's limit the faintest hits go, and never the shield's own fall")
    void dropsTheFaintest() {
        List<ShieldBubbleSpec> specs = new ArrayList<>();
        specs.add(spec(ShieldBubbleSpec.Kind.COLLAPSE, SHAPE.surface(1, 0, 0), 0.05));
        for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10;
            specs.add(spec(ShieldBubbleSpec.Kind.IMPACT, SHAPE.surface(0.1, Math.cos(a), Math.sin(a)),
                    0.1 + 0.04 * i));
        }
        events.observe(SHIP, SHAPE, specs, 0);
        List<Matrix4f> live = events.live(SHIP, 0);
        assertTrue(live.size() <= PlasmaEvents.MOST);
        assertTrue(live.stream().anyMatch(each -> each.m03() == 1.0f), "the fall is kept");
        assertTrue(live.stream().anyMatch(each -> each.m12() > 0.85f), "the brightest hit is kept");
    }

    @Test
    @DisplayName("strain lasts exactly as long as the store shows it, and no light begins nothing")
    void strainIsNotRemembered() {
        events.observe(SHIP, SHAPE, List.of(spec(ShieldBubbleSpec.Kind.STRAIN, SHAPE.surface(1, 0, 0), 0.3)), 0);
        assertEquals(3.0f, events.live(SHIP, 0).get(0).m03());
        events.observe(SHIP, SHAPE, List.of(hit(0.0)), 0.1);
        assertTrue(events.live(SHIP, 0.1).isEmpty());
        assertTrue(events.ships().isEmpty());
    }

    @Test
    @DisplayName("each weapon is told to the shader with its own colour, and no pattern can pass for another weapon")
    void tellsTheWeapon() {
        Set<List<Float>> colours = new HashSet<>();
        for (ShieldHitSource source : ShieldHitSource.values()) {
            for (int i = 0; i < 100; i++) {
                events.clear();
                events.observe(SHIP, SHAPE, List.of(weapon(source, 0.5)), i);
                assertEquals(source.wireId(), (int) events.live(SHIP, i).get(0).m23(), source.name());
            }
            Matrix4f packed = events.live(SHIP, 99).get(0);
            colours.add(List.of(packed.m20(), packed.m21(), packed.m22()));
        }
        assertEquals(ShieldHitSource.values().length, colours.size());
    }

    @Test
    @DisplayName("the harder a weapon hits the deeper and the wider it shows")
    void energyDecides() {
        events.observe(1, SHAPE, List.of(weapon(ShieldHitSource.BEAM, 0.1)), 0);
        events.observe(2, SHAPE, List.of(weapon(ShieldHitSource.BEAM, 0.9)), 0);
        Matrix4f soft = events.live(1, 0).get(0);
        Matrix4f hard = events.live(2, 0).get(0);
        assertTrue(hard.m12() > 2 * soft.m12(), "power");
        assertTrue(hard.m11() > 1.5 * soft.m11(), "reach");
    }

    @Test
    @DisplayName("two weapons on one spot are two hits, and neither takes the other's look")
    void weaponsStayApart() {
        events.observe(SHIP, SHAPE, List.of(weapon(ShieldHitSource.BEAM, 0.3)), 0);
        events.observe(SHIP, SHAPE, List.of(weapon(ShieldHitSource.TORPEDO, 0.8)), 0.2);
        List<Matrix4f> live = events.live(SHIP, 0.2);
        assertEquals(2, live.size());
        assertEquals(ShieldHitSource.BEAM.wireId(), (int) live.get(0).m23());
        assertEquals(ShieldHitSource.TORPEDO.wireId(), (int) live.get(1).m23());
    }

    @Test
    @DisplayName("a Nullstar is seen for as long after it bursts as any other hit after it lands")
    void nullstarHasItsTime() {
        events.observe(SHIP, SHAPE, List.of(weapon(ShieldHitSource.NULLSTAR, 1.0)), 0);
        assertEquals(1, events.live(SHIP, PlasmaEvents.HIT_SECONDS + 0.5).size());
        assertTrue(events.live(SHIP, PlasmaEvents.HIT_SECONDS + PlasmaEvents.DRAWN_SECONDS + 0.01).isEmpty());
    }

    @Test
    @DisplayName("a ship out of sight is forgotten")
    void forgetsTheUnseen() {
        events.observe(SHIP, SHAPE, List.of(hit(0.8)), 0);
        events.forgetUnseen(1.0);
        assertEquals(1, events.ships().size());
        events.forgetUnseen(5.0);
        assertTrue(events.ships().isEmpty());
    }
}
