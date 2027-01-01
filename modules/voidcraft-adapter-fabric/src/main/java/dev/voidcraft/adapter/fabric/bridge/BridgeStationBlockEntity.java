package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.application.station.ConsoleSeatLeaves;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The server-side authority of one physical bridge console.
 *
 * <p>Binding, session/lease acquisition, command submission, and alert-light presentation all
 * happen through {@link PhysicalStationHost} and {@link BridgeStatusSource} — this class carries
 * no game rule of its own. See {@link BridgeIds} for how the equivalent client-side screen finds
 * this same data.
 *
 * <p><b>The block's own position is ship-local, not world-space, whenever it is aboard a ship.</b>
 * A level stores a ship's blocks in the ship's own authoring region, so this block entity's
 * {@code worldPosition} is a {@link BlockCell} on the ship — which is exactly what the station
 * registry indexes by. That is why nothing here builds a
 * {@link dev.voidcraft.model.space.WorldPoint} from it; an earlier revision did, and every
 * console placed on a real Valkyrien Skies ship queried a point tens of millions of blocks away,
 * matched no ship, bound no station, and opened nothing when right-clicked, without logging a
 * word. Which coordinate space a level stores a ship's blocks in is an engine fact and is stated
 * on the far side of {@code ShipLocatorPort.shipOwningPlacedBlock}, never assumed here.
 *
 * <p><b>Honest simplification:</b> each connected player is treated as one station-protocol
 * session at a fixed incarnation, closed on menu-close and swept by
 * {@link dev.voidcraft.model.station.StationPolicy#sessionTimeoutTicks()} on an ungraceful
 * disconnect, rather than a full per-connection incarnation counter. See the Issue #19
 * verification README for why.
 */
public final class BridgeStationBlockEntity extends BlockEntity implements MenuProvider {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/station");

    /** Engineering's status array size. */
    public static final int ENGINEERING_STATUS_SIZE =
            30 + dev.voidcraft.model.environment.EnvironmentReadout.WORDS;
    /** Science's status array size: which array it commands and whether it commands them all. */
    public static final int SCIENCE_STATUS_SIZE = 4;
    /**
     * Helm's status array size: the fields {@link BridgeStatusSource#helmStatus} fills, then this
     * console's own keypad ({@link #HELM_IDX_KEYPAD_FLAGS} onward), which is per console rather than
     * per hull and so is written by the console itself.
     */
    public static final int HELM_STATUS_SIZE = 56;
    /**
     * Tactical's status array size: presence, the ship's alert, ENGAGE ALL's state (ADR-0087), the automatic Nullstar
     * switch and the follow through warp (ADR-0187 D18). The rest of this console's readout is per observer, not per
     * hull, and travels its own channels.
     */
    public static final int TACTICAL_STATUS_SIZE = 5 + EngageAllWords.WORDS + WarpFollowWords.WORDS;
    /**
     * The width of the one status array every console's menu syncs: the widest role's words, then the
     * main viewer's ({@link #VIEWER_IDX}).
     *
     * <p>One array serves every role because one block entity class does, and a menu must add as many
     * data slots as the array it is handed really has: a client menu with fewer would be asked to set a
     * slot it does not own the first time a trailing field changed.
     */
    public static final int STATUS_SIZE = HELM_STATUS_SIZE + ViewerStatus.WORDS;

    /**
     * Where the ship's main-viewer status starts, on every console (ADR-0078 D4): the
     * {@link ViewerStatus#WORDS} words after the widest role's own. Every console carries them, so any
     * console page can host the viewer's controls — the viewscreen console and the Captain's Viewer page
     * today, Helm and Tactical when they adopt the panel — and read what the screens show from its own
     * menu. They name views and sectors, never a component or a ship.
     */
    public static final int VIEWER_IDX = HELM_STATUS_SIZE;

    public static final int IDX_PRESENT = 0;
    public static final int ENG_IDX_MODE = 1;
    public static final int ENG_IDX_CEILING = 2;
    public static final int ENG_IDX_TARGET = 3;
    public static final int ENG_IDX_HEAT_PERMILLE = 4;
    public static final int ENG_IDX_COOLANT_PERMILLE = 5;
    public static final int ENG_IDX_ALARM = 6;
    public static final int ENG_IDX_SHIP_ALERT = 7;
    public static final int ENG_IDX_NETWORK_OVERLOADED = 8;
    public static final int ENG_IDX_QUEUED_TRIPS = 9;
    /** Which reactor the console commands, 1-based, 0 with none (Issue #272, {@link ConsoleSelection}). */
    public static final int ENG_IDX_SELECTED = 10;
    /** How many reactors it can select. */
    public static final int ENG_IDX_COUNT = 11;
    /** 1 when its next command goes to every reactor. */
    public static final int ENG_IDX_APPLY_ALL = 12;

    /*
     * The selected reactor's live power and thermal balance. Every word is one slot, so
     * every one is clamped to a signed short at the source: vanilla carries a menu slot as a short
     * on a dedicated server. Stored heat alone reads zero for a healthy reactor that cools what it
     * makes, so the console also needs what is drawn, what is made, and what is removed.
     */
    /** Watts the allocation actually drew from this reactor — not {@link #ENG_IDX_CEILING}, what it may deliver. */
    public static final int ENG_IDX_UTILIZED = 13;
    /** The generator's declared capacity in watts. */
    public static final int ENG_IDX_DECLARED = 14;
    /** Heat generated this tick. */
    public static final int ENG_IDX_HEAT_IN = 15;
    /** Heat the cooling loop removed this tick. */
    public static final int ENG_IDX_HEAT_REMOVED = 16;
    /** The most heat this tick's cooling could have removed, given its coolant and cooling damage. */
    public static final int ENG_IDX_COOLING_CAPACITY = 17;
    /** Cooling-path damage, 0 intact through 1000 severed. */
    public static final int ENG_IDX_COOLING_DAMAGE_PERMILLE = 18;
    /** Where the warning alarm sits on the {@link #ENG_IDX_HEAT_PERMILLE} scale. */
    public static final int ENG_IDX_HEAT_WARNING_PERMILLE = 19;
    /** Where the critical (auto-scram) alarm sits on that scale. */
    public static final int ENG_IDX_HEAT_CRITICAL_PERMILLE = 20;
    /** The {@code ReactorAlarmCause} ordinal behind the alarm. */
    public static final int ENG_IDX_ALARM_CAUSE = 21;
    public static final int ENG_IDX_EMERGENCY_MODE = 22;
    public static final int ENG_IDX_EMERGENCY_PHASE = 23;
    public static final int ENG_IDX_EMERGENCY_OPERATIONS = 24;
    public static final int ENG_IDX_EMERGENCY_STARVED = 25;
    public static final int ENG_IDX_EMERGENCY_CLOSED = 26;
    public static final int ENG_IDX_EMERGENCY_OVERRIDES = 27;
    public static final int ENG_IDX_EMERGENCY_NETWORKS = 28;
    public static final int ENG_IDX_EMERGENCY_CANDIDATES = 29;
    /** ADR-0180: the environment words start here, after Engineering's own. */
    public static final int ENG_IDX_ENVIRONMENT = 30;

    /** Which sensor array the Science console commands, 1-based, 0 with none. */
    public static final int SCI_IDX_SELECTED = 1;
    /** How many arrays it can select. */
    public static final int SCI_IDX_COUNT = 2;
    /** 1 when its next mode command goes to every array. */
    public static final int SCI_IDX_APPLY_ALL = 3;
    /** ADR-0180: the environment words, after Science's own. */
    public static final int SCI_IDX_ENVIRONMENT = 4;

    /*
     * Helm's layout. Every field that can leave a signed short's range — velocities, forces,
     * positions, distances — rides in two slots, low word first (HelmStatusWords): vanilla carries a
     * menu slot as a short on a dedicated server, and a single slot turned the Endeavour's 25 MN of
     * weight support into noise there (Issue #283).
     */
    public static final int HELM_IDX_TOKEN_HELD = 1;
    public static final int HELM_IDX_STATUS = 2;
    public static final int HELM_IDX_SATURATED = 3;
    public static final int HELM_IDX_FEASIBLE = 4;
    public static final int HELM_IDX_EXCLUDED = 5;
    /** Ship-local velocity, centimetres a second, two slots each. */
    public static final int HELM_IDX_VEL_X = 6;
    public static final int HELM_IDX_VEL_Y = 8;
    public static final int HELM_IDX_VEL_Z = 10;
    public static final int HELM_IDX_DEGRADED_COUNT = 12;
    public static final int HELM_IDX_SHIP_ALERT = 13;
    /** The last commanded wrench's force on ship axes, in newtons (Issue #166), two slots each. */
    public static final int HELM_IDX_THRUST_REQUESTED_X = 14;
    public static final int HELM_IDX_THRUST_REQUESTED_Y = 16;
    public static final int HELM_IDX_THRUST_REQUESTED_Z = 18;
    /**
     * How much of the requested force's magnitude the allocator delivered, in thousandths;
     * {@code 1000} when nothing was requested. The gap {@code 1000 - this} is what a saturated or
     * starved maneuver costs, read as a bar rather than the {@link #HELM_IDX_SATURATED} boolean
     * alone.
     */
    public static final int HELM_IDX_THRUST_ACHIEVED_PERMILLE = 20;
    /**
     * AssistFlags mask: bits 0–3 damping, heading hold, velocity match, hover; bits 4–6 angular damping,
     * linear damping and weight support. Existing bits retain their legacy meanings.
     */
    public static final int HELM_IDX_ASSISTS = 21;
    /**
     * The bit of {@link #HELM_IDX_ASSISTS} that says her hover flies Up and Down on the FINE 10 m/s climb rather than
     * at full power (ADR-0064 Amendment 1). Above the seven assist flags' bits.
     */
    public static final int HELM_ASSIST_FINE_HOVER = 0x80;
    /** Actuators excluded for {@code ActuatorExclusionReason.DESTROYED}. */
    public static final int HELM_IDX_EXCL_DESTROYED = 22;
    /** Actuators excluded for {@code ActuatorExclusionReason.INOPERATIVE}. */
    public static final int HELM_IDX_EXCL_INOPERATIVE = 23;
    /** Actuators excluded for {@code ActuatorExclusionReason.DISABLED}. */
    public static final int HELM_IDX_EXCL_DISABLED = 24;
    /** Actuators excluded for {@code ActuatorExclusionReason.HEAT_LOCKED}. */
    public static final int HELM_IDX_EXCL_HEAT_LOCKED = 25;
    /** Actuators excluded for {@code ActuatorExclusionReason.POWER_STARVED}. */
    public static final int HELM_IDX_EXCL_POWER_STARVED = 26;
    /** Actuators excluded for {@code ActuatorExclusionReason.ALIGNMENT_EXCLUDED}. */
    public static final int HELM_IDX_EXCL_ALIGNMENT_EXCLUDED = 27;
    /**
     * Why the last solve could not run at all, when {@code HELM_IDX_STATUS} reads
     * {@code HelmStatus.ALLOCATOR_FAILED}: {@code PropulsionFaultCode.ordinal() + 1}, or {@code 0}
     * when there is no fault to report (any other status, or a status carried over from a tick this
     * session could not re-derive one for).
     */
    public static final int HELM_IDX_ALLOCATOR_FAULT = 28;
    /** The Helm's throttle lever, in thousandths (Issue #283). */
    public static final int HELM_IDX_THROTTLE_PERMILLE = 29;
    /** Her world height — the world y of her position — in centimetres, two slots. */
    public static final int HELM_IDX_ALTITUDE_CM = 30;
    /** Her world vertical speed, centimetres a second, two slots. */
    public static final int HELM_IDX_VERTICAL_SPEED_CM = 32;
    /** {@code AutopilotMode.ordinal()}. */
    public static final int HELM_IDX_AUTOPILOT_MODE = 34;
    /** {@code AutopilotStatus.ordinal()}. */
    public static final int HELM_IDX_AUTOPILOT_STATUS = 35;
    /** Why the autopilot last let go: {@code AutopilotRelease.ordinal() + 1}, or {@code 0} for never. */
    public static final int HELM_IDX_AUTOPILOT_RELEASE = 36;
    /** Whether a destination is being reported at all: {@code 1} or {@code 0}. */
    public static final int HELM_IDX_AUTOPILOT_HAS_DESTINATION = 37;
    /** The autopilot's destination, whole world metres, two slots each. */
    public static final int HELM_IDX_AUTOPILOT_DEST_X = 38;
    public static final int HELM_IDX_AUTOPILOT_DEST_Y = 40;
    public static final int HELM_IDX_AUTOPILOT_DEST_Z = 42;
    /** Distance to it in decimetres, two slots; {@code -1} when there is none. */
    public static final int HELM_IDX_AUTOPILOT_DISTANCE_DM = 44;
    /** Compass bearing to it in whole degrees, {@code [0, 359]}; {@code -1} when there is none. */
    public static final int HELM_IDX_AUTOPILOT_BEARING = 46;
    /** Time to it in whole seconds, capped at 32 767; {@code -1} when she is not closing. */
    public static final int HELM_IDX_AUTOPILOT_ETA_S = 47;
    /**
     * The Helm's power distribution (task #35, ADR-0098), packed as {@code engines * 100 + shields * 10 + weapons}
     * pips: {@link #powerOf} reads it back.
     */
    public static final int HELM_IDX_POWER = 48;
    /** This console's own keypad: flags ({@link HelmKeypad#flags()}). Written by the console, not the source. */
    public static final int HELM_IDX_KEYPAD_FLAGS = 49;
    /** The keypad's X, Y, Z magnitudes, two slots each. */
    public static final int HELM_IDX_KEYPAD_X = 50;
    public static final int HELM_IDX_KEYPAD_Y = 52;
    public static final int HELM_IDX_KEYPAD_Z = 54;
    /** How many Helm slots the status source fills; the keypad follows. */
    public static final int HELM_SOURCE_SIZE = HELM_IDX_KEYPAD_FLAGS;

    /**
     * Packs a power distribution into its one slot.
     *
     * @param distribution the distribution
     * @return {@code engines * 100 + shields * 10 + weapons}
     */
    public static int packPower(dev.voidcraft.model.power.PowerDistribution distribution) {
        return distribution.engines() * 100 + distribution.shields() * 10 + distribution.weapons();
    }

    /**
     * Reads a power distribution back from its slot.
     *
     * @param word the slot
     * @return the distribution; balanced for a slot that does not hold one (a console that has not been sent one)
     */
    public static dev.voidcraft.model.power.PowerDistribution powerOf(int word) {
        int engines = word / 100;
        int shields = word / 10 % 10;
        int weapons = word % 10;
        try {
            return new dev.voidcraft.model.power.PowerDistribution(engines, shields, weapons);
        } catch (IllegalArgumentException notOne) {
            return dev.voidcraft.model.power.PowerDistribution.BALANCED;
        }
    }

    /**
     * The ship's own alert level, for the Tactical console's border and its block light.
     *
     * <p>Tactical syncs nothing else through the menu on purpose. Its locks are per observer and
     * arrive on {@code voidcraft:science_report} — a channel the server already filters to what
     * the receiving seat knows — and copying them through a per-hull {@code ContainerData} would
     * be a second, wider path to the same facts.
     */
    public static final int TAC_IDX_SHIP_ALERT = 1;
    /** Where ENGAGE ALL's state starts on the Tactical console ({@link EngageAllWords}, ADR-0087). */
    public static final int TAC_IDX_ENGAGE = 2;
    /** Automatic Nullstar opt-in status, synchronized with all Tactical consoles. */
    public static final int TAC_IDX_NULLSTAR_AUTO = TAC_IDX_ENGAGE + EngageAllWords.WORDS;
    /** Where a PURSUE or ENGAGE ALL follow through warp starts on the Tactical console ({@link WarpFollowWords}). */
    public static final int TAC_IDX_WARP_FOLLOW = TAC_IDX_NULLSTAR_AUTO + 1;
    /**
     * The ship's fire-control arrays: how many, and the mode they share ({@link FireControlStatusWord}, ADR-0192), so
     * Tactical's fire-control keys light the mode in force. A per-hull fact about her own hardware, like the alert.
     */
    public static final int TAC_IDX_FIRE_CONTROL = TAC_IDX_WARP_FOLLOW + WarpFollowWords.WORDS;

    /** {@code voidcraft:reactor.scram} through button id 1. */
    public static final int BUTTON_REACTOR_SCRAM = 1;
    /** {@code voidcraft:reactor.shutdown} through button id 2. */
    public static final int BUTTON_REACTOR_SHUTDOWN = 2;
    /** {@code voidcraft:reactor.restart} through button id 3. */
    public static final int BUTTON_REACTOR_RESTART = 3;
    /** {@code voidcraft:reactor.flush_coolant} through button id 4. */
    public static final int BUTTON_REACTOR_FLUSH = 4;
    /** {@code voidcraft:reactor.set_target} ramp-up preset through button id 5. */
    public static final int BUTTON_REACTOR_TARGET_UP = 5;
    /** {@code voidcraft:reactor.set_target} ramp-down preset through button id 6. */
    public static final int BUTTON_REACTOR_TARGET_DOWN = 6;
    /** {@code voidcraft:reactor.set_target} auto preset through button id 7. */
    public static final int BUTTON_REACTOR_TARGET_AUTO = 7;
    /**
     * One region's shield allocation presets start here: {@code BASE + region.ordinal() * 2} is
     * the LOW-priority preset and {@code + 1} is the HIGH-priority preset, for all six {@link
     * dev.voidcraft.model.shield.ShieldRegion} values, button ids 50..61. Engineering's half of
     * Issue #21 ({@code voidcraft:shield.set_allocation}, POWER domain), given a physical home on
     * the console that already holds POWER — see ADR-0047 Decision D3, not Tactical's overcharge
     * console. Two fixed presets rather than the full five {@link
     * dev.voidcraft.model.power.PowerPriority} bands, the same discrete-lever simplicity {@link
     * #BUTTON_TACTICAL_OVERCHARGE_BASE} already chose.
     */
    public static final int BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE = 50;
    /**
     * Engineering's TRANSPORTERS key (plan section 13.5): every transporter of hers to STANDBY when any is not, else
     * every one back ON ({@code voidcraft:transporter.set_enabled}, POWER domain).
     */
    public static final int BUTTON_ENGINEERING_TRANSPORTERS = 8;
    public static final int BUTTON_ENGINEERING_EMERGENCY_BASE = 90;
    /**
     * The Captain's console: authorize involuntary transport for 60 s (ADR-0156 D5). Below the main viewer's ids, as
     * every role's id is, and within a signed byte, which is all vanilla's button packet carries.
     */
    public static final int BUTTON_CAPTAIN_AUTHORIZE_INVOLUNTARY = 45;

    /** Discrete Helm maneuver presets, button ids 10..18 (see {@link #handleButton}). */
    public static final int BUTTON_HELM_MANEUVER_BASE = 10;
    /** Helm emergency stop, button id 19. */
    public static final int BUTTON_HELM_EMERGENCY_STOP = 19;
    /** Helm attitude presets — pitch up, pitch down, roll left, roll right — button ids 80..83. */
    public static final int BUTTON_HELM_ATTITUDE_BASE = 80;

    /**
     * One region's overcharge presets start here: {@code BASE + region.ordinal() * 2} is nominal
     * (1000 permille, no overcharge) and {@code + 1} is boost, for all six {@link
     * dev.voidcraft.model.shield.ShieldRegion} values, button ids 20..31. A first vertical slice
     * offers two fixed presets per region rather than continuous adjustment, the same discrete-lever
     * simplicity {@link HelmManeuvers} already chose over an analog stick.
     */
    public static final int BUTTON_TACTICAL_OVERCHARGE_BASE = 20;
    /** {@code voidcraft:weapon.request_fire} on the ship's primary mount, forward, button id 32. */
    public static final int BUTTON_TACTICAL_WEAPON_FIRE = 32;
    /** {@code voidcraft:launcher.request_launch} on the ship's primary mount, forward, undesignated. */
    public static final int BUTTON_TACTICAL_LAUNCHER_FIRE = 33;
    /** {@code voidcraft:pointdefense.set_mode} OFF on the ship's primary mount. */
    public static final int BUTTON_TACTICAL_POINT_DEFENSE_OFF = 34;
    /** {@code voidcraft:pointdefense.set_mode} AUTO on the ship's primary mount. */
    public static final int BUTTON_TACTICAL_POINT_DEFENSE_AUTO = 35;
    /** {@code voidcraft:pointdefense.set_mode} MANUAL on the ship's primary mount. */
    public static final int BUTTON_TACTICAL_POINT_DEFENSE_MANUAL = 36;
    /**
     * {@code voidcraft:targeting.select_target} on this seat's next designatable contact, whole hull,
     * button id 37 (Issue #162). The server picks the contact from the seat's own knowledge — see
     * {@link BridgeStatusSource#nextDesignationToken} — so a button id never has to carry a token.
     */
    public static final int BUTTON_TACTICAL_DESIGNATE_NEXT = 37;
    /** {@code voidcraft:targeting.release_target}: let go of this seat's designation, button id 38. */
    public static final int BUTTON_TACTICAL_RELEASE_TARGET = 38;
    /**
     * {@code voidcraft:shield.set_colour} (ADR-0063 D13): {@code BASE + colour.wireId()} commands the
     * ship's bubble colour, button ids 70..73 for the four {@link ShieldColour} values. One id per
     * colour rather than a "next" id, so a press is an explicit desired state the pipeline can
     * coalesce, and the server never reads anything to decide what a press meant; the console
     * offers the colour after the one its own readout shows.
     */
    public static final int BUTTON_TACTICAL_SHIELD_COLOUR_BASE = 70;
    /**
     * {@code voidcraft:shield.set_enabled} OFF, button id 74: stands every region of the ship's shield
     * down. One id per state, like the colours, so a press is an explicit desired state.
     */
    public static final int BUTTON_TACTICAL_SHIELD_OFF = 74;
    /** {@code voidcraft:shield.set_enabled} ON, button id 75: raises every region again. */
    public static final int BUTTON_TACTICAL_SHIELD_ON = 75;
    /**
     * {@code voidcraft:weapon.request_fire} on one weapon slot: {@code BASE + slot - 1} fires the
     * mount the console labels {@code W<slot>}, button ids 80..95 (ADR-0067). The server resolves the
     * slot through the same numbering the readiness rows use, so the id never carries an identity the
     * client could not know. Button 32 stays the W1 alias.
     */
    public static final int BUTTON_TACTICAL_WEAPON_SLOT_BASE = 80;
    /** How many weapon slots have their own fire key: the readiness report's row ceiling. */
    public static final int TACTICAL_WEAPON_SLOTS = 16;
    /** {@code voidcraft:launcher.request_launch} on one launcher slot, button ids 96..103. */
    public static final int BUTTON_TACTICAL_LAUNCHER_SLOT_BASE = 96;
    /** How many launcher slots have their own launch key: the readiness report's row ceiling. */
    public static final int TACTICAL_LAUNCHER_SLOTS = 8;
    /**
     * FIRE ALL, button id 104: the same one bank-fire command as the Banks page's FIRE ALL
     * ({@link TacticalBankButtons#FIRE_ALL_BEARING}, ADR-0090). With a target, every mount and tube
     * that bears on it fires; with none, every energy mount along its facing. It used to submit one
     * fire command per mount, so a capital hull's hundred mounts ran into the per-tick submission
     * limit ("too many commands") and every phaser was aimed at the lock whether it bore or not.
     */
    public static final int BUTTON_TACTICAL_FIRE_ALL = 104;
    /**
     * NULLSTAR, button id 40 (ADR-0151): launch every Nullstar launcher on the ship, and nothing else. It is
     * the manual launch key; FIRE ALL (104) and the Banks page
     * leave Nullstar mounts out, since they belong to no bank ({@link TacticalFirePresets#nullstarLaunch}).
     */
    public static final int BUTTON_TACTICAL_NULLSTAR_LAUNCH = 40;
    /** Toggle automatic Nullstar firing during ENGAGE ALL. */
    public static final int BUTTON_TACTICAL_NULLSTAR_AUTO = 51;

    /**
     * BARRAGE, button id 50 (Issue #716): a Capital Barrage from every Capital flak cannon on the ship, and nothing
     * else ({@link TacticalFirePresets#flakBarrage}). FIRE ALL (104), the Banks page and ENGAGE ALL (108) never send
     * a Barrage. 50 is Engineering's shield-allocation base on the Engineering page; ids are dispatched by page.
     */
    public static final int BUTTON_TACTICAL_FLAK_BARRAGE = 50;

    /** One preset overcharge target, no overcharge: {@link CommandPayload.ShieldOverchargePayload}. */
    private static final int OVERCHARGE_NOMINAL_PERMILLE = 1000;
    /** The other preset: a fixed, moderate boost above nominal. */
    private static final int OVERCHARGE_BOOST_PERMILLE = 1300;

    /**
     * Engineering and Science: select the previous reactor or array, button id 105 (Issue #272,
     * ADR-0071). The selection is held on the server by the console ({@link ConsoleSelection}); these
     * three keys submit no station command, and are dispatched by role like every other id here.
     */
    public static final int BUTTON_SELECT_PREVIOUS = 105;
    /** Engineering and Science: select the next reactor or array, button id 106. */
    public static final int BUTTON_SELECT_NEXT = 106;
    /** Engineering and Science: switch whether the next command goes to every one, button id 107. */
    public static final int BUTTON_APPLY_ALL = 107;

    /**
     * Tactical: ENGAGE ALL, or DISENGAGE while it runs, button id 108 (ADR-0087). Pressed at a seat that
     * holds the console's lease it orders {@code voidcraft:weapon.set_engage_all} on, and the automation
     * takes the console over from that seat; pressed at the seat it took the console from, it takes the
     * console back, which stands the automation down.
     */
    public static final int BUTTON_TACTICAL_ENGAGE_ALL = 108;

    /**
     * Tactical: PURSUE &amp; DESTROY, or DISENGAGE while a pursuit runs, button id 39 (ADR-0106), beside the
     * designate (37) and release (38) keys whose target it chases. The same order as
     * ENGAGE ALL under {@code PURSUIT} rules: the automation chases the ship this seat has designated and fires only
     * at it until it is destroyed, then holds station. Like ENGAGE ALL it keeps fighting when the crew member
     * closes the console.
     */
    public static final int BUTTON_TACTICAL_PURSUE = 39;
    /**
     * Tactical's transport window keys (plan section 12.3, D-07): {@code BUTTON_TACTICAL_WINDOW_BASE + region} opens a
     * window on that region, in {@link dev.voidcraft.model.shield.ShieldRegion} order.
     */
    public static final int BUTTON_TACTICAL_WINDOW_BASE = 41;
    /** Tactical: auto-approve friendly window requests, or not. */
    public static final int BUTTON_TACTICAL_WINDOW_AUTO = 47;
    /** Tactical: approve the oldest window request. */
    public static final int BUTTON_TACTICAL_WINDOW_APPROVE = 48;
    /** Tactical: deny the oldest window request. */
    public static final int BUTTON_TACTICAL_WINDOW_DENY = 49;

    /**
     * Defense (ADR-0148): the first of the Defense Console's nine keys, ids 60 to 70. 60 and 61 switch hull
     * polarization off and on; 62 to 65 set its power level 1 to 4; 68, 69 and 70 order the stealth field off, to
     * camouflage and to cloak. 66 and 67 are unused: breach containment has no switch, it is up whenever the ship has
     * power. Each is a station command the pipeline decides against the seat's DEFENSE domain and lease.
     */
    public static final int BUTTON_DEFENSE_BASE = 60;
    /** Polarization off. */
    public static final int BUTTON_DEFENSE_POLARIZE_OFF = BUTTON_DEFENSE_BASE;
    /** Polarization on. */
    public static final int BUTTON_DEFENSE_POLARIZE_ON = BUTTON_DEFENSE_BASE + 1;
    /** Power level 1; levels 2 to 4 follow. */
    public static final int BUTTON_DEFENSE_LEVEL_BASE = BUTTON_DEFENSE_BASE + 2;
    /** Stealth off. */
    public static final int BUTTON_DEFENSE_STEALTH_OFF = BUTTON_DEFENSE_BASE + 8;
    /** Camouflage. */
    public static final int BUTTON_DEFENSE_CAMOUFLAGE = BUTTON_DEFENSE_BASE + 9;
    /** Cloak. */
    public static final int BUTTON_DEFENSE_CLOAK = BUTTON_DEFENSE_BASE + 10;

    /** {@code voidcraft:sensor.set_mode} PASSIVE on the ship's primary array, button id 40. */
    public static final int BUTTON_SCIENCE_SENSOR_MODE_PASSIVE = 40;
    /** {@code voidcraft:sensor.set_mode} ACTIVE on the ship's primary array. */
    public static final int BUTTON_SCIENCE_SENSOR_MODE_ACTIVE = 41;
    /** {@code voidcraft:sensor.set_mode} FOCUSED on the ship's primary array. */
    public static final int BUTTON_SCIENCE_SENSOR_MODE_FOCUSED = 42;

    private static final int TARGET_STEP_WATTS = 8;

    /**
     * The next command sequence any console will submit.
     *
     * <p>Was {@code now.tick()}, and that lost presses. {@code StationCommandBus} keeps one replay
     * watermark per session and refuses {@code sequence <= watermark}, and a physical console's
     * session key is fixed per actor — so <b>any two presses an operator makes inside the same
     * fifty-millisecond tick collided</b>, not just a double-click of one key: Forward then Yaw,
     * or a Helm key and an Engineering key at two consoles, and the second was answered
     * {@code REPLAY_OR_SEQUENCE} and dropped.
     *
     * <p>One counter for every console rather than one each, because the watermark those presses
     * share is per session and an operator's session follows them from console to console. A
     * counter that only ever increases satisfies "strictly increasing" for every session at once,
     * which per-console counters would not. It is static for the same reason and needs no reset: a
     * new runtime builds a new bus with a zero watermark, and a monotonic counter is still
     * monotonic across that.
     */
    private static final AtomicLong NEXT_SEQUENCE = new AtomicLong();

    private final StationRole role;
    private final PhysicalStationHost host;
    private final SimpleContainerData data = statusData();
    /** Each role publishes only its whitelisted, public, read-only block-face instrument. */
    private final BridgeMonitorState monitor = new BridgeMonitorState();
    /** A Helm console's waypoint keypad: this console's own display, never ship state (Issue #283). */
    private final HelmKeypad keypad = new HelmKeypad();

    /** The last target each reactor was stepped to from here, since the synced status lags a press. */
    private final java.util.Map<Long, Long> reactorTargetWatts = new java.util.HashMap<>();
    /** Which reactor or array this console commands, and its queued apply-to-all commands. */
    private final ConsoleSelection selection = new ConsoleSelection();
    /**
     * A single-seat Conn's second selection (ADR-0130 D3): it works the Engineering page's reactors and the Science
     * page's arrays from one seat, so the two must not share one cursor. Every console of another role uses only
     * {@link #selection}.
     */
    private final ConsoleSelection scienceSelection = new ConsoleSelection();
    /**
     * Tactical's fire-control mode presses still to be sent (ADR-0192): a press reaches every fire-control array the
     * ship has, at most {@value ConsoleSelection#APPLY_PER_TICK} a tick like every apply-to-all press. Tactical has no
     * array cursor; a ship fits one or two of these arrays and the crew want every one in the mode they chose.
     */
    private final ConsoleSelection fireControlSelection = new ConsoleSelection();
    /** A chair's per-page status words (ADR-0130 D5), sent to its occupant; empty on every console. */
    private final java.util.Map<dev.voidcraft.contract.seat.SeatPage, SimpleContainerData> seatPages =
            new java.util.EnumMap<>(dev.voidcraft.contract.seat.SeatPage.class);
    /** This console's light: written on a real, lasting change only (Issue #279). */
    private final ConsoleAlertLight alertLight = new ConsoleAlertLight();

    /**
     * @param type this console's own block entity type (Helm and Engineering are registered
     *     separately so a reload never reconstructs one console as the other's role)
     * @param pos the block position
     * @param state the block state
     * @param role what this console is for
     * @param sharing whether the station admits concurrent leases
     */
    public BridgeStationBlockEntity(
            BlockEntityType<BridgeStationBlockEntity> type, BlockPos pos, BlockState state,
            StationRole role, ControlSharing sharing) {
        super(type, pos, state);
        this.role = Objects.requireNonNull(role, "role");
        this.host = new PhysicalStationHost(role, Objects.requireNonNull(sharing, "sharing"));
    }

    /**
     * A console's synced status array, at the one width every console menu uses.
     *
     * <p>This exists because getting it wrong is silent and expensive. A menu adds one vanilla
     * data slot per element of the array it is handed, and {@code ServerPlayer} broadcasts
     * <em>every</em> slot when the menu opens, not only the changed ones — so a client-side menu
     * built one element short is asked to set a slot it does not own the first time the screen is
     * opened, and the exception is swallowed by the client's task loop into a log line. One
     * factory rather than three literals is what makes the two sides agree by construction.
     *
     * @return a zeroed array of {@link #STATUS_SIZE} elements
     */
    public static SimpleContainerData statusData() {
        return new SimpleContainerData(STATUS_SIZE);
    }

    /** Tactical opening snapshot, separate from status. Two label characters per vanilla short. */
    static SimpleContainerData tacticalLabelData() {
        return new SimpleContainerData(12);
    }

    /**
     * Re-derives this console's station binding and refreshes the synced status data every tick.
     *
     * <p>The binding is re-derived rather than latched on first success: a ship that unloads and
     * returns, a ship the registry retires, and a restart that empties the registry all invalidate
     * a station id, and a console that latched one would be dead until its block was replaced.
     * {@link StationGateway#bindPlacedStation} states what one re-derivation costs.
     *
     * @param level the server level
     * @param pos this block's position
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        leavePendingSeats(serverLevel, false);
        BridgeStationBridge.gateway().ifPresentOrElse(gateway -> {
            TickStamp now = tick(serverLevel);
            StationBinding binding = host.bind(gateway, dimensionOf(serverLevel), cellOf(pos), now);
            BridgeStationDiagnostics.reportBinding(role, serverLevel, pos, binding);
            // An operator sitting at this console is the activity the lease timeout measures, so
            // this is what reports it. Without it the lease lapses five seconds after the last
            // applied command and the flight token goes with it. See PhysicalStationHost.holdSeats.
            host.holdSeats(gateway, now);
            // ADR-0170 A7: a warp moves the ship and ends every session aboard; whoever still has this console open
            // (or sits in this chair) has it back once they are placed aboard.
            host.reseatCarried(gateway, dimensionOf(serverLevel), cellOf(pos), now,
                    actor -> attends(serverLevel, actor)).forEach(actor -> LOGGER.info(
                            "RESEATED {} at the {} after the ship moved", actor, role.path()));
            drainSelection(gateway, serverLevel, now);
            refreshData(gateway);
            publishMonitor(serverLevel, monitorWords());
        }, () -> {
            clearData();
            publishMonitor(serverLevel, new int[BridgeMonitorWords.SIZE]);
        });
    }

    /**
     * Submits this tick's share of an apply-to-all command (Issue #272, {@link ConsoleSelection}): at
     * most {@value ConsoleSelection#APPLY_PER_TICK} ordinary station commands, each answered on its own.
     */
    private void drainSelection(StationGateway gateway, ServerLevel serverLevel, TickStamp now) {
        drainSelection(gateway, serverLevel, now, selection, role.equals(StationRoles.SCIENCE));
        drainSelection(gateway, serverLevel, now, scienceSelection, true);
        drainSelection(gateway, serverLevel, now, fireControlSelection, true);
    }

    private void drainSelection(StationGateway gateway, ServerLevel serverLevel, TickStamp now,
            ConsoleSelection queue, boolean sensors) {
        if (queue.pending() == 0) {
            return;
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        for (ConsoleSelection.Pending pending : queue.drain()) {
            if (handle.isEmpty() || host.station().isEmpty()) {
                continue;
            }
            Optional<CommandAcknowledgement> ack = sensors
                    ? submitSensorMode(gateway, pending.session(), handle.get(), pending.buttonId(),
                            pending.component(), now)
                    : submitReactorCommand(gateway, pending.session(), handle.get(), pending.buttonId(),
                            pending.component(), now);
            ack.ifPresent(answer -> BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, answer));
        }
    }

    private void refreshData(StationGateway gateway) {
        host.ship().ifPresentOrElse(
                shipKey -> BridgeStationBridge.statusSource().ifPresentOrElse(source -> {
                    if (role.equals(StationRoles.ENGINEERING)) {
                        writeEngineering(data, selection, source, shipKey);
                    } else if (role.equals(StationRoles.HELM)) {
                        writeHelm(data, source, shipKey);
                    } else if (role.equals(StationRoles.TACTICAL)) {
                        writeTactical(data, source, shipKey);
                    } else if (role.equals(StationRoles.SCIENCE)) {
                        writeScience(data, selection, source, shipKey);
                    } else if (role.equals(StationRoles.CONN) || isChair()) {
                        // ADR-0130 D5: a chair has no menu; its occupant is sent every page it works, on the seat
                        // status channel, only while somebody sits in it.
                        writeSeatPages(source, shipKey);
                    } else {
                        // Captain, Damage Control, and the viewscreen console carry their live detail on the
                        // voidcraft:bridge_readout channel (BridgeReadoutProjector), not a
                        // per-role ContainerData array; this console's own light is still ordinary
                        // block-state replication to every nearby player, crew or not.
                        updateAlertLight(source.shipAlertLevel(shipKey));
                    }
                    writeViewer(data, source, shipKey);
                }, this::clearData),
                this::clearData);
    }

    private int[] monitorWords() {
        Optional<ShipKey> ship = host.ship();
        Optional<BridgeStatusSource> source = BridgeStationBridge.statusSource();
        if (ship.isEmpty() || source.isEmpty()) {
            return new int[BridgeMonitorWords.SIZE];
        }
        ShipKey key = ship.orElseThrow();
        BridgeStatusSource status = source.orElseThrow();
        if (role.equals(StationRoles.ENGINEERING)) {
            return BridgeMonitorWords.engineering(data::get);
        }
        if (role.equals(StationRoles.HELM)) {
            return BridgeMonitorWords.helm(data::get);
        }
        if (role.equals(StationRoles.TACTICAL)) {
            return BridgeMonitorWords.tactical(data::get, status.engageStatus(key).active(),
                    status.primaryWeaponMountComponentKey(key).isPresent(),
                    status.primaryLauncherMountComponentKey(key).isPresent(),
                    status.primaryPointDefenseMountComponentKey(key).isPresent());
        }
        if (role.equals(StationRoles.SCIENCE)) {
            return BridgeMonitorWords.science(data::get, status.shipAlertLevel(key));
        }
        if (role.equals(StationRoles.CAPTAIN)) {
            return BridgeMonitorWords.captain(status.shipAlertLevel(key), status.viewerStatus(key),
                    status.viewportStatus(key));
        }
        if (role.equals(StationRoles.DAMAGE_CONTROL)) {
            return BridgeMonitorWords.damageControl(status.shipAlertLevel(key));
        }
        if (role.equals(StationRoles.VIEWSCREEN)) {
            return BridgeMonitorWords.viewscreen(status.shipAlertLevel(key), status.viewerStatus(key));
        }
        if (role.equals(StationRoles.OPERATIONS)) {
            int emitters = 0;
            while (emitters < TacticalTractorButtons.SLOTS
                    && status.tractorEmitterComponentKey(key, emitters + 1).isPresent()) {
                emitters++;
            }
            return BridgeMonitorWords.operations(status.shipAlertLevel(key), emitters);
        }
        if (role.equals(StationRoles.COMPUTER)) {
            // The Computer Station's public words are the ship's alert, as Damage Control's are: what the computer
            // says to a player stays on that player's own screen.
            return BridgeMonitorWords.damageControl(status.shipAlertLevel(key));
        }
        if (role.equals(StationRoles.AUTOMATION)) {
            // ADR-0147: the Automation Console's public words are the ship's alert; her rules stay on its own screen.
            return BridgeMonitorWords.damageControl(status.shipAlertLevel(key));
        }
        if (role.equals(StationRoles.DEFENSE)) {
            // ADR-0148: the Defense Console's face shows what anyone on her bridge could read: polarization and its
            // mean charge, the stealth field's mode and phase, how many breach fields hold, and her emitters. Where her
            // fields are, and each section's charge, stay on its seat's own screen. A stealthed ship is drawn only for
            // the players the server counts aboard her, so nobody outside reads this face.
            return BridgeMonitorWords.defense(status.shipAlertLevel(key),
                    BridgeStationBridge.defenseViews().flatMap(views -> views.apply(key)));
        }
        return new int[BridgeMonitorWords.SIZE];
    }

    private void publishMonitor(ServerLevel serverLevel, int[] publicWords) {
        long tick = serverLevel.getGameTime();
        monitor.observe(publicWords, tick);
        if (monitor.shouldSend(tick)) {
            monitor.sent(tick);
            serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** A defensive copy of this role's public instrument, never a mutable menu buffer. */
    public int[] monitorReadout() {
        return monitor.copy();
    }

    /** Tick of the latest server snapshot; used to identify a fresh or reset instrument. */
    public long monitorLastUpdateTick() {
        return monitor.lastUpdateTick();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        tag.putIntArray("BridgeMonitor", monitor.copy());
        tag.putLong("BridgeMonitorTick", monitor.lastUpdateTick());
        return tag;
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        monitor.accept(tag.getIntArray("BridgeMonitor"), tag.getLong("BridgeMonitorTick"));
    }

    /** The ship's main viewer, on every console (ADR-0078 D4). */
    private void writeViewer(SimpleContainerData target, BridgeStatusSource source, ShipKey shipKey) {
        int[] words = new int[ViewerStatus.WORDS];
        source.viewerStatus(shipKey).write(words, 0);
        for (int index = 0; index < words.length; index++) {
            target.set(VIEWER_IDX + index, words[index]);
        }
    }

    private void writeEngineering(
            SimpleContainerData target, ConsoleSelection sel, BridgeStatusSource source, ShipKey shipKey) {
        java.util.List<Long> reactors = source.reactorComponentKeys(shipKey);
        Optional<Long> selected = sel.selected(reactors);
        Optional<int[]> status = selected.isPresent()
                ? source.engineeringStatus(shipKey, selected.get())
                : source.engineeringStatus(shipKey);
        if (status.isEmpty()) {
            clearData(target, source.shipAlertLevel(shipKey));
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < ENGINEERING_STATUS_SIZE; index++) {
            // The three selection words are this console's own, written below, never the source's.
            if (index == ENG_IDX_SELECTED || index == ENG_IDX_COUNT || index == ENG_IDX_APPLY_ALL) {
                continue;
            }
            target.set(index, index < values.length ? values[index] : 0);
        }
        target.set(ENG_IDX_SELECTED, sel.index(reactors));
        target.set(ENG_IDX_COUNT, reactors.size());
        target.set(ENG_IDX_APPLY_ALL, sel.applyAll() ? 1 : 0);
        for (int index = ENGINEERING_STATUS_SIZE; index < HELM_STATUS_SIZE; index++) {
            target.set(index, 0);
        }
        updateAlertLight(values.length > ENG_IDX_SHIP_ALERT ? values[ENG_IDX_SHIP_ALERT] : 0);
    }

    private void writeHelm(SimpleContainerData target, BridgeStatusSource source, ShipKey shipKey) {
        Optional<int[]> status = source.helmStatus(shipKey);
        if (status.isEmpty()) {
            clearData(target, source.shipAlertLevel(shipKey));
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < HELM_SOURCE_SIZE; index++) {
            target.set(index, index < values.length ? values[index] : 0);
        }
        writeKeypad(target);
        updateAlertLight(values.length > HELM_IDX_SHIP_ALERT ? values[HELM_IDX_SHIP_ALERT] : 0);
    }

    /**
     * Science's selection (Issue #272): which array its mode keys command, of how many, and whether
     * they command every one. Its live detail still travels the bridge readout.
     */
    private void writeScience(
            SimpleContainerData target, ConsoleSelection sel, BridgeStatusSource source, ShipKey shipKey) {
        java.util.List<Long> arrays = source.sensorArrayComponentKeys(shipKey);
        target.set(IDX_PRESENT, 1);
        target.set(SCI_IDX_SELECTED, sel.index(arrays));
        target.set(SCI_IDX_COUNT, arrays.size());
        target.set(SCI_IDX_APPLY_ALL, sel.applyAll() ? 1 : 0);
        for (int index = SCIENCE_STATUS_SIZE; index < HELM_STATUS_SIZE; index++) {
            target.set(index, 0);
        }
        int[] environment = source.scienceEnvironment(shipKey);
        for (int word = 0; word < environment.length; word++) {
            target.set(SCI_IDX_ENVIRONMENT + word, environment[word]);
        }
        updateAlertLight(source.shipAlertLevel(shipKey));
    }

    /** This console's own keypad into its menu slots: per console, so never the status source's. */
    private void writeKeypad(SimpleContainerData target) {
        int[] words = new int[HELM_STATUS_SIZE];
        words[HELM_IDX_KEYPAD_FLAGS] = keypad.flags();
        HelmStatusWords.writeInt(words, HELM_IDX_KEYPAD_X, Math.abs(keypad.value(HelmKeypad.X)));
        HelmStatusWords.writeInt(words, HELM_IDX_KEYPAD_Y, Math.abs(keypad.value(HelmKeypad.Y)));
        HelmStatusWords.writeInt(words, HELM_IDX_KEYPAD_Z, Math.abs(keypad.value(HelmKeypad.Z)));
        for (int index = HELM_IDX_KEYPAD_FLAGS; index < HELM_STATUS_SIZE; index++) {
            target.set(index, words[index]);
        }
    }

    private void writeTactical(SimpleContainerData target, BridgeStatusSource source, ShipKey shipKey) {
        Optional<int[]> status = source.tacticalStatus(shipKey);
        if (status.isEmpty()) {
            clearData(target, source.shipAlertLevel(shipKey));
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < TAC_IDX_ENGAGE && index < values.length; index++) {
            target.set(index, values[index]);
        }
        int[] engage = new int[EngageAllWords.WORDS];
        source.engageStatus(shipKey).write(engage, 0);
        for (int index = 0; index < EngageAllWords.WORDS; index++) {
            target.set(TAC_IDX_ENGAGE + index, engage[index]);
        }
        target.set(TAC_IDX_NULLSTAR_AUTO, source.engageNullstarEnabled(shipKey) ? 1 : 0);
        int[] follow = new int[WarpFollowWords.WORDS];
        WarpFollowWords.write(source.warpFollow(shipKey), follow, 0);
        for (int index = 0; index < WarpFollowWords.WORDS; index++) {
            target.set(TAC_IDX_WARP_FOLLOW + index, follow[index]);
        }
        target.set(TAC_IDX_FIRE_CONTROL, source.fireControlStatusWord(shipKey));
        for (int index = TACTICAL_STATUS_SIZE; index < HELM_STATUS_SIZE; index++) {
            target.set(index, 0);
        }
        updateAlertLight(values.length > TAC_IDX_SHIP_ALERT ? values[TAC_IDX_SHIP_ALERT] : 0);
    }

    /** Bound to no ship this tick: nothing to show, and a light that goes out only once that lasts. */
    private void clearData() {
        for (int index = 0; index < STATUS_SIZE; index++) {
            data.set(index, 0);
        }
        showAlertLight(OptionalInt.empty());
    }

    /** Bound, but the system this console reads has nothing to say yet: its light still shows the ship. */
    private void clearData(SimpleContainerData target, int shipAlertLevel) {
        for (int index = 0; index < STATUS_SIZE; index++) {
            target.set(index, 0);
        }
        updateAlertLight(shipAlertLevel);
    }

    private void updateAlertLight(int alertLevel) {
        showAlertLight(OptionalInt.of(alertLevel));
    }

    private void showAlertLight(OptionalInt alertLevel) {
        if (level == null || level.isClientSide) {
            return;
        }
        OptionalInt write = alertLight.observe(alertLevel, level.getGameTime());
        BlockState state = getBlockState();
        if (write.isPresent() && state.hasProperty(BridgeStationBlock.ALERT_LEVEL)
                && state.getValue(BridgeStationBlock.ALERT_LEVEL) != write.getAsInt()) {
            level.setBlock(worldPosition, state.setValue(BridgeStationBlock.ALERT_LEVEL, write.getAsInt()), 3);
        }
    }

    /**
     * A player interacted with this console: seat, open a session, attempt the lease.
     *
     * @param player the interacting player
     * @return true when the interaction was handled (menu opening is a side effect)
     */
    public boolean onUse(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return false;
        }
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        // Opening the menu first closes the one the player has open, and when that is this console's own (a screen
        // the client hid without closing it) its close is not a leave: it would leave, on the next tick, the seat
        // this use has just given (ConsoleSeatLeaves).
        seatLeaves.reopening(actor);
        boolean open = false;
        try {
            if (!seatOperator(serverPlayer).isSeated()) {
                return false;
            }
            // Opened again before the closed screen's seat was left: keep that seat.
            seatLeaves.seated(actor);
            open = serverPlayer.openMenu(this).isPresent();
            return true;
        } finally {
            if (level instanceof ServerLevel serverLevel) {
                // Seated, or refused, with no screen of this console open: leave it as a closed screen's is left.
                seatLeaves.reopened(actor, open || !host.sessionOf(actor).isPresent(), serverLevel.getGameTime());
            }
        }
    }

    /**
     * A player sits down in a chair (ADR-0129): exactly the console's seating path — bind, open a PHYSICAL
     * session, take the lease — without opening a menu, because the chair's occupant keeps the world in view.
     * A refusal is said on the action bar exactly as a console says it.
     *
     * @param player the player sitting down
     * @return true when they hold a session here, and may be put in the seat
     */
    public boolean sit(ServerPlayer player) {
        return seatOperator(player).isSeated();
    }

    /**
     * A seated chair occupant takes control again after releasing it (ADR-0129 D6): an ordinary seating attempt.
     *
     * @param player the seated player
     * @return true when they hold a session here again
     */
    public boolean retake(ServerPlayer player) {
        if (holdsLease(player)) {
            // Already in control: reseating would close the live session, end the lease, and with it the flight
            // token and the autopilot.
            return true;
        }
        return seatOperator(player).isSeated();
    }

    private boolean isChair() {
        return getBlockState().getBlock() instanceof dev.voidcraft.adapter.fabric.seat.CommandSeatBlock;
    }

    /** @return the station this block is bound to, if any */
    public Optional<dev.voidcraft.model.station.StationId> stationId() {
        return host.station();
    }

    /**
     * Ends a chair occupant's session and lease (ADR-0129 D6). Nothing about the ship can refuse it: it is the
     * console's own leave path, which releases through the protocol and closes the session.
     *
     * @param player the occupant
     * @return true when this chair released a session they held here
     */
    public boolean releaseSeat(Player player) {
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        host.sessionOf(actor).ifPresent(session -> {
            selection.forget(session);
            scienceSelection.forget(session);
            fireControlSelection.forget(session);
        });
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null || !(level instanceof ServerLevel serverLevel)) {
            host.forget(actor);
            return false;
        }
        return host.leave(gateway, actor, tick(serverLevel));
    }

    /**
     * Whether a player holds this station's control lease right now.
     *
     * @param player the player
     * @return true when their session here holds a live lease on this station
     */
    public boolean holdsLease(Player player) {
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        return gateway != null && session.isPresent() && host.station().isPresent()
                && gateway.leaseOf(session.get())
                        .filter(lease -> lease.station().equals(host.station().orElseThrow()))
                        .isPresent();
    }

    /** Crew-only console data follows the station's active session, lease and physical context. */
    public Optional<ShipKey> attendedShip(Player player) {
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        return gateway != null && session.isPresent() && holdsLease(player) && gateway.sessionInContext(session.get())
                ? boundShip() : Optional.empty();
    }

    /**
     * What a chair's occupant is sent on the seat status channel (ADR-0130 D5): each page this seat works that a
     * console menu carries words for, and whether they hold the lease.
     *
     * @param player the occupant
     * @return the projection
     */
    public dev.voidcraft.contract.seat.SeatStatusProjection seatStatus(Player player) {
        java.util.Map<dev.voidcraft.contract.seat.SeatPage, int[]> pages =
                new java.util.EnumMap<>(dev.voidcraft.contract.seat.SeatPage.class);
        if (sessionOf(player).isEmpty()) {
            // Words go only to the occupant who holds this chair's session (ADR-0130 D3), never to a rider who
            // released it.
            return new dev.voidcraft.contract.seat.SeatStatusProjection(pages, false);
        }
        seatPages.forEach((page, words) -> {
            int[] copy = new int[STATUS_SIZE];
            for (int index = 0; index < STATUS_SIZE; index++) {
                copy[index] = words.get(index);
            }
            pages.put(page, copy);
        });
        return new dev.voidcraft.contract.seat.SeatStatusProjection(pages, holdsLease(player));
    }

    /**
     * Submits one command from a chair's occupant (ADR-0130 D4): an analog stick, the throttle set outright, or a
     * designation by token. It is the same envelope a console key builds, under this seat's own session and
     * station, so the station pipeline decides it exactly as it decides a key; nothing here checks authority.
     *
     * @param player the seated player
     * @param kind the command kind
     * @param payload its payload
     * @return the pipeline's answer, empty when the player holds no session here
     */
    public Optional<CommandAcknowledgement> submitFromSeat(
            Player player, StationCommandKind kind, CommandPayload payload) {
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        CommandAcknowledgement ack = submit(gateway, session.get(), handle.get(), tick(serverLevel), kind, payload);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        host.ship().ifPresent(ship -> reportSubmitRefusal(ack, ship, tick(serverLevel)));
        return Optional.of(ack);
    }

    /**
     * The command domains this chair's occupant holds by the Captain's console claims (ADR-0132).
     *
     * @param player the occupant
     * @return the claimed domains, empty when none or when the chair is not on a ship
     */
    public java.util.Set<dev.voidcraft.model.station.CommandDomain> claimsOf(Player player) {
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty() || host.ship().isEmpty()) {
            return java.util.Set.of();
        }
        return gateway.claimsOf(session.get(), host.ship().get());
    }

    /**
     * Where this chair's occupant stands up (ADR-0129 D5), through the seat gateway.
     *
     * @param gateway the seat gateway
     * @param facingX the chair's facing, x
     * @param facingZ the chair's facing, z
     * @return where to put them, empty when the chair is no longer aboard a live ship
     */
    public Optional<dev.voidcraft.application.seat.SeatStand> standUp(
            dev.voidcraft.application.seat.SeatGateway gateway, int facingX, int facingZ) {
        if (level == null) {
            return Optional.empty();
        }
        return gateway.standFrom(dimensionOf(level), cellOf(worldPosition), facingX, facingZ);
    }

    /** Each page's words for a chair with somebody in it (ADR-0130 D5); nothing at all while it is empty. */
    private void writeSeatPages(BridgeStatusSource source, ShipKey shipKey) {
        if (!host.hasSeated()) {
            seatPages.clear();
            updateAlertLight(source.shipAlertLevel(shipKey));
            return;
        }
        for (dev.voidcraft.contract.seat.SeatPage page : SeatPages.statusPagesOf(role)) {
            SimpleContainerData target = seatPages.computeIfAbsent(page, unused -> statusData());
            switch (page) {
                case HELM -> writeHelm(target, source, shipKey);
                case TACTICAL -> writeTactical(target, source, shipKey);
                case ENGINEERING -> writeEngineering(target, selection, source, shipKey);
                case SCIENCE -> writeScience(target, scienceSelection, source, shipKey);
                case VIEWSCREEN -> writeViewer(target, source, shipKey);
                default -> {
                    // OPERATIONS carries its detail on the bridge readout, as its console does.
                }
            }
        }
    }

    private boolean attends(ServerLevel serverLevel, ActorKey actor) {
        for (ServerPlayer player : serverLevel.players()) {
            if (ActorKeys.fromUuid(player.getUUID()).equals(actor)) {
                return player.isAlive() && !player.isSpectator() && dev.voidcraft.adapter.fabric.computer.SeatedConsoles
                        .of(player).filter(this::equals).isPresent();
            }
        }
        return false;
    }

    /** Where the Helm keypad's words go: the menu on a Helm console, the Helm page on a Conn. */
    private SimpleContainerData helmData() {
        return role.equals(StationRoles.CONN)
                ? seatPages.computeIfAbsent(dev.voidcraft.contract.seat.SeatPage.HELM, unused -> statusData())
                : data;
    }

    /**
     * The console's seating path, shared by a console opening its menu and a chair seating its occupant.
     *
     * @param serverPlayer the player
     * @return what the seating attempt produced; refused ones are already said to the player
     */
    private StationSeat seatOperator(ServerPlayer serverPlayer) {
        Player player = serverPlayer;
        if (!(level instanceof ServerLevel serverLevel)) {
            return StationSeat.refused(dev.voidcraft.model.station.StationSeatDisposition.NOT_BOUND);
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null) {
            BridgeStationDiagnostics.reportNoGateway(role, worldPosition);
            serverPlayer.displayClientMessage(
                    Component.translatable("message.voidcraft.console.no_runtime"), true);
            return StationSeat.refused(dev.voidcraft.model.station.StationSeatDisposition.NOT_BOUND);
        }
        DimensionKey dimension = dimensionOf(serverLevel);
        BlockCell placement = cellOf(worldPosition);
        TickStamp now = tick(serverLevel);
        // Bind before seating rather than trusting the last tick's outcome. A console that has been
        // working for an hour reports NO_OWNING_SHIP for the one tick its ship spends unloaded or
        // between lifecycle states, and judging an interaction by that stale answer would make a
        // working console a silent no-op — the exact symptom this whole path exists to remove. The
        // seat path already re-resolves the ship for its own reasons, so this adds one binding
        // attempt to an interaction that happens when a player presses a button.
        StationBinding binding = host.bind(gateway, dimension, placement, now);
        BridgeStationDiagnostics.reportBinding(role, serverLevel, worldPosition, binding);

        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        // ADR-0096 D5: sitting down at a Helm or Tactical console ENGAGE ALL holds watches it; say so, and how
        // to take it back. A console it does not hold that it gave up anyway (a kept course) says it stood down.
        // Only those two roles: an Engineering console of the same ship holds nothing for ENGAGE ALL to give back.
        boolean engaged = (role.equals(StationRoles.HELM) || role.equals(StationRoles.TACTICAL)) && engageActive();
        StationSeat seat = host.seat(gateway, actor, dimension, placement, now);
        BridgeStationDiagnostics.reportSeat(role, serverLevel, worldPosition, seat);
        if (seat.isSeated() && engaged && engageActive()) {
            serverPlayer.displayClientMessage(
                    Component.translatable("message.voidcraft.console.engage_watching"), true);
        } else if (seat.isSeated() && engaged && !engageActive()) {
            serverPlayer.displayClientMessage(
                    Component.translatable("message.voidcraft.console.engage_stood_down"), true);
        }
        if (!seat.isSeated()) {
            // A developer gets BridgeStationDiagnostics; a player gets an above-hotbar line. Both
            // are required: a console that refuses in silence is indistinguishable from a console
            // that is broken, and that ambiguity is what made the original defect survive.
            serverPlayer.displayClientMessage(refusalMessage(seat, binding), true);
        }
        return seat;
    }

    /** Whether this seat has designated a ship it can still see: what PURSUE &amp; DESTROY chases (ADR-0106). */
    private boolean designatesSomething(SessionKey session, ShipHandle ship) {
        return BridgeStationBridge.statusSource()
                .flatMap(source -> source.designatedTarget(session, ship.ship(), StationRoles.TACTICAL))
                .isPresent();
    }

    /** The rules this ship's ENGAGE ALL runs, or last ran, under, as this console's status source says. */
    private Optional<dev.voidcraft.model.automation.EngagementRules> engageRules() {
        return host.ship()
                .flatMap(ship -> BridgeStationBridge.statusSource().map(source -> source.engageStatus(ship).rules()));
    }

    /** Whether this ship's ENGAGE ALL holds its Helm and Tactical, as this console's status source says. */
    private boolean engageActive() {
        return host.ship()
                .flatMap(ship -> BridgeStationBridge.statusSource().map(source -> source.engageStatus(ship).active()))
                .orElse(false);
    }

    /**
     * The one line a refused operator sees, naming the cause rather than nothing at all.
     *
     * @param seat what the seating attempt produced
     * @param binding what this tick's binding attempt produced, for the not-bound case
     * @return the message
     */
    private static Component refusalMessage(StationSeat seat, StationBinding binding) {
        return switch (seat.disposition()) {
            case NOT_BOUND -> Component.translatable(
                    binding.diagnosis() == StationBindingDiagnosis.STATION_CELL_CONFLICT
                            ? "message.voidcraft.console.cell_conflict"
                            : "message.voidcraft.console.no_ship");
            case NO_OWNING_SHIP -> Component.translatable("message.voidcraft.console.no_ship");
            // Issue #314: a match ship's console tells a player who is not her crew exactly that, by name.
            case SESSION_REFUSED, LEASE_REFUSED -> seat.refusal()
                    .filter(code -> code == dev.voidcraft.model.station.StationFaultCode.NOT_CREW).isPresent()
                    ? Component.translatable("message.voidcraft.console.not_crew")
                    : Component.translatable(
                    "message.voidcraft.console.refused",
                    seat.refusal().map(Enum::name).orElse(""));
            default -> Component.translatable("message.voidcraft.console.no_ship");
        };
    }

    /**
     * The session a submitted command should carry for a player currently seated here.
     *
     * @param player the player
     * @return the session, empty when not seated
     */
    Optional<SessionKey> sessionOf(Player player) {
        return host.sessionOf(ActorKeys.fromUuid(player.getUUID()));
    }

    /**
     * Releases a player's lease and session when they close the console screen.
     *
     * @param player the departing player
     */
    public void onMenuClosed(Player player) {
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        if (BridgeStationBridge.gateway().isPresent() && level instanceof ServerLevel serverLevel
                && !serverLevel.getServer().isStopped()) {
            // A press and the close that follows it can arrive between the same two ticks, and the pipeline decides
            // the press at the next tick's start: leaving now would close the session first and drop the press as
            // LIFECYCLE_INVALIDATED (a lone operator's ENERGIZE SELF, then Esc). So the seat is left on this
            // console's next tick, after that drain; opening the console again before then keeps the seat.
            // A close reported while this console opens again for the same player is the screen being replaced, and
            // no leave (ConsoleSeatLeaves).
            seatLeaves.closed(actor, serverLevel.getGameTime());
            return;
        }
        leave(actor);
    }

    /** The seats whose screens closed, left on this console's next tick; and the reopen in hand, which is none. */
    private final ConsoleSeatLeaves seatLeaves = new ConsoleSeatLeaves();

    private void leavePendingSeats(ServerLevel serverLevel, boolean all) {
        for (ActorKey actor : seatLeaves.due(serverLevel.getGameTime(), all)) {
            leave(actor);
        }
    }

    private void leave(ActorKey actor) {
        host.sessionOf(actor).ifPresent(session -> {
            selection.forget(session);
            scienceSelection.forget(session);
            fireControlSelection.forget(session);
        });
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null || !(level instanceof ServerLevel serverLevel)) {
            // No gateway means the runtime is already down, but the seat must still be forgotten:
            // an entry left behind would keep answering sessionOf for a session nothing holds.
            host.forget(actor);
            return;
        }
        TickStamp now = tick(serverLevel);
        if (role.equals(StationRoles.HELM)) {
            // ADR-0091: a pilot who stands up with a course set leaves it flying; the keeper takes the
            // lease before this seat closes, so the course is handed over rather than ended.
            host.sessionOf(actor).ifPresent(pilot -> BridgeStationBridge.courseKeeping()
                    .ifPresent(keeper -> keeper.keep(pilot, now)));
        }
        host.leave(gateway, actor, now);
    }

    /**
     * Applies one discrete station command from a console button.
     *
     * @param player the requesting player
     * @param buttonId the button id
     */
    public void handleButton(Player player, int buttonId) {
        handleButton(player, buttonId, role, 0);
    }

    /** Operations reuses the two existing tractor key IDs for another pair of emitters. */
    public void handleButton(Player player, int buttonId, int tractorSlotOffset) {
        handleButton(player, buttonId, role, role.equals(StationRoles.OPERATIONS) ? tractorSlotOffset : 0);
    }

    /** Number of tractor emitters this console can show, from the authoritative component registry. */
    public int tractorEmitterCount() {
        BridgeStatusSource source = BridgeStationBridge.statusSource().orElse(null);
        ShipKey ship = host.ship().orElse(null);
        if (source == null || ship == null) {
            return 0;
        }
        int count = 0;
        while (count < dev.voidcraft.contract.tactical.TacticalReadinessProjection.MAXIMUM_TRACTORS
                && source.tractorEmitterComponentKey(ship, count + 1).isPresent()) {
            count++;
        }
        return count;
    }

    /**
     * A seated chair occupant pressed a console button on one of the seat's pages (ADR-0130 D3). A Conn answers
     * every page; any other chair answers only its own role's buttons. The press is answered by that console's
     * own button logic, under this seat's own session and station, so the station pipeline still decides it
     * against this seat's role and lease.
     *
     * @param player the seated player
     * @param page whose button it is
     * @param buttonId the console's button id
     * @return false when this seat does not work that page, and nothing was submitted
     */
    public boolean handleSeatButton(Player player, dev.voidcraft.contract.seat.SeatPage page, int buttonId) {
        Optional<StationRole> console = SeatPages.consoleOf(page);
        if (console.isEmpty() || !SeatPages.works(role, page)) {
            return false;
        }
        handleButton(player, buttonId, console.orElseThrow(), 0);
        return true;
    }

    private Optional<CommandAcknowledgement> handleButton(
            Player player, int buttonId, StationRole page, int tractorSlotOffset) {
        // ADR-0159: the Bug Recorder sees the press reach this console, and every submit it makes is attributed
        // to it. The tap only observes; with nobody recording it is one read.
        boolean traced = player instanceof ServerPlayer server
                && dev.voidcraft.adapter.fabric.bugreport.BugRecorderTaps.pressed(server, this, buttonId, page);
        try {
            return handleButtonUntraced(player, buttonId, page, tractorSlotOffset);
        } finally {
            if (traced) {
                dev.voidcraft.adapter.fabric.bugreport.BugRecorderTaps.released();
            }
        }
    }

    private Optional<CommandAcknowledgement> handleButtonUntraced(
            Player player, int buttonId, StationRole page, int tractorSlotOffset) {
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(
                gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        TickStamp now = tick(serverLevel);
        Optional<CommandAcknowledgement> acknowledgement;
        Optional<ViewerRequest> viewerRequest = ViewerButtons.requestOf(buttonId);
        // ADR-0087: a crew member at a Helm or Tactical console ENGAGE ALL has taken over presses a control:
        // the console is theirs again, and the automation stands down. ADR-0100: at any console of the ship's
        // Helm or Tactical role, not only the two the automation sits at.
        boolean holdKey = page.equals(StationRoles.TACTICAL) && buttonId == TacticalFireControlButtons.HOLD_FIRE;
        boolean engageKey = holdKey || page.equals(StationRoles.TACTICAL) && buttonId == BUTTON_TACTICAL_ENGAGE_ALL;
        boolean pursueKey = page.equals(StationRoles.TACTICAL) && buttonId == BUTTON_TACTICAL_PURSUE;
        boolean nullstarAutoKey = page.equals(StationRoles.TACTICAL) && buttonId == BUTTON_TACTICAL_NULLSTAR_AUTO;
        // The key's order is the ship's state as it stands before this press can change it (ADR-0100), read here.
        // A HOLD can race another player stopping the same automation. Never turn a stale HOLD into START.
        boolean engageRunning = holdKey || engageKey && engageActive();
        // ADR-0106: the PURSUE key reads DISENGAGE only while a pursuit runs; pressed while ENGAGE ALL fights
        // everything, it takes the console back and orders the pursuit instead.
        boolean pursuitRunning = pursueKey && engageActive() && engageRules()
                .filter(rules -> rules == dev.voidcraft.model.automation.EngagementRules.PURSUIT).isPresent();
        if (viewerRequest.isEmpty() && !engageKey && !pursueKey && !nullstarAutoKey) {
            host.takeControls(gateway, session.get(), false, now);
        }
        if (viewerRequest.isPresent()) {
            // The main viewer's controls are the same ids on every console (ADR-0078 D3). The pipeline
            // decides whether this seat may use them: its role's VIEWSCREEN domain and its own lease.
            acknowledgement = Optional.of(gateway.submit(
                    new CommandEnvelope(
                            session.get(), NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.VIEWSCREEN_REQUEST_VIEW,
                            handle.get(), host.station().orElseThrow(), CommandTarget.NONE,
                            new CommandPayload.ViewerRequestPayload(viewerRequest.orElseThrow())),
                    now));
        } else if ((page.equals(StationRoles.ENGINEERING) || page.equals(StationRoles.SCIENCE))
                && handleSelectionButton(buttonId, page)) {
            // A selection key moves this console's own selection and submits nothing.
            acknowledgement = Optional.empty();
        } else if (page.equals(StationRoles.ENGINEERING)) {
            acknowledgement = handleReactorButton(gateway, session.get(), handle.get(), buttonId, now);
        } else if (page.equals(StationRoles.HELM)) {
            acknowledgement = handleHelmButton(
                    gateway, session.get(), handle.get(), buttonId, now, player, serverLevel);
        } else if (nullstarAutoKey) {
            acknowledgement = Optional.of(gateway.submit(new CommandEnvelope(session.get(),
                    NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.WEAPON_SET_ENGAGE_ALL, handle.get(),
                    host.station().orElseThrow(), new CommandTarget.OnShip(handle.get().ship()),
                    new CommandPayload.EngageAllNullstarTogglePayload()), now));
        } else if (pursueKey && !pursuitRunning && !designatesSomething(session.get(), handle.get())) {
            // Nothing to pursue: say so, and take nothing from ENGAGE ALL by pressing it.
            player.displayClientMessage(Component.translatable("message.voidcraft.console.pursue_no_target"), true);
            acknowledgement = Optional.empty();
        } else if (pursueKey) {
            // The seat's own designation is the ship pursued; the automation reads it when the order drains.
            acknowledgement = Optional.of(host.pressEngageAll(gateway, session.get(), handle.get(), pursuitRunning,
                    dev.voidcraft.model.automation.EngagementRules.PURSUIT, NEXT_SEQUENCE.incrementAndGet(), now));
        } else if (engageKey) {
            // ENGAGE ALL while it is off; Disengage while it runs, which takes the console first and stands it
            // down, and whose off order is still sent so the seat's intent is on the record either way. The
            // label (ship state) and this order (ship state) agree at every Tactical console (ADR-0100); the
            // order used to follow this seat's lease, so a console other than the automation's could not turn it
            // off. ADR-0096 D1: one press fights every contact her sensors hold that is not friendly, which is
            // what the owner asked the key to do; HOSTILE alone never chose the neutral the crew had locked.
            acknowledgement = Optional.of(host.pressEngageAll(gateway, session.get(), handle.get(), engageRunning,
                    dev.voidcraft.model.automation.EngagementRules.WEAPONS_FREE, NEXT_SEQUENCE.incrementAndGet(),
                    now));
        } else if (page.equals(StationRoles.TACTICAL)) {
            acknowledgement = handleTacticalButton(
                    gateway, session.get(), handle.get(), buttonId, now, player, serverLevel);
        } else if (page.equals(StationRoles.SCIENCE)) {
            acknowledgement = handleScienceButton(gateway, session.get(), handle.get(), buttonId, now);
        } else if (page.equals(StationRoles.DEFENSE)) {
            acknowledgement = handleDefenseButton(gateway, session.get(), handle.get(), buttonId, now);
        } else if (page.equals(StationRoles.TRANSPORTER)) {
            acknowledgement = handleTransporterButton(gateway, session.get(), handle.get(), buttonId, now);
        } else if (page.equals(StationRoles.OPERATIONS)) {
            acknowledgement = handleOperationsButton(
                    gateway, session.get(), handle.get(), buttonId, now, player, serverLevel, tractorSlotOffset);
        } else if (page.equals(StationRoles.DAMAGE_CONTROL)
                && buttonId >= dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE
                && buttonId <= dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_LAST) {
            // Plan section 5.8: Damage Control's one command, a transport inhibitor's mode.
            int row = buttonId - dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE;
            acknowledgement = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                    .flatMap(source -> source.inhibitor(handle.get().ship(), row,
                            StationCommandKinds.DAMAGE_CONTROL_SET_INHIBITOR))
                    .map(press -> gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                            press.kind(), handle.get(), host.station().orElseThrow(), CommandTarget.NONE,
                            press.payload()), now));
        } else if (page.equals(StationRoles.CAPTAIN) && buttonId == BUTTON_CAPTAIN_AUTHORIZE_INVOLUNTARY) {
            // ADR-0156 D5: the Captain's one command, the authorization an involuntary transport needs. The pipeline
            // proves the COMMAND domain, so only a seat holding the Captain's role may give it.
            acknowledgement = Optional.of(gateway.submit(new CommandEnvelope(session.get(),
                    NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY, handle.get(),
                    host.station().orElseThrow(), CommandTarget.NONE,
                    new CommandPayload.InvoluntaryAuthorizationPayload(true)), now));
            if (acknowledgement.get().status() != CommandStatus.REJECTED) {
                player.displayClientMessage(Component.translatable(
                        "message.voidcraft.console.involuntary_authorized"), true);
            }
        } else {
            // Damage Control's detail travels the voidcraft:bridge_readout channel, and its repair/hazard surface is a
            // physical tool interaction, not a station command (see RepairInteractionBridge and
            // DamageControlStationProjector's own javadoc); its only command is the inhibitor mode above. The Captain's
            // console's only command is the authorization above. No new command is invented here.
            acknowledgement = Optional.empty();
        }
        // The pipeline's own answer, said out loud. Discarding it is what made a Forward press
        // that the pipeline refused indistinguishable from one it applied to no effect.
        acknowledgement.ifPresent(ack -> {
            BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
            host.ship().ifPresent(ship -> reportSubmitRefusal(ack, ship, now));
            if (ack.status() == CommandStatus.REJECTED && player instanceof ServerPlayer seated) {
                seated.displayClientMessage(
                        Component.translatable(
                                "message.voidcraft.console.command_refused",
                                ack.reason().map(BridgeStationBlockEntity::refusalText).orElse(Component.empty())),
                        true);
            }
        });
        return acknowledgement;
    }

    private Optional<CommandAcknowledgement> handleReactorButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<CommandAcknowledgement> allocation =
                handleShieldAllocationButton(gateway, session, handle, buttonId, now);
        if (allocation.isPresent()) {
            return allocation;
        }
        int emergencyMode = buttonId - BUTTON_ENGINEERING_EMERGENCY_BASE;
        var emergencyModes = dev.voidcraft.model.power.EmergencyPowerMode.values();
        if (emergencyMode >= 0 && emergencyMode < emergencyModes.length) {
            return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                    StationCommandKinds.POWER_SET_EMERGENCY_MODE, handle, host.station().orElseThrow(),
                    new CommandTarget.OnShip(handle.ship()),
                    new CommandPayload.EmergencyPowerModePayload(emergencyModes[emergencyMode])), now));
        }
        if (buttonId == BUTTON_ENGINEERING_TRANSPORTERS) {
            // Any installation not in standby: stand them all by; all in standby: bring them all back.
            boolean anyOn = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                    .map(source -> source.shipStatus(handle.ship(), now.tick()).loads().stream()
                            .anyMatch(load -> load.state()
                                    != dev.voidcraft.model.transporter.TransporterShipStatus.LoadState.STANDBY))
                    .orElse(false);
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.TRANSPORTER_SET_ENABLED,
                    new CommandPayload.TransportersEnabledPayload(!anyOn)));
        }
        java.util.List<Long> reactors = BridgeStationBridge.statusSource()
                .flatMap(source -> host.ship().map(source::reactorComponentKeys))
                .orElse(java.util.List.of());
        java.util.List<Long> targets = selection.targets(reactors);
        if (targets.isEmpty() || !isReactorButton(buttonId)) {
            return Optional.empty();
        }
        if (targets.size() > 1) {
            // Apply to all: one ordinary command per reactor, submitted a few a tick by serverTick.
            selection.enqueue(session, buttonId, targets);
            return Optional.empty();
        }
        return submitReactorCommand(gateway, session, handle, buttonId, targets.get(0), now);
    }

    private static boolean isReactorButton(int buttonId) {
        return buttonId >= BUTTON_REACTOR_SCRAM && buttonId <= BUTTON_REACTOR_TARGET_AUTO;
    }

    /**
     * Engineering and Science's selection keys (Issue #272, {@link ConsoleSelection}).
     *
     * @return whether {@code buttonId} was one
     */
    private boolean handleSelectionButton(int buttonId, StationRole page) {
        if (buttonId != BUTTON_SELECT_PREVIOUS && buttonId != BUTTON_SELECT_NEXT && buttonId != BUTTON_APPLY_ALL) {
            return false;
        }
        ConsoleSelection cursor = selectionFor(page);
        if (buttonId == BUTTON_APPLY_ALL) {
            cursor.toggleApplyAll();
            return true;
        }
        java.util.List<Long> keys = BridgeStationBridge.statusSource()
                .flatMap(source -> host.ship().map(ship -> page.equals(StationRoles.SCIENCE)
                        ? source.sensorArrayComponentKeys(ship)
                        : source.reactorComponentKeys(ship)))
                .orElse(java.util.List.of());
        cursor.step(keys, buttonId == BUTTON_SELECT_NEXT ? 1 : -1);
        return true;
    }

    /** The cursor a page's selection keys move: a Conn's Science page has its own (ADR-0130 D3). */
    private ConsoleSelection selectionFor(StationRole page) {
        return role.equals(StationRoles.CONN) && page.equals(StationRoles.SCIENCE) ? scienceSelection : selection;
    }

    /** One reactor command, to one reactor. */
    private Optional<CommandAcknowledgement> submitReactorCommand(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, long reactor, TickStamp now) {
        ComponentKey component = new ComponentKey(reactor);
        CommandTarget target = new CommandTarget.OnComponent(component);
        StationCommandKind kind;
        CommandPayload payload;
        switch (buttonId) {
            case BUTTON_REACTOR_SCRAM -> {
                kind = StationCommandKinds.REACTOR_SCRAM;
                payload = new CommandPayload.ReactorScramPayload();
            }
            case BUTTON_REACTOR_SHUTDOWN -> {
                kind = StationCommandKinds.REACTOR_SHUTDOWN;
                payload = new CommandPayload.ReactorShutdownPayload();
            }
            case BUTTON_REACTOR_RESTART -> {
                kind = StationCommandKinds.REACTOR_RESTART;
                payload = new CommandPayload.ReactorRestartPayload();
            }
            case BUTTON_REACTOR_FLUSH -> {
                kind = StationCommandKinds.REACTOR_FLUSH_COOLANT;
                payload = new CommandPayload.ReactorFlushCoolantPayload();
            }
            case BUTTON_REACTOR_TARGET_AUTO -> {
                kind = StationCommandKinds.REACTOR_SET_TARGET;
                payload = new CommandPayload.ReactorSetTargetPayload(
                        dev.voidcraft.model.power.ReactorState.TARGET_AUTO);
                reactorTargetWatts.remove(reactor);
            }
            case BUTTON_REACTOR_TARGET_UP, BUTTON_REACTOR_TARGET_DOWN -> {
                kind = StationCommandKinds.REACTOR_SET_TARGET;
                // Each reactor steps from its own output: the target last set here, else its ceiling.
                long base = reactorTargetWatts.computeIfAbsent(reactor, key -> BridgeStationBridge.statusSource()
                        .flatMap(source -> host.ship().flatMap(ship -> source.engineeringStatus(ship, key)))
                        .map(status -> (long) Math.max(0, status[ENG_IDX_CEILING]))
                        .orElse(0L));
                long stepped = buttonId == BUTTON_REACTOR_TARGET_UP
                        ? base + TARGET_STEP_WATTS
                        : Math.max(0, base - TARGET_STEP_WATTS);
                reactorTargetWatts.put(reactor, stepped);
                payload = new CommandPayload.ReactorSetTargetPayload((int) stepped);
            }
            default -> {
                return Optional.empty();
            }
        }
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                        host.station().orElseThrow(), target, payload),
                now));
    }

    /**
     * Engineering's shield allocation presets: {@code voidcraft:shield.set_allocation}, the
     * POWER-domain half of Issue #21's shield commands, given a physical home on the console that
     * already holds POWER rather than on Tactical's — see ADR-0047 Decision D3.
     *
     * @return empty when {@code buttonId} does not name an allocation preset at all
     */
    private Optional<CommandAcknowledgement> handleShieldAllocationButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        int offset = buttonId - BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE;
        dev.voidcraft.model.shield.ShieldRegion[] regions = dev.voidcraft.model.shield.ShieldRegion.values();
        if (offset < 0 || offset >= regions.length * 2) {
            return Optional.empty();
        }
        dev.voidcraft.model.shield.ShieldRegion region = regions[offset / 2];
        dev.voidcraft.model.power.PowerPriority priority = offset % 2 == 0
                ? dev.voidcraft.model.power.PowerPriority.LOW
                : dev.voidcraft.model.power.PowerPriority.HIGH;
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.SHIELD_SET_ALLOCATION,
                        handle, host.station().orElseThrow(), new CommandTarget.OnRegion(region),
                        new CommandPayload.ShieldAllocationPayload(priority)),
                now));
    }

    private Optional<CommandAcknowledgement> handleHelmButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now,
            Player player, ServerLevel serverLevel) {
        Optional<dev.voidcraft.model.helm.HelmIntent> intent = HelmManeuvers.forButton(buttonId);
        if (intent.isPresent()) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.HELM_SET_INTENT,
                    new CommandPayload.HelmIntentPayload(intent.get())));
        }
        // Issue #283 (ADR-0077): the throttle lever, the autopilot, the Helm's own navigation target
        // and the waypoint keypad. Every one that changes the ship is an ordinary envelope through the
        // same pipeline; the keypad changes only this console's own display.
        java.util.OptionalInt step = HelmNavKeys.throttleStep(buttonId);
        if (step.isPresent()) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.HELM_SET_THROTTLE,
                    new CommandPayload.HelmThrottlePayload(step.getAsInt(), true)));
        }
        // Task #35: the throttle slider sets the lever outright, through the same command.
        java.util.OptionalInt set = HelmNavKeys.throttleSet(buttonId);
        if (set.isPresent()) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.HELM_SET_THROTTLE,
                    new CommandPayload.HelmThrottlePayload(set.getAsInt(), false)));
        }
        // ADR-0064 Amendment 1: FINE HOVER toggles Up and Down between full power and the 10 m/s hover.
        if (buttonId == HelmNavKeys.VERTICAL_MODE) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.HELM_SET_VERTICAL_MODE,
                    CommandPayload.HelmVerticalPayload.toggle()));
        }
        // ADR-0098: the power distribution's pips, and BALANCE.
        Optional<HelmNavKeys.PowerSetting> power = HelmNavKeys.powerSet(buttonId);
        if (power.isPresent() || buttonId == HelmNavKeys.POWER_BALANCE) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                    power.map(setting -> new CommandPayload.PowerDistributionPayload(Optional.of(setting.family()),
                            setting.pips())).orElseGet(CommandPayload.PowerDistributionPayload::balance)));
        }
        Optional<dev.voidcraft.model.helm.AutopilotOrder> order = HelmNavKeys.fixedOrder(buttonId);
        if (order.isPresent()) {
            return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.NAV_SET_AUTOPILOT,
                    new CommandPayload.AutopilotPayload(order.get())));
        }
        switch (buttonId) {
            case HelmNavKeys.AUTOPILOT_GOTO -> {
                Optional<dev.voidcraft.model.space.WorldPoint> waypoint = keypad.waypoint();
                if (waypoint.isEmpty()) {
                    return localHelmRefusal(player, serverLevel, "NO_WAYPOINT", "message.voidcraft.helm.no_waypoint");
                }
                return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.NAV_SET_AUTOPILOT,
                        new CommandPayload.AutopilotPayload(
                                dev.voidcraft.model.helm.AutopilotOrder.goTo(waypoint.get()))));
            }
            case HelmNavKeys.TARGET_NEXT -> {
                Optional<Long> token = BridgeStationBridge.statusSource()
                        .flatMap(source -> host.ship().flatMap(ship -> source.nextNavTargetToken(session, ship, role)));
                if (token.isEmpty()) {
                    return localHelmRefusal(player, serverLevel, "NO_NAV_TARGET",
                            "message.voidcraft.helm.no_nav_target_candidate");
                }
                return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.NAV_SET_TARGET,
                        new CommandPayload.NavTargetPayload(java.util.OptionalLong.of(token.get()))));
            }
            case HelmNavKeys.TARGET_CLEAR -> {
                return Optional.of(submit(gateway, session, handle, now, StationCommandKinds.NAV_SET_TARGET,
                        new CommandPayload.NavTargetPayload(java.util.OptionalLong.empty())));
            }
            case HelmNavKeys.KEYPAD_MARK -> {
                Optional<dev.voidcraft.model.space.WorldPoint> here = BridgeStationBridge.statusSource()
                        .flatMap(source -> host.ship().flatMap(source::shipPosition));
                if (here.isEmpty()) {
                    return localHelmRefusal(player, serverLevel, "NO_POSITION", "message.voidcraft.helm.no_position");
                }
                keypad.mark(here.get());
                writeKeypad(helmData());
                return Optional.empty();
            }
            default -> {
                if (HelmNavKeys.applyKeypad(buttonId, keypad)) {
                    writeKeypad(helmData());
                }
                return Optional.empty();
            }
        }
    }

    /**
     * Submits one Helm-console command for a player seated here, as the {@code /helm} chat command
     * does (Issue #283). It is the same envelope a key press builds, under the same session and
     * station, so the station pipeline — lease, role, context — decides it exactly as it decides a
     * key; nothing here checks authority itself.
     *
     * @param player the player
     * @param kind the command kind
     * @param payload its payload
     * @return the submission's answer, empty when this is not a Helm console the player is seated at
     */
    public Optional<CommandAcknowledgement> submitAsHelm(
            Player player, StationCommandKind kind, CommandPayload payload) {
        if (!role.equals(StationRoles.HELM) || !(level instanceof ServerLevel serverLevel)
                || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        CommandAcknowledgement ack = submit(gateway, session.get(), handle.get(), tick(serverLevel), kind, payload);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        return Optional.of(ack);
    }

    /**
     * Submits a warp order (Issue #43, ADR-0171 D4) as this console's own seat: the Helm's {@code warp.helm},
     * Engineering's {@code warp.engineering}, the Captain's {@code warp.command}. Stages 0 to 10 decide it against this
     * seat's role, claims and lease, exactly as a key press.
     *
     * @param player the seated operator
     * @param payload the order: a {@code WarpPayload}, (ADR-0185) a {@code WarpFactorPayload}, or (ADR-0186) an
     *     {@code InterceptPayload}, sent as {@code nav.intercept} from the Helm or the Captain's chair, or (ADR-0187)
     *     a {@code SlipstreamPayload} or {@code SlipstreamCancelPayload}, sent as {@code nav.slipstream} from the same
     * @return the submission's answer, empty when this console gives no warp orders or the player holds no session here
     */
    public Optional<CommandAcknowledgement> submitWarp(Player player, CommandPayload payload) {
        if (!(payload instanceof CommandPayload.WarpPayload)
                && !(payload instanceof CommandPayload.WarpFactorPayload)
                && !(payload instanceof CommandPayload.InterceptPayload)
                && !(payload instanceof CommandPayload.SlipstreamPayload)
                && !(payload instanceof CommandPayload.SlipstreamCancelPayload)) {
            throw new IllegalArgumentException("not a warp order: " + payload);
        }
        StationCommandKind kind;
        if (payload instanceof CommandPayload.InterceptPayload) {
            // ADR-0186: INTERCEPT is the Helm's navigation order; the Captain's chair sends it too, and the pipeline
            // decides it against the Captain's claim on the Helm (ADR-0132), as a key press.
            if (!role.equals(StationRoles.HELM) && !role.equals(StationRoles.CAPTAIN)) {
                return Optional.empty();
            }
            kind = dev.voidcraft.model.station.StationCommandKinds.NAV_INTERCEPT;
        } else if (payload instanceof CommandPayload.SlipstreamPayload
                || payload instanceof CommandPayload.SlipstreamCancelPayload) {
            // ADR-0187: SLIPSTREAM is the Helm's navigation order, from the Captain's chair too, as INTERCEPT is.
            if (!role.equals(StationRoles.HELM) && !role.equals(StationRoles.CAPTAIN)) {
                return Optional.empty();
            }
            kind = dev.voidcraft.model.station.StationCommandKinds.NAV_SLIPSTREAM;
        } else if (role.equals(StationRoles.HELM)) {
            kind = dev.voidcraft.model.station.StationCommandKinds.WARP_HELM;
        } else if (role.equals(StationRoles.ENGINEERING)) {
            kind = dev.voidcraft.model.station.StationCommandKinds.WARP_ENGINEERING;
        } else if (role.equals(StationRoles.CAPTAIN)) {
            kind = dev.voidcraft.model.station.StationCommandKinds.WARP_COMMAND;
        } else {
            return Optional.empty();
        }
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        CommandAcknowledgement ack = submit(gateway, session.get(), handle.get(), tick(serverLevel), kind, payload);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        return Optional.of(ack);
    }

    /**
     * One press on a panel of this console's own that names a target, such as the Engineering power panel's breaker
     * keys: it takes the controls as a key press does, then submits under this seat's session and station. Nothing
     * here checks authority: the station pipeline decides it against this seat's role, claims and lease.
     *
     * @param player the seated player
     * @param kind the command kind
     * @param target its target
     * @param payload its payload
     * @return the pipeline's answer, empty when the player holds no session here
     */
    public Optional<CommandAcknowledgement> pressFromSeat(
            Player player, StationCommandKind kind, CommandTarget target, CommandPayload payload) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        TickStamp now = tick(serverLevel);
        host.takeControls(gateway, session.get(), false, now);
        CommandAcknowledgement ack = gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                kind, handle.get(), host.station().orElseThrow(), target, payload), now);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        host.ship().ifPresent(ship -> reportSubmitRefusal(ack, ship, now));
        return Optional.of(ack);
    }

    /**
     * Submits one command the ship computer asks for on this seat's operator's behalf (ADR-0136 D4): the same
     * envelope a console key builds, under this seat's own session, station and sequence counter, and it takes the
     * controls first exactly as a key press does, so ENGAGE ALL or a kept course stands down for it as for a key.
     * Nothing here checks authority: stages 0 to 10 decide it, against this seat's role, claims and lease.
     *
     * @param player the seated operator Lumen is acting for
     * @param kind the command kind
     * @param target its target
     * @param payload its payload
     * @return the submission's answer, empty when the player holds no session here
     */
    public Optional<CommandAcknowledgement> submitForComputer(
            Player player, StationCommandKind kind, CommandTarget target, CommandPayload payload) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        if (player instanceof ServerPlayer operator) {
            dev.voidcraft.adapter.fabric.seat.SeatService.beforeComputerCommand(operator, this, kind);
        }
        TickStamp now = tick(serverLevel);
        if (kind.domain() != dev.voidcraft.model.station.CommandDomain.VIEWSCREEN) {
            host.takeControls(gateway, session.get(), false, now);
        }
        CommandAcknowledgement ack = gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                kind, handle.get(), host.station().orElseThrow(), target, payload), now);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        host.ship().ifPresent(ship -> reportSubmitRefusal(ack, ship, now));
        return Optional.of(ack);
    }

    /**
     * ENGAGE ALL or DISENGAGE asked for by the ship computer (ADR-0136 D4): exactly the Tactical key's press (ADR-0087,
     * ADR-0100), which reads the ship's state, takes the controls and submits the order under this seat's session.
     *
     * @param player the seated operator
     * @param engage true to engage, false to stand the automation down
     * @param rules what a new engagement may choose
     * @return the order's answer; empty when the player holds no session here, or the ship is already in the state
     *     asked for, or a pursuit was asked for with nothing designated
     */
    public Optional<CommandAcknowledgement> engageForComputer(
            Player player, boolean engage, dev.voidcraft.model.automation.EngagementRules rules) {
        Objects.requireNonNull(rules, "rules");
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        boolean running = engageActive();
        if (handle.isEmpty() || running == engage) {
            return Optional.empty();
        }
        TickStamp now = tick(serverLevel);
        CommandAcknowledgement ack = host.pressEngageAll(gateway, session.get(), handle.get(), running, rules,
                NEXT_SEQUENCE.incrementAndGet(), now);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        host.ship().ifPresent(ship -> reportSubmitRefusal(ack, ship, now));
        return Optional.of(ack);
    }

    /**
     * Whether the player seated here has designated a target: what a Lumen pursuit order needs first.
     *
     * @param player the seated operator
     * @return true when their seat holds a Tactical designation on this console's ship
     */
    public boolean designatesForComputer(Player player) {
        Optional<SessionKey> session = sessionOf(player);
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (session.isEmpty() || gateway == null || !(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        return host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition))
                .filter(handle -> designatesSomething(session.get(), handle)).isPresent();
    }

    /**
     * Whether ENGAGE ALL is running on this console's ship: the state a Lumen engage order is read against.
     *
     * @return true while the automation fights her
     */
    public boolean engageRunning() {
        return engageActive();
    }

    /**
     * The ship this console is bound to.
     *
     * @return the ship, empty when unbound
     */
    public Optional<ShipKey> boundShip() {
        return host.ship();
    }

    /**
     * Whether the player seated here holds this console's control lease: what the {@code /helm}
     * command checks first, so a player who does not is told so rather than having the pipeline
     * refuse them out of sight a tick later. The pipeline still decides.
     *
     * @param player the player
     * @return true when their seat's session holds a live lease on this station
     */
    public boolean holdsHelmLease(Player player) {
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        return gateway != null && session.isPresent() && host.station().isPresent()
                && gateway.leaseOf(session.get())
                        .filter(lease -> lease.station().equals(host.station().orElseThrow()))
                        .isPresent();
    }

    /**
     * The role this console serves.
     *
     * @return the role
     */
    public StationRole role() {
        return role;
    }

    private CommandAcknowledgement submit(
            StationGateway gateway, SessionKey session, ShipHandle handle, TickStamp now,
            StationCommandKind kind, CommandPayload payload) {
        return gateway.submit(
                new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                        host.station().orElseThrow(), CommandTarget.NONE, payload),
                now);
    }

    /** A Helm key the console answered itself, said aloud like Tactical's "no candidate". */
    private Optional<CommandAcknowledgement> localHelmRefusal(
            Player player, ServerLevel serverLevel, String reason, String messageKey) {
        BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, reason);
        if (player instanceof ServerPlayer seated) {
            seated.displayClientMessage(Component.translatable(messageKey), true);
        }
        return Optional.empty();
    }

    /**
     * Tactical's shield overcharge presets (one region's fixed nominal/boost target), plus fire and
     * point-defense-mode presets on the ship's primary weapon/launcher/point-defense mount — the
     * "already-merged commands get a physical home" scope Issue #162 drew: no analog input, one
     * mount per kind exactly as Engineering controls one reactor. Fire and launch aim each mount
     * along its own authored forward, and a launch names the seat's designation
     * ({@link TacticalFirePresets}, Issue #235). ADR-0063 D13 adds the one kind this console has
     * that Issue #162 did not: the ship's bubble colour, aimed at the ship itself
     * ({@link TacticalShieldColourButtons}).
     */
    void submitSet(ServerPlayer player, long token, dev.voidcraft.model.targeting.AimSpec.Salvo order) {
        if (!(level instanceof ServerLevel server) || !role.equals(StationRoles.TACTICAL)
                || host.station().isEmpty() || host.ship().isEmpty()) {
            return;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return;
        }
        var held = BridgeStationBridge.statusSource().flatMap(source ->
                source.aimState(session.get(), host.ship().orElseThrow(), role));
        if (order != null && (held.isEmpty() || held.get().token() != token)) {
            return;
        }
        var handle = host.shipHandle(gateway, dimensionOf(server), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return;
        }
        TickStamp now = tick(server);
        host.takeControls(gateway, session.get(), false, now);
        gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                StationCommandKinds.TARGETING_SELECT, handle.get(), host.station().orElseThrow(), CommandTarget.NONE,
                new CommandPayload.TargetSelectionPayload(token,
                        order == null ? dev.voidcraft.model.targeting.AimSpec.centre() : order)), now);
    }

    void fireFamily(ServerPlayer player, long token, dev.voidcraft.model.firecontrol.BankFamily family) {
        if (!(level instanceof ServerLevel server) || !role.equals(StationRoles.TACTICAL)
                || host.station().isEmpty() || attendedShip(player).isEmpty()) {
            return;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        var session = sessionOf(player);
        if (gateway == null || session.isEmpty() || host.ship().isEmpty()) {
            return;
        }
        var ship = host.ship().orElseThrow();
        var current = BridgeStationBridge.statusSource().flatMap(source -> source.aimState(session.get(), ship, role));
        var handle = host.shipHandle(gateway, dimensionOf(server), cellOf(worldPosition));
        if (handle.isEmpty() || current.isEmpty() || current.get().token() != token) {
            return;
        }
        var selector = new dev.voidcraft.model.firecontrol.BankSelector.Family(family);
        var payload = new CommandPayload.BankFirePayload(selector, dev.voidcraft.model.firecontrol.AimMode.DESIGNATION);
        gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, handle.get(), host.station().orElseThrow(),
                new CommandTarget.OnShip(ship), payload), tick(server));
    }

    private Optional<CommandAcknowledgement> handleTacticalButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now,
            Player player, ServerLevel serverLevel) {
        Optional<CommandAcknowledgement> window = handleTacticalWindowButton(gateway, session, handle, buttonId, now);
        if (window.isPresent()) {
            return window;
        }
        if (buttonId == TacticalFireControlButtons.SCAN_TARGET) {
            return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                    StationCommandKinds.SENSOR_SCAN_TARGET, handle, host.station().orElseThrow(), CommandTarget.NONE,
                    new CommandPayload.SensorModePayload(dev.voidcraft.model.sensor.SensorMode.FOCUSED)), now));
        }
        if (TacticalFireControlButtons.modeOf(buttonId).isPresent()) {
            return handleFireControlButton(gateway, session, handle, buttonId, now);
        }
        if (TacticalTractorButtons.keyOf(buttonId).isPresent()) {
            return handleTractorButton(gateway, session, handle, buttonId, now, player, serverLevel);
        }
        Optional<CommandAcknowledgement> bank = handleBankButton(gateway, session, handle,
                buttonId == BUTTON_TACTICAL_FIRE_ALL ? TacticalBankButtons.FIRE_ALL_BEARING : buttonId, now);
        if (bank.isPresent()) {
            return bank;
        }
        Optional<TacticalFirePresets.Submit> colour = TacticalShieldColourButtons.pressFor(buttonId)
                .or(() -> TacticalShieldPowerButtons.pressFor(buttonId));
        if (colour.isPresent()) {
            TacticalFirePresets.Submit press = colour.get();
            return Optional.of(gateway.submit(
                    new CommandEnvelope(
                            session, NEXT_SEQUENCE.incrementAndGet(), press.kind(),
                            handle, host.station().orElseThrow(), press.target(), press.payload()),
                    now));
        }
        int overchargeOffset = buttonId - BUTTON_TACTICAL_OVERCHARGE_BASE;
        dev.voidcraft.model.shield.ShieldRegion[] regions =
                dev.voidcraft.model.shield.ShieldRegion.values();
        if (overchargeOffset >= 0 && overchargeOffset < regions.length * 2) {
            dev.voidcraft.model.shield.ShieldRegion region = regions[overchargeOffset / 2];
            int target = overchargeOffset % 2 == 0 ? OVERCHARGE_NOMINAL_PERMILLE : OVERCHARGE_BOOST_PERMILLE;
            return Optional.of(gateway.submit(
                    new CommandEnvelope(
                            session, NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.SHIELD_SET_OVERCHARGE,
                            handle, host.station().orElseThrow(), new CommandTarget.OnRegion(region),
                            new CommandPayload.ShieldOverchargePayload(target)),
                    now));
        }
        BridgeStatusSource source = BridgeStationBridge.statusSource().orElse(null);
        ShipKey ship = host.ship().orElse(null);
        if (source == null || ship == null) {
            return Optional.empty();
        }
        StationCommandKind kind;
        CommandTarget target;
        CommandPayload payload;
        if (TacticalAimButtons.isAimKey(buttonId)) {
            // Plan 3.1 (ADR-0191): an aim at the contact this seat designates, worked out from its own analysis.
            Optional<TacticalAimButtons.Press> aim =
                    TacticalAimButtons.press(buttonId, source.aimState(session, ship, role));
            if (aim.isEmpty()) {
                BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, "NO_AIM");
                if (player instanceof ServerPlayer seated) {
                    seated.displayClientMessage(Component.translatable("message.voidcraft.console.no_aim"), true);
                }
                return Optional.empty();
            }
            return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                    StationCommandKinds.TARGETING_SELECT, handle, host.station().orElseThrow(), CommandTarget.NONE,
                    new CommandPayload.TargetSelectionPayload(aim.get().token(), aim.get().aim())), now));
        }
        int weaponSlot = weaponSlotOf(buttonId);
        int launcherSlot = launcherSlotOf(buttonId);
        switch (buttonId) {
            case BUTTON_TACTICAL_WEAPON_FIRE, BUTTON_TACTICAL_LAUNCHER_FIRE -> {
                return firePress(gateway, session, handle, ship, now, player, serverLevel,
                        buttonId == BUTTON_TACTICAL_WEAPON_FIRE
                                ? TacticalFirePresets.weaponFire(source, ship, 1)
                                : TacticalFirePresets.launch(source, session, ship, role, 1));
            }
            case BUTTON_TACTICAL_FLAK_BARRAGE -> {
                Optional<CommandAcknowledgement> last = Optional.empty();
                for (TacticalFirePresets.Press press : TacticalFirePresets.flakBarrage(source, ship)) {
                    Optional<CommandAcknowledgement> ack =
                            firePress(gateway, session, handle, ship, now, player, serverLevel, press);
                    last = ack.isPresent() ? ack : last;
                }
                return last;
            }
            case BUTTON_TACTICAL_NULLSTAR_LAUNCH -> {
                Optional<CommandAcknowledgement> last = Optional.empty();
                for (TacticalFirePresets.Press press : TacticalFirePresets.nullstarLaunch(source, ship)) {
                    Optional<CommandAcknowledgement> ack =
                            firePress(gateway, session, handle, ship, now, player, serverLevel, press);
                    last = ack.isPresent() ? ack : last;
                }
                return last;
            }
            case BUTTON_TACTICAL_DESIGNATE_NEXT -> {
                Optional<Long> token = source.nextDesignationToken(session, ship, role);
                if (token.isEmpty()) {
                    // Said out loud: a press that found nothing to designate used to do nothing visible.
                    BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, "NO_CANDIDATE");
                    if (player instanceof ServerPlayer seated) {
                        seated.displayClientMessage(
                                Component.translatable("message.voidcraft.console.no_designation_candidate"), true);
                    }
                    return Optional.empty();
                }
                kind = StationCommandKinds.TARGETING_SELECT;
                target = CommandTarget.NONE;
                payload = new CommandPayload.TargetSelectionPayload(token.get(), java.util.OptionalInt.empty());
            }
            case BUTTON_TACTICAL_RELEASE_TARGET -> {
                kind = StationCommandKinds.TARGETING_RELEASE;
                target = CommandTarget.NONE;
                payload = new CommandPayload.TargetReleasePayload();
            }
            case BUTTON_TACTICAL_POINT_DEFENSE_OFF, BUTTON_TACTICAL_POINT_DEFENSE_AUTO,
                    BUTTON_TACTICAL_POINT_DEFENSE_MANUAL -> {
                Optional<Long> mount = source.primaryPointDefenseMountComponentKey(ship);
                if (mount.isEmpty()) {
                    return Optional.empty();
                }
                kind = StationCommandKinds.POINT_DEFENSE_SET_MODE;
                target = new CommandTarget.OnComponent(new ComponentKey(mount.get()));
                payload = new CommandPayload.PointDefenseModeRequestPayload(pointDefenseModeOf(buttonId));
            }
            default -> {
                if (weaponSlot > 0) {
                    return firePress(gateway, session, handle, ship, now, player, serverLevel,
                            TacticalFirePresets.weaponFire(source, ship, weaponSlot));
                }
                if (launcherSlot > 0) {
                    return firePress(gateway, session, handle, ship, now, player, serverLevel,
                            TacticalFirePresets.launch(source, session, ship, role, launcherSlot));
                }
                return Optional.empty();
            }
        }
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                        host.station().orElseThrow(), target, payload),
                now));
    }

    /**
     * Tactical's bank keys (Issue #272, ADR-0071, {@link TacticalBankButtons}): a bank fire, a torpedo
     * salvo, one mount from the mount list, or every point-defense mount's mode. Each names the seat's
     * own ship and nothing else; which mounts fire, where they aim and why the rest do not is the
     * bank-fire handler's. A bank fire the pipeline's submit refuses is reported to the seat's salvo
     * line, where an open console shows it, as well as to the action bar.
     *
     * @return empty when {@code buttonId} is not a bank key, or the console is not bound to a ship
     */
    private Optional<CommandAcknowledgement> handleBankButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<ShipKey> ship = host.ship();
        if (ship.isEmpty()) {
            return Optional.empty();
        }
        Optional<TacticalFirePresets.Submit> press = TacticalBankButtons.pressFor(buttonId, ship.get());
        if (press.isEmpty()) {
            return Optional.empty();
        }
        TacticalFirePresets.Submit submit = press.get();
        CommandAcknowledgement ack = gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), submit.kind(), handle,
                        host.station().orElseThrow(), submit.target(), submit.payload()),
                now);
        if (ack.status() == CommandStatus.REJECTED && ack.reason().isPresent()
                && submit.payload() instanceof CommandPayload.BankFirePayload bankFire) {
            BridgeStationBridge.fireFeedback().ifPresent(feedback -> feedback.bankFireRejected(
                    ack.session(), ack.sequence(), ship.get(), bankFire.selector(), ack.reason().orElseThrow(), now));
        }
        return Optional.of(ack);
    }

    /**
     * Tactical's tractor keys (Issue #276, tractor T4; {@link TacticalTractorButtons}): hold, pull, push,
     * release, weaker or stronger, on the emitter in the key's slot. What the press asks for is
     * {@link TractorPresets}'s answer for this seat's own session — its own designation, or boresight — and
     * names the seat's own emitter and nothing else; whether a beam latches is the tractor system's.
     *
     * @return empty when the console is not bound to a ship or the slot has no emitter
     */
    private Optional<CommandAcknowledgement> handleTractorButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now,
            Player player, ServerLevel serverLevel) {
        return handleTractorButton(gateway, session, handle, buttonId, now, player, serverLevel, 0);
    }

    private Optional<CommandAcknowledgement> handleTractorButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now,
            Player player, ServerLevel serverLevel, int tractorSlotOffset) {
        BridgeStatusSource source = BridgeStationBridge.statusSource().orElse(null);
        Optional<ShipKey> ship = host.ship();
        if (source == null || ship.isEmpty()) {
            return Optional.empty();
        }
        TacticalFirePresets.Press press =
                TacticalTractorButtons.pressFor(buttonId, source, session, ship.get(), role, tractorSlotOffset)
                        .orElseThrow();
        if (press instanceof TacticalFirePresets.Refused refused) {
            // Said out loud, as a fire key's is: a key for a slot the hull has no emitter in does nothing else.
            BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, refused.reason());
            if (player instanceof ServerPlayer seated) {
                seated.displayClientMessage(Component.translatable("message.voidcraft.console.tractor.no_emitter"),
                        true);
            }
            return Optional.empty();
        }
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) press;
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), submit.kind(), handle,
                        host.station().orElseThrow(), submit.target(), submit.payload()),
                now));
    }

    /**
     * A refusal in words: its own translation when it has one, otherwise its code spelled as words
     * rather than as a constant name.
     *
     * @param code the pipeline's refusal
     * @return the text shown to the operator
     */
    public static Component refusalText(dev.voidcraft.model.station.StationFaultCode code) {
        String name = code.name().toLowerCase(java.util.Locale.ROOT);
        return Component.translatableWithFallback("message.voidcraft.console.refusal." + name, name.replace('_', ' '));
    }

    /**
     * The weapon slot a button fires.
     *
     * @param buttonId the button
     * @return the slot, 0 when it is not a weapon slot key
     */
    public static int weaponSlotOf(int buttonId) {
        int offset = buttonId - BUTTON_TACTICAL_WEAPON_SLOT_BASE;
        return offset >= 0 && offset < TACTICAL_WEAPON_SLOTS ? offset + 1 : 0;
    }

    /**
     * The launcher slot a button launches from.
     *
     * @param buttonId the button
     * @return the slot, 0 when it is not a launcher slot key
     */
    public static int launcherSlotOf(int buttonId) {
        int offset = buttonId - BUTTON_TACTICAL_LAUNCHER_SLOT_BASE;
        return offset >= 0 && offset < TACTICAL_LAUNCHER_SLOTS ? offset + 1 : 0;
    }

    /**
     * One fire or launch key's press: submitted, or refused here with the refusal reported to the
     * seat's fire-result channel (ADR-0067) as well as to the action bar, which an open console
     * screen hides.
     */
    private Optional<CommandAcknowledgement> firePress(
            StationGateway gateway, SessionKey session, ShipHandle handle, ShipKey ship,
            TickStamp now, Player player, ServerLevel serverLevel, TacticalFirePresets.Press press) {
        if (press instanceof TacticalFirePresets.Refused refused) {
            BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, refused.reason());
            FireMount mount = refused.reason().equals(TacticalFirePresets.NO_WEAPON_MOUNT)
                    || refused.reason().equals(TacticalFirePresets.NO_NULLSTAR_MOUNT)
                    || refused.reason().equals(TacticalFirePresets.NO_BARRAGE_MOUNT)
                    ? FireMount.WEAPON
                    : FireMount.LAUNCHER;
            FireRefusal reason = refused.reason().equals(TacticalFirePresets.NO_DESIGNATION)
                    ? FireRefusal.NO_DESIGNATION
                    : FireRefusal.NO_MOUNT;
            BridgeStationBridge.fireFeedback().ifPresent(feedback ->
                    feedback.pressRefused(session, ship, mount, reason, now));
            if (player instanceof ServerPlayer seated) {
                seated.displayClientMessage(
                        Component.translatable("message.voidcraft.console.command_refused",
                                Component.translatable("voidcraft.fire.refusal."
                                        + reason.name().toLowerCase(java.util.Locale.ROOT))),
                        true);
            }
            return Optional.empty();
        }
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) press;
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), submit.kind(), handle,
                        host.station().orElseThrow(), submit.target(), submit.payload()),
                now));
    }

    /** A fire or launch press the pipeline's submit refused, reported to the seat's fire results. */
    private static void reportSubmitRefusal(CommandAcknowledgement ack, ShipKey ship, TickStamp now) {
        if (ack.status() != CommandStatus.REJECTED || ack.reason().isEmpty()) {
            return;
        }
        FireMount mount;
        if (ack.kind().equals(StationCommandKinds.WEAPON_REQUEST_FIRE)
                || ack.kind().equals(StationCommandKinds.WEAPON_REQUEST_BARRAGE)) {
            mount = FireMount.WEAPON;
        } else if (ack.kind().equals(StationCommandKinds.LAUNCHER_REQUEST_LAUNCH)) {
            mount = FireMount.LAUNCHER;
        } else {
            return;
        }
        BridgeStationBridge.fireFeedback().ifPresent(feedback -> feedback.submitRejected(
                ack.session(), ack.sequence(), ship, mount, ack.reason().orElseThrow(), now));
    }

    private static dev.voidcraft.model.pointdefense.PointDefenseMode pointDefenseModeOf(int buttonId) {
        return switch (buttonId) {
            case BUTTON_TACTICAL_POINT_DEFENSE_AUTO -> dev.voidcraft.model.pointdefense.PointDefenseMode.AUTO;
            case BUTTON_TACTICAL_POINT_DEFENSE_MANUAL -> dev.voidcraft.model.pointdefense.PointDefenseMode.MANUAL;
            default -> dev.voidcraft.model.pointdefense.PointDefenseMode.OFF;
        };
    }

    /**
     * Science's sensor-mode presets on the ship's primary array — the same one-mount
     * simplification {@link #handleTacticalButton} applies to weapons.
     */
    /**
     * The Operations console's keys (ADR-0119): the same tractor keys Tactical's page had, which aim at this
     * seat's own designation, and its own Next Target and Release, which set that designation through the
     * TRACTOR-domain designation kinds, so the seat never needs WEAPONS to choose what its beams hold. Its
     * master keys ({@link OperationsMasterButtons}, ADR-0119 Amendment 1) order every emitter aboard at once.
     *
     * @return empty when the console is not bound to a ship, the key is not one of Operations', or there was
     *     nothing to designate (said to the seat)
     */
    private Optional<CommandAcknowledgement> handleOperationsButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now,
            Player player, ServerLevel serverLevel, int tractorSlotOffset) {
        if (TacticalTractorButtons.keyOf(buttonId).isPresent()) {
            return handleTractorButton(gateway, session, handle, buttonId, now, player, serverLevel,
                    tractorSlotOffset);
        }
        BridgeStatusSource source = BridgeStationBridge.statusSource().orElse(null);
        ShipKey ship = host.ship().orElse(null);
        if (source == null || ship == null) {
            return Optional.empty();
        }
        Optional<TacticalFirePresets.Press> master =
                OperationsMasterButtons.pressFor(buttonId, source, session, ship, role);
        if (master.isEmpty()) {
            // Tractor v2: the group, the level, the crew's switches and the auto catch list.
            master = OperationsGroupButtons.pressFor(buttonId, source, session, ship, role, tractorSlotOffset);
        }
        if (master.isPresent()) {
            // ADR-0119 Amendment 1: one order for every emitter aboard; the server picks those in position.
            if (master.get() instanceof TacticalFirePresets.Refused refused) {
                BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, refused.reason());
                if (player instanceof ServerPlayer seated) {
                    seated.displayClientMessage(Component.translatable(
                            TractorPresets.NO_TRACTOR_DESIGNATION.equals(refused.reason())
                                    ? "message.voidcraft.console.tractor.no_designation"
                                    : "message.voidcraft.console.tractor.no_emitter"), true);
                }
                return Optional.empty();
            }
            TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) master.get();
            return Optional.of(gateway.submit(
                    new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(), submit.kind(), handle,
                            host.station().orElseThrow(), submit.target(), submit.payload()),
                    now));
        }
        StationCommandKind kind;
        CommandPayload payload;
        if (buttonId == BUTTON_TACTICAL_DESIGNATE_NEXT) {
            Optional<Long> token = source.nextDesignationToken(session, ship, role);
            if (token.isEmpty()) {
                BridgeStationDiagnostics.reportLocalRefusal(role, serverLevel, worldPosition, "NO_CANDIDATE");
                if (player instanceof ServerPlayer seated) {
                    seated.displayClientMessage(
                            Component.translatable("message.voidcraft.console.no_designation_candidate"), true);
                }
                return Optional.empty();
            }
            kind = StationCommandKinds.TRACTOR_SELECT_TARGET;
            payload = new CommandPayload.TargetSelectionPayload(token.get(), java.util.OptionalInt.empty());
        } else if (buttonId == BUTTON_TACTICAL_RELEASE_TARGET) {
            kind = StationCommandKinds.TRACTOR_RELEASE_TARGET;
            payload = new CommandPayload.TargetReleasePayload();
        } else {
            return Optional.empty();
        }
        return Optional.of(gateway.submit(
                new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                        host.station().orElseThrow(), CommandTarget.NONE, payload),
                now));
    }

    /**
     * ADR-0152: one Transporter Operations console key, as the station command the server's side says it is for the
     * installation this console is bound to.
     */
    private Optional<CommandAcknowledgement> handleTransporterButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        if (!dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.isKey(buttonId)) {
            return Optional.empty();
        }
        Optional<dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.Press> press =
                dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source().flatMap(source -> source.press(
                        handle.ship(), new dev.voidcraft.model.space.BlockCell(worldPosition.getX(),
                                worldPosition.getY(), worldPosition.getZ()), buttonId));
        if (press.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                press.orElseThrow().kind(), handle, host.station().orElseThrow(), CommandTarget.NONE,
                press.orElseThrow().payload()), now));
    }

    /**
     * Plan section 12.3, D-07: Tactical's transport window keys. A region key opens a window on it for 200 ticks; AUTO
     * toggles the ship's policy; APPROVE and DENY answer the oldest request waiting on her.
     */
    private Optional<CommandAcknowledgement> handleTacticalWindowButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        dev.voidcraft.model.station.StationCommandKind kind;
        CommandPayload payload;
        dev.voidcraft.model.shield.ShieldRegion[] regions = dev.voidcraft.model.shield.ShieldRegion.values();
        if (buttonId >= BUTTON_TACTICAL_WINDOW_BASE && buttonId < BUTTON_TACTICAL_WINDOW_BASE + regions.length) {
            kind = StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW;
            payload = new CommandPayload.TransportWindowPayload(regions[buttonId - BUTTON_TACTICAL_WINDOW_BASE],
                    CommandPayload.TransportWindowPayload.MAX_TICKS);
        } else if (buttonId == BUTTON_TACTICAL_WINDOW_AUTO) {
            kind = StationCommandKinds.SHIELD_SET_WINDOW_POLICY;
            boolean auto = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                    .map(source -> source.shipStatus(handle.ship(), now.tick()).autoApprove()).orElse(false);
            payload = new CommandPayload.TransportWindowPolicyPayload(!auto);
        } else if (buttonId == BUTTON_TACTICAL_WINDOW_APPROVE || buttonId == BUTTON_TACTICAL_WINDOW_DENY) {
            Optional<Long> oldest = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                    .flatMap(source -> source.shipStatus(handle.ship(), now.tick()).requests().stream().findFirst())
                    .map(dev.voidcraft.model.transporter.TransporterShipStatus.Request::id);
            if (oldest.isEmpty()) {
                return Optional.empty();
            }
            kind = StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW;
            payload = new CommandPayload.TransportWindowAnswerPayload(oldest.get(),
                    buttonId == BUTTON_TACTICAL_WINDOW_APPROVE);
        } else {
            return Optional.empty();
        }
        return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                host.station().orElseThrow(), CommandTarget.NONE, payload), now));
    }

    /** ADR-0148: one Defense Console key, as the station command it is. */
    private Optional<CommandAcknowledgement> handleDefenseButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        if (buttonId >= dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE
                && buttonId <= dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_LAST) {
            // Plan section 5.8: the Defense console steps a transport inhibitor's mode, as the Transporter console
            // does.
            int row = buttonId - dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE;
            Optional<dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.Press> press =
                    dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source().flatMap(source ->
                            source.inhibitor(handle.ship(), row, StationCommandKinds.DEFENSE_SET_INHIBITOR));
            return press.map(chosen -> gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                    chosen.kind(), handle, host.station().orElseThrow(), CommandTarget.NONE, chosen.payload()), now));
        }
        dev.voidcraft.model.station.StationCommandKind kind;
        CommandPayload payload;
        if (buttonId == BUTTON_DEFENSE_POLARIZE_OFF || buttonId == BUTTON_DEFENSE_POLARIZE_ON) {
            kind = StationCommandKinds.DEFENSE_SET_POLARIZATION;
            payload = new CommandPayload.DefensePolarizationPayload(buttonId == BUTTON_DEFENSE_POLARIZE_ON);
        } else if (buttonId >= BUTTON_DEFENSE_LEVEL_BASE && buttonId < BUTTON_DEFENSE_LEVEL_BASE + 4) {
            kind = StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER;
            payload = new CommandPayload.DefensePowerPayload(buttonId - BUTTON_DEFENSE_LEVEL_BASE + 1);
        } else if (buttonId >= BUTTON_DEFENSE_STEALTH_OFF && buttonId <= BUTTON_DEFENSE_CLOAK) {
            kind = StationCommandKinds.DEFENSE_SET_STEALTH;
            payload = new CommandPayload.DefenseStealthPayload(
                    dev.voidcraft.model.hullfield.StealthMode.values()[buttonId - BUTTON_DEFENSE_STEALTH_OFF]);
        } else {
            return Optional.empty();
        }
        return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                host.station().orElseThrow(), CommandTarget.NONE, payload), now));
    }

    private Optional<CommandAcknowledgement> handleScienceButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        var focus = ScienceFocusButtons.aimOf(buttonId);
        if (focus.isPresent()) {
            // The same target as MARK, translated into the Science seat's own token by the server.
            return BridgeStationBridge.statusSource().flatMap(source -> source.markState(session, handle.ship()))
                    .map(selection -> gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                            StationCommandKinds.SENSOR_SET_SCAN_FOCUS, handle, host.station().orElseThrow(),
                            CommandTarget.NONE, new CommandPayload.TargetSelectionPayload(
                                    selection.token(), focus.get())), now));
        }
        if (buttonId == TacticalAimButtons.SCIENCE_MARK_NEXT || buttonId == TacticalAimButtons.SCIENCE_MARK_CLEAR) {
            // Plan 3.1: Science marks a part of the ship's target for Tactical, through its own analysis.
            Optional<TacticalAimButtons.Mark> mark = BridgeStationBridge.statusSource()
                    .flatMap(source -> TacticalAimButtons.mark(buttonId, source.markState(session, handle.ship())));
            if (mark.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(gateway.submit(new CommandEnvelope(session, NEXT_SEQUENCE.incrementAndGet(),
                    StationCommandKinds.SENSOR_MARK_SUBSYSTEM, handle, host.station().orElseThrow(),
                    CommandTarget.NONE, new CommandPayload.SubsystemMarkPayload(mark.get().token(),
                            mark.get().part())), now));
        }
        dev.voidcraft.model.sensor.SensorMode mode = switch (buttonId) {
            case BUTTON_SCIENCE_SENSOR_MODE_PASSIVE -> dev.voidcraft.model.sensor.SensorMode.PASSIVE;
            case BUTTON_SCIENCE_SENSOR_MODE_ACTIVE -> dev.voidcraft.model.sensor.SensorMode.ACTIVE;
            case BUTTON_SCIENCE_SENSOR_MODE_FOCUSED -> dev.voidcraft.model.sensor.SensorMode.FOCUSED;
            default -> null;
        };
        if (mode == null) {
            return Optional.empty();
        }
        java.util.List<Long> arrays = BridgeStationBridge.statusSource()
                .flatMap(source -> host.ship().map(source::sensorArrayComponentKeys))
                .orElse(java.util.List.of());
        ConsoleSelection cursor = selectionFor(StationRoles.SCIENCE);
        java.util.List<Long> targets = cursor.targets(arrays);
        if (targets.isEmpty()) {
            return Optional.empty();
        }
        if (targets.size() > 1) {
            cursor.enqueue(session, buttonId, targets);
            return Optional.empty();
        }
        return submitSensorMode(gateway, session, handle, buttonId, targets.get(0), now);
    }

    /**
     * Tactical's fire-control mode keys (ADR-0192): {@code voidcraft:sensor.set_fire_control_mode} to every
     * fire-control array of the ship, the first now and the rest queued as an apply-to-all press is.
     */
    private Optional<CommandAcknowledgement> handleFireControlButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        java.util.List<Long> arrays = BridgeStationBridge.statusSource()
                .flatMap(source -> host.ship().map(source::fireControlArrayComponentKeys))
                .orElse(java.util.List.of());
        if (arrays.isEmpty()) {
            return Optional.empty();
        }
        if (arrays.size() > 1) {
            fireControlSelection.enqueue(session, buttonId, arrays.subList(1, arrays.size()));
        }
        return submitSensorMode(gateway, session, handle, buttonId, arrays.get(0), now);
    }

    /** One sensor-mode command, to one array: Science's keys order Science's command, Tactical's its own. */
    private Optional<CommandAcknowledgement> submitSensorMode(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, long array, TickStamp now) {
        Optional<dev.voidcraft.model.sensor.SensorMode> fireControl = TacticalFireControlButtons.modeOf(buttonId);
        dev.voidcraft.model.sensor.SensorMode mode = fireControl.orElse(switch (buttonId) {
            case BUTTON_SCIENCE_SENSOR_MODE_PASSIVE -> dev.voidcraft.model.sensor.SensorMode.PASSIVE;
            case BUTTON_SCIENCE_SENSOR_MODE_ACTIVE -> dev.voidcraft.model.sensor.SensorMode.ACTIVE;
            case BUTTON_SCIENCE_SENSOR_MODE_FOCUSED -> dev.voidcraft.model.sensor.SensorMode.FOCUSED;
            default -> null;
        });
        if (mode == null) {
            return Optional.empty();
        }
        StationCommandKind kind = fireControl.isPresent()
                ? StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE : StationCommandKinds.SENSOR_SET_MODE;
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), kind,
                        handle, host.station().orElseThrow(),
                        new CommandTarget.OnComponent(new ComponentKey(array)),
                        new CommandPayload.SensorModePayload(mode)),
                now));
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(displayNameKey());
    }

    private String displayNameKey() {
        if (role.equals(StationRoles.ENGINEERING)) {
            return "block.voidcraft.engineering_console";
        } else if (role.equals(StationRoles.TACTICAL)) {
            return "block.voidcraft.tactical_console";
        } else if (role.equals(StationRoles.SCIENCE)) {
            return "block.voidcraft.science_console";
        } else if (role.equals(StationRoles.CAPTAIN)) {
            return "block.voidcraft.captain_console";
        } else if (role.equals(StationRoles.DAMAGE_CONTROL)) {
            return "block.voidcraft.damage_control_console";
        } else if (role.equals(StationRoles.VIEWSCREEN)) {
            return "block.voidcraft.viewscreen_console";
        } else if (role.equals(StationRoles.OPERATIONS)) {
            return "block.voidcraft.operations_console";
        } else if (role.equals(StationRoles.COMPUTER)) {
            return "block.voidcraft.computer_station";
        } else if (role.equals(StationRoles.AUTOMATION)) {
            return "block.voidcraft.automation_console";
        } else if (role.equals(StationRoles.DEFENSE)) {
            return "block.voidcraft.defense_console";
        }
        return "block.voidcraft.helm_console";
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player player) {
        if (role.equals(StationRoles.ENGINEERING)) {
            return new EngineeringConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.TACTICAL)) {
            return new TacticalConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.SCIENCE)) {
            return new ScienceConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.CAPTAIN)) {
            return new CaptainConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.DAMAGE_CONTROL)) {
            return new DamageControlConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.VIEWSCREEN)) {
            return new ViewscreenConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.OPERATIONS)) {
            return new OperationsConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.COMPUTER)) {
            return new ComputerStationMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.AUTOMATION)) {
            return new AutomationConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.DEFENSE)) {
            return new DefenseConsoleMenu(syncId, inventory, data, this);
        } else if (role.equals(StationRoles.TRANSPORTER)) {
            return new TransporterConsoleMenu(syncId, inventory, data, this);
        }
        return new HelmConsoleMenu(syncId, inventory, data, this);
    }

    /**
     * One change to the ship's automation from a player seated at this Automation Console (ADR-0147 D2): submitted
     * under the player's own session at this station, so the station pipeline decides it as it decides every key.
     *
     * @param player the seated player
     * @param edit the change
     * @return the submit-time answer, empty when the player is not seated here or this is not an Automation Console
     */
    public Optional<CommandAcknowledgement> submitAutomationEdit(Player player,
            dev.voidcraft.model.automation.AutomationEdit edit) {
        if (!role.equals(StationRoles.AUTOMATION) || !(level instanceof ServerLevel serverLevel)
                || host.station().isEmpty()) {
            return Optional.empty();
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipHandle> handle = host.shipHandle(gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        TickStamp now = tick(serverLevel);
        host.takeControls(gateway, session.get(), false, now);
        CommandAcknowledgement ack = gateway.submit(new CommandEnvelope(session.get(), NEXT_SEQUENCE.incrementAndGet(),
                StationCommandKinds.AUTOMATION_REQUEST_EDIT, handle.get(), host.station().orElseThrow(),
                CommandTarget.NONE, new CommandPayload.AutomationEditPayload(edit)), now);
        BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
        return Optional.of(ack);
    }

    /**
     * A seat whose screen closed is left now when the console is unloaded before its next tick (its chunk unloading,
     * the server stopping), so no lease or session outlives the console that held it.
     */
    @Override
    public void setRemoved() {
        if (!seatLeaves.isEmpty() && level instanceof ServerLevel serverLevel) {
            leavePendingSeats(serverLevel, true);
        }
        super.setRemoved();
    }

    /**
     * Unbinds this console's station when the block is broken.
     */
    public void onBlockBroken() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        leavePendingSeats(serverLevel, true);
        BridgeStationBridge.gateway().ifPresent(gateway -> host.unbind(
                gateway, dimensionOf(serverLevel), cellOf(worldPosition), tick(serverLevel)));
    }

    private TickStamp tick(ServerLevel level) {
        return BridgeStationBridge.simulationTick(level.getServer().getTickCount());
    }

    /**
     * This block's position as the ship-local cell the station registry indexes by.
     *
     * <p>No conversion, and that is the point rather than an omission: a level stores a ship's
     * blocks in the ship's own authoring space, so a block entity aboard a ship already holds a
     * ship-local coordinate. Whether that identity holds is the adapter's statement to make, and
     * it makes it by answering {@code shipOwningPlacedBlock} with the cell as well as the ship.
     */
    private static BlockCell cellOf(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static DimensionKey dimensionOf(Level level) {
        var key = level.dimension().location();
        return new DimensionKey(key.getNamespace(), key.getPath());
    }
}
