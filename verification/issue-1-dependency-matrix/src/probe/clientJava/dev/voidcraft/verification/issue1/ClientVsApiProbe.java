package dev.voidcraft.verification.issue1;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

@Environment(EnvType.CLIENT)
final class ClientVsApiProbe {
    private ClientVsApiProbe() {
    }

    static void lookupClientWorld(Minecraft client) {
        ClientShipWorld direct = ValkyrienSkies.api().getClientShipWorld(client);
        ClientShipWorld facade = ValkyrienSkies.getShipWorld(client);
        consume(direct, facade);
    }

    private static void consume(Object... values) {
        // Compile-only contract probe.
    }
}
