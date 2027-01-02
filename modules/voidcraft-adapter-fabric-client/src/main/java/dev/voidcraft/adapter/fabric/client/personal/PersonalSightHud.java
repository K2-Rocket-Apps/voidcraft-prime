package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.hud.ViewProjection;
import dev.voidcraft.client.personal.PersonalSight;
import dev.voidcraft.client.personal.PhaserHold;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.scores.Team;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The phaser's sight (ADR-0149 Amendment 2): the rifle's scope, looked through once it is at the eye, and the
 * holographic sight, which while either weapon is aimed marks the living things the holder can see, with their
 * distance and health, a compass tape, a rangefinder and the weapon's own state.
 *
 * <p>The holographic sight shows only what this client already draws and the holder could see for themselves: a
 * body is marked only when nothing solid stands between the holder's eye and it (a ray through the client's own
 * world, so a hull's walls hide its crew), never when invisible, a spectator or hidden with a cloaked or
 * camouflaged ship ({@code ClientShipEngine.hides}, the renderer's own rule), and only within the weapon's marking
 * range; a hidden ship is never ranged; and a name a team hides from its name tags is not shown. It is switched on
 * and off from the weapon's settings screen (Sneak + Use).
 */
public final class PersonalSightHud {

    private static final int SCOPE = 0x4FE8FF;
    private static final int HOSTILE = 0xFF5A3A;
    private static final int PERSON = 0xFFC23A;
    private static final int OTHER = 0x6FE0FF;

    private record Mark(int entityId, double distance) {
    }

    private static final List<Mark> MARKS = new ArrayList<>();
    private static double range = Double.NaN;
    private static int aimedAt = -1;

    private PersonalSightHud() {
    }

    /** Registers the sight, before the weapon's readout so the readout stays on top of the scope. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(PersonalSightHud::render);
        ClientTickEvents.END_CLIENT_TICK.register(PersonalSightHud::tick);
    }

    /** @return whether the scope's reticle replaces the crosshair this frame */
    public static boolean ownsCrosshair() {
        return PersonalOptics.scoped(1.0f) > 0.5;
    }

    private static void tick(Minecraft client) {
        MARKS.clear();
        range = Double.NaN;
        aimedAt = -1;
        LocalPlayer player = client.player;
        PersonalWeaponFamily family = PersonalOptics.heldInFirstPerson();
        if (player == null || client.level == null || family == null
                || PersonalWeaponClient.blends(player.getId())[0] <= 0.0) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0f);
        double reach = PersonalSight.markRange(family);
        HitResult block = client.level.clip(new ClipContext(eye, eye.add(look.scale(reach)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        // A ship hidden from this client (cloaked, camouflaged) is not ranged: its blocks are still in the client's
        // world for collision, and the rangefinder must not find what the renderer does not draw.
        double blockDistance = block.getType() == HitResult.Type.MISS || hidden(client, block) ? Double.NaN
                : block.getLocation().distanceTo(eye);
        if (!PersonalOptics.holoSight()) {
            range = blockDistance;
            return;
        }
        double nearestOnLine = Double.MAX_VALUE;
        List<Mark> seen = new ArrayList<>();
        AABB around = player.getBoundingBox().inflate(reach);
        for (Entity entity : client.level.getEntities(player, around, e -> e instanceof LivingEntity)) {
            LivingEntity body = (LivingEntity) entity;
            if (!body.isAlive() || body.isInvisibleTo(player) || body.isSpectator()
                    || ClientShips.engine().hidesEntity(body)) {
                continue;
            }
            Vec3 centre = body.getBoundingBox().getCenter();
            double distance = centre.distanceTo(eye);
            if (distance > reach || look.dot(centre.subtract(eye).normalize()) < 0.2) {
                continue;
            }
            if (!inSight(client, player, eye, body)) {
                continue;
            }
            seen.add(new Mark(body.getId(), distance));
            Optional<Vec3> hit = body.getBoundingBox().inflate(0.1).clip(eye, eye.add(look.scale(reach)));
            if (hit.isPresent()) {
                double along = hit.get().distanceTo(eye);
                if (along < nearestOnLine && (Double.isNaN(blockDistance) || along < blockDistance)) {
                    nearestOnLine = along;
                    aimedAt = body.getId();
                }
            }
        }
        seen.sort(Comparator.comparingDouble(Mark::distance));
        MARKS.addAll(seen.subList(0, Math.min(PersonalSight.MAX_MARKS, seen.size())));
        range = aimedAt >= 0 ? nearestOnLine : blockDistance;
    }

    private static boolean hidden(Minecraft client, HitResult hit) {
        return hit instanceof BlockHitResult blockHit
                && (ClientShips.engine().hidesBlock(client.level, blockHit.getBlockPos())
                || ClientShips.engine().hidesPoint(client.level, hit.getLocation().x, hit.getLocation().y,
                        hit.getLocation().z));
    }

    /**
     * Whether a body's name may be shown, by the rule vanilla's name tags follow: a team that hides its names from
     * other teams (or its own) hides them here too.
     */
    private static boolean nameShown(LivingEntity body, LocalPlayer viewer) {
        Team team = body.getTeam();
        if (team == null) {
            return true;
        }
        Team own = viewer.getTeam();
        return switch (team.getNameTagVisibility()) {
            case ALWAYS -> true;
            case NEVER -> false;
            case HIDE_FOR_OTHER_TEAMS -> own == null || team.isAlliedTo(own);
            case HIDE_FOR_OWN_TEAM -> own == null || !team.isAlliedTo(own);
        };
    }

    /** Whether nothing solid stands between the eye and the body's eyes or middle. */
    private static boolean inSight(Minecraft client, LocalPlayer player, Vec3 eye, LivingEntity body) {
        for (Vec3 point : new Vec3[] {body.getEyePosition(), body.getBoundingBox().getCenter()}) {
            HitResult hit = client.level.clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceTo(eye) >= point.distanceTo(eye)
                    - 0.3) {
                return true;
            }
        }
        return false;
    }

    private static void render(GuiGraphics graphics, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        PersonalWeaponFamily family = PersonalOptics.heldInFirstPerson();
        if (player == null || client.level == null || family == null || client.options.hideGui) {
            return;
        }
        double aim = PersonalWeaponClient.blends(player.getId(), partialTick)[0];
        if (aim <= 0.02) {
            return;
        }
        double scoped = PhaserHold.scoped(family, aim);
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (scoped > 0.0) {
            scope(graphics, client.font, width, height, scoped);
        }
        if (PersonalOptics.holoSight()) {
            double show = Math.min(1.0, Math.max(0.0, (aim - 0.3) / 0.5));
            if (show > 0.0) {
                holo(graphics, client, player, family, width, height, show, partialTick, scoped);
            }
        } else if (scoped > 0.5 && !Double.isNaN(range)) {
            String text = String.format(Locale.ROOT, "RNG %.1f m", range);
            graphics.drawCenteredString(client.font, text, width / 2, height / 2 + radius(width, height) / 2,
                    HoloChrome.argb(0xE0, SCOPE));
        }
    }

    private static int radius(int width, int height) {
        return (int) (Math.min(width, height) * 0.44);
    }

    /** The rifle's scope: a dark field round a lens, its ring, and a reticle with a range ladder. */
    private static void scope(GuiGraphics graphics, Font font, int width, int height, double scoped) {
        int cx = width / 2;
        int cy = height / 2;
        int r = radius(width, height);
        int mask = HoloChrome.argb((int) Math.round(250 * scoped), 0x01060B);
        for (int y = 0; y < height; y++) {
            int dy = y - cy;
            if (Math.abs(dy) >= r) {
                graphics.fill(0, y, width, y + 1, mask);
                continue;
            }
            int dx = (int) Math.round(Math.sqrt((double) r * r - (double) dy * dy));
            graphics.fill(0, y, cx - dx, y + 1, mask);
            graphics.fill(cx + dx, y, width, y + 1, mask);
            // The lens edge: a lit rim a pixel or two wide.
            int rim = HoloChrome.argb((int) Math.round(200 * scoped), SCOPE);
            graphics.fill(cx - dx, y, cx - dx + 1, y + 1, rim);
            graphics.fill(cx + dx - 1, y, cx + dx, y + 1, rim);
        }
        graphics.fill(cx - 2, cy - r, cx + 2, cy - r + 1, HoloChrome.argb((int) (200 * scoped), SCOPE));
        int line = HoloChrome.argb((int) Math.round(230 * scoped), SCOPE);
        int faint = HoloChrome.argb((int) Math.round(120 * scoped), SCOPE);
        int gap = 5;
        // Fine cross hairs, heavy posts toward the rim.
        graphics.fill(cx - r, cy, cx - gap, cy + 1, line);
        graphics.fill(cx + gap + 1, cy, cx + r, cy + 1, line);
        graphics.fill(cx, cy - r, cx + 1, cy - gap, line);
        graphics.fill(cx, cy + gap + 1, cx + 1, cy + r, line);
        graphics.fill(cx - r, cy - 1, cx - r * 2 / 3, cy + 2, line);
        graphics.fill(cx + r * 2 / 3, cy - 1, cx + r, cy + 2, line);
        graphics.fill(cx - 1, cy + r * 2 / 3, cx + 2, cy + r, line);
        // Mil dots.
        for (int i = 1; i <= 5; i++) {
            int step = r * i / 8;
            graphics.fill(cx - step, cy - 2, cx - step + 1, cy + 3, faint);
            graphics.fill(cx + step, cy - 2, cx + step + 1, cy + 3, faint);
            graphics.fill(cx - 2, cy + step, cx + 3, cy + step + 1, faint);
        }
        // A lit centre pip.
        graphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, HoloChrome.argb((int) Math.round(255 * scoped), 0xFFFFFF));
        String zoom = PersonalOptics.rifleZoom() + "x";
        graphics.drawString(font, zoom, cx + r / 2, cy + r / 2, line, false);
        Component hint = Component.translatable("voidcraft.phaser.scope.wheel");
        graphics.drawString(font, hint, cx + r / 2, cy + r / 2 + 10, faint, false);
    }

    /** The holographic sight: target marks, the compass tape, the rangefinder and the weapon's state. */
    private static void holo(GuiGraphics graphics, Minecraft client, LocalPlayer player, PersonalWeaponFamily family,
            int width, int height, double show, float partialTick, double scoped) {
        Font font = client.font;
        int alpha = (int) Math.round(255 * show);
        int cx = width / 2;
        int cy = height / 2;
        Optional<ViewPose> pose = CameraViewPose.of(client, width, height);
        ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
        if (pose.isPresent()) {
            for (Mark mark : MARKS) {
                Entity entity = client.level.getEntity(mark.entityId());
                if (entity instanceof LivingEntity body && body.isAlive()) {
                    bracket(graphics, font, pose.get(), point, body, partialTick, alpha, mark.entityId() == aimedAt,
                            player, scoped > 0.5 ? radius(width, height) : 0);
                }
            }
        }
        // The compass tape across the top.
        int tapeWidth = Math.min(200, width - 40);
        int tapeY = scoped > 0.5 ? cy - radius(width, height) - 2 : 8;
        tapeY = Math.max(4, tapeY);
        HoloChrome.headingTape(graphics, font, cx - tapeWidth / 2, tapeY, tapeWidth,
                PersonalSight.heading(player.getViewYRot(partialTick)), SCOPE);
        // The rangefinder and the weapon's state beside the reticle.
        int x = cx + (scoped > 0.5 ? radius(width, height) / 3 : 22);
        int y = cy + 10;
        int text = HoloChrome.argb(alpha, 0xE8FBFF);
        int dim = HoloChrome.argb(alpha * 3 / 4, SCOPE);
        String rangeText = Double.isNaN(range) ? "RNG ---" : String.format(Locale.ROOT, "RNG %.1f m", range);
        graphics.drawString(font, rangeText, x, y, text, false);
        ItemStack stack = PhaserItem.weapon(player);
        if (stack.getItem() instanceof PhaserItem phaser) {
            PersonalWeaponTuning tuning = phaser.tuning();
            long now = client.level.getGameTime();
            PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now),
                    tuning, now);
            int settingColour = state.setting() == PersonalFireSetting.STUN ? 0x4FD8FF
                    : state.setting() == PersonalFireSetting.MAXIMUM ? 0xFF6A2A : 0xFFC23A;
            graphics.drawString(font, Component.translatable("voidcraft.phaser.setting_short."
                    + state.setting().key()), x, y + 10, HoloChrome.argb(alpha, settingColour), false);
            int cap = (int) Math.round(100.0 * state.capacitorMilli() / tuning.capacitorCapacityMilli());
            int heat = (int) Math.round(100.0 * Math.min(1.0, (double) state.heat() / tuning.tripHeat()));
            graphics.drawString(font, "CAP " + cap + "%  HEAT " + heat + "%", x, y + 20, dim, false);
        }
        if (family == PersonalWeaponFamily.RIFLE && scoped > 0.5) {
            return;
        }
        // Outside the scope, a thin holographic ring round the crosshair.
        int ring = HoloChrome.argb(alpha / 2, SCOPE);
        for (int i = 0; i < 48; i++) {
            double a = Math.PI * 2.0 * i / 48.0;
            int px = cx + (int) Math.round(Math.cos(a) * 14);
            int py = cy + (int) Math.round(Math.sin(a) * 14);
            graphics.fill(px, py, px + 1, py + 1, ring);
        }
    }

    private static void bracket(GuiGraphics graphics, Font font, ViewPose pose, ViewProjection.ViewPoint point,
            LivingEntity body, float partialTick, int alpha, boolean aimed, LocalPlayer player, int lens) {
        Vec3 at = body.getPosition(partialTick);
        AABB box = body.getBoundingBox().move(at.subtract(body.position()));
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            double wx = (corner & 1) == 0 ? box.minX : box.maxX;
            double wy = (corner & 2) == 0 ? box.minY : box.maxY;
            double wz = (corner & 4) == 0 ? box.minZ : box.maxZ;
            if (!ViewProjection.toView(pose, wx, wy, wz, point) || !point.inFront()) {
                return;
            }
            minX = Math.min(minX, point.screenX());
            minY = Math.min(minY, point.screenY());
            maxX = Math.max(maxX, point.screenX());
            maxY = Math.max(maxY, point.screenY());
        }
        int x0 = (int) Math.floor(minX) - 2;
        int y0 = (int) Math.floor(minY) - 2;
        int x1 = (int) Math.ceil(maxX) + 2;
        int y1 = (int) Math.ceil(maxY) + 2;
        if (x1 < 0 || y1 < 0 || x0 > pose.width() || y0 > pose.height()) {
            return;
        }
        if (lens > 0) {
            // Through the scope, only what the lens shows is marked.
            double dx = (x0 + x1) / 2.0 - pose.width() / 2.0;
            double dy = (y0 + y1) / 2.0 - pose.height() / 2.0;
            if (dx * dx + dy * dy > (double) lens * lens) {
                return;
            }
        }
        int hue = body instanceof Enemy ? HOSTILE : body instanceof Player ? PERSON : OTHER;
        int colour = HoloChrome.argb(alpha, aimed ? HoloChrome.hot(hue, 0.35) : hue);
        int arm = Math.max(3, Math.min(10, (x1 - x0) / 4));
        corner(graphics, x0, y0, arm, 1, 1, colour);
        corner(graphics, x1, y0, arm, -1, 1, colour);
        corner(graphics, x0, y1, arm, 1, -1, colour);
        corner(graphics, x1, y1, arm, -1, -1, colour);
        double distance = body.position().distanceTo(player.position());
        String name = nameShown(body, player) ? body.getDisplayName().getString() : "CONTACT";
        String label = String.format(Locale.ROOT, "%s  %.0fm", name, distance);
        if (font.width(label) > 120) {
            label = font.plainSubstrByWidth(label, 118);
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x0, y0 - 8, 0);
        graphics.pose().scale(0.75f, 0.75f, 1.0f);
        graphics.drawString(font, label, 0, 0, colour, false);
        graphics.pose().popPose();
        // Health: what the client is told for every living thing it draws.
        float max = Math.max(1.0f, body.getMaxHealth());
        int barWidth = Math.max(12, x1 - x0);
        int filled = Math.round(barWidth * Math.max(0.0f, Math.min(1.0f, body.getHealth() / max)));
        graphics.fill(x0, y1 + 2, x0 + barWidth, y1 + 4, HoloChrome.argb(alpha / 3, 0x02121C));
        graphics.fill(x0, y1 + 2, x0 + filled, y1 + 4, colour);
        if (aimed) {
            int mx = (x0 + x1) / 2;
            int my = (y0 + y1) / 2;
            graphics.fill(mx - 1, my - 4, mx + 2, my - 3, colour);
            graphics.fill(mx - 1, my + 4, mx + 2, my + 5, colour);
            graphics.fill(mx - 4, my - 1, mx - 3, my + 2, colour);
            graphics.fill(mx + 4, my - 1, mx + 5, my + 2, colour);
            graphics.drawString(font, "TGT", x1 + 3, y0, colour, false);
        }
    }

    private static void corner(GuiGraphics graphics, int x, int y, int arm, int dx, int dy, int colour) {
        int ax = dx > 0 ? x : x - arm;
        graphics.fill(ax, y, ax + arm, y + 1, colour);
        int ay = dy > 0 ? y : y - arm;
        graphics.fill(x, ay, x + 1, ay + arm, colour);
    }
}
