package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import dev.voidcraft.adapter.fabric.personal.AegisServer;
import dev.voidcraft.adapter.fabric.personal.ProjectorItem;
import dev.voidcraft.adapter.fabric.client.shield.AegisImpacts;
import dev.voidcraft.model.personal.Projector.Phase;
import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/** One animation track per disclosed wearer. Only a received snapshot can raise a field. */
final class Aegis {
    static final Map<Integer,Aegis> views = new HashMap<>();
    private static KeyMapping toggle;
    private static long sequence;
    private static final String[] PARTS = {"chassis", "rotor", "lens", "jaw0", "jaw1", "jaw2"};
    final ArrayDeque<Hit> hits = new ArrayDeque<>();
    final AegisImpacts impacts = new AegisImpacts();
    final AbstractClientPlayer actor;
    record Hit(int tick, boolean heavy) {}
    record Pose(float raise, float open, float power, float field, float stress, float fall, float recoil) {}
    static int tick;
    int start, equip, lastHum, seen, lock, bearingAt;
    String stage = "equip";
    float sprint, prevSprint, lag, spin, spinRate, integrity;
    String readout = "", direction = "";
    Phase phase = Phase.OFF;
    java.util.UUID nonce;
    private dev.voidcraft.adapter.fabric.personal.ProjectorFrame contactFrame;
    private boolean terminal;

    // Only finish the already disclosed flash on a dying actor. Never track the
    // dropped stack, a hidden player or the position of a respawned player.
    boolean finishingCollapse() {
        return contactFrame != null && stage.equals("collapse") && tick - start < 20
                && (terminal || actor.isDeadOrDying());
    }

    dev.voidcraft.adapter.fabric.personal.ProjectorFrame fieldFrame(float delta) {
        return finishingCollapse() ? contactFrame : AegisField.frame(actor, delta);
    }
    org.joml.Matrix4d aboard;
    static volatile PhaserMesh[] rig;
    static RenderType atlas;
    SimpleSoundInstance loop;

    private Aegis(AbstractClientPlayer player) {
        actor = player;
        seen = equip = tick;
    }

    static ResourceLocation id(String name) {
        return new ResourceLocation("aegis", name);
    }

    static void register() {
        atlas = PhaserMeshRenderer.PhaserRenderTypes.mesh(id("aegis.png"));
        PreparableModelLoadingPlugin.register((resources, executor) -> CompletableFuture.supplyAsync(() -> {
            PhaserMesh[] parts = new PhaserMesh[PARTS.length];
            for (int i = 0; i < parts.length; i++) {
                try (var in = resources.open(id(PARTS[i] + ".vmesh"))) {
                    parts[i] = PhaserMesh.read(in.readAllBytes());
                } catch (IOException e) {
                    throw new IllegalStateException("PS-01 mesh " + PARTS[i], e);
                }
            }
            return parts;
        }, executor), (parts, plugin) -> rig = parts);
        toggle = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.aegis",
                GLFW.GLFW_KEY_KP_5, "key.categories.gameplay"));
        ClientPlayNetworking.registerGlobalReceiver(AegisServer.STATE, (client, handler, data, response) -> {
            int id = data.readInt();
            var uuid = data.readUUID();
            if (data.readableBytes() <= 1) {
                boolean terminal = data.isReadable() && data.readBoolean();
                client.execute(() -> {
                    var old = views.get(id);
                    if (old != null && old.actor.getUUID().equals(uuid)) {
                        old.terminal = terminal;
                        old.nonce = null;
                        old.readout = "";
                        if (!terminal || !old.finishingCollapse()) {
                            old.dispose();
                            views.remove(id);
                        }
                    }
                });
                return;
            }
            var state = Phase.values()[data.readUnsignedByte()];
            boolean enabled = data.readBoolean();
            int eu = data.readInt();
            boolean heavy = data.readBoolean();
            float x = data.readFloat(), y = data.readFloat(), z = data.readFloat();
            float fraction = data.readFloat();
            int ready = data.readInt(), remaining = data.readInt();
            String info = "";
            org.joml.Matrix4d matrix = null;
            if (data.readBoolean()) {
                var q = new org.joml.Quaterniond(data.readFloat(),data.readFloat(),data.readFloat(),data.readFloat());
                matrix = new org.joml.Matrix4d().translation(data.readFloat(),data.readFloat(),data.readFloat())
                        .rotate(q.normalize());
            }
            var aboard = matrix;
            var token = data.readableBytes() == 40 ? data.readUUID() : null;
            if (token != null) {
                int field = data.readInt(), battery = data.readInt(), heat = data.readInt();
                int max = data.readInt(), cell = data.readInt(), trip = data.readInt();
                info = field/1000 + "/" + max + " EU    CELL " + battery/1000 + "/" + cell
                        + "    HEAT " + heat + "/" + trip + (battery < cell*100 ? "    LOW POWER" : "");
            }
            String display = info;
            client.execute(() -> {
                if (client.level == null || !(client.level.getEntity(id) instanceof AbstractClientPlayer p)
                        || !p.getUUID().equals(uuid)) return;
                var v = view(p);
                v.terminal = false;
                v.seen = tick;
                v.aboard = aboard;
                v.nonce = token;
                v.lock = remaining;
                v.integrity = fraction;
                v.readout = display;
                v.sync(state, enabled, ready);
                if (eu > 0) v.hit(eu, heavy, x, y, z);
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(Aegis::update);
        HudRenderCallback.EVENT.register((gui, delta) -> {
            var mc = Minecraft.getInstance();
            if (mc.options.hideGui || mc.player == null) return;
            var v = views.get(mc.player.getId());
            if (v == null || v.readout.isEmpty()) return;
            // Leave the weapon panel and hotbar clear, including a pistol in the other hand.
            int bottom = gui.guiHeight() - 96;
            int color = v.phase == Phase.CRITICAL || v.phase == Phase.OVERHEATED ? 0xffff8833 : 0xff6de6ff;
            String label = switch (v.phase) {
                case COLLAPSED -> "FIELD COLLAPSED";
                case OVERHEATED -> "THERMAL OVERLOAD";
                case DEPLETED -> "INSUFFICIENT POWER";
                case RECHARGING -> "SHIELD REGENERATING";
                default -> "SHIELD " + v.phase.name();
            };
            if (v.lock > 0) label += "  " + (v.lock+19)/20 + "s";
            if (tick-v.bearingAt < 22) label += v.direction;
            gui.drawString(mc.font,label,8,bottom-13,color);
            gui.fill(8,bottom-3,158,bottom,0xaa152433);
            gui.fill(8,bottom-3,8+(int)(150*v.integrity),bottom,color);
            gui.drawString(mc.font,v.readout,8,bottom+3,0xffeeeeee);
        });
        AegisField.register();
    }

    static boolean paired(net.minecraft.world.entity.LivingEntity player) {
        return ProjectorItem.compatible(player.getMainHandItem(), player.getOffhandItem());
    }

    static boolean matches(LivingEntity p, ItemStack stack) {
        return p instanceof AbstractClientPlayer && stack.getItem() instanceof ProjectorItem
                && ProjectorItem.compatible(p.getMainHandItem(), p.getOffhandItem());
    }

    static Aegis view(AbstractClientPlayer p) {
        var v = views.get(p.getId());
        if (v == null || v.actor != p) {
            if (v != null) v.dispose();
            v = new Aegis(p);
            views.put(p.getId(),v);
        }
        return v;
    }

    static void clear() {
        views.values().forEach(Aegis::dispose);
        views.clear();
    }

    void sync(Phase state, boolean enabled, int ready) {
        boolean fresh = stage.equals("equip");
        phase = state;
        String next = switch (state) {
            case COLLAPSED, OVERHEATED -> "collapse";
            case DEPLETED, OFF -> stage.equals("equip") ? "equip" : "off";
            case CRITICAL -> "critical";
            default -> enabled ? "on" : "off";
        };
        if (enabled && state == Phase.COLLAPSED && lock <= 36 && lock > 0) {
            if (!stage.equals("recover")) {
                stage = "recover";
                start = tick - 36 + lock;
                play("deploy",.74f);
            }
            return;
        }
        if (next.equals(stage)) return;
        if (next.equals("on") && stage.equals("collapse")) next = "recover";
        if (next.equals("on") && stage.equals("recover")) return;
        if (next.equals("on") && stage.equals("critical")) ready = 0;
        stage = next;
        start = tick;
        if (next.equals("on")) start -= 36 - ready;
        if (next.equals("collapse") || next.equals("off")) {
            silence();
            if (!fresh) play(next,.81f);
            else start = tick - 40;
        } else if (next.equals("critical")) play(next,.7f);
        else if (ready > 0 || next.equals("recover")) play("deploy",.74f);
    }

    void hit(int eu, boolean heavy, float x, float y, float z) {
        if (hits.size() == 5) hits.removeFirst();
        hits.addLast(new Hit(tick,heavy));
        var contact = AegisField.frame(actor,1);
        contactFrame = stage.equals("collapse") ? contact : null;
        var shell = contact.shape();
        impacts.strike(shell,shell.surface(x,y,z),heavy ? ShieldHitSource.BEAM : ShieldHitSource.PHASER,
                tick,AccessibilityHolder.get(),eu,integrity);
        bearingAt = tick;
        direction = "    " + (Math.abs(y) > .75 ? (y > 0 ? "ABOVE" : "BELOW")
                : Math.abs(x)>Math.abs(z) ? (x > 0 ? "LEFT" : "RIGHT") : z > 0 ? "FRONT" : "REAR");
        play(heavy?"heavy":"light",heavy?.87f:.61f);
    }

    SimpleSoundInstance play(String cue, float gain) {
        var mc = Minecraft.getInstance();
        if (actor != mc.player && mc.player != null) gain /= 1 + actor.distanceTo(mc.player)*.3f;
        var s = SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(id(cue)),1,
                gain * (float) AccessibilityHolder.get().volumeScale());
        Minecraft.getInstance().getSoundManager().play(s);
        return s;
    }

    void dispose() {
        impacts.clear();
        silence();
    }

    void silence() {
        if (loop != null) Minecraft.getInstance().getSoundManager().stop(loop);
        loop = null;
    }

    static void update(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        tick++;
        while (toggle.consumeClick()) {
            if (!ClientPlayNetworking.canSend(AegisServer.ACTION)) continue;
            var buf = PacketByteBufs.create();
            var active = views.get(mc.player.getId());
            if (active == null || active.nonce == null) continue;
            buf.writeUUID(active.nonce);
            buf.writeLong(++sequence);
            ClientPlayNetworking.send(AegisServer.ACTION,buf);
        }
        views.values().removeIf(v -> {
            var p = v.actor;
            if (p.level() != mc.level || (p != mc.player && p.isInvisibleTo(mc.player))
                    || (v.terminal || p.isRemoved()) && !v.finishingCollapse()
                    || tick - v.seen > 36
                    || !v.finishingCollapse() && !(matches(p,p.getMainHandItem()) || matches(p,p.getOffhandItem()))) {
                v.dispose();
                return true;
            }
            v.animate();
            return false;
        });
    }

    void animate() {
        var p = actor;
        while (!hits.isEmpty() && tick - hits.peek().tick > 25) hits.removeFirst();
        prevSprint = sprint;
        sprint += ((p.isSprinting() ? 1 : 0) - sprint)*.31f;
        lag += (net.minecraft.util.Mth.clamp(p.getYRot()-p.yRotO,-12,12)-lag)*.34f;
        if ((stage.equals("on") || stage.equals("recover")) && tick-start == 9) play("charge",.73f);
        spinRate = sample(0).open() * (3.5f + sample(0).stress()*6);
        spin = (spin+spinRate)%360;
        if (sample(0).field > .8f && !stage.equals("collapse") && !stage.equals("off")) {
            if (loop == null || tick-lastHum >= 83) {
                loop = play("hum",.26f);
                lastHum = tick;
            }
        } else silence();
    }

    static float ease(float t) {
        t = Math.max(0,Math.min(1,t));
        return t*t*(3-2*t);
    }

    Pose sample(float partial) {
        float t = tick - start + partial;
        float r = 1, o = 1, p = 1, f = 1, c = 0, k = 0, kick = 0;
        switch (stage) {
            case "equip" -> r=o=p=f=0;
            case "on","recover" -> {
                r=ease(t/9);
                o=ease((t-5)/9);
                p=ease((t-10)/14);
                f=ease((t-20)/16);
            }
            case "critical" -> c=.48f+.52f*ease(t/30);
            case "collapse" -> {
                k=ease(t/20);
                f=1-ease((t-9)/12);
                c=1;
                p=1-ease(t/14);
                o=1-ease((t-12)/10);
                r=1-ease((t-15)/12);
            }
            case "off" -> {
                f=1-ease(t/17);
                p=1-ease((t-7)/11);
                o=1-ease((t-12)/11);
                r=1-ease((t-18)/10);
            }
            default -> { }
        }
        for (var h:hits) {
            float age=tick-h.tick+partial;
            kick += (float)(Math.sin(age*.76)*Math.exp(-age*.31))*(h.heavy ? 1 : .4f);
        }
        return new Pose(r,o,p,f,c,k,kick);
    }

    static void pose(HumanoidModel<?> model, LivingEntity player, float age) {
        if (!(player instanceof AbstractClientPlayer) || !(matches(player,player.getMainHandItem())
                || matches(player,player.getOffhandItem()))) return;
        view((AbstractClientPlayer) player).renderPose(model, player, age);
    }

    void renderPose(HumanoidModel<?> model, LivingEntity player, float age) {
        for (var side:HumanoidArm.values()) {
            if (!matches(player,side==player.getMainArm()?player.getMainHandItem():player.getOffhandItem())) continue;
            var arm=side==HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
            var pose=sample(age-(float)Math.floor(age));
            float up=pose.raise;
            arm.xRot = -.63f-up*.87f+sprint*.32f+arm.xRot*.18f+pose.recoil*.21f
                    +.027f*(float)Math.sin(age*.16f)+model.head.xRot*.35f;
            arm.yRot = (side==HumanoidArm.RIGHT ? -.17f : .17f)+model.head.yRot*.46f;
        }
    }

    static void third(HumanoidModel<?> model, LivingEntity player, HumanoidArm arm, PoseStack poses,
            MultiBufferSource buffers, int light) {
        view((AbstractClientPlayer) player).renderThird(model, player, arm, poses, buffers, light);
    }

    void renderThird(HumanoidModel<?> model, LivingEntity player, HumanoidArm arm, PoseStack poses,
            MultiBufferSource buffers, int light) {
        var a=arm==HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        poses.pushPose();
        a.translateAndRotate(poses);
        poses.translate(0,.54,-.05);
        poses.mulPose(Axis.XP.rotation(-a.xRot));
        poses.mulPose(Axis.ZP.rotationDegrees(180));
        poses.mulPose(Axis.YP.rotationDegrees(180));
        poses.scale(1.92f,1.92f,1.92f);
        poses.translate(0,.118,0);
        draw(poses,buffers,false,light,Minecraft.getInstance().getFrameTime());
        poses.popPose();
    }

    static void first(AbstractClientPlayer player, InteractionHand hand, float partial, PoseStack poses,
            MultiBufferSource buffers, int light) {
        view(player).renderFirst(player, hand, partial, poses, buffers, light);
    }

    void renderFirst(AbstractClientPlayer player, InteractionHand hand, float partial, PoseStack poses,
            MultiBufferSource buffers, int light) {
        boolean right=(hand==InteractionHand.MAIN_HAND)==(player.getMainArm()==HumanoidArm.RIGHT);
        int side=right?1:-1;
        float time=tick+partial;
        var pose=sample(partial);
        float motion=AccessibilityHolder.get().motionReduced()?0:1;
        float walk=player.walkAnimation.speed(partial)*motion;
        float run=prevSprint+(sprint-prevSprint)*partial;
        float beat=player.walkAnimation.position(partial)*.86f;
        double swing=walk*Math.sin(beat);
        float down=1-ease((time-equip)/10);
        float up=pose.raise;
        double y=-.342+up*.066-.26*down+.005*Math.sin(.13*time)*motion
                -.034*run+.016*walk*Math.cos(beat*2)-.028*pose.recoil*motion;
        double x=side*(.302-.046*up+.025*run)+swing*.018-.0017*lag*motion;
        double z=-.51+.044*up+.06*down+.016*swing+.038*pose.recoil*motion;
        poses.pushPose();
        poses.translate(x,y,z);
        var d=Minecraft.getInstance().getEntityRenderDispatcher();
        if (d.getRenderer(player) instanceof PlayerRenderer renderer && !player.isInvisible()) {
            var model=renderer.getModel();
            poses.pushPose();
            poses.translate(0,-.036,.016);
            poses.mulPose(Axis.ZP.rotationDegrees(side*19));
            poses.mulPose(Axis.XP.rotationDegrees(-62));
            poses.scale(.68f,.68f,.68f);
            poses.translate(side*.0625,-.525,0);
            var skin=buffers.getBuffer(RenderType.entitySolid(player.getSkinTextureLocation()));
            PersonalWeaponAnimation.drawAtOrigin(right?model.rightArm:model.leftArm,poses,skin,light);
            poses.popPose();
        }
        poses.mulPose(Axis.YP.rotationDegrees(-side*(28+14*down)));
        poses.mulPose(Axis.XP.rotationDegrees(-15-20*(1-up)+pose.recoil*9*motion));
        poses.mulPose(Axis.ZP.rotationDegrees((float)(side*(8-28*run+44*down)+swing*5)));
        poses.scale(1.31f,1.31f,1.31f);
        poses.translate(0,.118,0);
        draw(poses,buffers,true,light,partial);
        poses.popPose();
    }

    void draw(PoseStack stack,MultiBufferSource buffers,boolean full,int light,float partial) {
        if (rig==null) return;
        var pose=sample(partial);
        var consumer=buffers.getBuffer(atlas);
        boolean distant = !full && actor.distanceToSqr(
                Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()) > 16 * 16;
        float t=tick+partial;
        float glow=.19f+.76f*pose.power+.05f*(float)Math.sin(t*.27);
        int rgb=(int)(255*glow)*0x010101;
        for (int i=0;i<rig.length;i++) {
            stack.pushPose();
            if (i==1) stack.mulPose(Axis.ZP.rotationDegrees(pose.open*45+spin+partial*spinRate));
            if (i==2) stack.translate(0,0,.008*pose.open);
            if (i>=3) {
                double a=Math.toRadians(90+(i-3)*120);
                double dist=.012*pose.open;
                stack.translate(dist*Math.cos(a),dist*Math.sin(a),.003*pose.open);
            }
            var m=stack.last();
            var l = full ? rig[i].full() : distant ? rig[i].distant() : rig[i].reduced();
            int spill=Math.max(light & 65535,130) | (light & 0xffff0000);
            PhaserMeshRenderer.emit(consumer,m.pose(),m.normal(),l,0,l.litTriangles(),spill,
                    OverlayTexture.NO_OVERLAY,0xffffff,-1,-1);
            PhaserMeshRenderer.emit(consumer,m.pose(),m.normal(),l,l.litTriangles(),l.triangles(),
                    LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,rgb,-1,-1);
            stack.popPose();
        }
    }
}
