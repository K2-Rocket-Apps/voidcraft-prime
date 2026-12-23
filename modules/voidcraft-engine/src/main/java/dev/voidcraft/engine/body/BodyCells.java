package dev.voidcraft.engine.body;

import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** The cells a body is built from. It never changes once built, so one ship's cells can serve many bodies. */
public final class BodyCells {

    private final SortedMap<Long, CellSection> sections;
    private final int count;

    private BodyCells(SortedMap<Long, CellSection> sections, int count) {
        this.sections = sections;
        this.count = count;
    }

    /** How many cells there are. */
    public int count() {
        return count;
    }

    /** The material row of a cell, or 0 when the cell is empty. */
    public int materialAt(int x, int y, int z) {
        CellSection section = sections.get(CellSection.key(x, y, z));
        return section == null ? 0 : section.material[CellSection.index(x, y, z)] & 0xFFFF;
    }

    /** Every cell in cell order: section by section, and in a section by y, then z, then x. */
    public void forEach(CellVisitor visitor) {
        visit(sections, visitor);
    }

    SortedMap<Long, CellSection> copyOfSections() {
        SortedMap<Long, CellSection> copy = new TreeMap<>();
        sections.forEach((key, section) -> copy.put(key, section.copy()));
        return copy;
    }

    static void visit(SortedMap<Long, CellSection> sections, CellVisitor visitor) {
        for (Map.Entry<Long, CellSection> entry : sections.entrySet()) {
            long key = entry.getKey();
            int x = CellSection.firstX(key);
            int y = CellSection.firstY(key);
            int z = CellSection.firstZ(key);
            short[] material = entry.getValue().material;
            for (int index = 0; index < material.length; index++) {
                if (material[index] != 0) {
                    visitor.visit(x + (index & 15), y + (index >> 8), z + (index >> 4 & 15), material[index] & 0xFFFF);
                }
            }
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Collects cells. A cell put twice keeps the last material. */
    public static final class Builder {

        private final SortedMap<Long, CellSection> sections = new TreeMap<>();
        private int count;

        private Builder() {
        }

        public Builder put(int x, int y, int z, int material) {
            if (material <= 0 || material > 0xFFFF) {
                throw new IllegalArgumentException("material row " + material + " at " + x + ", " + y + ", " + z);
            }
            CellSection section = sections.computeIfAbsent(CellSection.key(x, y, z), key -> new CellSection());
            int before = section.count;
            section.put(CellSection.index(x, y, z), material);
            count += section.count - before;
            return this;
        }

        /** Fills a box, both corners included. */
        public Builder box(int x0, int y0, int z0, int x1, int y1, int z1, int material) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        put(x, y, z, material);
                    }
                }
            }
            return this;
        }

        public BodyCells build() {
            SortedMap<Long, CellSection> copy = new TreeMap<>();
            sections.forEach((key, section) -> copy.put(key, section.copy()));
            return new BodyCells(copy, count);
        }
    }
}
