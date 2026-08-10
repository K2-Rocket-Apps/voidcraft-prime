package dev.voidcraft.verification.issue1

import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.bodies.properties.BodyInertia
import org.valkyrienskies.core.api.bodies.properties.BodyTransform
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.mod.api.positionToShip
import org.valkyrienskies.mod.api.positionToWorld

internal object StableVsApiProbe {
    fun shipStateAndTransforms(
        ship: Ship,
        positionInModel: Vector3dc,
        positionInWorld: Vector3dc,
        directionInModel: Vector3dc,
        directionInWorld: Vector3dc
    ) {
        val current: BodyTransform = ship.transform
        val previous: BodyTransform = ship.prevTickTransform

        val worldPosition = current.toWorld.transformPosition(positionInModel, Vector3d())
        val modelPosition = current.toModel.transformPosition(positionInWorld, Vector3d())
        val worldDirection = current.toWorld.transformDirection(directionInModel, Vector3d())
        val modelDirection = current.toModel.transformDirection(directionInWorld, Vector3d())
        val facadeWorldPosition = ship.positionToWorld(positionInModel, Vector3d())
        val facadeModelPosition = ship.positionToShip(positionInWorld, Vector3d())

        consume(
            ship.id,
            ship.slug,
            ship.chunkClaim,
            ship.chunkClaimDimension,
            ship.worldAABB,
            ship.shipAABB,
            ship.activeChunksSet,
            current.position,
            current.positionInModel,
            current.rotation,
            current.scaling,
            current.toWorld,
            current.toModel,
            previous.position,
            ship.shipToWorld,
            ship.worldToShip,
            ship.velocity,
            ship.angularVelocity,
            worldPosition,
            modelPosition,
            worldDirection,
            modelDirection,
            facadeWorldPosition,
            facadeModelPosition
        )
    }

    @GameTickOnly
    @Suppress("DEPRECATION")
    fun serverInertia(ship: ServerShip) {
        // The getter is stable, but its declared ShipInertiaData return type is
        // deprecated. Upcast immediately to the replacement BodyInertia contract.
        val inertia: BodyInertia = ship.inertiaData
        consume(inertia.mass, inertia.centerOfMass, inertia.inertiaTensor, ship.isStatic)
    }

    @PhysTickOnly
    fun physicsAndForces(
        ship: PhysShip,
        forceInWorld: Vector3dc,
        forceInModel: Vector3dc,
        forceInBody: Vector3dc,
        torqueInWorld: Vector3dc,
        torqueInModel: Vector3dc,
        torqueInBody: Vector3dc,
        positionInWorld: Vector3dc,
        positionInModel: Vector3dc,
        offsetInBody: Vector3dc
    ) {
        consume(ship.mass, ship.momentOfInertia)
        ship.applyWorldForce(forceInWorld, positionInWorld)
        ship.applyWorldTorque(torqueInWorld)
        ship.applyModelForce(forceInModel, positionInModel)
        ship.applyModelTorque(torqueInModel)
        ship.applyWorldForceToModelPos(forceInWorld, positionInModel)
        ship.applyBodyForce(forceInBody, offsetInBody)
        ship.applyBodyTorque(torqueInBody)
        ship.applyWorldForceToBodyPos(forceInWorld, offsetInBody)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun consume(vararg values: Any?) = Unit
}
