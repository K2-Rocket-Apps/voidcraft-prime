package dev.voidcraft.persistence.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0112 D10: the crew file format. */
class CrewCodecTest {

    /**
     * The shape version 4 is: every record, enum and sealed family reachable from {@link CrewShipSnapshot}, every
     * station command payload included. When it changes, decide which kind of change it was before updating it.
     * A new enum constant or a new sealed variant is additive — no old file names it — so only this value changes.
     * A record component added, removed, retyped or reordered, or a constant or variant renamed or removed, makes
     * old files decode wrongly: bump {@link CrewCodec#VERSION} and decide what an old file means first.
     */
    private static final String FORMAT_V4 =
            // ADR-0140 adds explicit Helm handling. Frozen v1/v2 frames retain their original flags and default
            // to LEGACY handling; the versioned reader must not consume their following task bytes.
            // ADR-0147 appends CommandDomain.AUTOMATION and adds the AutomationEditPayload variant: both additive
            // (no old file names either), so only this pin moved.
            // ADR-0148 appends CommandDomain.DEFENSE and adds the four Defense payload variants: additive in the
            // same way (variants and constants are written by name, and no old file names them).
            // ADR-0152 appends CommandDomain.TRANSPORTER and adds the five transporter payload variants and the
            // transport window payload: additive in the same way. Its Amendment 7 adds the landing-site payload
            // variant, and Amendment 8 the crew-recall payload variant, each additive in the same way. ADR-0155 adds
            // the transporter scan and pattern-lock payload variants, additive in the same way. ADR-0156 D5 adds the
            // involuntary-transport and Captain's-authorization payload variants, additive in the same way. ADR-0152
            // Amendment 15 adds the inhibitor-mode payload variant, and Amendment 16 the window-answer,
            // window-policy, transporters-enabled and vacuum-acknowledgement payload variants, each additive in the
            // same way. Amendment 21 adds the space-deployment payload variant, Amendment 22 the station payload
            // variant, and Amendment 23 the beacon payload variant, each additive in the same way.
            // Issue #727 adds EngageAllNullstarTogglePayload, also an additive, name-encoded sealed variant.
            // Issue #42 (ADR-0169 D6) adds RoutePayload, additive in the same way: no old file names it.
            // Issue #41 (ADR-0170) adds PlanetTransitionPayload, additive in the same way.
            // ADR-0064 Amendment 1 adds HelmVerticalPayload (and the HoverVertical enum it carries), additive in the
            // same way.
            // Issue #43 (ADR-0171 D4) adds WarpPayload (and the Warp.Intent enum it carries), additive in the same
            // way.
            // Issue #781 (ADR-0178) adds DronePayload and the sealed DroneCommand family it carries (DroneId,
            // DroneBayId, DronePolicy), additive in the same way: no old file names any of them.
            // ADR-0174 appends ComponentGrade.SUPERCAPITAL and STRATEGIC (carried by DroneCommand.Fabricate): enum
            // constants are written by name and no old file names them, so this is additive and only the pin moved.
            // ADR-0171 Amendment 5 appends Warp.Intent.EMERGENCY (carried by WarpPayload): written by name, and no
            // old file names it, so this is additive and only the pin moved.
            // ADR-0181 appends AutopilotMode.INTERCEPT (carried by AutopilotPayload): written by name, and no old
            // file names it, so this is additive and only the pin moved.
            // The ways of going to warp append Warp.Intent.NORMAL, TRANSWARP and RIPTIDE (carried by WarpPayload):
            // written by name, and no old file names them, so this is additive and only the pin moved. Warp.Kind is
            // not reachable from a crew file. An older build refuses a file holding one of the three as corrupt and
            // sets it aside, as it would EMERGENCY (olderWarpOrdersReadTheSame, theWaysOfGoingRoundTrip).
            // V4 replaces the optional subsystem index with AimSpec. RecordCodec converts the v1–v3 shape.
            // SubsystemMarkPayload is additive. The frozen targeting fixture covers both old selection forms.
            // ADR-0185 adds the WarpFactorPayload variant (one int): written by its simple name, and no old file
            // names it, so this is additive and only the pin moved (aWarpFactorOrderRoundTrips).
            // ADR-0016 Amendment 1 adds the LifeSupportLockReleasePayload variant (no components), additive in the
            // same way. Each branch moved the pin for its own variant; this is the pin of the two together.
            // Tractor v2 adds TractorSwitchPayload and TractorAutoLevelPayload (and the TractorEmitterSwitch and
            // TractorAutoLevel enums they name), additive in the same way, and then TractorAutoCatchPayload (a
            // long, an int and an optional TractorMode), additive too.
            // The v4 shape (targeting, warp and life support variants) and ADR-0186/0187's variants merged: the pin of
            // both sides together.
            // ADR-0186 adds the InterceptPayload variant (one int, a warp scan handle): written by its simple name,
            // and no old file names it, so this is additive and only the pin moved (anInterceptOrderRoundTrips).
            // ADR-0187 adds SlipstreamPayload (two ints: a scan handle and the side) and SlipstreamCancelPayload (no
            // components), additive in the same way (aSlipstreamOrderRoundTrips).
            // ADR-0187 D18 appends AutomationSwitch.WARP_FOLLOW_PURSUIT and WARP_FOLLOW_ENGAGE (carried by an
            // automation edit's SetSwitch): written by name, and no old file names them, so this is additive and only
            // the pin moved (aWarpFollowSwitchOrderRoundTrips). The switches' commit left the pin behind.
            // Tractor v2, v4 and ADR-0186/0187 were each pinned on their own branches; this is the pin of
            // them all together (each only added variants and constants).
            "3b136aa565ca6ab7ea173857643eb445cf50670fb005a8a6256fcc0311460a37";

    /**
     * The shape of {@link CrewIdentities}: two longs. Kept on its own pin and {@link CrewCodec#IDENTITIES_VERSION}
     * so a snapshot schema bump cannot refuse, then overwrite, the high-water file.
     */
    private static final String IDENTITIES_V1 =
            "0f6ce994326df94da3ea40b422b893913dfd0c91402ac66c5f7a76eabded8588";

    private final CrewCodec codec = new CrewCodec();

    @Test
    @DisplayName("a ship's whole crew state survives encoding exactly")
    void roundTrip() {
        CrewSystem crew = CrewSamples.populated(new CrewSamples.Port());
        assertTrue(crew.tasksOf(CrewSamples.SHIP).stream().anyMatch(task -> task.state().held()),
                "the crew holds work in flight");
        CrewShipSnapshot sample = crew.snapshotDirty(new TickStamp(12L)).get(0);
        assertTrue(sample.tasks().stream().noneMatch(task -> task.state().held()),
                "and it is saved open: the seat it was held through does not survive a save");
        assertTrue(sample.tasks().stream().anyMatch(task -> task.state() == CrewTaskState.WAITING_RETRY));
        assertTrue(sample.tasks().stream().anyMatch(task -> task.work() instanceof CrewWork.DamageControl));
        assertEquals(sample, codec.decode(codec.encode(sample)));
    }

    @Test
    @DisplayName("a Nullstar opt-in station order survives a crew snapshot round trip")
    void nullstarToggleOrderRoundTrips() {
        CrewTask task = CrewTask.posted(new CrewTaskId(1L), CrewSamples.SHIP, StationRoles.TACTICAL,
                new CrewWork.StationOrder(StationCommandKinds.WEAPON_SET_ENGAGE_ALL,
                        new CommandTarget.OnShip(CrewSamples.SHIP),
                        new CommandPayload.EngageAllNullstarTogglePayload()),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:nullstar-toggle", 1L, 10L);
        CrewShipSnapshot snapshot = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(task));
        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    @DisplayName("Issue #42: a crew order to confirm a route survives a crew snapshot round trip")
    void routeOrderRoundTrips() {
        CrewTask task = CrewTask.posted(new CrewTaskId(2L), CrewSamples.SHIP, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.NAV_SET_ROUTE, CommandTarget.NONE,
                        new CommandPayload.RoutePayload(java.util.Optional.of(
                                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "barnard")),
                                dev.voidcraft.model.navigation.RoutePreference.SAFEST, 4L, -7L)),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:route", 1L, 10L);
        CrewShipSnapshot snapshot = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(task));
        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    @DisplayName("Issue #781: crew orders to the drone fleet survive a crew snapshot round trip")
    void droneOrdersRoundTrip() {
        CrewTask fabricate = CrewTask.posted(new CrewTaskId(3L), CrewSamples.SHIP, StationRoles.DAMAGE_CONTROL,
                new CrewWork.StationOrder(StationCommandKinds.DRONE_FABRICATE,
                        new CommandTarget.OnShip(CrewSamples.SHIP),
                        new CommandPayload.DronePayload(new dev.voidcraft.model.drone.DroneCommand.Fabricate(
                                new dev.voidcraft.model.drone.DroneBayId(7L),
                                dev.voidcraft.model.component.ComponentGrade.CAPITAL))),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:drone-fabricate", 1L, 10L);
        CrewTask behave = CrewTask.posted(new CrewTaskId(4L), CrewSamples.SHIP, StationRoles.DAMAGE_CONTROL,
                new CrewWork.StationOrder(StationCommandKinds.DRONE_SET_BEHAVIOR,
                        new CommandTarget.OnShip(CrewSamples.SHIP),
                        new CommandPayload.DronePayload(new dev.voidcraft.model.drone.DroneCommand.SetBehavior(
                                dev.voidcraft.model.drone.DronePolicy.EMERGENCY, 3, 2, 25))),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:drone-behaviour", 1L, 10L);
        CrewShipSnapshot snapshot =
                new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(fabricate, behave));
        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    @DisplayName("every type reachable from the snapshot, every station payload and target included, is encodable")
    void closure() {
        List<String> unsupported = new ArrayList<>();
        RecordCodec.audit(CrewShipSnapshot.class, unsupported);
        assertEquals(List.of(), unsupported);
    }

    @Test
    @DisplayName("the format is pinned: a model change that would change the bytes cannot go unnoticed")
    void formatIsPinned() throws Exception {
        StringBuilder shape = new StringBuilder();
        describe(CrewShipSnapshot.class, new LinkedHashSet<>(), shape);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(shape.toString().getBytes(StandardCharsets.UTF_8)));
        assertEquals(FORMAT_V4, digest,
                "the crew model shape changed; review byte compatibility before updating the schema pin:\n" + shape);
    }

    @Test
    @DisplayName("v1 tractor orders keep working after their command domain moves from WEAPONS to TRACTOR")
    void migratesLegacyTractorCommandDomains() {
        List<CrewTask> tasks = List.of(
                legacyTractorTask(1L, "order:tractor-mode", "tractor.set_mode",
                        CommandDisposition.DESIRED_STATE,
                        new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.BORESIGHT)),
                legacyTractorTask(2L, "order:tractor-strength", "tractor.set_strength",
                        CommandDisposition.ACTION, new CommandPayload.TractorStrengthPayload(250, false)),
                legacyTractorTask(3L, "order:tractor-length", "tractor.set_length",
                        CommandDisposition.ACTION, new CommandPayload.TractorLengthPayload(100, false)));
        CrewShipSnapshot legacy = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), tasks);

        byte[] legacyBytes = codec.encode(legacy);
        // These tractor payload shapes are unchanged from v1; no Helm assist record is present in this frame.
        ByteBuffer.wrap(legacyBytes).putInt(Long.BYTES, 1);
        reframe(legacyBytes);
        CrewShipSnapshot restored = codec.decode(legacyBytes);

        assertEquals(List.of(StationCommandKinds.TRACTOR_SET_MODE, StationCommandKinds.TRACTOR_SET_STRENGTH,
                StationCommandKinds.TRACTOR_SET_LENGTH), restored.tasks().stream()
                .map(task -> ((CrewWork.StationOrder) task.work()).kind()).toList());
    }

    /** A ship holding one Helm warp order of each intent given, in that order. */
    private static CrewShipSnapshot warpOrders(Warp.Intent... intents) {
        List<CrewTask> tasks = new ArrayList<>();
        long id = 1;
        for (Warp.Intent intent : intents) {
            tasks.add(CrewTask.posted(new CrewTaskId(id++), CrewSamples.SHIP, StationRoles.HELM,
                    new CrewWork.StationOrder(StationCommandKinds.WARP_HELM, CommandTarget.NONE,
                            new CommandPayload.WarpPayload(intent)),
                    CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                    "order:warp-" + intent.word(), 1L, 10L));
        }
        return new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), tasks);
    }

    /**
     * A version 3 file holding an ARM and an EMERGENCY warp order, written by the build before the ways of going to
     * warp (commit 1e3631549, whose Warp.Intent ends at EMERGENCY). Frozen: these bytes must read the same forever.
     */
    private static final String OLDER_WARP_ORDERS =
            "00000000b48daed300000003000000000000001f0000000000000001000000000000000a000000000000000200000000"
            + "00000001000000000000001f00000009766f696463726166740000000468656c6d0000000c53746174696f6e4f726465"
            + "7200000009766f6964637261667400000009776172702e68656c6d0000000a4e415649474154494f4e00000006414354"
            + "494f4e000000044e6f6e650000000b576172705061796c6f61640000000341524d000001f4000001f400000000000952"
            + "4541434841424c450000000e6f726465723a776172702d61726d0000000000000001000000044f50454e000000000000"
            + "00000000000000000000000000000a000000000000000a00000000000000000000000000000000000200000000000000"
            + "1f00000009766f696463726166740000000468656c6d0000000c53746174696f6e4f7264657200000009766f69646372"
            + "61667400000009776172702e68656c6d0000000a4e415649474154494f4e00000006414354494f4e000000044e6f6e65"
            + "0000000b576172705061796c6f616400000009454d455247454e4359000001f4000001f4000000000009524541434841"
            + "424c45000000146f726465723a776172702d656d657267656e63790000000000000001000000044f50454e0000000000"
            + "0000000000000000000000000000000a000000000000000a00000000000000000000";

    @Test
    @DisplayName("warp orders written before the ways of going to warp read back the same, and are written the same")
    void olderWarpOrdersReadTheSame() {
        byte[] older = HexFormat.of().parseHex(OLDER_WARP_ORDERS);
        CrewShipSnapshot expected = warpOrders(Warp.Intent.ARM, Warp.Intent.EMERGENCY);

        assertEquals(expected, codec.decode(older));
        byte[] rewritten = codec.encode(expected);
        // Only the schema and its checksum move with the v4 targeting migration.
        ByteBuffer.wrap(rewritten).putInt(Long.BYTES, 3);
        reframe(rewritten);
        assertEquals(OLDER_WARP_ORDERS, HexFormat.of().formatHex(rewritten),
                "the warp payload and all surrounding task fields must retain their original bytes");
        for (Warp.Intent intent : List.of(Warp.Intent.ARM, Warp.Intent.CONFIRM, Warp.Intent.ENGAGE,
                Warp.Intent.ABORT, Warp.Intent.RESUME, Warp.Intent.RETURN, Warp.Intent.EMERGENCY)) {
            CrewShipSnapshot one = warpOrders(intent);
            assertEquals(one, codec.decode(codec.encode(one)), intent.name());
        }
    }

    @Test
    @DisplayName("the warp orders that choose a way of going round-trip, written by name")
    void theWaysOfGoingRoundTrip() {
        CrewShipSnapshot ways = warpOrders(Warp.Intent.NORMAL, Warp.Intent.TRANSWARP, Warp.Intent.RIPTIDE);
        byte[] bytes = codec.encode(ways);

        assertEquals(ways, codec.decode(bytes));
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        for (String name : List.of("NORMAL", "TRANSWARP", "RIPTIDE")) {
            assertTrue(latin.contains(name), name + " is written by name, so no other intent's bytes move");
        }
    }

    @Test
    @DisplayName("a warp factor order survives a crew snapshot round trip, written by its variant's name")
    void aWarpFactorOrderRoundTrips() {
        CrewTask task = CrewTask.posted(new CrewTaskId(1L), CrewSamples.SHIP, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.WARP_HELM, CommandTarget.NONE,
                        new CommandPayload.WarpFactorPayload(4)),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:warp-factor", 1L, 10L);
        CrewShipSnapshot sample = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(task));
        byte[] bytes = codec.encode(sample);

        assertEquals(sample, codec.decode(bytes));
        assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains("WarpFactorPayload"));
    }

    @Test
    @DisplayName("a warp follow switch order survives a crew snapshot round trip, its switch written by name")
    void aWarpFollowSwitchOrderRoundTrips() {
        CrewTask task = CrewTask.posted(new CrewTaskId(1L), CrewSamples.SHIP, StationRoles.AUTOMATION,
                new CrewWork.StationOrder(StationCommandKinds.AUTOMATION_REQUEST_EDIT, CommandTarget.NONE,
                        new CommandPayload.AutomationEditPayload(new dev.voidcraft.model.automation.AutomationEdit
                                .SetSwitch(dev.voidcraft.model.automation.AutomationSwitch.WARP_FOLLOW_ENGAGE, true))),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:warp-follow", 1L, 10L);
        CrewShipSnapshot sample = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(task));
        byte[] bytes = codec.encode(sample);

        assertEquals(sample, codec.decode(bytes));
        assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains("WARP_FOLLOW_ENGAGE"));
    }

    @Test
    @DisplayName("an INTERCEPT order survives a crew snapshot round trip, written by its variant's name")
    void anInterceptOrderRoundTrips() {
        CrewTask task = CrewTask.posted(new CrewTaskId(1L), CrewSamples.SHIP, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.NAV_INTERCEPT, CommandTarget.NONE,
                        new CommandPayload.InterceptPayload(3)),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:intercept", 1L, 10L);
        CrewShipSnapshot sample = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(task));
        byte[] bytes = codec.encode(sample);

        assertEquals(sample, codec.decode(bytes));
        assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains("InterceptPayload"));
    }

    @Test
    @DisplayName("a SLIPSTREAM order and its cancel survive a crew snapshot round trip, by their variants' names")
    void aSlipstreamOrderRoundTrips() {
        CrewTask chase = CrewTask.posted(new CrewTaskId(1L), CrewSamples.SHIP, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.NAV_SLIPSTREAM, CommandTarget.NONE,
                        new CommandPayload.SlipstreamPayload(3, 2)),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:slipstream", 1L, 10L);
        CrewTask cancel = CrewTask.posted(new CrewTaskId(2L), CrewSamples.SHIP, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.NAV_SLIPSTREAM, CommandTarget.NONE,
                        new CommandPayload.SlipstreamCancelPayload()),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE,
                "order:slipstream-cancel", 1L, 10L);
        CrewShipSnapshot sample = new CrewShipSnapshot(CrewSamples.SHIP, 1L, 10L, List.of(), List.of(chase, cancel));
        byte[] bytes = codec.encode(sample);

        assertEquals(sample, codec.decode(bytes));
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("SlipstreamPayload"));
        assertTrue(text.contains("SlipstreamCancelPayload"));
    }

    private static CrewTask legacyTractorTask(
            long id, String sourceKey, String path, CommandDisposition disposition, CommandPayload payload) {
        StationCommandKind legacyKind = new StationCommandKind("voidcraft", path, CommandDomain.WEAPONS, disposition);
        return CrewTask.posted(new CrewTaskId(id), CrewSamples.SHIP, StationRoles.TACTICAL,
                new CrewWork.StationOrder(legacyKind, new CommandTarget.OnComponent(new ComponentKey(id)), payload),
                CrewPriority.of(500, 500), java.util.Optional.empty(), CrewReachability.REACHABLE, sourceKey, 1L, 10L);
    }

    @Test
    @DisplayName("identity marks survive encoding exactly, on their own schema version")
    void identitiesRoundTrip() {
        CrewIdentities marks = new CrewIdentities(3L, 5L);
        byte[] bytes = codec.encodeIdentities(marks);
        assertEquals(CrewCodec.IDENTITIES_VERSION, ByteBuffer.wrap(bytes).getInt(Long.BYTES));
        assertEquals(marks, codec.decodeIdentities(bytes));
        assertEquals(CrewCodec.VERSION, ByteBuffer.wrap(codec.encode(CrewSamples.sample())).getInt(Long.BYTES),
                "a snapshot bump is a different constant than the identity file's");
    }

    @Test
    @DisplayName("the identity-file shape is pinned on its own, so a snapshot change cannot hide one")
    void identitiesFormatIsPinned() throws Exception {
        StringBuilder shape = new StringBuilder();
        describe(CrewIdentities.class, new LinkedHashSet<>(), shape);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(shape.toString().getBytes(StandardCharsets.UTF_8)));
        assertEquals(IDENTITIES_V1, digest, "the identity-file shape changed; bump IDENTITIES_VERSION first:\n"
                + shape);
    }

    private static void describe(Type type, Set<Type> seen, StringBuilder out) {
        if (!seen.add(type)) {
            return;
        }
        Class<?> raw = type instanceof ParameterizedType parameterized
                ? (Class<?>) parameterized.getRawType() : (Class<?>) type;
        if (type instanceof ParameterizedType parameterized) {
            for (Type argument : parameterized.getActualTypeArguments()) {
                describe(argument, seen, out);
            }
            return;
        }
        if (raw.isEnum()) {
            out.append(raw.getName()).append(" enum ").append(Arrays.toString(raw.getEnumConstants())).append('\n');
        } else if (raw.isRecord()) {
            out.append(raw.getName()).append(" record");
            for (RecordComponent component : raw.getRecordComponents()) {
                out.append(' ').append(component.getName()).append(':').append(component.getGenericType()
                        .getTypeName());
            }
            out.append('\n');
            for (RecordComponent component : raw.getRecordComponents()) {
                describe(component.getGenericType(), seen, out);
            }
        } else if (raw.isSealed()) {
            out.append(raw.getName()).append(" sealed");
            Class<?>[] permitted = raw.getPermittedSubclasses();
            Arrays.sort(permitted, (a, b) -> a.getName().compareTo(b.getName()));
            for (Class<?> each : permitted) {
                out.append(' ').append(each.getSimpleName());
            }
            out.append('\n');
            for (Class<?> each : permitted) {
                describe(each, seen, out);
            }
        }
    }

    @Test
    @DisplayName("a file from a schema this runtime does not know is refused as unsupported, not misread")
    void unknownVersion() {
        byte[] bytes = codec.encode(CrewSamples.sample());
        ByteBuffer.wrap(bytes).putInt(Long.BYTES, CrewCodec.VERSION + 1);
        reframe(bytes);
        assertThrows(UnsupportedCrewSchemaException.class, () -> codec.decode(bytes));
    }

    @Test
    @DisplayName("an identity file from a schema this runtime does not know is refused as unsupported")
    void unknownIdentitiesVersion() {
        byte[] bytes = codec.encodeIdentities(new CrewIdentities(3L, 5L));
        ByteBuffer.wrap(bytes).putInt(Long.BYTES, CrewCodec.IDENTITIES_VERSION + 1);
        reframe(bytes);
        assertThrows(UnsupportedCrewSchemaException.class, () -> codec.decodeIdentities(bytes));
    }

    @Test
    @DisplayName("a flipped bit, a truncated file and trailing bytes are each refused as corrupt")
    void corruption() {
        byte[] good = codec.encode(CrewSamples.sample());

        byte[] flipped = good.clone();
        flipped[flipped.length / 2] ^= 0x10;
        CorruptCrewDataException checksum = assertThrows(CorruptCrewDataException.class,
                () -> codec.decode(flipped));
        assertTrue(checksum.getMessage().contains("checksum"));

        assertThrows(CorruptCrewDataException.class, () -> codec.decode(Arrays.copyOf(good, 6)));
        byte[] truncated = Arrays.copyOf(good, good.length - 5);
        reframe(truncated);
        assertThrows(CorruptCrewDataException.class, () -> codec.decode(truncated));

        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        reframe(trailing);
        assertThrows(CorruptCrewDataException.class, () -> codec.decode(trailing));
    }

    @Test
    @DisplayName("any single corrupted byte behind a valid checksum decodes to a valid state or is refused as corrupt")
    void everyByteFlip() {
        byte[] good = codec.encode(CrewSamples.sample());
        int decoded = 0;
        int refused = 0;
        for (int index = Long.BYTES + Integer.BYTES; index < good.length; index++) {
            for (int mask : new int[] {0x01, 0x80, 0xFF}) {
                byte[] bad = good.clone();
                bad[index] ^= (byte) mask;
                reframe(bad);
                try {
                    codec.decode(bad);
                    decoded++;
                } catch (CorruptCrewDataException expected) {
                    refused++;
                }
            }
        }
        assertTrue(refused > 0 && decoded + refused == 3 * (good.length - Long.BYTES - Integer.BYTES),
                "nothing but a value or a named corruption: " + decoded + " decoded, " + refused + " refused");
    }

    @Test
    @DisplayName("a record that refuses its stored fields is reported as corrupt data")
    void recordInvariantsRunAgain() {
        byte[] bytes = codec.encode(CrewSamples.sample());
        // The snapshot's revision is the second component, right after the ship key's long.
        ByteBuffer.wrap(bytes).putLong(Long.BYTES + Integer.BYTES + Long.BYTES, -5L);
        reframe(bytes);
        CorruptCrewDataException refused = assertThrows(CorruptCrewDataException.class, () -> codec.decode(bytes));
        assertTrue(refused.getMessage().contains("CrewShipSnapshot"), refused.getMessage());
    }

    private static void reframe(byte[] bytes) {
        CRC32 checksum = new CRC32();
        checksum.update(bytes, Long.BYTES, bytes.length - Long.BYTES);
        ByteBuffer.wrap(bytes).putLong(0, checksum.getValue());
    }
}
