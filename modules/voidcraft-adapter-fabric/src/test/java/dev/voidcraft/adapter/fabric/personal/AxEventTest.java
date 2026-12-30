package dev.voidcraft.adapter.fabric.personal;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class AxEventTest {
    @Test
    void boundedNetworkRecordsAndRoundTrips() {
        for (var mode : AxMode.values()) {
            for (var kind : AxEvent.Kind.values()) {
                var e = new AxEvent(12, mode, kind, Vec3.ZERO, new Vec3(1, 2, 3), 47, true);
                var buf = new FriendlyByteBuf(Unpooled.buffer());
                e.write(buf);
                assertEquals(e, AxEvent.read(buf).orElseThrow());
                assertTrue(AxEvent.read(buf).isEmpty());
                buf.clear();
                e.write(buf);
                buf.writeByte(0);
                assertTrue(AxEvent.read(buf).isEmpty());
                buf.release();
            }
        }
    }

    @Test
    void developerFireIgnoresEmptyCellsTripAndCooldownAndDefaultsToInstantMaximum() {
        var rifle = PersonalWeaponTuning.rifle();
        for (var mode : AxMode.values()) {
            var p = dev.voidcraft.model.personal.AxProfile.developer(mode.ordinal());
            assertEquals(0, p.charge());
            assertEquals(65536, p.multiplier());
            assertEquals(16, p.radius());
            assertEquals(50, p.width());
            for (int preset = 0; preset < 4; preset++) {
                assertEquals(0, dev.voidcraft.model.personal.AxProfile.preset(preset, mode.ordinal()).charge());
            }
            var state = new PersonalWeaponState(false, 0, 0, rifle.tripHeat(), true, 500, 1, mode.setting());
            assertFalse(PersonalEnergyMath.fire(state, rifle, 2).fired());
            for (int tick = 2; tick <= 80; tick++) {
                state = mode.discharge(state, tick);
                assertFalse(state.cellInstalled());
                assertEquals(0, state.cellMilli() + state.capacitorMilli());
                assertEquals(0, state.cooldownUntilTick());
                assertFalse(state.tripped());
                assertEquals(rifle.tripHeat(), state.heat());
            }
        }
    }
}
