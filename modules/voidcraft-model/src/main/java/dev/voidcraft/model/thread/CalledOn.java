package dev.voidcraft.model.thread;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The threads a Ship API type or operation may be called from.
 *
 * <p>ADR-0002 requires thread ownership to be explicit wherever it applies, and the harness that
 * proved its tick model was single threaded on purpose — it could prove ordering and ownership
 * rules but not the Java memory model. This annotation is the ownership half of that, expressed
 * where a caller reads it. It is retained at runtime so a test can assert that every port declares
 * one, rather than trusting that every future port author remembered.
 *
 * <p>It is documentation with a gate behind it, not enforcement: nothing checks the calling thread
 * at runtime. Issue #7 owns the concurrency tests that do.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface CalledOn {

    /**
     * The permitted threads.
     *
     * @return one or more roles; an empty array is meaningless and a test refuses it
     */
    ThreadRole[] value();
}
