package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Developer-only presentation. No item registration, input interception or gameplay messages. */
final class AnnihilatorRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ax07");
    private static final Mode[] MODES = Mode.values();
    private static volatile AnnihilatorRig rig;
    private static RenderType atlas;
    private static LivingEntity holder;
    private static int marker;
    private static Mode mode;
    private static int start;
    private static Action action;

    enum Mode {
        PENETRATOR("Penetrator", 1, 0), SCATTER("Scatter", 3, 0),
        HEAVY_BEAM("Heavy_Beam", 0, 1), SUPER_TORPEDO("Super_Torpedo", 1, 1);

        final float railU;
        final float railV;

        final String idle;
        final String change;
        final String charge;
        final String discharge;
        final String cooldown;

        Mode(String name, int column, int row) {
            // The shared 4096 x 3072 trim sheet has two rows of 512 px emission swatches below y=2048.
            railU = (column + 0.5f) / 8;
            railV = (row + 4.5f) / 6;
            String suffix = name.equals("Penetrator") ? "" : "_" + name;
            idle = "AN_Idle" + suffix;
            change = "AN_Switch_" + name;
            charge = "AN_Charge" + suffix;
            discharge = name.equals("Super_Torpedo") ? "AN_Launch" : "AN_Fire_" + name;
            cooldown = "AN_Cooldown" + suffix;
        }
    }

    private enum Action { IDLE, DEPLOY, CHANGE, PREVIEW }

    record Frame(String clip, float seconds, int brightness) { }

    private AnnihilatorRenderer() {
    }

    static void register() {
        if (!FabricLoader.getInstance().isDevelopmentEnvironment() && !Boolean.getBoolean("voidcraft.ax07")) {
            return;
        }
        atlas = PhaserMeshRenderer.PhaserRenderTypes.mesh(new ResourceLocation("voidcraft",
                "textures/phaser/annihilator.png"));
        PreparableModelLoadingPlugin.register(
                (resources, executor) -> CompletableFuture.supplyAsync(() -> load(resources), executor),
                (loaded, plugin) -> rig = loaded.orElse(null));
        ClientTickEvents.END_CLIENT_TICK.register(client -> update(client.player));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommandManager.literal("ax07")
                        .then(ClientCommandManager.literal("next").executes(ctx -> command(true)))
                        .then(ClientCommandManager.literal("preview").executes(ctx -> command(false)))));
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

    private static int tag(ItemStack stack) {
        if (rig == null || !stack.is(Items.STICK) || stack.getTag() == null) {
            return 0;
        }
        int n = stack.getTag().getInt("VoidcraftAnnihilator");
        return n > 0 && n <= MODES.length ? n : 0;
    }

    static boolean matches(ItemStack stack) {
        return tag(stack) != 0;
    }

    private static void update(LivingEntity player) {
        int value = player == null ? 0 : tag(player.getMainHandItem());
        if (value == 0) {
            holder = null;
        } else if (holder != player || marker != value) {
            holder = player;
            marker = value;
            mode = MODES[value - 1];
            action = mode == Mode.PENETRATOR ? Action.DEPLOY : Action.IDLE;
            start = player.tickCount;
        }
    }

    private static int command(boolean next) {
        var player = Minecraft.getInstance().player;
        update(player);
        if (holder == null) {
            if (player != null) {
                player.displayClientMessage(Component.literal("Hold the AX-07 display prop first."), true);
            }
            return 0;
        }
        if (next) {
            mode = MODES[(mode.ordinal() + 1) % MODES.length];
        }
        action = next ? Action.CHANGE : Action.PREVIEW;
        start = holder.tickCount;
        player.displayClientMessage(Component.literal("AX-07  /  " + mode.name().replace('_', ' ')), true);
        return 1;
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

    private static Frame frame(AnnihilatorRig model, LivingEntity entity, float partial) {
        if (entity != holder) {
            return idle(model, MODES[tag(entity.getMainHandItem()) - 1], (entity.tickCount + partial) / 20);
        }
        float seconds = (entity.tickCount - start + partial) / 20;
        if (action == Action.PREVIEW) {
            return preview(model, mode, seconds);
        }
        if (action != Action.IDLE) {
            String clip = action == Action.CHANGE ? mode.change : "AN_Deploy";
            float duration = model.duration(clip);
            if (seconds < duration) {
                return new Frame(clip, seconds, 210);
            }
            seconds -= duration;
        }
        return idle(model, mode, seconds);
    }

    static void draw(LivingEntity entity, PoseStack poses, MultiBufferSource buffers, int light, boolean full,
            float partial) {
        AnnihilatorRig model = rig;
        Frame frame = frame(model, entity, partial);
        Mode selected = entity == holder ? mode : MODES[tag(entity.getMainHandItem()) - 1];
        VertexConsumer buffer = buffers.getBuffer(atlas);
        model.sample(poses, frame.clip, frame.seconds, (name, mesh) -> {
            PhaserMesh.Level level = full ? mesh.full() : mesh.reduced();
            PoseStack.Pose p = poses.last();
            PhaserMeshRenderer.emit(buffer, p.pose(), p.normal(), level, 0, level.litTriangles(), light,
                    OverlayTexture.NO_OVERLAY, 255, -1, -1);
            // Show mode on the dorsal rail and its feed lines even when the ports face away from the eye.
            boolean rail = "Carriage".equals(name);
            PhaserMeshRenderer.emit(buffer, p.pose(), p.normal(), level, level.litTriangles(), level.triangles(),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, frame.brightness,
                    rail ? selected.railU : -1, rail ? selected.railV : -1);
        });
    }
}
