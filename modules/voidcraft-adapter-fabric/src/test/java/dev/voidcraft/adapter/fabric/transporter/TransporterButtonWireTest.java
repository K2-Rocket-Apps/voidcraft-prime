package dev.voidcraft.adapter.fabric.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TransporterConsoleMenu;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;

/** Every transporter key survives vanilla's signed-byte button packet. */
class TransporterButtonWireTest {

    @Test
    void everyKeyRoundTripsThroughASignedByte() throws IllegalAccessException {
        int keys = 0;
        for (Field field : TransporterConsoles.class.getFields()) {
            if (!field.getName().startsWith("BUTTON_") || !Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            int id = field.getInt(null);
            assertTrue(id >= 0 && id <= 255, field.getName() + " must fit an unsigned byte: " + id);
            int delivered = (byte) id;
            assertEquals(id, TransporterConsoleMenu.buttonOnWire(delivered), field.getName());
            keys++;
        }
        assertTrue(keys >= 8, "found the console's keys: " + keys);
    }

    @Test
    void everyNamedKeyIsAcceptedByTheConsole() throws IllegalAccessException {
        // A key the console does not accept is dropped before its press reaches the server's source (the SPACE key,
        // 155, once fell outside the first range).
        for (Field field : TransporterConsoles.class.getFields()) {
            if (field.getName().startsWith("BUTTON_") && Modifier.isStatic(field.getModifiers())) {
                assertTrue(TransporterConsoles.isKey(field.getInt(null)), field.getName() + " is a key");
            }
        }
    }

    @Test
    void noKeyIsOneOfTheMainViewersWhichEveryConsoleReadsFirst() {
        // ADR-0078 D3: the viewer's ids are read on every console before its page is; a transporter, Defense or Damage
        // Control key among them would ask the viewscreen instead (ADR-0152 Amendment 15).
        for (int id = 0; id <= 255; id++) {
            if (TransporterConsoles.isKey(id)) {
                assertTrue(dev.voidcraft.adapter.fabric.bridge.ViewerButtons.requestOf(id).isEmpty(),
                        "key " + id + " is a viewer id");
            }
        }
    }
}
