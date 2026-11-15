package dev.voidcraft.adapter.vs.mixin;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicReference;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.impl.game.ships.ShipPhysicsData;
import org.valkyrienskies.core.impl.shadow.Hg;

final class VsTransferReloadTest {
    private final Vector3d position = new Vector3d(1000.125, 200.25, -300.5);
    private final Quaterniond rotation = new Quaterniond().rotateXYZ(0.2, 0.4, 0.6);
    private final Vector3d velocity = new Vector3d(3, -4, 12);
    private final Vector3d omega = new Vector3d(0.1, 0.2, 0.3);
    private final Hg nativePose = new Hg(position, rotation, new Vector3d(), new Vector3d());
    private final ShipPhysicsData nativeMotion = new ShipPhysicsData(velocity, omega);

    @AfterEach void stop() { VsTransferReload.stop(); }

    @Test void reloadUsesTheNativeFramesVelocitiesAndOwnsItsPhysicsSnapshot() {
        VsTransferReload.arm(39, "space");
        Hg restored = VsTransferReload.complete(39, "space", nativePose, nativeMotion);
        assertEquals(position, restored.b);
        assertEquals(rotation, restored.c);
        assertEquals(velocity, restored.d);
        assertEquals(omega, restored.e);
        position.zero(); rotation.identity(); velocity.zero(); omega.zero();
        assertEquals(new Vector3d(1000.125, 200.25, -300.5), restored.b);
        assertEquals(new Quaterniond().rotateXYZ(0.2, 0.4, 0.6), restored.c);
        assertEquals(new Vector3d(3, -4, 12), restored.d);
        assertEquals(new Vector3d(0.1, 0.2, 0.3), restored.e);
        assertEquals(new Vector3d(), nativePose.d);
        assertSame(nativePose, VsTransferReload.complete(39, "space", nativePose, nativeMotion));
    }

    @Test void unrelatedCreationDoesNotConsumeThePendingTransfer() {
        assertSame(nativePose, VsTransferReload.complete(39, "space", nativePose, nativeMotion));
        VsTransferReload.arm(39, "space");
        assertSame(nativePose, VsTransferReload.complete(40, "space", nativePose, nativeMotion));
        assertSame(nativePose, VsTransferReload.complete(39, "overworld", nativePose, nativeMotion));
        assertEquals(velocity, VsTransferReload.complete(39, "space", nativePose, nativeMotion).d);
    }

    @Test void anotherServerThreadCannotConsumeThePendingTransfer() throws InterruptedException {
        VsTransferReload.arm(39, "space");
        AtomicReference<Hg> other = new AtomicReference<>();
        Thread worker = new Thread(() -> other.set(VsTransferReload.complete(39, "space", nativePose, nativeMotion)));
        worker.start(); worker.join();
        assertSame(nativePose, other.get());
        assertEquals(velocity, VsTransferReload.complete(39, "space", nativePose, nativeMotion).d);
    }

    @Test void cancellationAndWorldShutdownCannotLeakIntoAnotherIncarnation() {
        VsTransferReload.arm(39, "space");
        assertThrows(IllegalStateException.class, () -> VsTransferReload.arm(40, "space"));
        VsTransferReload.disarm(40);
        assertEquals(velocity, VsTransferReload.complete(39, "space", nativePose, nativeMotion).d);
        VsTransferReload.arm(39, "space");
        VsTransferReload.disarm(39);
        assertSame(nativePose, VsTransferReload.complete(39, "space", nativePose, nativeMotion));
        VsTransferReload.arm(39, "space");
        VsTransferReload.stop();
        assertSame(nativePose, VsTransferReload.complete(39, "space", nativePose, nativeMotion));
    }
}
