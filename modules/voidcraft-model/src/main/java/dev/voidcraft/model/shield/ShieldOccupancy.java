package dev.voidcraft.model.shield;

/**
 * Where an impact sits relative to the configured field box, after the point is expressed in
 * half-extent-normalised model coordinates.
 */
public enum ShieldOccupancy {

    /** Strictly inside the box, off the surface band. */
    INTERIOR,

    /** On the surface band (within the configured epsilon of a face). */
    SURFACE,

    /** Outside the box, still within the configured far-field bound. */
    EXTERIOR
}
