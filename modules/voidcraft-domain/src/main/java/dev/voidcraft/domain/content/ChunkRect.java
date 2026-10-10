package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.SpaceObject;

/**
 * An inclusive rectangle of chunk columns: the chunks an object's blocks can be in.
 *
 * @param minX the lowest chunk {@code x}
 * @param minZ the lowest chunk {@code z}
 * @param maxX the highest chunk {@code x}
 * @param maxZ the highest chunk {@code z}
 */
record ChunkRect(int minX, int minZ, int maxX, int maxZ) {

    /**
     * @param centreX an object's centre block {@code x}
     * @param centreZ its centre block {@code z}
     * @param radiusMetres its radius
     * @return the chunk columns a cube of that radius about the centre touches
     */
    static ChunkRect around(int centreX, int centreZ, long radiusMetres) {
        int radius = (int) radiusMetres;
        return new ChunkRect(Math.floorDiv(centreX - radius, 16), Math.floorDiv(centreZ - radius, 16),
                Math.floorDiv(centreX + radius, 16), Math.floorDiv(centreZ + radius, 16));
    }

    /**
     * @param object an object, with the geometry it is built at
     * @return the chunk columns its blocks can be in
     */
    static ChunkRect of(SpaceObject object) {
        return around((int) Math.floor(object.position().x()), (int) Math.floor(object.position().z()),
                object.radiusMetres());
    }

    /** @return how many chunk columns it holds */
    int count() {
        return (maxX - minX + 1) * (maxZ - minZ + 1);
    }
}
