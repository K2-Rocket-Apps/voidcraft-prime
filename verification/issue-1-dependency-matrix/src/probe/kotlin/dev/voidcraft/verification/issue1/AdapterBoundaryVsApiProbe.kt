package dev.voidcraft.verification.issue1

import org.joml.Quaterniondc
import org.joml.Vector3dc
import org.valkyrienskies.core.api.VsBeta
import org.valkyrienskies.core.api.bodies.properties.BodyKinematics
import org.valkyrienskies.core.api.bodies.properties.BodyTransform
import org.valkyrienskies.core.api.event.ListenableEvent
import org.valkyrienskies.core.api.events.MergeEvent
import org.valkyrienskies.core.api.events.PhysTickEvent
import org.valkyrienskies.core.api.events.ShipLoadEvent
import org.valkyrienskies.core.api.events.ShipLoadEventClient
import org.valkyrienskies.core.api.events.ShipUnloadEventClient
import org.valkyrienskies.core.api.events.SplitEvent
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.ShipPhysicsListener
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.ServerShipWorld
import org.valkyrienskies.core.api.world.connectivity.ConnectionStatus
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.mod.api.VsApi

internal object AdapterBoundaryVsApiProbe {
    @OptIn(VsBeta::class)
    fun betaKinematics(
        api: VsApi,
        ship: Ship,
        velocity: Vector3dc,
        angularVelocity: Vector3dc
    ) {
        val current: BodyKinematics = ship.kinematics
        val recreated = api.newBodyKinematics(velocity, angularVelocity, current.transform)
        val rebuilt = api.newBodyKinematicsBuilder().from(current).build()
        val rebuiltTransform: BodyTransform = api.transformFactory.newBuilder(ship.transform).build()
        consume(current, recreated, rebuilt, rebuiltTransform)
    }

    @GameTickOnly
    @OptIn(VsBeta::class)
    fun betaLifecycleAndConnectivityEvents(
        api: VsApi,
        shipLoad: ShipLoadEvent,
        clientLoad: ShipLoadEventClient,
        clientUnload: ShipUnloadEventClient,
        split: SplitEvent,
        merge: MergeEvent
    ) {
        val serverLoadSource: ListenableEvent<ShipLoadEvent> = api.shipLoadEvent
        val clientLoadSource: ListenableEvent<ShipLoadEventClient> = api.shipLoadEventClient
        val clientUnloadSource: ListenableEvent<ShipUnloadEventClient> = api.shipUnloadEventClient
        val splitSource: ListenableEvent<SplitEvent> = api.splitEvent
        val mergeSource: ListenableEvent<MergeEvent> = api.mergeEvent

        consume(
            serverLoadSource,
            clientLoadSource,
            clientUnloadSource,
            splitSource,
            mergeSource,
            shipLoad.ship.id,
            clientLoad.ship.id,
            clientUnload.ship.id,
            split.wasPocket,
            split.oldRoot,
            split.newRootA,
            split.newRootB,
            split.voxelType,
            split.dimensionId,
            merge.stillPocket,
            merge.oldRootA,
            merge.oldRootB,
            merge.newRoot,
            merge.voxelType,
            merge.dimensionId
        )
    }

    @PhysTickOnly
    @OptIn(VsBeta::class)
    fun betaPhysicsEvent(api: VsApi, event: PhysTickEvent) {
        val source: ListenableEvent<PhysTickEvent> = api.physTickEvent
        consume(source, event.world, event.delta)
    }

    @OptIn(VsBeta::class)
    fun betaAttachmentRegistration(api: VsApi) {
        val registration = api.newAttachmentRegistrationBuilder(ProbeAttachment::class.java)
            .key("voidcraft:issue-1-probe")
            .useTransientSerializer()
            .build()
        api.registerAttachment(registration)
    }

    @GameTickOnly
    @OptIn(VsBeta::class)
    fun betaLoadedShipAttachments(ship: LoadedServerShip) {
        val existing = ship.getAttachment(ProbeAttachment::class.java)
        val replaced = ship.setAttachment(ProbeAttachment(ship.id))
        val removed = ship.removeAttachment(ProbeAttachment::class.java)
        consume(existing, replaced, removed, ship.getAllAttachments())
    }

    @GameTickOnly
    @Suppress("UnstableApiUsage")
    fun experimentalUnsafeTransform(
        api: VsApi,
        ship: ServerShip,
        positionInWorld: Vector3dc,
        rotation: Quaterniondc,
        scaling: Vector3dc,
        positionInModel: Vector3dc
    ) {
        val transform = api.newBodyTransform(positionInWorld, rotation, scaling, positionInModel)
        ship.unsafeSetTransform(transform)
    }

    @GameTickOnly
    @Suppress("UnstableApiUsage")
    fun experimentalConnectivity(world: ServerShipWorld, dimensionId: DimensionId) {
        val solid: ConnectionStatus = world.isConnectedBySolid(0, 0, 0, 1, 0, 0, dimensionId)
        val air: ConnectionStatus = world.isConnectedByAir(0, 0, 0, 1, 0, 0, dimensionId)
        consume(solid, air)
    }

    @PhysTickOnly
    @Suppress("UnstableApiUsage")
    fun experimentalPhysicsState(ship: PhysShip) {
        consume(
            ship.centerOfMass,
            ship.isSleeping,
            ship.liquidOverlap,
            ship.buoyantFactor,
            ship.doFluidDrag
        )
    }

    @PhysTickOnly
    @OptIn(VsBeta::class)
    internal class PhysicsListener : ShipPhysicsListener {
        override fun physTick(physShip: PhysShip, physLevel: PhysLevel) {
            AdapterBoundaryVsApiProbe.consume(
                physLevel.dimension,
                physLevel.getShipById(physShip.id)
            )
        }

        override fun physTick(physShip: PhysShip, physLevel: PhysLevel, delta: Double) {
            AdapterBoundaryVsApiProbe.consume(delta)
            physTick(physShip, physLevel)
        }
    }

    internal data class ProbeAttachment(val shipId: Long)

    @Suppress("UNUSED_PARAMETER")
    private fun consume(vararg values: Any?) = Unit
}
