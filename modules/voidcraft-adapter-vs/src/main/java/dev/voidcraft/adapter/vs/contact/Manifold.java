package dev.voidcraft.adapter.vs.contact;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;

final class Manifold {
    static final class Body {
        final Vector3d p, origin, v, spin;
        final Matrix3d inverse, I;
        final Quaterniond q;
        final double mass;

        Body(
                Vector3dc p,
                Vector3dc origin,
                Quaterniondc q,
                Vector3dc v,
                Vector3dc spin,
                double m,
                Matrix3dc tensor) {
            this.p = new Vector3d(p);
            this.origin = new Vector3d(origin);
            this.v = new Vector3d(v);
            this.spin = new Vector3d(spin);
            this.q = new Quaterniond(q);
            mass = m;
            // Classic supplies a scalar inertia. Rotating an identity multiple
            // introduces roundoff on every reconstruction of a surviving hull.
            if (tensor.m00() == tensor.m11() && tensor.m11() == tensor.m22()
                    && tensor.m01() == 0 && tensor.m02() == 0 && tensor.m10() == 0
                    && tensor.m12() == 0 && tensor.m20() == 0 && tensor.m21() == 0) {
                I = new Matrix3d(tensor);
            } else {
                Matrix3d rotation = new Matrix3d().rotation(q);
                I = rotation.mul(tensor, new Matrix3d()).mul(rotation.transpose());
            }
            inverse = I.invert(new Matrix3d());
        }

        double energy() {
            return .5 * (mass * v.lengthSquared() + spin.dot(I.transform(spin, new Vector3d())));
        }
    }

    static final class Node {
        final ContactMaterial.Cell c;
        Vector3d center, size, shift;
        final double price;

        double radius(Vector3d axis, Vector3d[] axes, int start) {
            expand();
            return .5
                    * (size.x * Math.abs(axis.dot(axes[start]))
                            + size.y * Math.abs(axis.dot(axes[start + 1]))
                            + size.z * Math.abs(axis.dot(axes[start + 2])));
        }

        double left;

        Node(ContactMaterial.Cell c) {
            this(c, false);
        }

        Node(ContactMaterial.Cell c, boolean deferred) {
            this.c = c;
            price = left = c.cost();
            if (!deferred) expand();
        }

        // Mutable geometry belongs to the physics thread. A read of the
        // immutable terrain directory on the server must never expand it.
        void expand() {
            if (center != null) return;
            center = new Vector3d();
            size = new Vector3d(c.width(0), c.width(1), c.width(2));
            shift = new Vector3d(c.shift(0), c.shift(1), c.shift(2));
        }

        void place(Body b) {
            expand();
            center.set(c.x() + .5, c.y() + .5, c.z() + .5).sub(b.origin).add(shift).rotate(b.q);

            center.add(b.p);
        }
    }

    final Node[] left, right;
    final int lx, ly, lz, nx, ny, nz;
    final Vector3d[] axes = new Vector3d[15];
    final double[] span = new double[15];

    Manifold(List<ContactMaterial.Cell> cells) {
        this(cells, false);
    }

    Manifold(List<ContactMaterial.Cell> cells, boolean terrain) {

        left = cells.stream().filter(c -> c.side() == 0).map(Node::new).toArray(Node[]::new);
        right = cells.stream().filter(c -> c.side() == 1).map(c -> new Node(c, terrain)).toArray(Node[]::new);
        var xs = java.util.Arrays.stream(right).mapToInt(x -> x.c.x()).summaryStatistics();
        var ys = java.util.Arrays.stream(right).mapToInt(x -> x.c.y()).summaryStatistics();
        var zs = java.util.Arrays.stream(right).mapToInt(x -> x.c.z()).summaryStatistics();
        lx = xs.getMin();
        ly = ys.getMin();
        lz = zs.getMin();
        if (right.length == 0) throw new IllegalArgumentException("missing second body");
        nx = Math.toIntExact((long) xs.getMax() - lx + 1);
        ny = Math.toIntExact((long) ys.getMax() - ly + 1);
        nz = Math.toIntExact((long) zs.getMax() - lz + 1);
        for (int i = 0; i < 15; i++) axes[i] = new Vector3d();
    }

    // The start and end separating axes need independent scratch, not duplicate cells.
    Manifold(Manifold original) {
        left = original.left;
        right = original.right;
        lx = original.lx;
        ly = original.ly;
        lz = original.lz;
        nx = original.nx;
        ny = original.ny;
        nz = original.nz;
        for (int i = 0; i < 15; i++) axes[i] = new Vector3d();
    }

    int index(int x, int y, int z) {
        return (x * ny + y) * nz + z;
    }

    void axes(Body a, Body b) {
        axes(a.q, b.q);
    }

    void axes(Quaterniondc a, Quaterniondc b) {
        for (int i = 0; i < 6; i++) axes[i].zero().setComponent(i % 3, 1).rotate(i < 3 ? a : b);
        for (int i = 0; i < 9; i++) axes[i / 3].cross(axes[3 + i % 3], axes[6 + i]);
        for (int i = 0; i < 15; i++) {
            span[i] = 0;
            if (axes[i].lengthSquared() < 1e-12) continue;
            axes[i].normalize();
            for (int k = 0; k < 6; k++) span[i] += .5 * Math.abs(axes[k].dot(axes[i]));
        }
    }
}
