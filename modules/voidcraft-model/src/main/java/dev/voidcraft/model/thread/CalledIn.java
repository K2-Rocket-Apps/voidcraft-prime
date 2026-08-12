package dev.voidcraft.model.thread;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The server tick phases a Ship API operation may be performed in.
 *
 * <p>ADR-0002's ordering guarantees are the reason the tick model works: structure changes only in
 * P2 and P8, system state only in P5, P6, and P8, lifecycle only in P0 and P8. A port method that
 * mutates the world is legal in one phase and a specification violation in the other ten, and this
 * annotation is where a caller finds that out.
 *
 * <p>Retained at runtime so a test can assert that every mutating port operation declares a phase.
 * Like {@link CalledOn}, it does not enforce at runtime; the tick driver in
 * {@code voidcraft-application} owns that, and ADR-0002 already makes entering a phase out of
 * sequence an error rather than a warning.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface CalledIn {

    /**
     * The permitted phases.
     *
     * @return one or more phases; an empty array is meaningless and a test refuses it
     */
    TickPhase[] value();
}
