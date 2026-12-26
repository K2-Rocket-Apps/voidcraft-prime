package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.hud.TacticalOverlay;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The seated Tactical view's line of sight: whether the eye can see a believed position directly, or
 * whether something solid — most often the operator's own hull — is in the way (ADR-0066 D5).
 *
 * <p>It is a short ray through the client's own already-loaded level, the same test the game uses to
 * decide what the crosshair is on. Valkyrien Skies replaces {@code Level.clip} with a version that also
 * hits ship blocks — every ship's, the target's own hull included. So a hit counts only when the block
 * belongs to the ship carrying the operator ({@link #occludes}): a ship in plain sight within reach would
 * otherwise be ghosted as "through hull" by its own plating and lose its lead pip. Which ship owns the hit
 * block, and which carries the player, is asked of the
 * {@link ClientShipEngine}, so this class still names no Valkyrien Skies type. The ray uses
 * visual shapes, so glass — a bridge window — does not block: a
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
    private Optional<Long> observerShip = Optional.empty();

    /**
     * Points the test at this frame's eye, aboard the ship carrying the operator.
     *
     * @param eyePosition the camera position the overlay projects from
     * @param carryingShip the ship the operator is aboard, empty when none — then nothing occludes
     * @return this test
     */
    public OverlayLineOfSight from(Vec3 eyePosition, Optional<Long> carryingShip) {
        this.eye = eyePosition;
        this.observerShip = Objects.requireNonNull(carryingShip, "carryingShip");
        return this;
    }

    /**
     * Whether what the ray hit first hides the believed position: only a block of the observer's own
     * hull does. Open space, world terrain, and any other ship's blocks — the target's own hull above
     * all, which the ray reaches whenever the target is inside {@link #REACH_METRES} — do not.
     *
     * @param hitBlock whether the ray hit a block at all
     * @param hitShip the ship owning the hit block, empty for a world block or no hit
     * @param observerShip the ship carrying the operator, empty when none
     * @return true when the mark should be drawn as seen through the operator's own hull
     */
    static boolean occludes(boolean hitBlock, Optional<Long> hitShip, Optional<Long> observerShip) {
        return hitBlock && observerShip.isPresent() && hitShip.equals(observerShip);
    }

    @Override
    public boolean blocked(double worldX, double worldY, double worldZ) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || observerShip.isEmpty()) {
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
        boolean hitBlock = hit.getType() == HitResult.Type.BLOCK;
        // A ship block comes back at its level-stored (shipyard) position, which is what the ownership
        // lookup takes; a world block is owned by no ship.
        Optional<Long> hitShip = hitBlock
                ? ClientShips.engine().shipOwningPlacedBlock(minecraft.level, hit.getBlockPos())
                : Optional.empty();
        return occludes(hitBlock, hitShip, observerShip);
    }
}
