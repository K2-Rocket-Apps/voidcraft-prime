package dev.voidcraft.model.personal;

import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProjectorTest {
    private final Projector.Rules rules = Projector.DEFAULT;

    private Projector.State live(int field) {
        return new Projector.State(300000, field * 1000, 0, false, 0, 0, 0, 0, false)
                .activate(rules).advance(36, rules);
    }

    @Test void serverLimitsRejectStackingAndMismatchedCoverage() {
        assertEquals(1, new Projector.FieldLimits(360, 1).maxConcurrent());
        assertEquals(0, new Projector.FieldLimits(360, 0).maxConcurrent());
        assertThrows(IllegalArgumentException.class, () -> new Projector.FieldLimits(180, 1));
        assertThrows(IllegalArgumentException.class, () -> new Projector.FieldLimits(361, 1));
        assertThrows(IllegalArgumentException.class, () -> new Projector.FieldLimits(360, 2));
        assertThrows(IllegalArgumentException.class, () -> new Projector.FieldLimits(360, -1));
    }

    @Test void physicalPrecedenceAndInside() {
        var shell = new ShieldBubbleShape(new ModelPoint(0,0,0),new ModelVector(.84,1.145,.93));
        var start = new ModelPoint(.7,0,3);
        double entry = shell.segmentSpan(start,new ModelPoint(.7,0,-3)).orElseThrow()[0];
        assertTrue(entry > 0 && entry < .5);
        assertTrue(shell.segmentSpan(new ModelPoint(1,0,3),new ModelPoint(1,0,-3)).isEmpty());
        assertEquals(0, shell.segmentSpan(shell.centre(), start).orElseThrow()[0]);
        var field = new BodyInterception.Body(1,entry,16);
        var body = new BodyInterception.Body(2,.6,34);
        assertEquals(22,BodyInterception.distribute(22,List.of(body,field),entry).remaining());
        var shot = BodyInterception.distribute(22,List.of(body,field),1);
        assertEquals(16,shot.shares().get(0).absorbed());
        assertEquals(6,shot.shares().get(1).absorbed());
        assertEquals(0,shot.remaining());
    }

    @Test void collapseAndRestart() {
        var after = live(16).absorb(16,rules);
        assertEquals(Projector.Phase.COLLAPSED,after.phase(rules));
        assertEquals(0,after.available());
        assertFalse(after.off().advance(155,rules).activate(rules).enabled());
        assertTrue(after.off().advance(156,rules).activate(rules).enabled());
        assertThrows(IllegalArgumentException.class,()->after.absorb(1,rules));
    }

    @Test void paidRegeneration() {
        var s = live(60);
        assertEquals(294950,s.charge());
        s = s.absorb(10,rules);
        for (int t=37;t<96;t++) s=s.advance(t,rules);
        assertEquals(50000,s.field());
        int before = s.field()+s.charge();
        for (int t=96;t<116;t++) s=s.advance(t,rules);
        assertEquals(55000,s.field());
        assertEquals(before-1000,s.field()+s.charge());
        assertEquals(s,s.advance(115,rules));
        assertEquals(Projector.Phase.DEPLETED,s.withCharge(50).advance(116,rules).phase(rules));
    }

    @Test void coolingIsNotReactivation() {
        var hot = live(60).absorb(50,rules);
        assertTrue(hot.tripped());
        assertEquals(0,hot.available());
        assertTrue(hot.advance(95,rules).tripped());
        assertFalse(hot.advance(96,rules).tripped());
        assertFalse(hot.off().advance(1000,rules).enabled());
    }

    @Test void everySettingConserves() {
        for (var family:PersonalWeaponFamily.values()) {
            var tuning = PersonalWeaponTuning.forFamily(family);
            for (var mode:PersonalFireSetting.values()) {
                tuning.shot(mode).ifPresent(profile -> {
                    for (int i=1;i<=60;i++) {
                        var state=live(i);
                        int input=profile.energyEu();
                        int paid=Math.min(input,state.available());
                        var result=state.absorb(paid,rules);
                        assertEquals(input*1000,state.field()-result.field()+(input-paid)*1000);
                    }
                });
            }
        }
    }

    @Test void overlappingContactsAreIndependentOfTheWearerAndQueryOrder() {
        var point = new dev.voidcraft.model.space.WorldPoint(0, 1, 2);
        var first = new BodyInterception.Body(3, .12, 6, java.util.Optional.of(
                new BodyInterception.Contact(new java.util.UUID(0, 1), point)));
        var next = new BodyInterception.Body(4, .20, 10, java.util.Optional.of(
                new BodyInterception.Contact(new java.util.UUID(0, 2), point)));
        var wearer = new BodyInterception.Body(3, .55, 34);
        assertNotEquals(first.reservation(), wearer.reservation());
        var scene = List.of(wearer, next, first);
        var result = BodyInterception.distribute(22, scene, .6);
        assertEquals(List.of(6, 10, 6), result.shares().stream().map(BodyInterception.Share::absorbed).toList());
        assertEquals(6, BodyInterception.distribute(22, scene, .55).remaining());
        assertEquals(16, BodyInterception.distribute(22, scene, .20).remaining());
        assertEquals(22, BodyInterception.distribute(22, scene, .12).remaining());
        var rejected = BodyInterception.distribute(22, scene, .6, share -> share.body() != first);
        assertEquals(List.of(10, 12), rejected.shares().stream().map(BodyInterception.Share::absorbed).toList());
    }

    @Test void simultaneousHitsAndFractionalCollapse() {
        var state = live(16);
        for (int i = 0; i < 4; i++) state = state.absorb(4, rules);
        assertEquals(250, state.field());
        assertEquals(Projector.Phase.COLLAPSED, state.phase(rules));
        var after = state.off().advance(155, rules);
        assertFalse(after.activate(rules).enabled());
        assertThrows(IllegalArgumentException.class, () -> after.absorb(1, rules));
        assertEquals(250, after.advance(156, rules).activate(rules).field());
    }

    @Test void invalidBalance() {
        assertThrows(IllegalArgumentException.class,()->new Projector.Rules(60,300,5,0,60,120,5,100,40,1,2));
        assertThrows(IllegalArgumentException.class,()->new Projector.Rules(60,300,5,1,60,120,5,40,40,1,2));
    }
}
