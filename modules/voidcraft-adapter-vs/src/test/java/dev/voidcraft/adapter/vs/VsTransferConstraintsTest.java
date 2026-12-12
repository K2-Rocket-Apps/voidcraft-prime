package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.impl.shadow.Ek;
import org.valkyrienskies.core.internal.joints.VSFixedJoint;
import org.valkyrienskies.core.internal.joints.VSJointMaxForceTorque;
import org.valkyrienskies.core.internal.joints.VSJointPose;
import org.valkyrienskies.core.internal.joints.VSJointAndId;

/** Uses the pinned engine's actual registry, including its startup and removal bookkeeping. */
class VsTransferConstraintsTest {
    @Test
    void bothEndsOfAnExistingJointAreRefusedAfterRegistryRehydration() {
        Ek registry = Ek.a.a(1, List.of(new VSJointAndId(7, joint(39L, 40L))));
        assertEquals(VsTransferConstraints.State.ATTACHED, VsTransferConstraints.inspect(registry, 39));
        assertEquals(VsTransferConstraints.State.ATTACHED, VsTransferConstraints.inspect(registry, 40));
        assertEquals(VsTransferConstraints.State.CLEAR, VsTransferConstraints.inspect(registry, 41));
    }

    @Test
    void jointRemovalAndReplacementFollowTheLiveIndexRatherThanTickChangeCollections() {
        Ek registry = Ek.a.a(1, List.of(new VSJointAndId(7, joint(39L, 40L))));
        registry.a(7, joint(41L, 42L));
        assertEquals(VsTransferConstraints.State.CLEAR, VsTransferConstraints.inspect(registry, 39));
        assertEquals(VsTransferConstraints.State.ATTACHED, VsTransferConstraints.inspect(registry, 41));
        registry.b(7);
        assertEquals(VsTransferConstraints.State.CLEAR, VsTransferConstraints.inspect(registry, 41));
    }

    @Test
    void groundConnectionsAreConstraintsAndUnknownRegistryIsNeverClear() {
        Ek registry = Ek.a.a(1, List.of(new VSJointAndId(7, joint(39L, null))));
        assertEquals(VsTransferConstraints.State.ATTACHED, VsTransferConstraints.inspect(registry, 39));
        assertEquals(VsTransferConstraints.State.UNKNOWN, VsTransferConstraints.inspect(null, 39));
        assertEquals(VsTransferConstraints.State.UNKNOWN, VsTransferConstraints.inspect(new Object(), 39));
    }

    private static VSFixedJoint joint(Long a, Long b) {
        VSJointPose pose = new VSJointPose(new Vector3d(), new Quaterniond());
        return new VSFixedJoint(a, pose, b, pose, new VSJointMaxForceTorque(100, 100), 0);
    }
}
