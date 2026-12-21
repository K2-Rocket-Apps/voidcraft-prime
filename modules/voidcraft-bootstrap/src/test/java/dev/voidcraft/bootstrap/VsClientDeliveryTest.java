package dev.voidcraft.bootstrap;

import dev.voidcraft.adapter.vs.client.VsClientDeliveryFixture;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.RunningOnDifferentThreadException;
import org.junit.jupiter.api.Test;

class VsClientDeliveryTest {
    @Test
    void onlyShipPacketsMoveToClientInOrderAndDisconnectedPacketsAreIgnored() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        new VsClientDeliveryFixture().exercise(RunningOnDifferentThreadException.class);
    }
}
