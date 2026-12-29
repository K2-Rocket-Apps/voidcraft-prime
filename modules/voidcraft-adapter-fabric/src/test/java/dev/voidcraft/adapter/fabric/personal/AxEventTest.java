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
    void noFreePelletsOrSettingSwapCooldownBypass() {
        var rifle = PersonalWeaponTuning.rifle();
        var state = PersonalWeaponState.factoryFresh(rifle, 0);
        for (var mode : AxMode.values()) {
            var fire = PersonalEnergyMath.fire(state.withSetting(mode.setting()), rifle, 1);
            int paid = mode.rays().stream().mapToInt(s -> s.energyEu()).sum();
            assertEquals(state.capacitorMilli() - 1000L * paid, fire.next().capacitorMilli());
            assertFalse(PersonalEnergyMath.fire(fire.next().withSetting(mode.step(1).setting()), rifle, 1).fired());
        }
    }
}
