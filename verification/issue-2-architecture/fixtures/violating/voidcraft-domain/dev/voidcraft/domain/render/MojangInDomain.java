// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a rendering library type inside a simulation module.
package dev.voidcraft.domain.render;

import com.mojang.blaze3d.vertex.PoseStack;

/** Illustrative domain class that reaches for a rendering type. */
public final class MojangInDomain {

    public int stackDepth(PoseStack stack) {
        return stack.hashCode();
    }
}
