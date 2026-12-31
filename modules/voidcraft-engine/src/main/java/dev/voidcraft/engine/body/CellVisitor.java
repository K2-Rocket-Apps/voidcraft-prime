package dev.voidcraft.engine.body;

/** Is called for one cell of a body: its numbers, and the number of its row in the material table. */
@FunctionalInterface
public interface CellVisitor {

    void visit(int x, int y, int z, int material);
}
