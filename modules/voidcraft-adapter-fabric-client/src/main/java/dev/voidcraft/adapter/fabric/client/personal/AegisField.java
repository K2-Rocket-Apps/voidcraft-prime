package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.shield.AegisImpacts;
import dev.voidcraft.adapter.fabric.personal.ProjectorFrame;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** Depth-aware ray/ellipsoid intersection, one scene snapshot shared by visible fields. */
final class AegisField {
    private static ShaderInstance shader;
    private static TextureTarget scene;


    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(ctx -> ctx.register(Aegis.id("field"),
                DefaultVertexFormat.POSITION, instance -> shader = instance));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(AegisField::draw);
        ClientPlayConnectionEvents.DISCONNECT.register((handler,mc) -> mc.execute(() -> {
            Aegis.clear();
            release();
        }));
    }

    static void release() {
        if (scene != null) scene.destroyBuffers();
        scene = null;
    }

    static void draw(WorldRenderContext ctx) {
        if (shader == null || RenderPass.secondary() || ctx.matrixStack()==null) return;
        var eye = ctx.camera().getPosition();
        if (Aegis.views.isEmpty()) return;
        var fields = Aegis.views.values().stream()
                .filter(v -> v.actor.distanceToSqr(eye) < 4096 && v.sample(0).field() > 0)
                .filter(v -> ctx.frustum() == null
                        || ctx.frustum().isVisible(v.actor.getBoundingBox().inflate(1.5)))
                .sorted(java.util.Comparator.comparingDouble(v -> v.actor.distanceToSqr(eye)))
                .limit(50).toList();
        if (fields.isEmpty()) return;
        snapshot();
        Matrix4f clip = new Matrix4f(ctx.projectionMatrix()).mul(ctx.matrixStack().last().pose());
        for (int i = fields.size() - 1; i >= 0; i--) render(ctx, fields.get(i), clip);
        var batch = new AegisImpacts.Batch(Aegis.tick, ctx.tickDelta());
        for (var view : fields) {
            if (!view.impacts.active()) continue;
            var pose = view.sample(ctx.tickDelta());
            if (pose.fall() > .35f || pose.field() < .5f) view.impacts.clear();
            else {
                var frame = frame(view.actor, ctx.tickDelta());
                batch.add(view.impacts, frame.shape(), frame.place());
            }
        }
        batch.draw(ctx);
    }

    static ProjectorFrame frame(AbstractClientPlayer p, float delta) {
        var pos=p.getPosition(delta);
        var feet=new Vector3d(pos.x,pos.y,pos.z);
        var deck=CrewGravityClient.avatar(p,delta);
        var rotation=new Quaterniond();
        if (deck.isPresent()) {
            feet.set(deck.get().feet());
            rotation.set(deck.get().rotation());
        }
        var view = Aegis.views.get(p.getId());
        if (deck.isEmpty() && view != null && view.aboard != null) {
            var shape = ProjectorFrame.of(p, new Matrix4d()).shape();
            return new ProjectorFrame(new Matrix4d().translation(feet).mul(view.aboard), shape);
        }
        float yaw=deck.isPresent()?deck.get().yaw():p.getViewYRot(delta);
        return ProjectorFrame.of(p, new Matrix4d().translation(feet).rotate(rotation)
                .rotateY(Math.toRadians(-yaw)));
    }

    private static void snapshot() {
        var main = Minecraft.getInstance().getMainRenderTarget();
        int w = main.width;
        int h = main.height;
        if (scene == null || scene.width != w || scene.height != h) {
            release();
            scene = new TextureTarget(w,h,true,Minecraft.ON_OSX);
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,scene.frameBufferId);
        GL30.glBlitFramebuffer(0,0,w,h,0,0,w,h,
                GL30.GL_COLOR_BUFFER_BIT | GL30.GL_DEPTH_BUFFER_BIT,GL30.GL_NEAREST);
        main.bindWrite(false);
    }

    private static void render(WorldRenderContext ctx, Aegis view, Matrix4f clip) {
        float delta = ctx.tickDelta();
        var pose = view.sample(delta);
        var frame = frame(view.actor, delta);
        var local = frame.local(ctx.camera().getPosition());
        var camera = new Vector3d(local.x(),local.y(),local.z());
        var rotation = frame.place().getNormalizedRotation(new Quaterniond()).invert();
        var radii = frame.shape().radii();
        // Project all eight corners of a conservative cube around the ellipsoid. Near-plane
        // crossings (including the wearer's eye) need the entire viewport.
        var p = new org.joml.Vector4f();
        var eye = ctx.camera().getPosition();
        float x = (float) (frame.place().m30() - eye.x);
        float y = (float) (frame.place().m31() - eye.y);
        float z = (float) (frame.place().m32() - eye.z);
        float left = 1, bottom = 1, right = -1, top = -1;
        for (int i = 0; i < 8; i++) {
            p.set(x + ((i & 1) == 0 ? -1.5f : 1.5f), y + ((i & 2) == 0 ? -1.5f : 1.5f),
                    z + ((i & 4) == 0 ? -1.5f : 1.5f), 1).mul(clip);
            if (p.w <= .01f) {
                left = bottom = -1;
                right = top = 1;
                break;
            }
            left = Math.min(left, p.x / p.w);
            right = Math.max(right, p.x / p.w);
            bottom = Math.min(bottom, p.y / p.w);
            top = Math.max(top, p.y / p.w);
        }
        if (left >= right || bottom >= top) return;
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        try {
            shader.setSampler("Scene",scene.getColorTextureId());
            shader.setSampler("Depth",scene.getDepthTextureId());
            RenderSystem.setShader(() -> shader);
            shader.apply();
            int program=shader.getId();
            var inv=new Matrix4f().rotation(new org.joml.Quaternionf(rotation))
                    .mul(new Matrix4f(clip).invert());
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program,"Inverse"),false,inv.get(new float[16]));
            GL20.glUniform4f(GL20.glGetUniformLocation(program,"Eye"),(float)camera.x,
                    (float)camera.y,(float)camera.z,0);
            GL20.glUniform3f(GL20.glGetUniformLocation(program,"Radii"),(float)radii.x(),
                    (float)radii.y(),(float)radii.z());
            GL20.glUniform4f(GL20.glGetUniformLocation(program,"Phase"),Aegis.tick+delta,
                    pose.field(),pose.stress(),pose.fall());
            var prefs=AccessibilityHolder.get();
            GL20.glUniform2f(GL20.glGetUniformLocation(program,"Comfort"),prefs.flashReduced()?.34f:1,
                    prefs.motionReduced()?0:1);
            var tess=Tesselator.getInstance();
            var out=tess.getBuilder();
            out.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
            out.vertex(left,bottom,0).endVertex();
            out.vertex(right,bottom,0).endVertex();
            out.vertex(right,top,0).endVertex();
            out.vertex(left,top,0).endVertex();
            tess.end();
        } finally {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }
}
