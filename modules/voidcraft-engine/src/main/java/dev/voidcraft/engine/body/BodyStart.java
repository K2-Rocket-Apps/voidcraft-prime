package dev.voidcraft.engine.body;

import dev.voidcraft.engine.contact.Strut;
import java.util.List;
import java.util.Objects;

/**
 * Everything a region is told about a body when it is added.
 *
 * @param loads  what she carries that is not a cell
 * @param struts the cells that are landing feet or landing pads; the solver does not use them yet
 */
public record BodyStart(BodyId id, BodyKind kind, BodyCells cells, BodyMotion motion, List<CarriedLoad> loads,
        List<Strut> struts) {

    public BodyStart {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(motion, "motion");
        loads = List.copyOf(loads);
        struts = List.copyOf(struts);
        if (cells.count() == 0) {
            throw new IllegalArgumentException(id + " has no cells");
        }
    }

    public static BodyStart hull(BodyId id, BodyCells cells, BodyMotion motion) {
        return new BodyStart(id, BodyKind.HULL, cells, motion, List.of(), List.of());
    }
}
