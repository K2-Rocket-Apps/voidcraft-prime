package dev.voidcraft.bootstrap.engine.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import dev.voidcraft.bootstrap.engine.HeldCrew;
import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;

/** The crew a field holds is told of the ships' movement from the time it is set until a server has stopped. */
class VsHeldCrewBindingTest {

    @Test
    void theHeldCrewAreToldUntilTheServerHasStopped() {
        AtomicInteger told = new AtomicInteger();
        VsShipEngine engine = new VsShipEngine();
        engine.setHeldCrew(new HeldCrew() {
            @Override
            public Optional<CrewFooting> carrying(ServerPlayer player) {
                return Optional.empty();
            }

            @Override
            public void shipsMoved(MinecraftServer server) {
                told.incrementAndGet();
            }

            @Override
            public void returned(ServerPlayer player, long ship, ModelPoint feet) {
            }
        });
        try {
            VsHeldCrew.shipsMoved(null);
            assertEquals(1, told.get(), "the engine moved its ships");
        } finally {
            engine.setHeldCrew(null);
        }
        VsHeldCrew.shipsMoved(null);
        assertEquals(1, told.get(), "after the server has stopped");
    }
}
