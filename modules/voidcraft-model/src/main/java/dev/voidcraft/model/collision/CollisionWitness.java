package dev.voidcraft.model.collision;

import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-owned contact evidence for one physics step and one voxel pair. All normal vectors point
 * from body B toward body A. Positions are metres and impulse is kg·m/s.
 */
public record CollisionWitness(DimensionKey dimension, Body bodyA, Target bodyB, WorldPoint point,
        WorldVector normal, double stepFraction, double closingSpeed, Optional<WorldVector> engineImpulse,
        Confidence confidence, Engine engine, Provenance provenance, double separationMetres) {

    public enum Confidence { MEASURED, CORROBORATED }

    public enum Provenance { SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE }

    /** Configuration at launch and Valkyrien Skies version as reported by the loader. */
    public record Engine(String configuredBackend, String version) {
        public Engine {
            Objects.requireNonNull(configuredBackend);
            Objects.requireNonNull(version);
            if (configuredBackend.isBlank() || version.isBlank()) {
                throw new IllegalArgumentException("collision engine provenance is required");
            }
        }
    }

    public enum Geometry { TERRAIN, SHIP, SHIELD_SHELL }

    public sealed interface Target permits Body, Terrain {
        Geometry geometry();
    }

    public record Sample(ShipKinematics kinematics, ActuatorGeneration actuatorGeneration, long frameVersion,
            long callback,
            long capturedNanos) {
        public Sample {
            Objects.requireNonNull(kinematics);
            Objects.requireNonNull(actuatorGeneration);
            if (frameVersion <= 0 || callback <= 0 || kinematics.physTickIndex() <= 0) {
                throw new IllegalArgumentException("collision sample needs a positive frame and step");
            }
        }
    }

    /** The reaction estimate excludes the known applied wrench and gravity. */
    public record Body(Sample before, Sample beforeResponse, Sample after, ShipFrame contactFrame, BlockCell cell,
            ModelPoint point, ModelVector normal,
            WorldVector preContactPointVelocity, Optional<WorldVector> derivedImpulse) implements Target {
        public Body {
            Objects.requireNonNull(before);
            Objects.requireNonNull(beforeResponse);
            Objects.requireNonNull(after);
            Objects.requireNonNull(contactFrame);
            Objects.requireNonNull(cell);
            Objects.requireNonNull(point);
            Objects.requireNonNull(normal);
            Objects.requireNonNull(preContactPointVelocity);
            Objects.requireNonNull(derivedImpulse);
            if ((!before.equals(beforeResponse) && !consecutive(before, beforeResponse))
                    || !consecutive(beforeResponse, after)
                    || !contactFrame.dimension().equals(before.kinematics.frame().dimension())
                    || !contactFrame.isUnitScale() || Math.abs(normal.length() - 1) > 1.0e-8) {
                throw new IllegalArgumentException("inconsistent collision body window");
            }
        }

        private static boolean consecutive(Sample first, Sample second) {
            return first.kinematics.ship().equals(second.kinematics.ship())
                    && first.kinematics.frame().dimension().equals(second.kinematics.frame().dimension())
                    && second.kinematics.physTickIndex() - first.kinematics.physTickIndex() == 1
                    && second.callback > first.callback && second.capturedNanos - first.capturedNanos >= 0
                    && second.frameVersion >= first.frameVersion
                    && second.kinematics.sourceTick().tick() >= first.kinematics.sourceTick().tick();
        }

        @Override public Geometry geometry() { return Geometry.SHIP; }
    }

    public record Terrain(BlockCell cell, int stateId) implements Target {
        public Terrain {
            Objects.requireNonNull(cell);
            if (stateId < 0) {
                throw new IllegalArgumentException("negative block state id");
            }
        }

        @Override public Geometry geometry() { return Geometry.TERRAIN; }
    }

    public CollisionWitness {
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(bodyA);
        Objects.requireNonNull(bodyB);
        Objects.requireNonNull(point);
        Objects.requireNonNull(normal);
        Objects.requireNonNull(engineImpulse);
        Objects.requireNonNull(confidence);
        Objects.requireNonNull(engine);
        Objects.requireNonNull(provenance);
        if (!Double.isFinite(separationMetres) || Math.abs(normal.length() - 1) > 1.0e-8
                || !(stepFraction >= 0 && stepFraction <= 1)
                || !(closingSpeed > 0 && Double.isFinite(closingSpeed))
                || !bodyA.before.kinematics.frame().dimension().equals(dimension)
                || !sameContact(bodyA, point, normal)) {
            throw new IllegalArgumentException("invalid collision witness");
        }
        if (bodyB instanceof Body other && (!other.before.kinematics.frame().dimension().equals(dimension)
                || other.before.kinematics.ship().ship().value() <= bodyA.before.kinematics.ship().ship().value()
                || other.before.callback != bodyA.before.callback || other.after.callback != bodyA.after.callback
                || other.beforeResponse.callback != bodyA.beforeResponse.callback
                || !sameContact(other, point, normal))) {
            throw new IllegalArgumentException("collision bodies must share a step and be ordered by ship identity");
        }
    }

    private static boolean sameContact(Body body, WorldPoint point, WorldVector normal) {
        return body.contactFrame.toWorld(body.point).minus(point).length() <= 1.0e-6
                && body.contactFrame.toWorld(body.normal).minus(normal).length() <= 1.0e-8;
    }

    /** Residual between two free bodies' derived impulses. */
    public Optional<WorldVector> impulseResidual() {
        return bodyB instanceof Body other
                ? bodyA.derivedImpulse.flatMap(a -> other.derivedImpulse.map(a::plus)) : Optional.empty();
    }
}
