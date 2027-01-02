package dev.voidcraft.adapter.fabric.client.fighter;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.fighter.FighterKeys.Key;
import dev.voidcraft.contract.fighter.FighterScene;
import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/** The fighter's readouts, kept round the crosshair where the pilot is looking. */
final class FighterHud {

    private static final int WHITE = 0xFFFFFF;
    private static final int CYAN = 0x7FE9FF;
    private static final int GOLD = 0xFFC83C;
    private static final int RED = 0xFF5040;
    private static final int DIM = 0x86A4B4;
    /** Further than a shot flies. */
    private static final double RANGE = 560;

    private static String words = "";
    private static double wordsLeft;
    private static double hitLeft;
    private static double killLeft;
    private static double struckLeft;
    private static long last;
    private static int target = -1;
    private static boolean over;
    private static float width;
    private static float height;
    private static Matrix4f matrix;

    private FighterHud() {
    }

    static void registerAll() {
        HudRenderCallback.EVENT.register(FighterHud::draw);
    }

    /** Shows a few words under the crosshair for a moment. */
    static void say(String text) {
        words = text;
        wordsLeft = 1.6;
    }

    /** @return where to shoot at the drone the crosshair is nearest to, while one is in range */
    static java.util.Optional<WorldPoint> mark() {
        return FighterSky.drones().stream().filter(drone -> drone.id() == target
                && drone.at().distanceTo(FighterPilot.at()) < RANGE).findFirst().map(FighterSky::leadPoint);
    }

    /** @return whether the crosshair is on a mark worth shooting at, where a stick turns more gently */
    static boolean overTarget() {
        return over;
    }

    static void happened(FighterScene scene, FighterEvent event) {
        switch (event.kind()) {
            case HIT -> hitLeft = 0.18;
            case KILL -> {
                killLeft = 0.5;
                say("DRONE DOWN   +BOOST +HULL");
            }
            case STRUCK -> struckLeft = 0.5;
            case DOWN -> say("SHOT DOWN");
            case LAP -> say("LAP " + seconds(event.amount()));
            case WAVE -> say(scene.activity() == FighterActivity.WAVES ? "WAVE " + Math.round(event.amount())
                    : "NEW DRONE");
            default -> { }
        }
    }

    private static String seconds(double ticks) {
        return String.format(java.util.Locale.ROOT, "%.2f s", ticks / 20);
    }

    /** A place on the screen; z is negative when it is behind the pilot. */
    private record Spot(float x, float y, double z) {
        boolean on() {
            return z > 0 && x > 8 && y > 8 && x < width - 8 && y < height - 8;
        }
    }

    private static Spot spot(WorldPoint at) {
        ModelVector v = FighterView.turn().unrotate(at.minus(FighterView.eye()));
        double scale = height / 2 / Math.tan(Math.toRadians(FighterView.lastFov() / 2));
        double z = Math.max(1e-3, Math.abs(v.z()));
        return new Spot((float) (width / 2 - v.x() / z * scale), (float) (height / 2 - v.y() / z * scale), v.z());
    }

    private static void draw(GuiGraphics g, float partial) {
        Minecraft client = Minecraft.getInstance();
        if (!FighterPilot.active() || client.options.hideGui) {
            return;
        }
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - last) / 1e9);
        last = now;
        wordsLeft -= dt;
        hitLeft -= dt;
        killLeft -= dt;
        struckLeft -= dt;
        width = g.guiWidth();
        height = g.guiHeight();
        matrix = g.pose().last().pose();
        FighterScene scene = FighterPilot.newest();
        FighterCraft craft = FighterPilot.craft();
        Font font = client.font;

        edges(craft, scene);
        marks(g, font);
        if (scene.activity() == FighterActivity.RINGS) {
            nextRing(g, font, scene);
        }
        crosshair(craft);
        gauges(g, font, craft, scene);
        status(g, font, scene);
        if (FighterPilot.help()) {
            help(g, font);
        }
    }

    /** Light at the edges of the screen: struck, out of bounds, boosting. */
    private static void edges(FighterCraft craft, FighterScene scene) {
        if (struckLeft > 0) {
            frame(scene.shield() > 0 ? CYAN : RED, struckLeft);
        }
        if (scene.hull() < 35) {
            frame(RED, 0.25 + 0.15 * Math.sin(System.nanoTime() / 1.2e8));
        }
        if (craft.boosting()) {
            frame(0x66CCFF, 0.16);
        }
    }

    private static void frame(int rgb, double alpha) {
        float deep = Math.min(width, height) * 0.16f;
        BufferBuilder b = begin();
        int full = argb(rgb, alpha);
        int none = argb(rgb, 0);
        shade(b, 0, 0, full, width, 0, full, width, deep, none, 0, deep, none);
        shade(b, 0, height, full, width, height, full, width, height - deep, none, 0, height - deep, none);
        shade(b, 0, 0, full, 0, height, full, deep, height, none, deep, 0, none);
        shade(b, width, 0, full, width, height, full, width - deep, height, none, width - deep, 0, none);
        end(b);
    }

    private static void marks(GuiGraphics g, Font font) {
        WorldVector look = FighterPilot.aim().rotate(FighterMath.NOSE);
        WorldPoint eye = FighterView.eye();
        FighterSky.Shown chosen = null;
        double best = 9;
        for (FighterSky.Shown drone : FighterSky.drones()) {
            double off = FighterMath.angle(drone.at().minus(eye), look) - (drone.id() == target ? 0.15 : 0)
                    + drone.at().distanceTo(eye) / 4000;
            if (off < best) {
                best = off;
                chosen = drone;
            }
        }
        target = chosen == null ? -1 : chosen.id();
        over = false;
        for (FighterSky.Shown drone : FighterSky.drones()) {
            Spot s = spot(drone.at());
            int rgb = DroneShape.colour(drone.kind());
            boolean main = drone == chosen;
            double far = drone.at().distanceTo(FighterPilot.at());
            if (!s.on()) {
                pointer(s, rgb, main ? 1 : 0.55, g, font, main ? Math.round(far) + " m" : "");
                continue;
            }
            double scale = height / 2 / Math.tan(Math.toRadians(FighterView.lastFov() / 2));
            float half = (float) FighterMath.clamp(6 / Math.max(1, s.z()) * scale, 6, 60);
            bracket(s.x(), s.y(), half, rgb, main ? 1 : 0.5);
            if (!main) {
                continue;
            }
            bar(s.x() - half, s.y() - half - 5, half * 2, 2, drone.health(), rgb);
            text(g, font, Math.round(far) + " m", s.x() + half + 4, s.y() - 4, rgb, 0);
            Spot lead = spot(FighterSky.leadPoint(drone));
            if (far < RANGE && lead.z() > 0) {
                double off = Math.hypot(lead.x() - width / 2, lead.y() - height / 2);
                // The pip fills when a shot fired now would meet the drone, if it holds its course.
                double need = Math.max(4, FighterPilot.style().tuning().reach() * 0.8 / Math.max(1, lead.z()) * scale);
                over = off < need * 2;
                boolean on = off < need;
                line(s.x(), s.y(), lead.x(), lead.y(), 0.6f, rgb, 0.45);
                arc(lead.x(), lead.y(), 5, 0, 360, on ? 2.4f : 1.1f, on ? GOLD : WHITE, 0.95);
                dot(lead.x(), lead.y(), on ? 2 : 1, on ? GOLD : WHITE, 1);
            }
        }
    }

    private static void nextRing(GuiGraphics g, Font font, FighterScene scene) {
        var ring = FighterSky.rings().get(Math.floorMod(scene.score().nextRing(), FighterSky.rings().size()));
        Spot s = spot(ring.centre());
        String far = Math.round(ring.centre().distanceTo(FighterPilot.at())) + " m";
        if (s.on()) {
            text(g, font, far, s.x(), s.y() + 8, GOLD, 1);
            dot(s.x(), s.y(), 1.5f, GOLD, 0.9);
        } else {
            pointer(s, GOLD, 1, g, font, far);
        }
    }

    /** An arrow on a circle round the crosshair toward something that is off the screen. */
    private static void pointer(Spot s, int rgb, double alpha, GuiGraphics g, Font font, String label) {
        double dx = s.x() - width / 2;
        double dy = s.y() - height / 2;
        double far = Math.max(1e-3, Math.hypot(dx, dy));
        dx /= far;
        dy /= far;
        double r = height * 0.36;
        float x = (float) (width / 2 + dx * r);
        float y = (float) (height / 2 + dy * r);
        BufferBuilder b = begin();
        int c = argb(rgb, alpha);
        vertex(b, x + dx * 8, y + dy * 8, c);
        vertex(b, x - dx * 3 - dy * 5, y - dy * 3 + dx * 5, c);
        vertex(b, x, y, c);
        vertex(b, x - dx * 3 + dy * 5, y - dy * 3 - dx * 5, c);
        end(b);
        if (!label.isEmpty()) {
            text(g, font, label, (float) (x - dx * 16), (float) (y - dy * 14 - 4), rgb, 1);
        }
    }

    private static void crosshair(FighterCraft craft) {
        Spot aim = spot(FighterView.eye().plus(FighterPilot.aim().rotate(FighterMath.NOSE).scaled(400)));
        // Where the nose is: the crosshair runs ahead of it and it follows. Guns bear within the larger circle.
        Spot nose = spot(FighterView.eye().plus(craft.attitude().rotate(FighterMath.NOSE).scaled(400)));
        int rgb = FighterPilot.guns().jammed() ? RED : hitLeft > 0 ? GOLD : WHITE;
        if (aim.z() > 0) {
            dot(aim.x(), aim.y(), 1.1f, rgb, 1);
            for (int i = 0; i < 4; i++) {
                double dx = i == 0 ? 1 : i == 1 ? -1 : 0;
                double dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                line(aim.x() + dx * 5, aim.y() + dy * 5, aim.x() + dx * 11, aim.y() + dy * 11, 1.2f, rgb, 0.95);
            }
            if (hitLeft > 0 || killLeft > 0) {
                double r = killLeft > 0 ? 11 : 8;
                int c = killLeft > 0 ? RED : WHITE;
                for (int i = 0; i < 4; i++) {
                    double dx = (i & 1) == 0 ? 1 : -1;
                    double dy = (i & 2) == 0 ? 1 : -1;
                    line(aim.x() + dx * 4, aim.y() + dy * 4, aim.x() + dx * r, aim.y() + dy * r, 1.6f, c, 1);
                }
            }
        }
        if (nose.z() > 0) {
            double off = Math.hypot(nose.x() - aim.x(), nose.y() - aim.y());
            if (off > 4) {
                arc(nose.x(), nose.y(), 7, 0, 360, 1.1f, CYAN, 0.8);
                line(nose.x(), nose.y(), aim.x(), aim.y(), 0.5f, CYAN, 0.3);
            }
        }
        if (craft.speed() > 8) {
            // Which way she is really going: what drifting is flown by.
            Spot way = spot(FighterView.eye().plus(FighterMath.unit(craft.velocity()).scaled(400)));
            if (way.on() && FighterPilot.style() != FighterStyle.ARCADE) {
                arc(way.x(), way.y(), 3, 0, 360, 1, 0x8CFF9E, 0.8);
                line(way.x() - 7, way.y(), way.x() - 3, way.y(), 1, 0x8CFF9E, 0.8);
                line(way.x() + 3, way.y(), way.x() + 7, way.y(), 1, 0x8CFF9E, 0.8);
            }
        }
    }

    private static void gauges(GuiGraphics g, Font font, FighterCraft craft, FighterScene scene) {
        float cx = width / 2;
        float cy = height / 2;
        float r = height * 0.2f;
        double top = craft.tuning().boost();
        // Left: speed. The bright tick is where she turns best.
        arc(cx, cy, r, 135, 225, 3, 0x274350, 0.7);
        double share = FighterMath.clamp(craft.speed() / top, 0, 1);
        arc(cx, cy, r, 135, 135 + 90 * share, 3, craft.boosting() ? GOLD : CYAN, 0.95);
        double corner = 135 + 90 * craft.tuning().corner() / top;
        tick(cx, cy, r, corner, 0x8CFF9E);
        text(g, font, Math.round(craft.speed()) + "", cx - r - 8, cy - 9, WHITE, 2);
        text(g, font, "m/s", cx - r - 8, cy + 1, DIM, 2);
        if (Math.abs(craft.speed() - craft.tuning().corner()) < 14) {
            text(g, font, "BEST TURN", cx - r - 8, cy + 12, 0x8CFF9E, 2);
        }
        // Right: boost, and the guns' heat inside it.
        arc(cx, cy, r, 45, -45, 3, 0x274350, 0.7);
        double boost = craft.energy() / FighterCraft.FULL;
        arc(cx, cy, r, 45, 45 - 90 * boost, 3, craft.locked() ? RED : 0x58B8FF, 0.95);
        text(g, font, craft.locked() ? "EMPTY" : "BOOST", cx + r + 8, cy - 9, craft.locked() ? RED : WHITE, 0);
        text(g, font, Math.round(craft.energy()) + "%", cx + r + 8, cy + 1, DIM, 0);
        double heat = FighterPilot.guns().heat() / 100;
        if (heat > 0.02) {
            arc(cx, cy, r - 6, 45, 45 - 90 * Math.min(1, heat), 2,
                    FighterPilot.guns().jammed() ? RED : heat > 0.7 ? 0xFF9A30 : 0xE0D090, 0.9);
        }
        String state = FighterPilot.guns().jammed() ? "GUNS HOT" : craft.flipping() ? "FLIP"
                : craft.drifting() ? "DRIFT" : !FighterPilot.assist() ? "ASSIST OFF"
                : craft.boosting() ? "BOOST" : FighterPilot.input().brake() ? "BRAKE" : "";
        if (!state.isEmpty()) {
            text(g, font, state, cx, cy + r + 2, FighterPilot.guns().jammed() ? RED : GOLD, 1);
        }
        if (wordsLeft > 0) {
            text(g, font, words, cx, cy - r - 14, WHITE, 1);
        }
        if (scene.outside()) {
            text(g, font, "TURN BACK", cx, cy - r - 28, RED, 1);
        }
    }

    private static void status(GuiGraphics g, Font font, FighterScene scene) {
        float cx = width / 2;
        float y = height - 26;
        bar(cx - 62, y, 60, 5, scene.shield() / 100, 0x58C8FF);
        bar(cx + 2, y, 60, 5, scene.hull() / 100, scene.hull() < 35 ? RED : 0x8CFF9E);
        text(g, font, "SHIELD", cx - 62, y + 8, DIM, 0);
        text(g, font, "HULL", cx + 62, y + 8, DIM, 2);
        if (scene.safe()) {
            text(g, font, "SAFE", cx, y - 11, CYAN, 1);
        }
        FighterScene.Score score = scene.score();
        FighterStyle style = FighterPilot.style();
        boolean pad = FighterPilot.padInUse();
        text(g, font, style.id() + " " + style.label(), 10, height - 36, GOLD, 0);
        text(g, font, FighterView.mode().label() + "  (" + (pad ? "Y" : FighterKeys.name(Key.CAMERA)) + ")", 10,
                height - 25, DIM, 0);
        text(g, font, (pad ? "MENU" : FighterKeys.name(Key.HELP)) + " controls", 10, height - 14, DIM, 0);
        text(g, font, scene.activity().label(), width - 10, height - 36, GOLD, 2);
        if (scene.activity() == FighterActivity.RINGS) {
            text(g, font, "ring " + (score.nextRing() + 1) + " of " + FighterSky.rings().size()
                    + (score.lapTicks() > 0 ? "   " + seconds(score.lapTicks()) : ""), width - 10, height - 25,
                WHITE, 2);
            text(g, font, score.bestLap() > 0 ? "best " + seconds(score.bestLap()) : "", width - 10, height - 14,
                    DIM, 2);
        } else {
            text(g, font, score.kills() + " kills   " + score.deaths() + " lost"
                    + (score.wave() > 0 ? "   wave " + score.wave() : ""), width - 10, height - 25, WHITE, 2);
            text(g, font, "accuracy " + (score.fired() == 0 ? 0 : Math.round(100.0 * score.hits() / score.fired()))
                    + "%", width - 10, height - 14, DIM, 2);
        }
    }

    private static void help(GuiGraphics g, Font font) {
        boolean pad = FighterPilot.padInUse();
        String[][] rows = pad ? new String[][] {
            {"R STICK", "aim"}, {"L STICK", "throttle, strafe"}, {"RT", "fire"}, {"A", "boost"},
            {"LT", FighterPilot.style() == FighterStyle.DOGFIGHT ? "drift" : "brake"}, {"LB RB", "roll"},
            {"B", "flip (dogfight)"}, {"X", "assist (sim-lite)"}, {"Y", "camera"}, {"D-PAD < >", "flight style"},
            {"D-PAD v", "next activity"}, {"BACK", "hold: stand up"},
        } : new String[][] {
            {"MOUSE", "aim"}, {name(Key.FASTER) + " " + name(Key.SLOWER), "throttle"},
            {name(Key.LEFT) + " " + name(Key.RIGHT), "strafe"}, {name(Key.UP) + " " + name(Key.DOWN), "up, down"},
            {name(Key.ROLL_LEFT) + " " + name(Key.ROLL_RIGHT), "roll"}, {name(Key.FIRE), "fire"},
            {name(Key.BOOST), "boost"}, {name(Key.BRAKE), "brake"}, {name(Key.DRIFT), "drift"},
            {name(Key.FLIP), "flip (dogfight)"}, {name(Key.ASSIST), "assist (sim-lite)"},
            {name(Key.CAMERA), "camera"}, {"1 2 3", "flight style"}, {name(Key.ACTIVITY), "next activity"},
            {name(Key.STAND), "hold: stand up"},
        };
        int wide = 0;
        for (String[] row : rows) {
            wide = Math.max(wide, font.width(row[0]));
        }
        int y = Math.max(8, (int) height / 2 - rows.length * 5);
        g.fill(6, y - 5, 6 + wide + 108, y + rows.length * 10 + 2, 0x90060C14);
        for (String[] row : rows) {
            text(g, font, row[0], 12, y, CYAN, 0);
            text(g, font, row[1], 20 + wide, y, WHITE, 0);
            y += 10;
        }
    }

    private static String name(Key key) {
        return FighterKeys.name(key);
    }

    private static void text(GuiGraphics g, Font font, String text, float x, float y, int rgb, int align) {
        float left = x - font.width(text) * align / 2f;
        g.drawString(font, text, Math.round(left), Math.round(y), 0xFF000000 | rgb, true);
    }

    private static void bar(float x, float y, float wide, float tall, double share, int rgb) {
        BufferBuilder b = begin();
        int back = argb(0x102028, 0.75);
        int front = argb(rgb, 0.95);
        float end = x + wide * (float) FighterMath.clamp(share, 0, 1);
        shade(b, x - 1, y - 1, back, x + wide + 1, y - 1, back, x + wide + 1, y + tall + 1, back, x - 1, y + tall + 1,
                back);
        shade(b, x, y, front, end, y, front, end, y + tall, front, x, y + tall, front);
        end(b);
    }

    private static void bracket(float x, float y, float half, int rgb, double alpha) {
        float arm = half * 0.45f;
        for (int i = 0; i < 4; i++) {
            float sx = (i & 1) == 0 ? 1 : -1;
            float sy = (i & 2) == 0 ? 1 : -1;
            line(x + sx * half, y + sy * half, x + sx * (half - arm), y + sy * half, 1, rgb, alpha);
            line(x + sx * half, y + sy * half, x + sx * half, y + sy * (half - arm), 1, rgb, alpha);
        }
    }

    private static void tick(float cx, float cy, float r, double degrees, int rgb) {
        double a = Math.toRadians(degrees);
        line(cx + Math.cos(a) * (r - 4), cy + Math.sin(a) * (r - 4), cx + Math.cos(a) * (r + 4),
                cy + Math.sin(a) * (r + 4), 1.4f, rgb, 1);
    }

    private static void arc(float cx, float cy, float r, double from, double to, float thick, int rgb, double alpha) {
        int parts = Math.max(1, (int) Math.ceil(Math.abs(to - from) / 9));
        BufferBuilder b = begin();
        int c = argb(rgb, alpha);
        for (int i = 0; i < parts; i++) {
            double a = Math.toRadians(from + (to - from) * i / parts);
            double e = Math.toRadians(from + (to - from) * (i + 1) / parts);
            float in = r - thick / 2;
            float out = r + thick / 2;
            vertex(b, cx + Math.cos(a) * in, cy + Math.sin(a) * in, c);
            vertex(b, cx + Math.cos(a) * out, cy + Math.sin(a) * out, c);
            vertex(b, cx + Math.cos(e) * out, cy + Math.sin(e) * out, c);
            vertex(b, cx + Math.cos(e) * in, cy + Math.sin(e) * in, c);
        }
        end(b);
    }

    private static void dot(float x, float y, float r, int rgb, double alpha) {
        arc(x, y, r / 2, 0, 360, r, rgb, alpha);
    }

    private static void line(double x1, double y1, double x2, double y2, float thick, int rgb, double alpha) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double far = Math.max(1e-6, Math.hypot(dx, dy));
        double sx = -dy / far * thick / 2;
        double sy = dx / far * thick / 2;
        int c = argb(rgb, alpha);
        BufferBuilder b = begin();
        vertex(b, x1 + sx, y1 + sy, c);
        vertex(b, x1 - sx, y1 - sy, c);
        vertex(b, x2 - sx, y2 - sy, c);
        vertex(b, x2 + sx, y2 + sy, c);
        end(b);
    }

    private static int argb(int rgb, double alpha) {
        return (int) (255 * FighterMath.clamp(alpha, 0, 1)) << 24 | rgb;
    }

    private static void shade(BufferBuilder b, double x1, double y1, int c1, double x2, double y2, int c2, double x3,
            double y3, int c3, double x4, double y4, int c4) {
        vertex(b, x1, y1, c1);
        vertex(b, x2, y2, c2);
        vertex(b, x3, y3, c3);
        vertex(b, x4, y4, c4);
    }

    private static BufferBuilder begin() {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        BufferBuilder b = Tesselator.getInstance().getBuilder();
        b.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        return b;
    }

    private static void vertex(BufferBuilder b, double x, double y, int argb) {
        b.vertex(matrix, (float) x, (float) y, 0).color(argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >>> 24)
                .endVertex();
    }

    private static void end(BufferBuilder b) {
        BufferUploader.drawWithShader(b.end());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }
}
