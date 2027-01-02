package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import dev.voidcraft.client.personal.PhaserHold;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class AnnihilatorRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ax07");
    private static final Mode[] MODES = Mode.values();
    private static volatile AnnihilatorRig rig;
    private static RenderType atlas;
    private static RenderType emission;

    enum Mode {
        PENETRATOR("Penetrator"), SCATTER("Scatter"),
        HEAVY_BEAM("Heavy_Beam"), SUPER_TORPEDO("Super_Torpedo");

        final String idle;
        final String change;
        final String charge;
        final String discharge;
        final String cooldown;

        Mode(String name) {
            String suffix = name.equals("Penetrator") ? "" : "_" + name;
            idle = "AN_Idle" + suffix;
            change = "AN_Switch_" + name;
            charge = "AN_Charge" + suffix;
            discharge = name.equals("Super_Torpedo") ? "AN_Launch" : "AN_Fire_" + name;
            cooldown = "AN_Cooldown" + suffix;
        }
    }


    record Frame(String clip, float seconds, int brightness) { }

    /** What one drawing of a holder's rig last showed, so a clip that starts anywhere takes over from there. */
    static final class Playing {
        /** Clips still fading under a fade: further back than this nothing of them shows. */
        private static final int DEEPEST = 4;

        private String action = "";
        private Frame shown;
        private AnnihilatorRig.Leaving under;
        private AnnihilatorRig.Leaving left;
        private double since;
        private float over;

        /** Notes what is about to be drawn; a new action starts from whatever the last one was showing. */
        AnnihilatorRig.Leaving play(String next, boolean struck, Frame frame, double now) {
            if (!action.equals(next)) {
                left = shown == null ? null
                        : new AnnihilatorRig.Leaving(shown.clip, shown.seconds, 1, cut(under, DEEPEST));
                since = now;
                // A shot throws the vents open. Anything else is the mechanism settling.
                over = struck ? 1.6f : 5;
                action = next;
            }
            shown = frame;
            under = leaving(now);
            return under;
        }

        /** What is still fading at a moment, which may be ahead of the frame being drawn. */
        AnnihilatorRig.Leaving leaving(double now) {
            float t = left == null ? 1 : (float) Math.max(0, (now - since) / over);
            return t >= 1 ? null : new AnnihilatorRig.Leaving(left.clip(), left.seconds(), 1 - t * t * (3 - 2 * t),
                    left.before());
        }

        private static AnnihilatorRig.Leaving cut(AnnihilatorRig.Leaving fade, int depth) {
            return fade == null || depth == 0 ? null : new AnnihilatorRig.Leaving(fade.clip(), fade.seconds(),
                    fade.weight(), cut(fade.before(), depth - 1));
        }
    }

    private AnnihilatorRenderer() {
    }

    static void register() {
        atlas = PhaserMeshRenderer.PhaserRenderTypes.mesh(new ResourceLocation("voidcraft",
                "textures/phaser/annihilator.png"));
        emission = RenderType.entityTranslucentEmissive(new ResourceLocation("voidcraft",
                "textures/phaser/annihilator.png"));
        PreparableModelLoadingPlugin.register(
                (resources, executor) -> CompletableFuture.supplyAsync(() -> load(resources), executor),
                (loaded, plugin) -> rig = loaded.orElse(null));
        AxEffects.register();
        for (var item : java.util.List.of(PersonalCombatRegistrations.ANNIHILATOR,
                PersonalCombatRegistrations.ANNIHILATOR_PLAYER)) {
            BuiltinItemRendererRegistry.INSTANCE.register(item,
                    (stack, mode, poses, buffers, light, overlay) -> {
                        if (rig != null) {
                            render(AxMode.of(stack), null, 0, poses, buffers, light, false);
                        }
                    });
        }
    }

    private static Optional<AnnihilatorRig> load(ResourceManager resources) {
        try {
            AnnihilatorRig loaded = new AnnihilatorRig(path -> {
                try (var stream = resources.open(new ResourceLocation(path))) {
                    byte[] bytes = stream.readNBytes(2_000_001);
                    if (bytes.length > 2_000_000) {
                        throw new IOException("Oversized AX-07 asset " + path);
                    }
                    return bytes;
                }
            });
            LOG.info("Loaded Annihilator rig and both mesh levels");
            return Optional.of(loaded);
        } catch (IOException | RuntimeException badAsset) {
            LOG.warn("AX-07 unavailable, retaining ordinary held item", badAsset);
            return Optional.empty();
        }
    }

    static boolean matches(ItemStack stack) {
        return PersonalCombatRegistrations.isAnnihilator(stack);
    }

    static PhaserHold.Vec tip(LivingEntity body, float partial) {
        if (rig == null) {
            return new PhaserHold.Vec(8, 9.07, -15.64);
        }
        var motion = AxEffects.motion(body.getId());
        AxMode selected = AxMode.of(body.getMainHandItem());
        Mode mode = MODES[selected.ordinal()];
        Frame pose = motion != null && motion.mode() == selected && motion.kind() == AxEvent.Kind.FIRE
                ? discharge(mode, motion, motion.age(partial)) : idle(rig, mode, (body.tickCount + partial) / 20);
        var mc = Minecraft.getInstance();
        Playing playing = WeaponHandling.rig(body, body == mc.player && mc.options.getCameraType().isFirstPerson());
        return rig.tip(pose.clip, pose.seconds, playing == null ? null : playing.leaving(clock(partial)));
    }

    private static double clock(float partial) {
        return PersonalWeaponClientState.now() + (double) partial;
    }

    private static Frame discharge(Mode mode, AxEffects.Motion motion, float age) {
        float length = Math.max(10, motion.duration());
        float seconds = age < length ? age / length * rig.duration(mode.discharge)
                : rig.duration(mode.discharge) + (age - length) / 15;
        return preview(rig, mode, rig.duration(mode.charge) + seconds);
    }

    static Frame preview(AnnihilatorRig model, Mode current, float seconds) {
        float charge = model.duration(current.charge);
        if (seconds < charge) {
            return new Frame(current.charge, seconds, 160 + Math.round(95 * seconds / charge));
        }
        seconds -= charge;
        float kick = model.duration(current.discharge);
        if (seconds < kick) {
            return new Frame(current.discharge, seconds, 255);
        }
        seconds -= kick;
        float cool = model.duration(current.cooldown);
        if (seconds < cool) {
            return new Frame(current.cooldown, seconds, 255 - Math.round(55 * seconds / cool));
        }
        return idle(model, current, seconds - cool);
    }

    private static Frame idle(AnnihilatorRig model, Mode current, float seconds) {
        float duration = model.duration(current.idle);
        float phase = seconds % duration;
        return new Frame(current.idle, phase, 200 + (int) (48 * Math.sin(2 * Math.PI * phase / duration)));
    }

    static void draw(ItemStack stack, LivingEntity entity, PoseStack poses, MultiBufferSource buffers, int light,
            boolean full, float partial) {
        if (rig != null) {
            render(AxMode.of(stack), entity, partial, poses, buffers, light, full);
        }
    }

    private static void render(AxMode selected, LivingEntity entity, float partial, PoseStack poses,
            MultiBufferSource buffers, int light, boolean full) {
        var motion = entity == null ? null : AxEffects.motion(entity.getId());
        Mode mode = MODES[selected.ordinal()];
        float time = entity == null ? 0 : (entity.tickCount + partial) / 20;
        Frame sample = idle(rig, mode, time);
        float wave = -10;
        int color = selected.rgb();
        float flare = 0;
        // A clip that runs on into the next one is one action: it was made to.
        String action = mode.idle;
        boolean struck = false;
        if (motion != null && motion.mode() == selected) {
            float age = motion.age(partial);
            struck = motion.kind() == AxEvent.Kind.FIRE;
            if (struck || motion.kind() == AxEvent.Kind.SWITCH && age < 8
                    || motion.kind() == AxEvent.Kind.CHARGE && age < motion.charge() + 4) {
                action = motion.kind() + " " + motion.start();
            }
            if (motion.kind() == AxEvent.Kind.SWITCH && age < 8) {
                boolean reverse = selected.step(1) == motion.previous();
                String clip = reverse ? MODES[motion.previous().ordinal()].change : mode.change;
                float t = Math.min(1, age / 8);
                t = t * t * (3 - 2 * t);
                if (motion.previous().step(2) == selected && t < .5f) {
                    clip = MODES[motion.previous().step(1).ordinal()].change;
                }
                float transition = motion.previous().step(2) == selected ? (t < .5f ? 2 * t : 2 * t - 1) : t;
                sample = new Frame(clip, rig.duration(clip) * (reverse ? 1 - transition : transition), 225);
                color = mix(motion.previous().rgb(), color, t);
                wave = t * 5 - 1;
            } else if (motion.kind() == AxEvent.Kind.CHARGE && age < motion.charge() + 4) {
                float t = Math.min(1, age / motion.charge());
                sample = new Frame(mode.charge, rig.duration(mode.charge) * t, 185 + Math.round(70 * t));
                flare = t * t * .24f;
            } else if (motion.kind() == AxEvent.Kind.FIRE) {
                sample = discharge(mode, motion, age);
                if (sample.clip.equals(mode.idle)) {
                    // Cooled down: the next round slides in rather than appearing.
                    action = mode.idle;
                    struck = false;
                }
                flare = .72f * (float) Math.exp(-age * .32);
            }
        } else if (full && selected == AxMode.PENETRATOR && PersonalWeaponClientState.ticksSinceEquip() < 16) {
            sample = new Frame("AN_Deploy", rig.duration("AN_Deploy")
                    * (PersonalWeaponClientState.ticksSinceEquip() + partial) / 16, 210);
            action = sample.clip;
        }
        Playing playing = entity == null ? null : WeaponHandling.rig(entity, full);
        var leaving = playing == null ? null : playing.play(action, struck, sample, clock(partial));
        VertexConsumer buffer = buffers.getBuffer(atlas);
        int rgb = mix(0, color, sample.brightness / 255f);
        float sweep = wave;
        float flash = flare;
        boolean launched = sample.clip.equals("AN_Launch");
        float heat = entity == null ? 0
                : (float) Math.max(0, Math.min(1, WeaponHandling.third(entity, partial).heat()));
        float heating = Math.max(0, (heat - .34f) / .66f);
        float glowLevel = Math.max(flash, heating);
        int reflected = Math.max(light & 255, (int) (134 + 106 * glowLevel)) | light & 0xffff0000;
        rig.sample(poses, sample.clip, sample.seconds, leaving, heating, (name, mesh) -> {
            if (!launched || !name.equals("Super_Torpedo")) {
                lit(buffer, poses.last(), full ? mesh.full() : mesh.reduced(), reflected);
            }
        });
        VertexConsumer glow = buffers.getBuffer(emission);
        rig.sample(poses, sample.clip, sample.seconds, leaving, heating, (name, mesh) -> {
            if (launched && name.equals("Super_Torpedo")) {
                return;
            }
            float pulse = name.startsWith("Rotor_")
                    ? Math.max(0, 1 - Math.abs(sweep - (name.charAt(6) - '0'))) : 0;
            var level = full ? mesh.full() : mesh.reduced();
            int tint = mix(rgb, 0xffffff, Math.max(flash, pulse * .85f));
            if (name.startsWith("Vent_") && heating > 0) {
                float temperature = heating * (.8f + .2f
                        * (float) Math.sin(time * 8 - name.charAt(name.length() - 1)));
                int hot = mix(0x30120b, heat > .99f ? 0xff5721 : 0xff9136, temperature);
                PhaserMeshRenderer.emit(glow, poses.last().pose(), poses.last().normal(), level,
                        0, level.litTriangles(), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                        hot, .3125f, .75f);
            }
            luminous(glow, poses.last(), level, name.startsWith("Rotor_")
                    ? mix(tint, 0xff8964, heating * .45f) : tint);
        });
    }

    private static int mix(int a, int b, float t) {
        int result = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            result |= Math.round((a >> shift & 255) * (1 - t) + (b >> shift & 255) * t) << shift;
        }
        return result;
    }

    static void rocket(PoseStack poses, MultiBufferSource buffers, int light) {
        if (rig != null) {
            lit(buffers.getBuffer(atlas), poses.last(), rig.projectile.full(), light);
            luminous(buffers.getBuffer(emission), poses.last(), rig.projectile.full(), AxMode.SUPER_TORPEDO.rgb());
        }
    }

    private static void lit(VertexConsumer buffer, PoseStack.Pose p, PhaserMesh.Level level, int light) {
        PhaserMeshRenderer.emit(buffer, p.pose(), p.normal(), level, 0, level.litTriangles(), light,
                OverlayTexture.NO_OVERLAY, 0xffffff, -1, -1);
    }

    private static void luminous(VertexConsumer buffer, PoseStack.Pose p, PhaserMesh.Level level, int rgb) {
        // Neutral emission swatch on the original trim sheet, tinted per instance.
        PhaserMeshRenderer.emit(buffer, p.pose(), p.normal(), level, level.litTriangles(), level.triangles(),
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, rgb, .3125f, .75f);
    }
}
