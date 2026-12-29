package dev.voidcraft.bootstrap.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0192: the Science console's array keys run every array but the fire-control arrays, whose mode is Tactical's;
 * the Tactical console is given the fire-control arrays alone.
 */
class FireControlArrayConsoleListsTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    private ComponentRegistry components;
    private BridgeStatusSourceImpl source;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        SensorTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology);
        ReactorThermalSystem reactors = new ReactorThermalSystem(components, topology, allocation,
                ReactorTuning.defaults(), Optional.empty());
        PropulsionSystem propulsion = new PropulsionSystem(components);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, components));
        source = new BridgeStatusSourceImpl(reactors, helm, components, new BridgeAlertSystem(reactors),
                new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT), new TargetDesignationRegistry());
    }

    private ComponentRecord array(ComponentTypeId type, int z) {
        return components.register(SHIP, type,
                new ComponentPlacement(new BlockCell(0, 0, z), new ModelVector(0, 0, -1)),
                ComponentGrade.STANDARD.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(type, SensorMode.ACTIVE)), ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }

    @Test
    @DisplayName("Science's keys list every array but the fire-control arrays, and Tactical's list only those")
    void eachConsoleListsItsOwnArrays() {
        ComponentRecord fireControl = array(SensorTypes.FIRE_CONTROL_ARRAY, 1);
        ComponentRecord search = array(SensorTypes.SEARCH_ARRAY, 2);
        ComponentRecord survey = array(SensorTypes.SURVEY_ARRAY, 3);
        assertEquals(List.of(search.key().value(), survey.key().value()), source.sensorArrayComponentKeys(SHIP));
        assertEquals(Optional.of(search.key().value()), source.primarySensorArrayComponentKey(SHIP),
                "Science's primary array is never the fire-control array, even when it was fitted first");
        assertEquals(List.of(fireControl.key().value()), source.fireControlArrayComponentKeys(SHIP));
    }
}
