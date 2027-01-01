package dev.voidcraft.adapter.fabric.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork;
import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.application.computer.ComputerConsoles;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalDouble;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The ship computer's tools for the systems added after its first catalog: each submits exactly the command its
 * console key does, in a domain the tool declares, and the keys that stand for a person's consent are not tools.
 */
class LumenSystemToolsTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final JsonValue.Obj NONE = JsonValue.object().build();

    @AfterEach
    void forget() {
        ComputerViews.uninstall();
        DroneConsoleNetwork.clear();
        TransporterConsoles.clear();
        BridgeStationBridge.uninstall();
    }

    private static ConsoleActionTool tool(String name) {
        for (ComputerTool tool : ConsoleTools.all()) {
            if (tool.descriptor().name().equals(name)) {
                return (ConsoleActionTool) tool;
            }
        }
        throw new AssertionError("no tool " + name);
    }

    private static ConsoleActionTool.Plan plan(String name, JsonValue.Obj arguments) {
        return tool(name).plan(new ConsoleActionTool.Context(null, arguments, SHIP, null));
    }

    /** One envelope, of this kind, in a domain the tool says it needs: so the computer takes the right console. */
    private static ConsoleActionTool.Plan.Submit submitted(String name, JsonValue.Obj arguments,
            StationCommandKind kind) {
        ConsoleActionTool.Plan plan = plan(name, arguments);
        ConsoleActionTool.Plan.Submit submit = assertInstanceOf(ConsoleActionTool.Plan.Submit.class, plan,
                name + " planned " + plan);
        assertEquals(kind, submit.kind(), name);
        assertTrue(tool(name).descriptor().anyOf().contains(kind.domain()), name + " does not declare "
                + kind.domain());
        return submit;
    }

    private static String refused(String name, JsonValue.Obj arguments) {
        return assertInstanceOf(ConsoleActionTool.Plan.Refuse.class, plan(name, arguments), name).explanation();
    }

    /** Plan 3.1 (ADR-0191): the Target page's aim keys are one choice on the designate tool. */
    @Test
    void weaponsDesignateTakesTheTargetPagesAims() {
        var ship = new dev.voidcraft.model.targeting.AimSpec.Salvo(
                dev.voidcraft.model.targeting.AimSpec.Salvo.SHIP);
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, ship), submitted("weapons_designate",
                JsonValue.object().put("contact_token", 5).put("aim", "disable_ship").build(),
                StationCommandKinds.TARGETING_SELECT).payload());
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, new dev.voidcraft.model.targeting.AimSpec
                .SystemClass(dev.voidcraft.model.targeting.TargetSystem.PROPULSION)), submitted("weapons_designate",
                JsonValue.object().put("contact_token", 5).put("aim", "engines").build(),
                StationCommandKinds.TARGETING_SELECT).payload());
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, new dev.voidcraft.model.targeting.AimSpec
                .Area(dev.voidcraft.model.targeting.HullArea.STERN_UPPER)), submitted("weapons_designate",
                JsonValue.object().put("contact_token", 5).put("aim", "stern_upper").build(),
                StationCommandKinds.TARGETING_SELECT).payload());
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, dev.voidcraft.model.targeting.AimSpec
                .scienceMark()), submitted("weapons_designate", JsonValue.object().put("contact_token", 5)
                .put("aim", "science_mark").build(), StationCommandKinds.TARGETING_SELECT).payload());
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, OptionalInt.of(2)), submitted(
                "weapons_designate", JsonValue.object().put("contact_token", 5).put("subsystem_index", 2).build(),
                StationCommandKinds.TARGETING_SELECT).payload());
        assertEquals(new CommandPayload.TargetSelectionPayload(5L, OptionalInt.empty()), submitted(
                "weapons_designate", JsonValue.object().put("contact_token", 5).build(),
                StationCommandKinds.TARGETING_SELECT).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("weapons_designate", JsonValue.object()
                .put("contact_token", 5).put("aim", "engines").put("subsystem_index", 2).build()));
    }

    /**
     * Plan 3.1: Science's MARK FOR TACTICAL and CLEAR MARK keys, a choice on Science's one sensor tool (as focus is,
     * ADR-0192 D8) rather than a tool of their own, so the family costs the catalog one tool.
     */
    @Test
    void sensorModeMarkMarksOrClearsAPartForTactical() {
        assertEquals(new CommandPayload.SubsystemMarkPayload(7L, OptionalInt.of(3)), submitted("sensor_mode",
                JsonValue.object().put("mode", "mark").put("contact_token", 7).put("subsystem_index", 3).build(),
                StationCommandKinds.SENSOR_MARK_SUBSYSTEM).payload());
        assertEquals(new CommandPayload.SubsystemMarkPayload(7L, OptionalInt.empty()), submitted("sensor_mode",
                JsonValue.object().put("mode", "mark").put("contact_token", 7).build(),
                StationCommandKinds.SENSOR_MARK_SUBSYSTEM).payload());
        assertTrue(refused("sensor_mode", JsonValue.object().put("mode", "mark").build()).contains("contact_token"));
        assertTrue(refused("sensor_mode", JsonValue.object().put("mode", "mark").put("contact_token", 7)
                .put("array", 1).build()).contains("no array"));
        assertTrue(refused("sensor_mode", JsonValue.object().put("mode", "mark").put("contact_token", 7)
                .put("region", 2).build()).contains("no array"));
        // A part index belongs to a mark only: focus and an array's mode refuse it rather than drop it.
        assertTrue(refused("sensor_mode", JsonValue.object().put("mode", "focus").put("contact_token", 7)
                .put("subsystem_index", 3).build()).contains("subsystem_index"));
        assertTrue(refused("sensor_mode", JsonValue.object().put("mode", "active").put("array", 1)
                .put("subsystem_index", 3).build()).contains("subsystem_index"));
        assertTrue(ConsoleTools.all().stream().noneMatch(tool -> tool.descriptor().name().equals("sensors_mark")));
    }

    @Test
    void defenseOrderPressesTheDefenseConsolesKeysInOrder() {
        assertEquals(new CommandPayload.DefensePolarizationPayload(true), submitted("defense_order",
                JsonValue.object().put("polarize", true).build(), StationCommandKinds.DEFENSE_SET_POLARIZATION)
                .payload());
        assertEquals(new CommandPayload.DefenseStealthPayload(StealthMode.CLOAK), submitted("defense_order",
                JsonValue.object().put("stealth", "cloak").build(), StationCommandKinds.DEFENSE_SET_STEALTH)
                .payload());
        ConsoleActionTool.Plan.Sequence all = assertInstanceOf(ConsoleActionTool.Plan.Sequence.class,
                plan("defense_order", JsonValue.object().put("polarize", false).put("level", 3)
                        .put("stealth", "camouflage").build()));
        assertEquals(List.of(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER,
                StationCommandKinds.DEFENSE_SET_POLARIZATION, StationCommandKinds.DEFENSE_SET_STEALTH),
                all.steps().stream().map(ConsoleActionTool.Plan.Submit::kind).toList());
        assertEquals(new CommandPayload.DefensePowerPayload(3), all.steps().get(0).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("defense_order", NONE));
    }

    @Test
    void helmShieldAutomationAndTransporterKeys() {
        assertEquals(new CommandPayload.HelmVerticalPayload(Optional.of(HoverVertical.FINE)), submitted(
                "helm_hover_mode", JsonValue.object().put("mode", "fine").build(),
                StationCommandKinds.HELM_SET_VERTICAL_MODE).payload());
        ConsoleActionTool.Plan.Submit reinforce = submitted("shield_reinforce", JsonValue.object()
                .put("face", "dorsal").put("percent", 40).build(), StationCommandKinds.SHIELD_SET_REINFORCEMENT);
        assertEquals(new CommandTarget.OnRegion(ShieldRegion.DORSAL), reinforce.target());
        assertEquals(new CommandPayload.ShieldReinforcementPayload(400), reinforce.payload());
        assertEquals(new CommandPayload.TransportWindowPolicyPayload(true), submitted("shield_window_policy",
                JsonValue.object().put("auto_approve", true).build(), StationCommandKinds.SHIELD_SET_WINDOW_POLICY)
                .payload());
        assertEquals(new CommandPayload.AutomationEditPayload(new AutomationEdit.SetSwitch(
                AutomationSwitch.RETURN_FIRE, false)), submitted("automation_switch", JsonValue.object()
                        .put("automation", "return_fire").put("on", false).build(),
                        StationCommandKinds.AUTOMATION_REQUEST_EDIT).payload());
        assertEquals(new CommandPayload.AutomationEditPayload(new AutomationEdit.SetSwitch(
                AutomationSwitch.WARP_FOLLOW_ENGAGE, true)), submitted("automation_switch", JsonValue.object()
                        .put("automation", "warp_follow_engage").put("on", true).build(),
                        StationCommandKinds.AUTOMATION_REQUEST_EDIT).payload());
        assertEquals(new CommandPayload.AutomationEditPayload(new AutomationEdit.SetSwitch(
                AutomationSwitch.WARP_FOLLOW_PURSUIT, false)), submitted("automation_switch", JsonValue.object()
                        .put("automation", "warp_follow_pursuit").put("on", false).build(),
                        StationCommandKinds.AUTOMATION_REQUEST_EDIT).payload());
        assertEquals(new CommandPayload.TransportersEnabledPayload(false), submitted("transporters_power",
                JsonValue.object().put("on", false).build(), StationCommandKinds.TRANSPORTER_SET_ENABLED).payload());
        TransporterConsoles.install(new LumenTransporterToolsTestSource(5));
        assertEquals(new CommandPayload.TransporterStandbyPayload(5, true), submitted("transporter_standby",
                JsonValue.object().put("standby", true).build(), StationCommandKinds.TRANSPORTER_SET_STANDBY)
                .payload());
    }

    @Test
    void tractorModePressesTheOperationsGroupKeysWhenNoEmitterIsNamed() {
        // The survey branch leaves the catalog 151 characters under its bound: the group keys are choices of
        // tractor_mode, as MARK is of sensor_mode, not a tool of their own.
        assertTrue(ConsoleTools.all().stream().noneMatch(tool -> tool.descriptor().name().equals("tractor_group")),
                "no tractor_group tool");
        CommandTarget ship = new CommandTarget.OnShip(SHIP);
        ConsoleActionTool.Plan.Submit engage = submitted("tractor_mode", JsonValue.object().put("mode", "tow")
                .build(), StationCommandKinds.TRACTOR_GROUP);
        assertEquals(ship, engage.target(), "no emitter named: the group on the designated hull");
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.TOW, TractorAim.DESIGNATED), engage.payload());
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.DESIGNATED), submitted(
                "tractor_mode", JsonValue.object().put("mode", "release").build(),
                StationCommandKinds.TRACTOR_GROUP).payload());
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.BORESIGHT), submitted(
                "tractor_mode", JsonValue.object().put("mode", "release_all").build(),
                StationCommandKinds.TRACTOR_SET_MODE_ALL).payload());
        ConsoleActionTool.Plan.Submit everyEmitter = submitted("tractor_mode", JsonValue.object()
                .put("mode", "stay_armed").put("on", true).build(), StationCommandKinds.TRACTOR_SET_SWITCH);
        assertEquals(ship, everyEmitter.target(), "no emitter named: the switch on every emitter aboard");
        assertEquals(new CommandPayload.TractorSwitchPayload(TractorEmitterSwitch.STAY_ARMED, true),
                everyEmitter.payload());
        assertEquals(new CommandPayload.TractorAutoLevelPayload(TractorAutoLevel.MANUAL), submitted("tractor_mode",
                JsonValue.object().put("mode", "manual").build(), StationCommandKinds.TRACTOR_SET_AUTO_LEVEL)
                .payload());
        assertEquals(new CommandPayload.TractorAutoCatchPayload(77L, 0, Optional.of(TractorMode.HOLD)), submitted(
                "tractor_mode", JsonValue.object().put("mode", "catch_hold").put("contact_token", 77).build(),
                StationCommandKinds.TRACTOR_AUTO_CATCH).payload());
        assertEquals(new CommandPayload.TractorAutoCatchPayload(0L, 2, Optional.empty()), submitted(
                "tractor_mode", JsonValue.object().put("mode", "uncatch").put("slot", 2).build(),
                StationCommandKinds.TRACTOR_AUTO_CATCH).payload());
        assertTrue(refused("tractor_mode", JsonValue.object().put("mode", "catch_hold").build())
                .contains("contact_token"));
        assertTrue(refused("tractor_mode", JsonValue.object().put("mode", "arm").build()).contains("on"));
        assertTrue(refused("tractor_mode", JsonValue.object().put("mode", "uncatch").build()).contains("slot"));
        assertTrue(tool("tractor_mode").descriptor().parameters().toJson().contains("\"maximum\":12"),
                "twelve emitters can be named");
    }

    @Test
    void planetOrbitNamesEarthByDefaultAndOnlyAnEntryTakesAChartPoint() {
        assertEquals(new CommandPayload.PlanetTransitionPayload(PlanetTransition.Intent.ENTER_ORBIT,
                ConsoleSystemTools.EARTH, Optional.empty()), submitted("planet_orbit", JsonValue.object()
                        .put("action", "enter").build(), StationCommandKinds.NAV_PLANET_TRANSITION).payload());
        assertEquals(new CommandPayload.PlanetTransitionPayload(PlanetTransition.Intent.ENTER_ORBIT,
                ConsoleSystemTools.EARTH, Optional.of(new PlanetTransition.Target(CubeFace.POS_Y, 0.25, -0.5))),
                submitted("planet_orbit", JsonValue.object().put("action", "enter").put("face", "pos_y")
                        .put("u", 0.25).put("v", -0.5).build(), StationCommandKinds.NAV_PLANET_TRANSITION)
                        .payload());
        assertEquals(new CommandPayload.PlanetTransitionPayload(PlanetTransition.Intent.LEAVE_ORBIT,
                new CelestialKey("voidcraft", "sol/luna"), Optional.empty()), submitted("planet_orbit",
                        JsonValue.object().put("action", "leave").put("body", "voidcraft:sol/luna").build(),
                        StationCommandKinds.NAV_PLANET_TRANSITION).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("planet_orbit", JsonValue.object()
                .put("action", "leave").put("face", "pos_y").put("u", 0).put("v", 0).build()));
    }

    @Test
    void aRouteIsConfirmedAsTheStarMapWouldConfirmItAndRefusedInWordsOtherwise() {
        assertEquals(CommandPayload.RoutePayload.clear(), submitted("navigation_set_route", JsonValue.object()
                .put("clear", true).build(), StationCommandKinds.NAV_SET_ROUTE).payload());
        assertTrue(refused("navigation_set_route", JsonValue.object().put("destination", "voidcraft:sol/earth")
                .build()).contains("not running"));
        CelestialKey earth = ConsoleSystemTools.EARTH;
        NavMapView.Place place = new NavMapView.Place(earth, DestinationTier.SYSTEM, "Earth", ChartLevel.CHARTED);
        NavMapView.Leg leg = new NavMapView.Leg(place, LegMode.SUBLIGHT, DistanceFrame.WORLD_METRES, 1000, 60,
                false, 0, 0);
        NavMapView.Selection selection = new NavMapView.Selection(place, List.of(), KnowledgeState.UNKNOWN,
                Optional.empty(), KnowledgeState.UNKNOWN, Optional.empty(), true, List.of(
                        new NavMapView.RouteOption(RoutePreference.FASTEST, Optional.empty(), List.of(leg), 60,
                                OptionalDouble.empty(), false, 4242L),
                        new NavMapView.RouteOption(RoutePreference.SAFEST, Optional.of(RouteFault.values()[0]),
                                List.of(), 0, OptionalDouble.empty(), false, 0L)));
        NavMapView view = new NavMapView(17L, 3L, place, NavMapView.Frame.SPACE, 0, List.of(), List.of(), 0, 1,
                Optional.empty(), Optional.empty(), List.of(), Optional.of(selection), Optional.empty());
        List<Optional<CelestialKey>> asked = new java.util.ArrayList<>();
        BridgeStationBridge.installNavMaps((ship, request) -> {
            asked.add(request.selection());
            return view;
        });
        assertEquals(new CommandPayload.RoutePayload(Optional.of(earth), RoutePreference.FASTEST, 17L, 4242L),
                submitted("navigation_set_route", JsonValue.object().put("destination", "voidcraft:sol/earth")
                        .build(), StationCommandKinds.NAV_SET_ROUTE).payload());
        assertTrue(refused("navigation_set_route", JsonValue.object().put("destination", "voidcraft:sol/earth")
                .put("preference", "safest").build()).startsWith("No route to Earth"));
        assertTrue(refused("navigation_set_route", JsonValue.object().put("destination", "voidcraft:sol/mars")
                .build()).contains("navigation_map"));
        assertEquals(List.of(Optional.of(earth), Optional.of(earth), Optional.of(new CelestialKey("voidcraft",
                "sol/mars"))), asked, "the map is asked for the routes to the named destination");
    }

    @Test
    void doorsAirlocksAndBreakersAreNamedByTheAutomationConsolesNumbers() {
        assertTrue(refused("door_airlock_order", JsonValue.object().put("fixture", "door").put("number", 1)
                .put("order", "open").build()).contains("ship_system_status fixtures"));
        ComputerViews.installFixtures(ship -> List.of(
                new ComputerViews.Fixture(AutomationActionKind.DOOR, new BlockCell(1, 2, 3), 70),
                new ComputerViews.Fixture(AutomationActionKind.BREAKER, new BlockCell(0, 0, 0), 80),
                new ComputerViews.Fixture(AutomationActionKind.DOOR, new BlockCell(4, 2, 3), 71),
                new ComputerViews.Fixture(AutomationActionKind.AIRLOCK, new BlockCell(9, 2, 3), 90)));
        ConsoleActionTool.Plan.Submit door = submitted("door_airlock_order", JsonValue.object()
                .put("fixture", "door").put("number", 2).put("order", "automatic").build(),
                StationCommandKinds.ATMOSPHERE_REQUEST_DOOR);
        assertEquals(new CommandTarget.OnComponent(new ComponentKey(71)), door.target());
        assertEquals(new CommandPayload.DoorControlPayload(DoorControlCommand.AUTOMATIC), door.payload());
        ConsoleActionTool.Plan.Submit airlock = submitted("door_airlock_order", JsonValue.object()
                .put("fixture", "airlock").put("number", 1).put("order", "exterior").build(),
                StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK);
        assertEquals(new CommandPayload.AirlockCyclePayload(AirlockSide.EXTERIOR), airlock.payload());
        ConsoleActionTool.Plan.Submit breaker = submitted("breaker_order", JsonValue.object().put("number", 1)
                .put("closed", false).build(), StationCommandKinds.POWER_REQUEST_BREAKER);
        assertEquals(new CommandTarget.OnComponent(new ComponentKey(80)), breaker.target());
        assertEquals(new CommandPayload.BreakerPayload(false), breaker.payload());
        assertThrows(IllegalArgumentException.class, () -> plan("door_airlock_order", JsonValue.object()
                .put("fixture", "door").put("number", 1).put("order", "exterior").build()));
        assertTrue(refused("door_airlock_order", JsonValue.object().put("fixture", "airlock").put("number", 2)
                .put("order", "interior").build()).contains("no airlock 2"));
    }

    @Test
    void breakerOrderReleasesTheLifeSupportLock() {
        ConsoleActionTool.Plan.Submit release = submitted("breaker_order", JsonValue.object()
                .put("order", "life_support_lock_off").build(), StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK);
        assertEquals(new CommandTarget.OnShip(SHIP), release.target());
        assertEquals(new CommandPayload.LifeSupportLockReleasePayload(), release.payload());
        assertThrows(IllegalArgumentException.class, () -> plan("breaker_order", JsonValue.object()
                .put("order", "breaker").put("closed", true).build()), "a breaker needs its number");
        assertThrows(IllegalArgumentException.class, () -> plan("breaker_order", JsonValue.object()
                .put("number", 1).build()), "a breaker needs closed or open");
    }

    @Test
    void aShipWithNoDronesIsRefusedInWordsAndOneDronesOrderNeedsItsNumber() {
        assertTrue(refused("drone_order", JsonValue.object().put("order", "recall_all").build())
                .contains("no repair drones"));
        assertThrows(IllegalArgumentException.class, () -> plan("drone_order", JsonValue.object()
                .put("order", "launch").build()));
    }

    @Test
    void theComputerSetsTheWayHerWarpGoesWithTheHelmsOwnCommandAsThePanelsKeysDo() {
        // AGENTS.md's Lumen rule: the warp panel's way keys send /warp normal and /warp transwarp from the Helm's
        // console, the warp.helm command with the way's intent; the computer's order is that command.
        assertEquals(new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.TRANSWARP), submitted(
                "warp_order", JsonValue.object().put("order", "transwarp").build(), StationCommandKinds.WARP_HELM)
                .payload());
        assertEquals(new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.NORMAL), submitted(
                "warp_order", JsonValue.object().put("order", "normal").build(), StationCommandKinds.WARP_HELM)
                .payload());
        String schema = tool("warp_order").descriptor().parameters().toJson();
        assertTrue(schema.contains("\"normal\"") && schema.contains("\"transwarp\""), schema);
    }

    @Test
    void warpOrderOffersRiptideAndFactor() {
        // ADR-0185: the panel gains Riptide's key and the factor keys (/warp riptide, /warp factor n), so the
        // computer is offered the same two orders, through the same warp.helm command.
        assertEquals(new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.RIPTIDE), submitted(
                "warp_order", JsonValue.object().put("order", "riptide").build(), StationCommandKinds.WARP_HELM)
                .payload());
        String schema = tool("warp_order").descriptor().parameters().toJson();
        assertTrue(schema.contains("\"riptide\"") && schema.contains("\"factor\""), schema);
    }

    @Test
    void factorOrderSubmitsTheFactorPayload() {
        assertEquals(new CommandPayload.WarpFactorPayload(4), submitted("warp_order", JsonValue.object()
                .put("order", "factor").put("factor", 4).build(), StationCommandKinds.WARP_HELM).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("warp_order", JsonValue.object()
                .put("order", "factor").build()));
    }

    @Test
    void interceptOrderSubmitsTheHelmsInterceptWithItsHandle() {
        // ADR-0186: the panel's INTERCEPT key sends /warp intercept <handle> from the Helm, nav.intercept with the
        // handle her scanner picture shows; the computer's order is that command, and nothing names a ship.
        assertEquals(new CommandPayload.InterceptPayload(2), submitted("warp_order", JsonValue.object()
                .put("order", "intercept").put("handle", 2).build(), StationCommandKinds.NAV_INTERCEPT).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("warp_order", JsonValue.object()
                .put("order", "intercept").build()));
        String schema = tool("warp_order").descriptor().parameters().toJson();
        assertTrue(schema.contains("\"intercept\"") && schema.contains("\"handle\""), schema);
    }

    @Test
    void slipstreamOrdersSubmitTheHelmsChaseWithItsHandleAndSide() {
        // ADR-0187: the chase page's keys send /warp slipstream <handle> <side> and /warp slipstream cancel from the
        // Helm, nav.slipstream; the computer's orders are those commands, and nothing names a ship.
        assertEquals(new CommandPayload.SlipstreamPayload(5, CommandPayload.SlipstreamPayload.ABOVE),
                submitted("warp_order", JsonValue.object().put("order", "slipstream").put("handle", 5)
                        .put("side", "above").build(), StationCommandKinds.NAV_SLIPSTREAM).payload());
        assertEquals(new CommandPayload.SlipstreamPayload(5, CommandPayload.SlipstreamPayload.BEHIND),
                submitted("warp_order", JsonValue.object().put("order", "slipstream").put("handle", 5).build(),
                        StationCommandKinds.NAV_SLIPSTREAM).payload(), "no side is behind");
        assertEquals(new CommandPayload.SlipstreamCancelPayload(), submitted("warp_order", JsonValue.object()
                .put("order", "slipstream_cancel").build(), StationCommandKinds.NAV_SLIPSTREAM).payload());
        assertThrows(IllegalArgumentException.class, () -> plan("warp_order", JsonValue.object()
                .put("order", "slipstream").build()));
        String schema = tool("warp_order").descriptor().parameters().toJson();
        assertTrue(schema.contains("\"slipstream\"") && schema.contains("\"slipstream_cancel\"")
                && schema.contains("\"side\"") && schema.contains("\"below\""), schema);
    }

    @Test
    void theComputerCanReachTheNewConsolesAndNoToolStandsInForSomebodysConsent() {
        assertTrue(ComputerConsoles.OFFERED.containsAll(List.of(StationRoles.TRANSPORTER, StationRoles.DEFENSE,
                StationRoles.AUTOMATION)));
        for (String console : List.of("transporter", "defense", "automation")) {
            assertTrue(ComputerControlTools.CONSOLES.contains(console), console);
            ComputerControlTools.console(console);
        }
        for (ComputerTool tool : ConsoleTools.all()) {
            String name = tool.descriptor().name();
            for (String word : List.of("involuntary", "brig", "vacuum", "authorize", "revoke")) {
                assertFalse(name.contains(word), name + " stands in for a person's consent");
            }
        }
    }

    /** The one transporter installation these tools act on. */
    private record LumenTransporterToolsTestSource(long core) implements TransporterConsoles.Source {

        @Override
        public Optional<TransporterConsoles.Installation> installation(ShipKey ship) {
            return Optional.of(new TransporterConsoles.Installation(core, List.of(10L, 11L)));
        }

        @Override
        public dev.voidcraft.model.transporter.TransporterConsoleView view(ShipKey ship, BlockCell console,
                long tick) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterConsoles.Press> press(ShipKey ship, BlockCell console, int button) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<dev.voidcraft.model.transporter.TransporterProjectionView> projection(ShipKey ship,
                BlockCell console, dev.voidcraft.model.transporter.TransporterCameraReport camera, long tick) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterConsoles.ConsolePlace> consoleWorld(ShipKey ship, BlockCell console) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.voidcraft.model.transporter.TransporterProjectionView forObserver(ShipKey ship,
                java.util.UUID observer, java.util.UUID operator,
                dev.voidcraft.model.transporter.TransporterProjectionView full) {
            throw new UnsupportedOperationException();
        }
    }
}
