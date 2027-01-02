package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.OperationsGroupButtons;
import dev.voidcraft.adapter.fabric.bridge.OperationsMasterButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalTractorButtons;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleDesk.Order;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Contact;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Emitter;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Heard;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Inputs;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Place;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Relation;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorCatchReadiness;
import dev.voidcraft.contract.tactical.TractorCycleReadiness;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.contract.tactical.TractorGroupReadiness;
import dev.voidcraft.contract.tactical.TractorShipReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the Tractor console shows and sends, from what its seat is told (tractor v2, plan 6.2). */
class TractorConsoleFeedTest {

    private static final long STRAKE = 0x51L;
    private static final long HALCYON = 0x52L;

    private static BlockCell cell(int slot) {
        return new BlockCell(slot * 2, 0, 0);
    }

    /** A row of an emitter that holds nothing. */
    private static TractorEmitterReadiness idle(int slot, TractorCycleReadiness cycle) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.empty(), 1000,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.empty(), true, 0, false, cycle);
    }

    /** A row of an emitter whose beam holds the hull this seat calls {@code token}. */
    private static TractorEmitterReadiness holding(int slot, TractorMode mode, long token, boolean designated,
            int strainPermille, int towMetres, TractorCycleReadiness cycle) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.of(mode), 600,
                PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                designated ? FireTargetRelation.DESIGNATED : FireTargetRelation.OTHER_CONTACT,
                Optional.of(new ContactToken(token)), 40, strainPermille, Optional.empty(), designated, towMetres,
                false, cycle);
    }

    private static TractorCycleReadiness cycle(TractorEmitterPhase phase, int flags, int group, int heat) {
        return new TractorCycleReadiness(phase, 0, flags, group, heat);
    }

    private static TractorEmitterSample sample(int slot, TractorEmitterPhase phase, TractorMode mode, int group,
            int flags, int strain, int heat) {
        return new TractorEmitterSample(cell(slot), 1, phase, phase.timed() ? 40 : 0, phase.timed() ? 10 : 0, mode,
                group, flags, strain, heat);
    }

    private static Emitter seen(TractorEmitterSample sample, double progress, double seconds) {
        return new Emitter(Optional.of(sample), progress, seconds,
                Optional.of(TractorConsoleFeed.emitterPlace(sample.cell(), 1, 0, 0.5, 0.5)));
    }

    private static TacticalReadinessProjection report(List<TractorEmitterReadiness> rows, TractorShipReadiness strip) {
        return TacticalReadinessProjection.unarmed().withTractors(rows, 0, 0, strip);
    }

    private static Contact contact(long token, double right, double ahead, IffRelation relation, boolean designated) {
        return new Contact(token, new Place(right, ahead, 0.0), Optional.of(relation), designated, true);
    }

    /**
     * The Tow line's middle: T1 leads and T2 was called on the Strake, the seat's designation, under its cap; T3 is a
     * free emitter that is open and ready. The seat also sees the Halcyon.
     */
    private static Inputs towLine() {
        int leadFlags = TractorEmitterSample.LEAD | TractorEmitterSample.STAY_ARMED
                | TractorEmitterSample.AUTO_RELATCH;
        int calledFlags = TractorEmitterSample.CALLED | TractorEmitterSample.STAY_ARMED
                | TractorEmitterSample.AUTO_RELATCH;
        List<TractorEmitterReadiness> rows = List.of(
                holding(1, TractorMode.TOW, 7L, true, 700, 46, cycle(TractorEmitterPhase.HOLDING, leadFlags, 3, 640)),
                holding(2, TractorMode.TOW, 7L, true, 300, 46,
                        cycle(TractorEmitterPhase.HOLDING, calledFlags, 3, 310)),
                idle(3, cycle(TractorEmitterPhase.READY, 0, 0, 120)));
        TractorShipReadiness strip = new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP,
                List.of(new TractorCatchReadiness(1, TractorMode.DOCK, TractorCatchState.WAITING,
                        FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(9L)), Optional.empty())),
                List.of(new TractorGroupReadiness(3, FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(7L)),
                        2500, 2900, 0)));
        List<Emitter> emitters = List.of(
                seen(sample(1, TractorEmitterPhase.HOLDING, TractorMode.TOW, 3, leadFlags, 14, 640), 1.0, 0.0),
                seen(sample(2, TractorEmitterPhase.HOLDING, TractorMode.TOW, 3, calledFlags, 6, 310), 1.0, 0.0),
                seen(sample(3, TractorEmitterPhase.READY, TractorMode.RELEASE, 0, 0, 0, 120), 0.0, 0.0));
        List<Contact> contacts = List.of(contact(7L, -180, 260, IffRelation.NEUTRAL, true),
                contact(9L, 240, -60, IffRelation.FRIENDLY, false));
        return new Inputs(Optional.of(report(rows, strip)), emitters, contacts, Map.of(cell(1), STRAKE), Map.of(),
                Optional.empty(), 100);
    }

    @Test
    @DisplayName("a console that was told nothing says NO SIGNAL")
    void noReportIsNoSignal() {
        assertSame(TractorConsoleView.NO_SIGNAL,
                TractorConsoleFeed.view(Inputs.NONE, OptionalInt.empty(), OptionalInt.empty()));
    }

    @Test
    @DisplayName("a group row: her name as this seat knows her, linked of total, force against need, the worst strain")
    void theGroupIsWhatItsBeamsAndItsRowSay() {
        TractorConsoleView view = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.empty());
        assertTrue(view.signal());
        assertEquals(Level.GROUP, view.level());
        assertEquals(1, view.groups().size());
        Group group = view.groups().get(0);
        assertEquals(3, group.number());
        assertEquals(Component.translatable("voidcraft.tactical.holo.token", 7L), group.target());
        assertEquals(TractorMode.TOW, group.mode());
        assertEquals(2, group.linked());
        assertEquals(2, group.total());
        assertEquals(2500, group.force());
        assertEquals(2900, group.need());
        assertEquals(14, group.strain(), "the hardest-working beam's, from its own sample");
        assertEquals(640, group.heat());
        assertEquals(Status.UNDER_CAP, group.status(), "holding her takes more than the beams can pull");
        assertEquals(List.of(0, 1), group.members(), "the lead first");
        assertEquals(0, view.group(), "a seat that picked nothing is shown the group on its designation");
        assertEquals(OptionalInt.of(46), view.length(), "a TOW group's tether");
        assertEquals(60, view.strength(), "the lead's setting, percent");
    }

    @Test
    @DisplayName("a group's status: CAN'T HOLD HER from her beams' flag, SYNC with the row's seconds")
    void statusWords() {
        Inputs base = towLine();
        TacticalReadinessProjection report = base.readiness().orElseThrow();
        TractorShipReadiness synced = new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(
                new TractorGroupReadiness(3, FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(7L)),
                        2500, 2000, 8)));
        Inputs sync = new Inputs(Optional.of(report(report.tractors(), synced)), base.emitters(), base.contacts(),
                base.beams(), Map.of(), Optional.empty(), 100);
        Group group = TractorConsoleFeed.view(sync, OptionalInt.empty(), OptionalInt.empty()).groups().get(0);
        assertEquals(Status.SYNC, group.status());
        assertEquals(0.4, group.seconds(), 1e-9, "8 ticks is 0.4 s");

        List<Emitter> torn = new ArrayList<>(base.emitters());
        torn.set(0, seen(sample(1, TractorEmitterPhase.HOLDING, TractorMode.TOW, 3,
                TractorEmitterSample.LEAD | TractorEmitterSample.CANT_HOLD, 14, 640), 1.0, 0.0));
        Inputs cant = new Inputs(sync.readiness(), torn, base.contacts(), base.beams(), Map.of(), Optional.empty(),
                100);
        assertEquals(Status.CANT_HOLD,
                TractorConsoleFeed.view(cant, OptionalInt.empty(), OptionalInt.empty()).groups().get(0).status(),
                "the group gave up on her: that is said before anything else");
    }

    @Test
    @DisplayName("a tile is its emitter's own sample, counted on by the client, with its role, switches and fault")
    void tilesComeFromTheSamples() {
        List<TractorEmitterReadiness> rows = List.of(new TractorEmitterReadiness(1, ComponentGrade.CAPITAL, true,
                false, Optional.empty(), 1000, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE,
                Optional.empty(), 0, 0, Optional.of(TractorFaultCode.OVERSTRAINED), false, 0, false,
                cycle(TractorEmitterPhase.COLD, 0, 0, 0)));
        Emitter charging = seen(sample(1, TractorEmitterPhase.CHARGING, TractorMode.PULL, 2,
                TractorEmitterSample.QUICK | TractorEmitterSample.CALLED, 0, 90), 0.35, 0.8);
        Inputs in = new Inputs(Optional.of(report(rows, TractorShipReadiness.NONE)), List.of(charging), List.of(),
                Map.of(), Map.of(), Optional.empty(), 0);
        Tile tile = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty()).tiles().get(0);
        assertEquals(1, tile.number());
        assertEquals(2, tile.grade(), "capital");
        assertEquals(TractorEmitterPhase.CHARGING, tile.phase(), "the sample is newer than the report's cycle");
        assertEquals(0.35, tile.progress(), 1e-9);
        assertEquals(0.8, tile.seconds(), 1e-9);
        assertTrue(tile.quick());
        assertEquals(TractorMode.PULL, tile.mode(), "what it is charging for");
        assertEquals(Role.CALLED, tile.role());
        assertEquals(90, tile.heat());
        assertFalse(tile.stayArmed());
        assertEquals(Optional.empty(), tile.fault(), "over, now that it charges again");

        Inputs noSamples = new Inputs(in.readiness(), List.of(), List.of(), Map.of(), Map.of(), Optional.empty(), 0);
        assertEquals(TractorEmitterPhase.COLD, TractorConsoleFeed.view(noSamples, OptionalInt.empty(),
                OptionalInt.empty()).tiles().get(0).phase(), "without samples the report's own cycle");
        assertEquals(Optional.of(Component.translatable("voidcraft.tactical.tractor.fault.overstrained")),
                TractorConsoleFeed.view(noSamples, OptionalInt.empty(), OptionalInt.empty()).tiles().get(0).fault(),
                "an idle one says why it last let go");
    }

    @Test
    @DisplayName("the map: this seat's own contacts where they are, who holds them, the catch list; cones by grade")
    void theMap() {
        TractorConsoleView view = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.empty());
        assertEquals(2, view.blips().size());
        TractorConsoleView.Blip strake = view.blips().get(0);
        assertEquals(-180, strake.right(), 1e-9);
        assertEquals(260, strake.ahead(), 1e-9);
        assertEquals(Relation.NEUTRAL, strake.relation());
        assertEquals(3, strake.group(), "the group holding her");
        assertTrue(strake.picked());
        assertFalse(strake.listed());
        TractorConsoleView.Blip halcyon = view.blips().get(1);
        assertEquals(Relation.FRIEND, halcyon.relation());
        assertEquals(0, halcyon.group());
        assertTrue(halcyon.listed(), "on the auto catch list");
        assertEquals(3, view.cones().size());
        assertEquals(TractorTuning.STANDARD.rangeMetres(), view.cones().get(0).range(), 1e-9);
        assertTrue(view.cones().get(0).picked());
        assertFalse(view.cones().get(2).picked(), "T3 is not of the picked group");
        assertEquals(500.0, view.mapRange(), 1e-9, "the smallest range that holds everything");
    }

    @Test
    @DisplayName("the ship's own frame: her bow is +Z, her starboard -X, as the radar reads her")
    void theShipsOwnFrame() {
        // Facing +Z: a point 100 m east (+X) is to port.
        Place east = TractorConsoleFeed.inShipFrame(new Matrix4d(), 0, 0, 0, 100, 0, 0);
        assertEquals(-100, east.right(), 1e-9);
        assertEquals(0, east.ahead(), 1e-9);
        // Turned to face east: the same point is dead ahead.
        Place ahead = TractorConsoleFeed.inShipFrame(new Matrix4d().rotateY(Math.PI / 2), 0, 0, 0, 100, 0, 0);
        assertEquals(0, ahead.right(), 1e-9);
        assertEquals(100, ahead.ahead(), 1e-9);
        // Placed at x 1000 and measured from the middle of her blocks.
        Place offset = TractorConsoleFeed.inShipFrame(new Matrix4d().translate(1000, 0, 0), 5, 0, 5, 1000, 0, 105);
        assertEquals(5, offset.right(), 1e-9);
        assertEquals(100, offset.ahead(), 1e-9);
        // An emitter facing -X faces starboard: a quarter turn clockwise from the bow.
        Place starboard = TractorConsoleFeed.emitterPlace(new BlockCell(0, 0, 10), -1, 0, 0.5, 0.5);
        assertEquals(Math.PI / 2, starboard.bearing(), 1e-9);
        assertEquals(10, starboard.ahead(), 1e-9);
        assertEquals(Math.PI / 2 * -1, TractorConsoleFeed.emitterPlace(new BlockCell(0, 0, 0), 1, 0, 0, 0).bearing(),
                1e-9);
    }

    @Test
    @DisplayName("keys: Engage needs a designation or a held group, REPLAY is dark, the group's mode is lit")
    void liveAndLitKeys() {
        TractorConsoleView view = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.empty());
        for (Key key : List.of(Key.HOLD, Key.PULL, Key.PUSH, Key.TOW, Key.DOCK, Key.RELEASE, Key.RELEASE_ALL,
                Key.NEXT_TARGET, Key.DROP_TARGET, Key.WEAKER, Key.STRONGER, Key.SHORTER, Key.LONGER, Key.ARM,
                Key.DISARM, Key.STAY_ARMED, Key.AUTO_RELATCH, Key.FULL_SCREEN)) {
            assertTrue(view.live().contains(key), key + " does something now");
        }
        assertFalse(view.live().contains(Key.REPLAY), "no replay is kept yet");
        assertTrue(view.lit().contains(Key.TOW));
        assertFalse(view.lit().contains(Key.HOLD));
        assertTrue(view.lit().contains(Key.STAY_ARMED), "both of the group's emitters stay armed");
        assertTrue(view.watching(), "a beam holds and the client draws it");

        // T3 alone: it stays armed off, it holds nothing, and Engage still has the designation to aim at.
        TractorConsoleView three = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.of(3));
        assertEquals(2, three.tile());
        assertFalse(three.lit().contains(Key.STAY_ARMED));
        assertFalse(three.lit().contains(Key.TOW), "T3's own mode is none");
        assertFalse(three.watching(), "T3 has nothing to show");
        assertFalse(three.live().contains(Key.FULL_SCREEN));

        // No designation and no group: nothing to engage.
        Inputs base = towLine();
        List<TractorEmitterReadiness> rows = List.of(idle(1, cycle(TractorEmitterPhase.COLD, 0, 0, 0)));
        Inputs bare = new Inputs(Optional.of(report(rows, TractorShipReadiness.NONE)), List.of(), List.of(),
                Map.of(), Map.of(), Optional.empty(), 0);
        TractorConsoleView nothing = TractorConsoleFeed.view(bare, OptionalInt.empty(), OptionalInt.empty());
        assertFalse(nothing.live().contains(Key.HOLD));
        assertFalse(nothing.live().contains(Key.RELEASE_ALL), "nothing under way");
        assertFalse(nothing.live().contains(Key.NEXT_TARGET), "no contact to step to");
        assertFalse(nothing.live().contains(Key.STRONGER), "already at full strength");
        assertTrue(nothing.live().contains(Key.WEAKER));
        assertTrue(nothing.live().contains(Key.ARM));
        assertEquals(-1, nothing.group());
        assertFalse(base.readiness().isEmpty());
    }

    @Test
    @DisplayName("the live picture's target: a drawn beam's hull, else the newest cue's; nothing without either")
    void theLivePictureTarget() {
        Inputs in = towLine();
        TractorConsoleView view = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(OptionalLong.of(STRAKE), TractorConsoleFeed.target(in, view));
        Inputs cued = new Inputs(in.readiness(), in.emitters(), in.contacts(), Map.of(), Map.of(3, HALCYON),
                Optional.empty(), 100);
        assertEquals(OptionalLong.of(HALCYON), TractorConsoleFeed.target(cued,
                TractorConsoleFeed.view(cued, OptionalInt.empty(), OptionalInt.empty())));
        Inputs blind = new Inputs(in.readiness(), in.emitters(), in.contacts(), Map.of(), Map.of(),
                Optional.empty(), 100);
        TractorConsoleView unseen = TractorConsoleFeed.view(blind, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(OptionalLong.empty(), TractorConsoleFeed.target(blind, unseen));
        assertFalse(unseen.watching(), "no ship to film: nothing to watch");
    }

    @Test
    @DisplayName("T2 came in: while it is news, and not after")
    void cameIn() {
        Inputs in = towLine();
        Inputs news = new Inputs(in.readiness(), in.emitters(), in.contacts(), in.beams(), Map.of(),
                Optional.of(new Heard(cell(2), 90)), 100);
        assertEquals(OptionalInt.of(2), TractorConsoleFeed.view(news, OptionalInt.empty(), OptionalInt.empty())
                .cameIn());
        Inputs old = new Inputs(in.readiness(), in.emitters(), in.contacts(), in.beams(), Map.of(),
                Optional.of(new Heard(cell(2), 90)), 90 + TractorConsoleFeed.CAME_IN_TICKS);
        assertEquals(OptionalInt.empty(), TractorConsoleFeed.view(old, OptionalInt.empty(), OptionalInt.empty())
                .cameIn());
    }

    private static TractorConsoleFeed.Presses press(Inputs in, Key key, OptionalInt group, OptionalInt emitter,
            int page) {
        TractorConsoleView view = TractorConsoleFeed.view(in, group, emitter);
        return TractorConsoleFeed.presses(new Order.Press(key, group, emitter), view, in, page);
    }

    @Test
    @DisplayName("orders: a group key for the designation, an emitter's own key on its page, switches and levels")
    void ordersBecomeTheConsolesKeys() {
        Inputs in = towLine();
        assertEquals(List.of(OperationsGroupButtons.groupId(TractorMode.PULL)),
                press(in, Key.PULL, OptionalInt.of(3), OptionalInt.empty(), 0).ids(),
                "the group holds the designation: its group key");
        TractorConsoleFeed.Presses three = press(in, Key.HOLD, OptionalInt.of(3), OptionalInt.of(3), 0);
        assertEquals(List.of(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.HOLD)), three.ids(),
                "T3's keys are on page 1, as the first row");
        assertEquals(1, three.pageAfter());
        assertEquals(List.of(TacticalTractorButtons.id(1, TacticalTractorButtons.Key.STRONGER),
                TacticalTractorButtons.id(2, TacticalTractorButtons.Key.STRONGER)),
                press(in, Key.STRONGER, OptionalInt.of(3), OptionalInt.empty(), 0).ids(), "each of the group's beams");
        assertEquals(List.of(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS,
                OperationsGroupButtons.rowSwitchId(0, TractorEmitterSwitch.STAY_ARMED, false),
                OperationsGroupButtons.rowSwitchId(1, TractorEmitterSwitch.STAY_ARMED, false)),
                press(in, Key.STAY_ARMED, OptionalInt.of(3), OptionalInt.empty(), 1).ids(),
                "from page 1 the group's T1 and T2 are a page on, wrapping: lit, so the key turns it off");
        assertEquals(List.of(OperationsMasterButtons.id(TractorMode.RELEASE)),
                press(in, Key.RELEASE_ALL, OptionalInt.empty(), OptionalInt.empty(), 0).ids());
        assertEquals(List.of(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT),
                press(in, Key.NEXT_TARGET, OptionalInt.empty(), OptionalInt.empty(), 0).ids());
        assertEquals(List.of(BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET),
                press(in, Key.DROP_TARGET, OptionalInt.empty(), OptionalInt.empty(), 0).ids());
        assertEquals(List.of(), press(in, Key.REPLAY, OptionalInt.empty(), OptionalInt.empty(), 0).ids(),
                "a dark key orders nothing");
        TractorConsoleView view = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(List.of(OperationsGroupButtons.levelId(TractorAutoLevel.AUTO_CATCH)),
                TractorConsoleFeed.presses(new Order.Raise(Level.CATCH), view, in, 0).ids());
        assertEquals(OptionalLong.of(9L), TractorConsoleFeed.presses(new Order.Aim(1), view, in, 0).aim(),
                "a click on the Halcyon steps the seat's designation to her");
    }

    @Test
    @DisplayName("a group on a hull the seat has not designated is told beam by beam, not by its group key")
    void aGroupOffTheDesignationIsToldBeamByBeam() {
        Inputs base = towLine();
        TacticalReadinessProjection report = base.readiness().orElseThrow();
        List<TractorEmitterReadiness> rows = new ArrayList<>();
        for (TractorEmitterReadiness row : report.tractors()) {
            rows.add(row.linkMode().isPresent() ? holding(row.slot(), TractorMode.TOW, 7L, false,
                    row.strainPermille(), 46, row.cycle()) : row);
        }
        TractorShipReadiness strip = new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(
                new TractorGroupReadiness(3, FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(7L)),
                        2500, 2900, 0)));
        List<Contact> contacts = List.of(contact(7L, -180, 260, IffRelation.NEUTRAL, false),
                contact(9L, 240, -60, IffRelation.FRIENDLY, true));
        Inputs in = new Inputs(Optional.of(report(rows, strip)), base.emitters(), contacts, base.beams(), Map.of(),
                Optional.empty(), 100);
        assertEquals(List.of(TacticalTractorButtons.id(1, TacticalTractorButtons.Key.RELEASE),
                TacticalTractorButtons.id(2, TacticalTractorButtons.Key.RELEASE)),
                press(in, Key.RELEASE, OptionalInt.of(3), OptionalInt.empty(), 0).ids(),
                "her group key would let go of the Halcyon's group, not hers");
    }

    @Test
    @DisplayName("twelve emitters: T11's keys are five pages on, every one reachable")
    void twelveEmittersAreAllReachable() {
        List<TractorEmitterReadiness> rows = new ArrayList<>();
        for (int slot = 1; slot <= 12; slot++) {
            rows.add(idle(slot, cycle(TractorEmitterPhase.COLD, 0, 0, 0)));
        }
        Inputs in = new Inputs(Optional.of(report(rows, TractorShipReadiness.NONE)), List.of(), List.of(), Map.of(),
                Map.of(), Optional.empty(), 0);
        TractorConsoleFeed.Presses presses = press(in, Key.WEAKER, OptionalInt.empty(), OptionalInt.of(11), 0);
        List<Integer> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS);
        }
        expected.add(TacticalTractorButtons.id(1, TacticalTractorButtons.Key.WEAKER));
        assertEquals(expected, presses.ids());
        assertEquals(5, presses.pageAfter());
        assertEquals(List.of(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS,
                TacticalTractorButtons.id(2, TacticalTractorButtons.Key.WEAKER)),
                press(in, Key.WEAKER, OptionalInt.empty(), OptionalInt.of(2), 5).ids(), "from the last page it wraps");
        assertEquals(List.of(OperationsGroupButtons.shipSwitchId(TractorEmitterSwitch.ARM, true)),
                press(in, Key.ARM, OptionalInt.empty(), OptionalInt.empty(), 0).ids(), "nothing picked: every one");
    }

    /** Two free emitters, T1 facing her bow and T2 her stern, and a designated hull {@code ahead} m off her bow. */
    private static Inputs aimedAhead(double ahead, List<Emitter> emitters, TractorShipReadiness strip) {
        List<TractorEmitterReadiness> rows = List.of(idle(1, cycle(TractorEmitterPhase.COLD, 0, 0, 0)),
                idle(2, cycle(TractorEmitterPhase.COLD, 0, 0, 0)));
        return new Inputs(Optional.of(report(rows, strip)), emitters,
                List.of(contact(7L, 0.0, ahead, IffRelation.NEUTRAL, true)), Map.of(), Map.of(), Optional.empty(), 0);
    }

    private static Emitter placed(int slot, int facingZ) {
        TractorEmitterSample sample = sample(slot, TractorEmitterPhase.COLD, TractorMode.RELEASE, 0, 0, 0, 0);
        return new Emitter(Optional.of(sample), 0.0, 0.0,
                Optional.of(TractorConsoleFeed.emitterPlace(sample.cell(), 0, 0, facingZ, 0.5, 0.5, 0.5)));
    }

    @Test
    @DisplayName("the Aeternum bug: the view names her, counts the emitters that reach her, and says why not")
    void aimedReachingAndRefusal() {
        TractorShipReadiness told = TractorShipReadiness.NONE.withRefusal(Optional.of(
                new TractorOrderRefusal(TractorOrderRefusal.Reason.OUT_OF_RANGE, 155, 96)));
        TractorConsoleView near = TractorConsoleFeed.view(aimedAhead(50.0, List.of(placed(1, 1), placed(2, -1)),
                told), OptionalInt.empty(), OptionalInt.empty());
        assertEquals(Optional.of(Component.translatable("voidcraft.tactical.holo.token", 7L)), near.aimedAt());
        assertEquals(1, near.reaching(), "T1 faces her; T2 faces away");
        assertEquals("Too far: 155 m, reach 96 m", EnglishWords.of(near.refusal().orElseThrow()));

        TractorConsoleView far = TractorConsoleFeed.view(aimedAhead(TractorTuning.STANDARD.rangeMetres() + 20.0,
                List.of(placed(1, 1), placed(2, -1)), TractorShipReadiness.NONE), OptionalInt.empty(),
                OptionalInt.empty());
        assertEquals(0, far.reaching(), "beyond every reach");
        assertEquals(Optional.empty(), far.refusal(), "no refusal told, none shown");

        TractorConsoleView blind = TractorConsoleFeed.view(aimedAhead(50.0, List.of(), TractorShipReadiness.NONE),
                OptionalInt.empty(), OptionalInt.empty());
        assertEquals(-1, blind.reaching(), "no emitter's place known: it cannot tell");
        TractorConsoleView none = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.empty());
        assertTrue(none.aimedAt().isPresent());
        assertEquals(-1, TractorConsoleView.NO_SIGNAL.reaching());
        assertEquals(Optional.empty(), TractorConsoleView.NO_SIGNAL.aimedAt());
    }

    @Test
    @DisplayName("more emitters than the report's rows: her samples still join the rows, so cones are drawn")
    void moreSamplesThanRowsStillJoin() {
        List<Emitter> three = List.of(placed(1, 1), placed(2, -1), placed(3, 1));
        TractorConsoleView view = TractorConsoleFeed.view(aimedAhead(50.0, three, TractorShipReadiness.NONE),
                OptionalInt.empty(), OptionalInt.empty());
        assertEquals(2, view.cones().size(), "one cone a row");
        assertEquals(1, view.reaching());
    }

    @Test
    @DisplayName("every refusal a seat is told has short English words")
    void everyRefusalHasWords() {
        for (TractorOrderRefusal.Reason reason : TractorOrderRefusal.Reason.values()) {
            String words = EnglishWords.of(TractorConsoleFeed.refusalWords(new TractorOrderRefusal(reason,
                    reason == TractorOrderRefusal.Reason.OUT_OF_RANGE ? 155 : 0,
                    reason == TractorOrderRefusal.Reason.OUT_OF_RANGE ? 96 : 0)));
            assertTrue(!words.isBlank() && words.length() <= 40, reason + ": " + words);
        }
        assertEquals("No emitter faces her. Turn the ship.", EnglishWords.of(TractorConsoleFeed.refusalWords(
                new TractorOrderRefusal(TractorOrderRefusal.Reason.OUT_OF_ARC, 0, 0))));
        assertEquals("Too far for our beams", EnglishWords.of(TractorConsoleFeed.refusalWords(
                new TractorOrderRefusal(TractorOrderRefusal.Reason.OUT_OF_RANGE, 0, 0))));
    }

    /**
     * The Strake held by group 3, which this seat does not designate, and the Halcyon, which it does and nobody holds,
     * 50 m off her bow. Its last order on the Halcyon was refused.
     */
    private static Inputs designatedUnheld() {
        int leadFlags = TractorEmitterSample.LEAD;
        List<TractorEmitterReadiness> rows = List.of(
                holding(1, TractorMode.TOW, 7L, false, 300, 46, cycle(TractorEmitterPhase.HOLDING, leadFlags, 3, 300)),
                idle(2, cycle(TractorEmitterPhase.READY, 0, 0, 0)));
        TractorShipReadiness strip = new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(),
                List.of(new TractorGroupReadiness(3, FireTargetRelation.OTHER_CONTACT,
                        Optional.of(new ContactToken(7L)), 900, 800, 0)),
                Optional.of(new TractorOrderRefusal(TractorOrderRefusal.Reason.SHIELDED, 0, 0)));
        List<Emitter> emitters = List.of(
                seen(sample(1, TractorEmitterPhase.HOLDING, TractorMode.TOW, 3, leadFlags, 6, 300), 1.0, 0.0),
                placed(2, 1));
        List<Contact> contacts = List.of(contact(7L, -180, 260, IffRelation.NEUTRAL, false),
                contact(9L, 0.0, 50.0, IffRelation.NEUTRAL, true));
        return new Inputs(Optional.of(report(rows, strip)), emitters, contacts, Map.of(cell(1), STRAKE), Map.of(),
                Optional.empty(), 100);
    }

    @Test
    @DisplayName("a designation no group holds: no group is picked, and a mode key asks for her as the server does")
    void anUnheldDesignationPicksNoGroup() {
        Inputs in = designatedUnheld();
        TractorConsoleView view = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(-1, view.group(), "not the Strake's group: the seat has the Halcyon in mind");
        TractorConsoleDesk desk = new TractorConsoleDesk();
        TractorConsoleView arranged = desk.arrange(view, 4);
        Order pull = desk.take(new Hit.Pressed(Key.PULL), arranged, 4).orElseThrow();
        assertEquals(List.of(OperationsGroupButtons.groupId(TractorMode.PULL)),
                TractorConsoleFeed.presses(pull, arranged, in, 0).ids(), "the group key: the server's designation");
        assertTrue(arranged.live().contains(Key.RELEASE), "Release on her ends what reaches for her");
        Order release = desk.take(new Hit.Pressed(Key.RELEASE), arranged, 4).orElseThrow();
        assertEquals(List.of(OperationsGroupButtons.groupId(TractorMode.RELEASE)),
                TractorConsoleFeed.presses(release, arranged, in, 0).ids());
        assertTrue(arranged.live().contains(Key.RELEASE_ALL), "the Strake can still be let go: Release all");

        TractorConsoleView byHand = TractorConsoleFeed.view(in, OptionalInt.of(3), OptionalInt.empty());
        assertEquals(0, byHand.group(), "a group picked by hand stays shown");
        assertFalse(byHand.pickedGroup().orElseThrow().designated());
        assertTrue(byHand.live().contains(Key.RELEASE), "and its own Release lets the Strake go");
    }

    @Test
    @DisplayName("the refusal is about her: beside no group, or the group on her; not beside another hull's")
    void theRefusalIsForTheDesignation() {
        Inputs in = designatedUnheld();
        assertTrue(TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty()).refusalIsForPicked());
        assertFalse(TractorConsoleFeed.view(in, OptionalInt.of(3), OptionalInt.empty()).refusalIsForPicked(),
                "the Strake's group, picked by hand, was not refused anything");
        TractorConsoleView held = TractorConsoleFeed.view(towLine(), OptionalInt.empty(), OptionalInt.empty());
        assertTrue(held.pickedGroup().orElseThrow().designated());
        assertTrue(held.refusalIsForPicked(), "the group on her designation");
    }

    @Test
    @DisplayName("N OF M: N leaves out what the server would not send; M counts the emitters past the report's rows")
    void reachCountsWhatTheServerWouldSend() {
        TractorEmitterPhase[] phases = {TractorEmitterPhase.COLD, TractorEmitterPhase.COLD, TractorEmitterPhase.OFFLINE,
            TractorEmitterPhase.TRIPPED, TractorEmitterPhase.NO_POWER, TractorEmitterPhase.HOLDING,
            TractorEmitterPhase.WARM, TractorEmitterPhase.CHARGING, TractorEmitterPhase.COLD, TractorEmitterPhase.COLD,
            TractorEmitterPhase.COLD, TractorEmitterPhase.COLD};
        List<TractorEmitterReadiness> rows = new ArrayList<>();
        List<Emitter> emitters = new ArrayList<>();
        for (int slot = 1; slot <= phases.length; slot++) {
            TractorCycleReadiness cycle = cycle(phases[slot - 1], 0, 0, 0);
            rows.add(switch (slot) {
                case 2 -> new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, false, false, Optional.empty(),
                        1000, PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0,
                        0, Optional.empty(), true, 0, false, cycle);
                case 6 -> holding(slot, TractorMode.HOLD, 5L, false, 100, 0, cycle);
                case 8 -> new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, true, Optional.empty(),
                        1000, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE,
                        Optional.empty(), 0, 0, Optional.empty(), false, 0, false, cycle);
                default -> idle(slot, cycle);
            });
            TractorEmitterSample sample = sample(slot, phases[slot - 1], TractorMode.RELEASE, 0, 0, 0, 0);
            emitters.add(new Emitter(Optional.of(sample), 0.0, 0.0,
                    Optional.of(TractorConsoleFeed.emitterPlace(sample.cell(), 0, 0, 1, 0.5, 0.5, 0.5))));
        }
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(rows, 8, 0,
                TractorShipReadiness.NONE);
        Inputs in = new Inputs(Optional.of(report), emitters, List.of(contact(9L, 0.0, 50.0, IffRelation.NEUTRAL,
                true)), Map.of(), Map.of(), Optional.empty(), 0);
        TractorConsoleView view = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(6, view.reaching(),
                "T1, T7 (warm) and T9 to T12; not broken, off, tripped, unfed, holding another or on its way");
        assertEquals(20, view.emitters(), "twelve rows and eight more the report counted");
    }

    @Test
    @DisplayName("a refusal given again is told as new: its count")
    void theRefusalsCount() {
        TractorShipReadiness first = TractorShipReadiness.NONE.withRefusal(Optional.of(
                new TractorOrderRefusal(TractorOrderRefusal.Reason.SHIELDED, 0, 0, 4)));
        TractorConsoleView view = TractorConsoleFeed.view(aimedAhead(50.0, List.of(placed(1, 1)), first),
                OptionalInt.empty(), OptionalInt.empty());
        assertEquals(4, view.refusalCount());
    }

    @Test
    @DisplayName("a seat that lost its designation while a beam holds: Release goes to the beam, not the group key")
    void releaseWithoutADesignation() {
        int leadFlags = TractorEmitterSample.LEAD;
        TractorCycleReadiness cycle = cycle(TractorEmitterPhase.HOLDING, leadFlags, 3, 300);
        List<TractorEmitterReadiness> rows = List.of(new TractorEmitterReadiness(1, ComponentGrade.STANDARD, true,
                false, Optional.of(TractorMode.HOLD), 600, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.empty(), 40, 300, Optional.empty(), false, 0, false, cycle));
        List<Emitter> emitters = List.of(
                seen(sample(1, TractorEmitterPhase.HOLDING, TractorMode.HOLD, 3, leadFlags, 6, 300), 1.0, 0.0));
        Inputs in = new Inputs(Optional.of(report(rows, TractorShipReadiness.NONE)), emitters, List.of(), Map.of(),
                Map.of(), Optional.empty(), 100);
        TractorConsoleView view = TractorConsoleFeed.view(in, OptionalInt.empty(), OptionalInt.empty());
        assertEquals(0, view.group(), "no designation: the first group is shown");
        assertFalse(view.pickedGroup().orElseThrow().designated(), "a hull the seat cannot name is not hers");
        assertTrue(view.live().contains(Key.RELEASE));
        assertEquals(List.of(TacticalTractorButtons.id(1, TacticalTractorButtons.Key.RELEASE)),
                press(in, Key.RELEASE, OptionalInt.of(3), OptionalInt.empty(), 0).ids(),
                "the group key would ask for a designation the seat has not got");
    }
}
