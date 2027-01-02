package dev.voidcraft.adapter.fabric.client.transporter.look;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.client.transporter.TransportEffects;
import dev.voidcraft.adapter.fabric.client.transporter.TransportScene;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterSettingsHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.client.transporter.TransporterVisualSettings;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The transporter's beam as light (#1114): what each {@link TransportScene} looks like in this view, and over the
 * passenger's own. It decides nothing about a transport. While {@link #loaded} says no, the plain beam is drawn
 * instead.
 */
public final class TransporterLook {

    /** How high a beam with no emitter over it stands past the passenger's head. */
    private static final double OVERHEAD = 1.3;
    /** Past this it is less than a few pixels. */
    private static final double FAR = 160.0;
    /** What a room under a roof has of the day outside. */
    private static final float INDOORS = 0.35f;
    private static final float[] BEAM = {150 / 255.0f, 220 / 255.0f, 1.0f};

    private TransporterLook() {
    }

    /** Registers the shaders and the passes that draw; once. */
    public static void registerAll() {
        TransporterShaders.register();
        LightLayer.drawsLast(TransporterLook::film);
        HudRenderCallback.EVENT.register((graphics, tickDelta) -> veil(tickDelta));
    }

    /** @return whether the beam can be drawn as light; never so under a shader pack, or once a shader failed */
    public static boolean loaded() {
        return TransporterShaders.loaded() && !SpaceVisualSettings.shaderPackActive();
    }

    /**
     * What a passenger's body looks like.
     *
     * @param gone how much of it is not there, 0 to 1
     * @param light how much of the beam's light is on it
     * @param band how bright the edge is where it comes apart or together
     * @param ghost how bright the shape of light is that stands where the body is not yet
     */
    public record Body(double gone, double light, double band, double ghost) {
    }

    /**
     * @param scene the transport that carries them, this frame
     * @param others what else carries them: a cut one still going out as the next begins, or the other way about
     * @return their body: where they leave until the commit, and where they arrive after it, under the light of each
     */
    public static Body body(TransportScene scene, List<TransportScene> others) {
        Body body = body(scene);
        for (TransportScene other : others) {
            Body also = body(other);
            body = new Body(Math.max(body.gone(), also.gone()), Math.max(body.light(), also.light()),
                    Math.max(body.band(), also.band()), Math.max(body.ghost(), also.ghost()));
        }
        return body;
    }

    private static Body body(TransportScene scene) {
        boolean arriving = scene.committed();
        TransportFilm.Picture now = TransportFilm.at(scene, arriving);
        double gain = TransporterSettingsHolder.get().brightness();
        return new Body(now.gone(), now.outline() * gain, now.band() * gain,
                arriving ? now.outline() * (1.0 - TransportFilm.ease(44.0, 50.0, now.tick())) * gain : 0.0);
    }

    private static void film(WorldRenderContext context) {
        if (!loaded() || context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        // Outside the try: a fault in what is happening is not a shader's, and the plain beam asks the same.
        List<TransportScene> scenes = TransportEffects.scenes(context.camera().getPosition(), context.tickDelta());
        try {
            draw(context, scenes);
        } catch (RuntimeException | LinkageError failure) {
            TransporterShaders.failed(failure);
        }
    }

    /**
     * @param context the view
     * @param scenes the transports in it
     */
    static void draw(WorldRenderContext context, List<TransportScene> scenes) {
        if (scenes.isEmpty()) {
            return;
        }
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean still = settings.motionReduced(accessibility);
        boolean soft = settings.flashesReduced(accessibility);
        boolean safe = settings.coloursSafe(accessibility);
        Vec3 eye = context.camera().getPosition();
        Vector3f look = context.camera().getLookVector();
        // One look at a time: kinds of transport are seldom mixed, and a colour belongs to a kind.
        for (TransportCycleEvent.Look kind : TransportCycleEvent.Look.values()) {
            if (!loaded()) {
                return;
            }
            List<TransporterPainter.Drawn> drawn = new ArrayList<>();
            for (TransportScene scene : scenes) {
                if (scene.look() == kind) {
                    for (TransportScene.Stand stand : scene.stands()) {
                        TransporterPainter.Drawn one = drawn(scene, stand, eye, settings, still, soft);
                        if (one != null && seen(one, look)) {
                            drawn.add(one);
                        }
                    }
                }
            }
            if (!drawn.isEmpty()) {
                drawn.sort(Comparator.comparingDouble(TransporterPainter.Drawn::near));
                TransporterPainter.draw(context.matrixStack().last().pose(), look, context.camera().getUpVector(),
                        drawn, tints(kind, safe), still || soft, (float) settings.particleShare());
            }
        }
    }

    private static TransporterPainter.Drawn drawn(TransportScene scene, TransportScene.Stand stand, Vec3 eye,
            TransporterVisualSettings settings, boolean still, boolean soft) {
        TransportFilm.Picture picture = TransportFilm.at(scene, stand.arriving(), soft);
        if (!picture.shows()) {
            return null;
        }
        boolean emergency = scene.look() == TransportCycleEvent.Look.EMERGENCY;
        double high = stand.emitter() ? stand.headroom()
                : Math.max(stand.height() + 0.35, Math.min(stand.headroom(), stand.height() + OVERHEAD));
        return new TransporterPainter.Drawn(new Vector3d(stand.feet()).sub(eye.x, eye.y, eye.z), stand.up(), high,
                stand.emitter(), stand.height(), stand.seed(), stand.arriving(),
                scene.look() == TransportCycleEvent.Look.INVOLUNTARY,
                LightLayer.day() * (stand.emitter() || stand.headroom() < 7.0 ? INDOORS : 1.0f),
                still ? 0.0f : (float) (scene.raw() / 20.0),
                emergency ? still || soft ? 0.55 : 1.0 : 0.0, settings.brightness(), settings.ribbons() / 6.0, picture);
    }

    /** Whether any of it is before the camera and near enough to see. */
    private static boolean seen(TransporterPainter.Drawn one, Vector3f look) {
        Vector3d middle = new Vector3d(one.feet()).add(one.up().x * one.high() * 0.5, one.up().y * one.high() * 0.5,
                one.up().z * one.high() * 0.5);
        return one.near() < FAR && middle.x * look.x + middle.y * look.y + middle.z * look.z
                > -(one.high() * 0.5 + 5.0);
    }

    /**
     * The beam's colour (plan section 14.2): blue-white, an involuntary transport red-violet, an emergency one
     * blue-white with waves of amber; the colour-safe palette takes hues told apart without red-green vision.
     */
    private static TransporterPainter.Tints tints(TransportCycleEvent.Look look, boolean safe) {
        float[] alarm = safe ? new float[] {230 / 255.0f, 159 / 255.0f, 0.0f}
                : new float[] {1.0f, 176 / 255.0f, 51 / 255.0f};
        float[] beam = look != TransportCycleEvent.Look.INVOLUNTARY ? BEAM
                : safe ? new float[] {204 / 255.0f, 121 / 255.0f, 167 / 255.0f}
                        : new float[] {217 / 255.0f, 77 / 255.0f, 191 / 255.0f};
        return new TransporterPainter.Tints(beam, alarm);
    }

    /** What the passenger sees of it over their own view. */
    private static void veil(float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        if (client.player == null || !settings.firstPerson() || !loaded()
                || !client.options.getCameraType().isFirstPerson()) {
            return;
        }
        UUID self = client.player.getUUID();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        TransportEffects.dissolveOf(self, tickDelta).ifPresent(dissolve -> veil(dissolve.scene(), dissolve.seed(),
                settings.motionReduced(accessibility), settings.flashesReduced(accessibility),
                settings.brightness(), tints(dissolve.scene().look(), settings.coloursSafe(accessibility))));
    }

    /** Draws the veil of one moment; nothing when there is none. */
    static void veil(TransportScene scene, float seed, boolean still, boolean noFlash, double gain,
            TransporterPainter.Tints tints) {
        double left = scene.aborted() ? 1.0 - TransportFilm.ease(0.0, TransportFilm.WIND_DOWN, scene.since()) : 1.0;
        double tick = scene.aborted() ? scene.cut() : scene.tick();
        double strength = TransportEffectTimeline.vignette(tick, still) * left * gain;
        double flash = scene.committed() ? TransportEffectTimeline.flash(tick, noFlash) * 0.6 * gain : 0.0;
        if (strength < 0.004 && flash < 0.004) {
            return;
        }
        float[] tint = scene.look() == TransportCycleEvent.Look.EMERGENCY ? tints.alarm() : tints.beam();
        Minecraft client = Minecraft.getInstance();
        TransporterPainter.veil(client.getWindow().getWidth(), client.getWindow().getHeight(), tint, strength, flash,
                (float) (scene.raw() / 20.0), scene.committed() ? 1.0f : -1.0f, seed);
    }
}
