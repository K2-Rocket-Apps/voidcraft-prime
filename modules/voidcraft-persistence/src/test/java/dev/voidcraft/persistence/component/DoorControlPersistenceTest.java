package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DoorControlPersistenceTest {

    @Test
    @DisplayName("automatic bulkhead policy and position survive a component-store restart")
    void automaticPolicyRoundTripsThroughTheShipCodec() {
        ShipKey ship = new ShipKey(30L);
        ComponentTypeCatalog catalog = AtmosphereTypes.catalog();
        ComponentRegistry components = new ComponentRegistry(catalog);
        ComponentRecord door = components.register(
                ship,
                AtmosphereTypes.DOOR,
                new ComponentPlacement(
                        new BlockCell(4, 5, 6), new ModelVector(0.0, 1.0, 0.0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new DoorExtension(true, DoorControlMode.AUTOMATIC)),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
        ComponentCodec codec = new ComponentCodec(catalog);

        ComponentShipSnapshot restored = codec.decodeShip(codec.encodeShip(
                new ComponentShipSnapshot(ship, List.of(door))));

        DoorExtension extension = (DoorExtension) restored.records().get(0)
                .extension().orElseThrow();
        assertEquals(DoorControlMode.AUTOMATIC, extension.controlMode());
        assertEquals(true, extension.open());
        assertEquals(DoorExtension.SCHEMA_VERSION, extension.schemaVersion());
    }
}
