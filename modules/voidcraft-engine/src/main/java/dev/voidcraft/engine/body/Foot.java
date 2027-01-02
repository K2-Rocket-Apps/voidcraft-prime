package dev.voidcraft.engine.body;

import dev.voidcraft.engine.contact.Strut;
import java.util.Objects;

/**
 * A landing foot or a landing pad of a body.
 *
 * @param in how far it has given way, in blocks
 */
public record Foot(Strut strut, double in) {

    public Foot {
        Objects.requireNonNull(strut, "strut");
        in = Math.min(strut.give(), Math.max(0.0, in));
    }

    /** How far it may still give way before it is crushed like any other block. */
    public double left() {
        return strut.give() - in;
    }

    /**
     * The dent a foot shows that is in this far, on top of what a crash did to it: the quarter it has got to, on the
     * face it points with.
     */
    public int dent(double wear) {
        int quarters = (int) Math.ceil(4.0 * (in + wear * (1.0 - strut.give())) - 1e-6);
        return CellDepth.of(strut.toward(), Math.min(3, quarters)).packed();
    }
}
