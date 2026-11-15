package dev.voidcraft.model.planet;

import dev.voidcraft.model.space.WorldVector;

/** A cube face in texture order, with a proper physical basis (chart X, up, chart Z). No texture flips. */
public enum CubeFace {
    POS_X(0, 0, 1, 1, 0, 0, 0, 1, 0),
    NEG_X(0, 0, 1, -1, 0, 0, 0, -1, 0),
    POS_Y(1, 0, 0, 0, 1, 0, 0, 0, 1),
    NEG_Y(1, 0, 0, 0, -1, 0, 0, 0, -1),
    POS_Z(1, 0, 0, 0, 0, 1, 0, -1, 0),
    NEG_Z(1, 0, 0, 0, 0, -1, 0, 1, 0);

    private final WorldVector u;
    private final WorldVector normal;
    private final WorldVector v;

    CubeFace(int ux, int uy, int uz, int nx, int ny, int nz, int vx, int vy, int vz) {
        u = new WorldVector(ux, uy, uz);
        normal = new WorldVector(nx, ny, nz);
        v = new WorldVector(vx, vy, vz);
    }

    /** @return chart +X expressed on body axes (not an absolute world direction) */
    public WorldVector u() { return u; }

    /** @return the outward normal expressed on body axes */
    public WorldVector normal() { return normal; }

    /** @return chart +Z expressed on body axes */
    public WorldVector v() { return v; }

    /** Canonical radial projection uses X, then Y, then Z on ties. The centre has no face. */
    public static CubeFace of(WorldVector bodyPoint) {
        double x = Math.abs(bodyPoint.x());
        double y = Math.abs(bodyPoint.y());
        double z = Math.abs(bodyPoint.z());
        if (Math.max(x, Math.max(y, z)) == 0) {
            throw new IllegalArgumentException("the body centre has no surface address");
        }
        if (x >= y && x >= z) {
            return bodyPoint.x() >= 0 ? POS_X : NEG_X;
        }
        if (y >= z) {
            return bodyPoint.y() >= 0 ? POS_Y : NEG_Y;
        }
        return bodyPoint.z() >= 0 ? POS_Z : NEG_Z;
    }
}
