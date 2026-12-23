package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.contact.Strut;
import java.util.List;
import java.util.Objects;

/** One body of a scene, by a name that no other body of the scene has, with the landing feet she has, if any. */
public record LabBody(String name, BodyKind kind, LabHull hull, BodyMotion motion, List<Strut> struts) {

    public LabBody {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(motion, "motion");
        struts = List.copyOf(struts);
        if (name.contains("/")) {
            throw new IllegalArgumentException("the judge uses / for the pieces of a ship, so no ship may have it: "
                    + name);
        }
    }

    public static LabBody ship(String name, LabHull hull, BodyMotion motion) {
        return new LabBody(name, BodyKind.HULL, hull, motion, List.of());
    }
}
