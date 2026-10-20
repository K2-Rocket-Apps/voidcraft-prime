package dev.voidcraft.client.seat.holo;

/**
 * The named conversion from a chair's seat-local space to its ship's own block space (ADR-0131 D3).
 *
 * <p>Seat-local is {@link HoloRigLayout}'s: metres from the middle of the chair's floor cell, {@code +x} to the
 * seated pilot's right, {@code +y} up, {@code +z} the way the chair faces. Ship space is the block space the
 * chair's level stores it in (for a Valkyrien Skies ship, her shipyard), where the client's ship transform carries
 * a point on to the world. A chair faces one horizontal axis, so the conversion is a quarter-turn and a shift.
 *
 * <p>In block space a chair facing {@code (fx, 0, fz)} has its pilot's right hand along {@code (-fz, 0, fx)}:
 * facing south ({@code +z}) the right hand points west ({@code -x}).
 *
 * @param x the chair's lower cell, x
 * @param y the chair's lower cell, y
 * @param z the chair's lower cell, z
 * @param facingX the chair's facing, x: -1, 0 or 1
 * @param facingZ the chair's facing, z: -1, 0 or 1
 */
public record SeatFrame(int x, int y, int z, int facingX, int facingZ) {

    public SeatFrame {
        if (Math.abs(facingX) + Math.abs(facingZ) != 1) {
            throw new IllegalArgumentException("a chair faces one horizontal axis");
        }
    }

    /**
     * Carries a seat-local point to ship block space.
     *
     * @param local seat-local x, y, z
     * @param out receives ship-space x, y, z
     */
    public void toShip(double[] local, double[] out) {
        double right = local[0];
        double up = local[1];
        double forward = local[2];
        out[0] = x + 0.5 + forward * facingX - right * facingZ;
        out[1] = y + up;
        out[2] = z + 0.5 + forward * facingZ + right * facingX;
    }

    /**
     * Carries a seat-local direction to ship block space: the quarter-turn without the shift.
     *
     * @param local seat-local direction
     * @param out receives the ship-space direction
     */
    public void directionToShip(double[] local, double[] out) {
        double right = local[0];
        double up = local[1];
        double forward = local[2];
        out[0] = forward * facingX - right * facingZ;
        out[1] = up;
        out[2] = forward * facingZ + right * facingX;
    }
}
