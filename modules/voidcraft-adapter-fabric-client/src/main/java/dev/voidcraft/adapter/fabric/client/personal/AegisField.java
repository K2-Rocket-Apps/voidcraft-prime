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

/** Depth-aware ray/ellipsoid intersection, one colour/depth resolve only while the preview is lit. */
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
        Aegis.views.values().stream().filter(v -> v.actor.distanceToSqr(eye) < 4096 && v.sample(0).field()>0)
                .filter(v -> ctx.frustum() == null
                        || ctx.frustum().isVisible(v.actor.getBoundingBox().inflate(1.5)))
                .sorted(java.util.Comparator.comparingDouble(v -> v.actor.distanceToSqr(eye)))
                .limit(8).forEach(v -> render(ctx, v));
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

    private static void render(WorldRenderContext ctx, Aegis view) {
        float delta = ctx.tickDelta();
        var pose = view.sample(delta);
        var frame = frame(view.actor, delta);
        var local = frame.local(ctx.camera().getPosition());
        var camera = new Vector3d(local.x(),local.y(),local.z());
        var rotation = frame.place().getNormalizedRotation(new Quaterniond()).invert();
        var radii = frame.shape().radii();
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
                    .mul(new Matrix4f(ctx.projectionMatrix()).mul(ctx.matrixStack().last().pose()).invert());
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
            out.vertex(-1,-1,0).endVertex();
            out.vertex(1,-1,0).endVertex();
            out.vertex(1,1,0).endVertex();
            out.vertex(-1,1,0).endVertex();
            tess.end();
        } finally {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
        if (pose.fall()>.35f || pose.field()<.5f) view.impacts.clear();
        else view.impacts.draw(ctx,frame.shape(),frame.place(),Aegis.tick);
    }
}
