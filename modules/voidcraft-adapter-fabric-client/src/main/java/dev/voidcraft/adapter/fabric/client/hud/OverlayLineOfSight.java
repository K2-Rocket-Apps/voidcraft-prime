package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.client.hud.TacticalOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The seated Tactical view's line of sight: whether the eye can see a believed position directly, or
 * whether something solid — most often the operator's own hull — is in the way (ADR-0065 D5).
 *
 * <p>It is a short ray through the client's own already-loaded level, the same test the game uses to
 * decide what the crosshair is on. Valkyrien Skies replaces {@code Level.clip} with a version that also
 * hits ship blocks, so a bulkhead of the operator's own hull counts, without this class naming a
 * Valkyrien Skies type. The ray uses visual shapes, so glass — a bridge window — does not block: a
 * contact seen through a window is in sight. It starts {@link #SKIP_METRES} from the eye so the console
 * the operator sits at does not count, and stops at {@link #REACH_METRES}: the question is whether the
 * view is looking out of the hull, not whether a distant hill hides a ship kilometres away.
 *
 * <p>This is presentation only. It decides how faintly a mark is drawn, never whether the server
 * discloses anything.
 */
public final class OverlayLineOfSight implements TacticalOverlay.LineOfSight {

    /** How far from the eye the ray starts: past the console the operator is seated at. */
    static final double SKIP_METRES = 1.5;

    /** How far the ray reaches: past any hull an operator could be seated inside. */
    static final double REACH_METRES = 64.0;

    private Vec3 eye = Vec3.ZERO;

    /**
     * Points the test at this frame's eye.
     *
     * @param eyePosition the camera position the overlay projects from
     * @return this test
     */
    public OverlayLineOfSight from(Vec3 eyePosition) {
        this.eye = eyePosition;
        return this;
    }

    @Override
    public boolean blocked(double worldX, double worldY, double worldZ) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return false;
        }
        double dx = worldX - eye.x;
        double dy = worldY - eye.y;
        double dz = worldZ - eye.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(distance > SKIP_METRES)) {
            return false;
        }
        double reach = Math.min(distance, REACH_METRES);
        Vec3 start = eye.add(dx / distance * SKIP_METRES, dy / distance * SKIP_METRES, dz / distance * SKIP_METRES);
        Vec3 end = eye.add(dx / distance * reach, dy / distance * reach, dz / distance * reach);
        BlockHitResult hit = minecraft.level.clip(new ClipContext(
                start, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, minecraft.player));
        return hit.getType() == HitResult.Type.BLOCK;
    }
}
