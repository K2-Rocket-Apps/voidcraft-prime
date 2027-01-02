package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/** The common analytical surface. The matrix takes projector metres to world metres. */
public record ProjectorFrame(Matrix4d place, ShieldBubbleShape shape) {
    public static ProjectorFrame of(Player p, Matrix4d feet) {
        boolean flat = p.isVisuallySwimming() || p.isFallFlying();
        double half = flat ? .32 : p.isCrouching() ? .75 : .90;
        var radii = new ModelVector(.84, flat ? .68 : half + .245, flat ? 1.38 : .93);
        return new ProjectorFrame(feet.translate(0, half, 0),
                new ShieldBubbleShape(new ModelPoint(0, 0, 0), radii));
    }

    public static ProjectorFrame aboard(Player p, dev.voidcraft.model.space.ShipFrame ship, ModelPoint feet) {
        var pos = ship.toWorld(feet);
        var r = ship.rotation();
        var look = p.getLookAngle();
        var aim = ship.toModel(new dev.voidcraft.model.space.WorldVector(look.x, look.y, look.z));
        return of(p, new Matrix4d().translation(pos.x(), pos.y(), pos.z())
                .rotate(new org.joml.Quaterniond(r.x(), r.y(), r.z(), r.w())).rotateY(Math.atan2(aim.x(), aim.z())));
    }

    public ModelPoint local(Vec3 point) {
        var v = new Matrix4d(place).invert().transformPosition(new Vector3d(point.x, point.y, point.z));
        return new ModelPoint(v.x, v.y, v.z);
    }

    public double entry(Vec3 from, Vec3 to) {
        var start = local(from);
        if (shape.contains(start)) return -1;
        return shape.segmentSpan(start, local(to)).map(span -> span[0]).orElse(-1.);
    }
}
