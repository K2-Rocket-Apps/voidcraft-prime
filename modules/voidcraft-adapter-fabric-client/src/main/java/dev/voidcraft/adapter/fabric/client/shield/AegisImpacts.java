package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.*;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/** Independent ship impulse history for a projected personal field. */
public final class AegisImpacts {
    private final ShieldImpactEffects effects = new ShieldImpactEffects();
    private static final PlasmaEvents events = new PlasmaEvents();
    private static long next;
    private final long id = ++next;
    private boolean active;

    public void clear() {
        if (active) {
            effects.clear();
            events.forget(id);
            active = false;
        }
    }

    public void strike(ShieldBubbleShape shape, ModelPoint point, ShieldHitSource source, int tick,
            AccessibilityConfig viewer, int absorbed, float fraction) {
        var direction = shape.direction(point);
        var face = ShieldRegion.FORWARD;
        for (var candidate : ShieldRegion.DEFAULT_TIE_ORDER) {
            if (candidate.outwardAxis().dot(direction) > face.outwardAxis().dot(direction)) face = candidate;
        }
        var axis = face.outwardAxis();
        var u = axis.y() == 0 ? new ModelVector(0,1,0) : new ModelVector(1,0,0);
        var r = shape.radii();
        var anchor = new ShieldSurfaceAnchor(face, point, axis, u, axis.cross(u),
                Math.abs(u.dot(r)), Math.abs(axis.cross(u).dot(r)), .54);
        boolean heavy = source != ShieldHitSource.PHASER;
        double brightness = absorbed * 12.0 * (2 - fraction);
        effects.accept(0, anchor, heavy ? ShieldImpactSeverity.HEAVY : ShieldImpactSeverity.WEAK,
                false, ShieldColour.DEFAULT, source, brightness, tick, viewer);
        active = true;
    }

    List<ShieldBubbleSpec> bubbles(int tick, float delta) {
        var frames = effects.ripples(tick, delta);
        return frames.isEmpty() ? List.of() : frames.get(0).bubbles();
    }

    /** One budget and postprocess for the visible group, nearest active hits first. */
    public static final class Batch {
        private final java.util.ArrayList<ShieldFieldRenderer.Bubble> group = new java.util.ArrayList<>();
        private final boolean plasma;
        private final double now;
        private final int tick;
        private final float delta;

        public Batch(int tick, float delta) {
            this.tick = tick;
            this.delta = delta;
            now = (tick + (double) delta) / 20;
            plasma = !GraphicsSettingsHolder.get().legacyShieldEffects() && ShieldPlasmaShaders.loaded();
            events.forgetUnseen(now);
        }

        public void add(AegisImpacts track, ShieldBubbleShape shape, Matrix4dc place) {
            if (!track.active || group.size() >= ShieldFieldRenderer.MAX_BUBBLES_PER_FRAME) return;
            var specs = track.bubbles(tick, delta);
            if (plasma) events.observe(track.id, shape, specs, now);
            if (specs.isEmpty() && (!plasma || events.live(track.id, now).isEmpty())) {
                track.clear();
                return;
            }
            group.add(new ShieldFieldRenderer.Bubble(track.id, specs, place, shape, 0, Double.NEGATIVE_INFINITY));
        }

        public void draw(WorldRenderContext ctx) {
            if (group.isEmpty()) return;
            var eye = ctx.camera().getPosition();
            var viewpoint = new Vector3d(eye.x, eye.y, eye.z);
            var right = new Vector3d(ctx.camera().getLeftVector()).negate();
            var up = new Vector3d(ctx.camera().getUpVector());
            ShieldFieldRenderer.drawBubbles(ctx, viewpoint, right, up, group, plasma, events, now);
        }
    }

    public boolean active() {
        return active;
    }
}
