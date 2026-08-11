// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: reflection is still a boundary crossing.
package dev.voidcraft.domain.reflect;

/** Illustrative domain helper that reaches VS through a class name string. */
public final class ReflectiveVsLookup {

    public Class<?> lookup() throws ClassNotFoundException {
        return Class.forName("org.valkyrienskies.mod.common.ValkyrienSkiesMod");
    }
}
