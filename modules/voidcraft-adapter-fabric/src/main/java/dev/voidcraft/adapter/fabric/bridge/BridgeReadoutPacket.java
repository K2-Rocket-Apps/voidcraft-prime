package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.DamageControlUnpoweredRow;
import dev.voidcraft.contract.bridge.DamperRowProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.PowerNetworkDetailProjection;
import dev.voidcraft.contract.bridge.ReactorNodeProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one role-scoped bridge readout update or removal.
 *
 * <p>The shape follows {@code DecompressionStatePacket} deliberately: a ship id, a present flag
 * that doubles as the entitlement-removal form, a monotonic state version, and then rows whose
 * counts are re-checked against the contract's own caps on the way in. Nothing here decides what a
 * seat may see; by the time a readout reaches this class the projectors have already decided, and
 * an omitted member encodes as one absent bit rather than as a blanked row.
 *
 * <p><b>The caps bound every legal input, not merely every current one.</b> The station role cap is
 * {@link StationRole}'s own maximum, so no role this server can mint — including one an add-on
 * registers through {@code StationPermissions.with} — is ever refused replication. The cause-key cap
 * is twenty-three characters clear of the longest key {@code BridgeAlertSystem} can build today, and
 * the name cap is Minecraft's own. {@link #MAX_ENCODED_BYTES} is then an arithmetic consequence of
 * those caps and the contract's row caps rather than a hope, and {@link #write} refuses anything
 * that exceeds it rather than queuing it. A refusal is a dropped delivery the coordinator retries,
 * not a dead tick: see {@link BridgeReadoutSend}.
 */
public final class BridgeReadoutPacket {

    /** The play channel this readout travels on. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "bridge_readout");

    /** Below ADR-0003's smallest 16 KiB hard per-observer tick ceiling. */
    public static final int MAX_ENCODED_BYTES = 12 * 1024;

    /**
     * The longest namespaced alert cause key this wire carries.
     *
     * <p>The longest {@code BridgeAlertSystem} can build is
     * {@code voidcraft:atmosphere.decompression.breach} at forty-one characters, so this is a
     * margin rather than a coincidence: a new connection kind, hazard kind or alarm cause does not
     * silently reach the ceiling.
     */
    public static final int MAX_CAUSE_KEY_CHARS = 64;

    /**
     * The longest {@code namespace:path} station role identifier this wire carries.
     *
     * <p>{@link StationRole} bounds each half at sixty-four characters, so this is its own maximum
     * plus the separator. Anything smaller would make a role an add-on may legally mint
     * unreplicable, which is not a decision a codec gets to take.
     */
    public static final int MAX_ROLE_ID_CHARS = 64 + 1 + 64;

    /** The longest crew display label this wire carries; Minecraft's own name limit is 16. */
    public static final int MAX_NAME_CHARS = 16;

    private BridgeReadoutPacket() {
    }

    /**
     * Encodes one complete change-only readout, or one entitlement removal.
     *
     * @param buf the buffer
     * @param payload what to encode
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        int start = buf.writerIndex();
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.readout().isPresent());
        if (payload.readout().isEmpty()) {
            return;
        }
        BridgeReadoutProjection readout = payload.readout().orElseThrow();
        buf.writeLong(readout.stateVersion());
        writeAlerts(buf, readout.alerts());
        writeHelm(buf, readout.helm());
        writeEngineering(buf, readout.engineering());
        writeCrew(buf, readout.crew());
        buf.writeInt(readout.omittedCrewCount());
        writeControl(buf, readout.control());
        writeTactical(buf, readout.tactical());
        writeScience(buf, readout.science());
        writeDamageControl(buf, readout.damageControl());
        if (buf.writerIndex() - start > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("bridge readout packet exceeds byte budget");
        }
    }

    /**
     * Decodes and revalidates the same readout contract the server projected.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("bridge readout packet exceeds byte budget");
        }
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            requireConsumed(buf, "bridge readout removal carries trailing bytes");
            return Payload.clear(shipId);
        }
        long stateVersion = buf.readLong();
        BridgeAlertProjection alerts = readAlerts(buf);
        HelmStationProjection helm = readHelm(buf);
        EngineeringStationProjection engineering = readEngineering(buf);
        List<StationSessionProjection> crew = readCrew(buf);
        int omittedCrew = buf.readInt();
        ControlLeaseProjection control = readControl(buf);
        TacticalStationProjection tactical = readTactical(buf);
        ScienceStationProjection science = readScience(buf);
        DamageControlStationProjection damageControl = readDamageControl(buf);
        // No version field: a layout this reader does not know must not parse as one it does. A
        // field added in the middle (Issue #276's tow byte) leaves bytes over at the end.
        requireConsumed(buf, "bridge readout packet carries trailing bytes");
        return Payload.readout(
                shipId,
                new BridgeReadoutProjection(
                        true, stateVersion, alerts, helm, engineering, crew, omittedCrew, control,
                        tactical, science, damageControl));
    }

    private static void requireConsumed(FriendlyByteBuf buf, String message) {
        if (buf.isReadable()) {
            throw new IllegalArgumentException(message);
        }
    }

    // ------------------------------------------------------------------ alerts

    private static void writeAlerts(FriendlyByteBuf buf, BridgeAlertProjection alerts) {
        buf.writeBoolean(alerts.available());
        if (!alerts.available()) {
            return;
        }
        buf.writeByte(alerts.shipLevel().ordinal());
        buf.writeByte(alerts.entries().size());
        for (BridgeAlert alert : alerts.entries()) {
            buf.writeByte(alert.level().ordinal());
            buf.writeByte(alert.source().ordinal());
            buf.writeUtf(alert.causeKey(), MAX_CAUSE_KEY_CHARS);
            switch (alert.source()) {
                case POWER, THERMAL -> buf.writeLong(required(alert.reactor()).value());
                case NETWORK_OVERLOAD -> buf.writeLong(required(alert.network()).value());
                case SHIELDS -> buf.writeByte(required(alert.region()).ordinal());
                case ATMOSPHERE -> buf.writeLong(required(alert.atmosphereConnection()).value());
                case HAZARD -> writeCell(buf, required(alert.hazardCell()));
                default -> throw new IllegalArgumentException("unknown alert source " + alert.source());
            }
        }
    }

    private static BridgeAlertProjection readAlerts(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return BridgeAlertProjection.omitted();
        }
        AlertLevel shipLevel = value(AlertLevel.values(), buf.readUnsignedByte());
        int count = boundedCount(buf, BridgeReadoutProjection.MAX_ALERTS);
        List<BridgeAlert> entries = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            AlertLevel level = value(AlertLevel.values(), buf.readUnsignedByte());
            AlertSource source = value(AlertSource.values(), buf.readUnsignedByte());
            String causeKey = buf.readUtf(MAX_CAUSE_KEY_CHARS);
            Optional<PowerNodeId> reactor = Optional.empty();
            Optional<PowerNetworkId> network = Optional.empty();
            Optional<ShieldRegion> region = Optional.empty();
            Optional<ConnectionId> connection = Optional.empty();
            Optional<BlockCell> hazardCell = Optional.empty();
            switch (source) {
                case POWER, THERMAL -> reactor = Optional.of(new PowerNodeId(buf.readLong()));
                case NETWORK_OVERLOAD -> network = Optional.of(new PowerNetworkId(buf.readLong()));
                case SHIELDS -> region =
                        Optional.of(value(ShieldRegion.values(), buf.readUnsignedByte()));
                case ATMOSPHERE -> connection = Optional.of(new ConnectionId(buf.readLong()));
                case HAZARD -> hazardCell = Optional.of(readCell(buf));
                default -> throw new IllegalArgumentException("unknown alert source " + source);
            }
            entries.add(new BridgeAlert(
                    level, source, reactor, network, region, connection, hazardCell, causeKey));
        }
        return new BridgeAlertProjection(true, shipLevel, entries);
    }

    // -------------------------------------------------------------------- helm

    private static void writeHelm(FriendlyByteBuf buf, HelmStationProjection helm) {
        buf.writeBoolean(helm.present());
        if (!helm.present()) {
            return;
        }
        buf.writeBoolean(helm.kinematics().isPresent());
        helm.kinematics().ifPresent(kinematics -> {
            buf.writeLong(kinematics.tick().tick());
            buf.writeLong(kinematics.sequence());
            writePoint(buf, kinematics.position());
            Rotation orientation = kinematics.orientation();
            buf.writeDouble(orientation.x());
            buf.writeDouble(orientation.y());
            buf.writeDouble(orientation.z());
            buf.writeDouble(orientation.w());
            writeWorldVector(buf, kinematics.linearVelocityMetresPerSecond());
            writeWorldVector(buf, kinematics.angularVelocityRadiansPerSecond());
        });
        writeAuthority(buf, helm.authority());
        buf.writeByte(helm.degradedActuators().size());
        for (ComponentKey actuator : helm.degradedActuators()) {
            buf.writeLong(actuator.value());
        }
        // Issue #283: this seat's navigation target, thirteen bytes at most.
        buf.writeBoolean(helm.navTarget().isPresent());
        helm.navTarget().ifPresent(target -> {
            buf.writeLong(target.contactToken());
            buf.writeInt(target.rangeMetres());
        });
        // Issue #276: whether the hull is towing or held, one byte.
        buf.writeByte(helm.tow().ordinal());
        // Issue #685: her hull's last collision, seven bytes at most.
        buf.writeBoolean(helm.lastImpact().isPresent());
        helm.lastImpact().ifPresent(impact -> {
            buf.writeBoolean(impact.scrape());
            buf.writeByte(impact.side().ordinal());
            buf.writeByte(impact.layer().ordinal());
            buf.writeShort(impact.speedDecis());
            buf.writeShort(impact.cells());
        });
        // Issue #685: her collision warning, seven bytes at most.
        buf.writeBoolean(helm.warning().isPresent());
        helm.warning().ifPresent(warning -> {
            buf.writeByte(warning.band().ordinal());
            buf.writeBoolean(warning.terrain());
            buf.writeShort(warning.secondsDecis());
            buf.writeShort(warning.closingDecis());
            buf.writeBoolean(warning.terrainNoData());
        });
    }

    private static HelmStationProjection readHelm(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return HelmStationProjection.omitted();
        }
        Optional<KinematicsProjection> kinematics = Optional.empty();
        if (buf.readBoolean()) {
            long tick = buf.readLong();
            long sequence = buf.readLong();
            WorldPoint position = readPoint(buf);
            Rotation orientation = new Rotation(
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
            WorldVector linear = readWorldVector(buf);
            WorldVector angular = readWorldVector(buf);
            kinematics = Optional.of(new KinematicsProjection(
                    new TickStamp(tick), sequence, position, orientation, linear, angular));
        }
        ControlAuthorityProjection authority = readAuthority(buf);
        int count = boundedCount(buf, HelmStationProjection.MAX_DEGRADED);
        List<ComponentKey> degraded = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            degraded.add(new ComponentKey(buf.readLong()));
        }
        Optional<NavTargetProjection> navTarget = buf.readBoolean()
                ? Optional.of(new NavTargetProjection(buf.readLong(), buf.readInt()))
                : Optional.empty();
        TowState tow = value(TowState.values(), buf.readUnsignedByte());
        Optional<HelmImpactProjection> impact = Optional.empty();
        if (buf.readBoolean()) {
            boolean scrape = buf.readBoolean();
            ShieldRegion side = value(ShieldRegion.values(), buf.readUnsignedByte());
            HelmImpactProjection.Layer layer = value(HelmImpactProjection.Layer.values(), buf.readUnsignedByte());
            impact = Optional.of(new HelmImpactProjection(
                    scrape, side, layer, buf.readUnsignedShort(), buf.readUnsignedShort()));
        }
        Optional<HelmWarningProjection> warning = Optional.empty();
        if (buf.readBoolean()) {
            HelmWarningProjection.Band band = value(HelmWarningProjection.Band.values(), buf.readUnsignedByte());
            boolean terrain = buf.readBoolean();
            int seconds = buf.readUnsignedShort();
            int closing = buf.readUnsignedShort();
            warning = Optional.of(new HelmWarningProjection(band, terrain, seconds, closing, buf.readBoolean()));
        }
        return new HelmStationProjection(true, kinematics, authority, degraded, navTarget, tow, impact, warning);
    }

    private static void writeAuthority(FriendlyByteBuf buf, ControlAuthorityProjection authority) {
        buf.writeBoolean(authority.present());
        buf.writeByte(authority.status().ordinal());
        buf.writeBoolean(authority.outcome().isPresent());
        authority.outcome().ifPresent(outcome -> buf.writeByte(outcome.ordinal()));
        writeModelVector(buf, authority.residual().forceNewtons());
        writeModelVector(buf, authority.residual().torqueNewtonMetres());
        buf.writeBoolean(authority.saturated());
        buf.writeInt(authority.feasibleCount());
        buf.writeInt(authority.excludedCount());
        buf.writeBoolean(authority.assists().damping());
        buf.writeBoolean(authority.assists().headingHold());
        buf.writeBoolean(authority.assists().velocityMatch());
        buf.writeBoolean(authority.assists().hover());
        buf.writeBoolean(authority.assists().angularDamping());
        buf.writeBoolean(authority.assists().linearDamping());
        buf.writeBoolean(authority.assists().weightSupport());
        buf.writeBoolean(authority.tokenHeld());
    }

    private static ControlAuthorityProjection readAuthority(FriendlyByteBuf buf) {
        boolean present = buf.readBoolean();
        HelmStatus status = value(HelmStatus.values(), buf.readUnsignedByte());
        Optional<AllocationOutcome> outcome = buf.readBoolean()
                ? Optional.of(value(AllocationOutcome.values(), buf.readUnsignedByte()))
                : Optional.empty();
        Wrench residual = new Wrench(readModelVector(buf), readModelVector(buf));
        boolean saturated = buf.readBoolean();
        int feasible = buf.readInt();
        int excluded = buf.readInt();
        AssistFlags assists = new AssistFlags(buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean());
        boolean tokenHeld = buf.readBoolean();
        return new ControlAuthorityProjection(
                present, status, outcome, residual, saturated, feasible, excluded, assists, tokenHeld);
    }

    // ------------------------------------------------------------- engineering

    private static void writeEngineering(
            FriendlyByteBuf buf, EngineeringStationProjection engineering) {
        buf.writeBoolean(engineering.present());
        if (!engineering.present()) {
            return;
        }
        buf.writeByte(engineering.reactors().size());
        for (ReactorNodeProjection reactor : engineering.reactors()) {
            buf.writeLong(reactor.node().value());
            buf.writeByte(reactor.mode().ordinal());
            buf.writeInt(reactor.ceilingWatts());
            buf.writeInt(reactor.targetWatts());
            buf.writeInt(reactor.utilizedWatts());
            buf.writeInt(reactor.requestedWatts());
            buf.writeInt(reactor.heatPermille());
            buf.writeInt(reactor.coolantPermille());
            buf.writeByte(reactor.alarmLevel().ordinal());
            buf.writeByte(reactor.alarmCause().ordinal());
        }
        buf.writeByte(engineering.networks().size());
        for (PowerNetworkDetailProjection network : engineering.networks()) {
            buf.writeLong(network.network().value());
            buf.writeInt(network.loadWatts());
            buf.writeInt(network.ratingWatts());
            buf.writeBoolean(network.evaluated());
            buf.writeBoolean(network.overloaded());
            buf.writeInt(network.maxBreakerStress());
        }
        buf.writeInt(engineering.queuedTripCount());
        buf.writeByte(engineering.dampers().size());
        for (DamperRowProjection damper : engineering.dampers()) {
            buf.writeLong(damper.generator());
            buf.writeShort(damper.accelerationDecis());
            buf.writeShort(damper.pulseDecis());
            buf.writeShort(damper.headroomDecis());
            buf.writeShort(damper.servedPermille());
            buf.writeShort(damper.healthPermille());
        }
    }

    private static EngineeringStationProjection readEngineering(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return EngineeringStationProjection.omitted();
        }
        int reactorCount = boundedCount(buf, EngineeringStationProjection.MAX_ROWS);
        List<ReactorNodeProjection> reactors = new ArrayList<>(reactorCount);
        for (int index = 0; index < reactorCount; index++) {
            reactors.add(new ReactorNodeProjection(
                    new PowerNodeId(buf.readLong()),
                    value(ReactorMode.values(), buf.readUnsignedByte()),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    value(ThermalAlarmLevel.values(), buf.readUnsignedByte()),
                    value(ReactorAlarmCause.values(), buf.readUnsignedByte())));
        }
        int networkCount = boundedCount(buf, EngineeringStationProjection.MAX_ROWS);
        List<PowerNetworkDetailProjection> networks = new ArrayList<>(networkCount);
        for (int index = 0; index < networkCount; index++) {
            networks.add(new PowerNetworkDetailProjection(
                    new PowerNetworkId(buf.readLong()),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readInt()));
        }
        int queued = buf.readInt();
        int damperCount = boundedCount(buf, EngineeringStationProjection.MAX_DAMPERS);
        List<DamperRowProjection> dampers = new ArrayList<>(damperCount);
        for (int index = 0; index < damperCount; index++) {
            dampers.add(new DamperRowProjection(buf.readLong(), buf.readUnsignedShort(), buf.readUnsignedShort(),
                    buf.readUnsignedShort(), buf.readUnsignedShort(), buf.readUnsignedShort()));
        }
        return new EngineeringStationProjection(true, reactors, networks, queued, dampers);
    }

    // -------------------------------------------------------------------- crew

    private static void writeCrew(FriendlyByteBuf buf, List<StationSessionProjection> crew) {
        buf.writeByte(crew.size());
        for (StationSessionProjection seat : crew) {
            writeOptionalRole(buf, seat.role());
            buf.writeBoolean(seat.state().isPresent());
            seat.state().ifPresent(state -> buf.writeByte(state.ordinal()));
            buf.writeBoolean(seat.access().isPresent());
            seat.access().ifPresent(access -> buf.writeByte(access.ordinal()));
            buf.writeBoolean(seat.holdsControl());
            writeOptionalName(buf, seat.displayName());
        }
    }

    private static List<StationSessionProjection> readCrew(FriendlyByteBuf buf) {
        int count = boundedCount(buf, BridgeReadoutProjection.MAX_CREW);
        List<StationSessionProjection> crew = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            Optional<StationRole> role = readOptionalRole(buf);
            Optional<SessionState> state = buf.readBoolean()
                    ? Optional.of(value(SessionState.values(), buf.readUnsignedByte()))
                    : Optional.empty();
            Optional<StationAccessMode> access = buf.readBoolean()
                    ? Optional.of(value(StationAccessMode.values(), buf.readUnsignedByte()))
                    : Optional.empty();
            boolean holdsControl = buf.readBoolean();
            crew.add(new StationSessionProjection(
                    true, role, state, access, holdsControl, readOptionalName(buf)));
        }
        return crew;
    }

    // ----------------------------------------------------------------- control

    private static void writeControl(FriendlyByteBuf buf, ControlLeaseProjection control) {
        buf.writeBoolean(control.present());
        if (!control.present()) {
            return;
        }
        writeOptionalRole(buf, control.role());
        buf.writeBoolean(control.sharing().isPresent());
        control.sharing().ifPresent(sharing -> buf.writeByte(sharing.ordinal()));
        buf.writeBoolean(control.held());
        if (control.held()) {
            buf.writeUtf(control.holderName().orElseThrow(), MAX_NAME_CHARS);
            buf.writeLong(control.remainingTicks().orElseThrow());
        }
    }

    private static ControlLeaseProjection readControl(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return ControlLeaseProjection.omitted();
        }
        Optional<StationRole> role = readOptionalRole(buf);
        Optional<ControlSharing> sharing = buf.readBoolean()
                ? Optional.of(value(ControlSharing.values(), buf.readUnsignedByte()))
                : Optional.empty();
        boolean held = buf.readBoolean();
        Optional<String> holder = Optional.empty();
        Optional<Long> remaining = Optional.empty();
        if (held) {
            holder = Optional.of(buf.readUtf(MAX_NAME_CHARS));
            remaining = Optional.of(buf.readLong());
        }
        return new ControlLeaseProjection(true, role, sharing, held, holder, remaining);
    }

    // ---------------------------------------------------------------- tactical

    private static void writeTactical(FriendlyByteBuf buf, TacticalStationProjection tactical) {
        buf.writeBoolean(tactical.present());
        if (!tactical.present()) {
            return;
        }
        for (TacticalStationProjection.ShieldRegionRow region : tactical.regions()) {
            buf.writeByte(region.region().ordinal());
            buf.writeInt(region.chargePermille());
            buf.writeBoolean(region.enabled());
            buf.writeBoolean(region.collapsed());
            buf.writeInt(region.overchargeTargetPermille());
            buf.writeInt(region.targetFrequencyDeciGhz());
            buf.writeInt(region.reinforcementPermille());
            buf.writeByte(region.feed().ordinal());
            buf.writeShort(region.feedPermille());
        }
        buf.writeByte(tactical.colour().orElseThrow().wireId());
    }

    private static TacticalStationProjection readTactical(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return TacticalStationProjection.omitted();
        }
        List<TacticalStationProjection.ShieldRegionRow> regions =
                new ArrayList<>(TacticalStationProjection.REGION_COUNT);
        for (int index = 0; index < TacticalStationProjection.REGION_COUNT; index++) {
            ShieldRegion region = value(ShieldRegion.values(), buf.readUnsignedByte());
            regions.add(new TacticalStationProjection.ShieldRegionRow(
                    region, buf.readInt(), buf.readBoolean(), buf.readBoolean(),
                    buf.readInt(), buf.readInt(), buf.readInt(),
                    value(PowerFeed.values(), buf.readUnsignedByte()), buf.readUnsignedShort()));
        }
        int colourId = buf.readUnsignedByte();
        ShieldColour colour = ShieldColour.fromWire(colourId).orElseThrow(
                () -> new IllegalArgumentException("unknown shield colour id " + colourId));
        return TacticalStationProjection.of(regions, colour);
    }

    // ----------------------------------------------------------------- science

    private static void writeScience(FriendlyByteBuf buf, ScienceStationProjection science) {
        buf.writeBoolean(science.present());
        if (!science.present()) {
            return;
        }
        buf.writeByte(science.arrays().size());
        for (ScienceStationProjection.SensorArrayRow array : science.arrays()) {
            buf.writeLong(array.array().value());
            buf.writeByte(array.mode().ordinal());
        }
    }

    private static ScienceStationProjection readScience(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return ScienceStationProjection.omitted();
        }
        int count = boundedCount(buf, ScienceStationProjection.MAX_ROWS);
        List<ScienceStationProjection.SensorArrayRow> arrays = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            arrays.add(new ScienceStationProjection.SensorArrayRow(
                    new ComponentKey(buf.readLong()), value(SensorMode.values(), buf.readUnsignedByte())));
        }
        return new ScienceStationProjection(true, arrays);
    }

    // ---------------------------------------------------------- damage control

    private static void writeDamageControl(FriendlyByteBuf buf, DamageControlStationProjection damageControl) {
        buf.writeBoolean(damageControl.present());
        if (!damageControl.present()) {
            return;
        }
        buf.writeByte(damageControl.tasks().size());
        for (DamageControlTaskProjection task : damageControl.tasks()) {
            buf.writeByte(ordinal(DamageControlTaskKind.class, task.kind()));
            writeCell(buf, new BlockCell(task.cellX(), task.cellY(), task.cellZ()));
            buf.writeFloat((float) task.severity());
            buf.writeUtf(task.causeRef(), MAX_CAUSE_KEY_CHARS);
            writeTaskStrings(buf, task.affectedSystems());
            writeTaskStrings(buf, task.prerequisites());
            writeTaskStrings(buf, task.equipment());
            buf.writeUtf(task.accessibility(), MAX_CAUSE_KEY_CHARS);
            buf.writeUtf(task.recommendedAction(), MAX_CAUSE_KEY_CHARS);
        }
        buf.writeVarInt(damageControl.omittedTasks());
        buf.writeByte(damageControl.breaches().size());
        for (DamageControlBreachRow breach : damageControl.breaches()) {
            writeCell(buf, new BlockCell(breach.cellX(), breach.cellY(), breach.cellZ()));
            buf.writeBoolean(breach.venting());
        }
        buf.writeVarInt(damageControl.breachTotal());
        buf.writeByte(damageControl.bulkheads().size());
        for (DamageControlBulkheadRow door : damageControl.bulkheads()) {
            writeCell(buf, new BlockCell(door.cellX(), door.cellY(), door.cellZ()));
            buf.writeBoolean(door.open());
            buf.writeByte(door.outcome().ordinal());
        }
        buf.writeByte(damageControl.unpowered().size());
        for (DamageControlUnpoweredRow row : damageControl.unpowered()) {
            buf.writeUtf(row.type(), DamageControlUnpoweredRow.MAX_TYPE_CHARS);
            writeCell(buf, new BlockCell(row.cellX(), row.cellY(), row.cellZ()));
            buf.writeByte(row.reason().ordinal());
        }
        buf.writeVarInt(damageControl.unpoweredTotal());
    }

    private static DamageControlStationProjection readDamageControl(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return DamageControlStationProjection.omitted();
        }
        int count = boundedCount(buf, DamageControlStationProjection.MAX_TASKS);
        List<DamageControlTaskProjection> tasks = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            String kind = value(DamageControlTaskKind.values(), buf.readUnsignedByte()).name();
            BlockCell cell = readCell(buf);
            tasks.add(new DamageControlTaskProjection(
                    kind,
                    cell.x(),
                    cell.y(),
                    cell.z(),
                    buf.readFloat(),
                    buf.readUtf(MAX_CAUSE_KEY_CHARS),
                    readTaskStrings(buf),
                    readTaskStrings(buf),
                    readTaskStrings(buf),
                    buf.readUtf(MAX_CAUSE_KEY_CHARS),
                    buf.readUtf(MAX_CAUSE_KEY_CHARS)));
        }
        int omittedTasks = nonNegative(buf.readVarInt());
        int breachCount = boundedCount(buf, DamageControlStationProjection.MAX_BREACHES);
        List<DamageControlBreachRow> breaches = new ArrayList<>(breachCount);
        for (int index = 0; index < breachCount; index++) {
            BlockCell cell = readCell(buf);
            breaches.add(new DamageControlBreachRow(cell.x(), cell.y(), cell.z(), buf.readBoolean()));
        }
        int breachTotal = nonNegative(buf.readVarInt());
        int doorCount = boundedCount(buf, DamageControlStationProjection.MAX_BULKHEADS);
        List<DamageControlBulkheadRow> doors = new ArrayList<>(doorCount);
        for (int index = 0; index < doorCount; index++) {
            BlockCell cell = readCell(buf);
            boolean open = buf.readBoolean();
            doors.add(new DamageControlBulkheadRow(cell.x(), cell.y(), cell.z(), open,
                    value(BulkheadOutcome.values(), buf.readUnsignedByte())));
        }
        int unpoweredCount = boundedCount(buf, DamageControlStationProjection.MAX_UNPOWERED);
        List<DamageControlUnpoweredRow> unpowered = new ArrayList<>(unpoweredCount);
        for (int index = 0; index < unpoweredCount; index++) {
            String type = buf.readUtf(DamageControlUnpoweredRow.MAX_TYPE_CHARS);
            BlockCell cell = readCell(buf);
            unpowered.add(new DamageControlUnpoweredRow(type, cell.x(), cell.y(), cell.z(),
                    value(PowerShedReason.values(), buf.readUnsignedByte())));
        }
        int unpoweredTotal = nonNegative(buf.readVarInt());
        return new DamageControlStationProjection(
                true, tasks, omittedTasks, breaches, breachTotal, doors, unpowered, unpoweredTotal);
    }

    private static int nonNegative(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        return value;
    }

    private static void writeTaskStrings(FriendlyByteBuf buf, List<String> values) {
        if (values.size() > 1) {
            throw new IllegalArgumentException("task context list exceeds its wire bound");
        }
        buf.writeByte(values.size());
        for (String value : values) {
            buf.writeUtf(value, MAX_CAUSE_KEY_CHARS);
        }
    }

    private static List<String> readTaskStrings(FriendlyByteBuf buf) {
        int count = boundedCount(buf, 1);
        List<String> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            values.add(buf.readUtf(MAX_CAUSE_KEY_CHARS));
        }
        return List.copyOf(values);
    }

    private static <E extends Enum<E>> int ordinal(Class<E> type, String name) {
        return Enum.valueOf(type, name).ordinal();
    }

    // ------------------------------------------------------------------ shared

    private static void writeOptionalRole(FriendlyByteBuf buf, Optional<StationRole> role) {
        buf.writeBoolean(role.isPresent());
        role.ifPresent(present -> buf.writeUtf(present.id(), MAX_ROLE_ID_CHARS));
    }

    private static Optional<StationRole> readOptionalRole(FriendlyByteBuf buf) {
        return buf.readBoolean()
                ? Optional.of(StationRole.parse(buf.readUtf(MAX_ROLE_ID_CHARS)))
                : Optional.empty();
    }

    private static void writeOptionalName(FriendlyByteBuf buf, Optional<String> name) {
        buf.writeBoolean(name.isPresent());
        name.ifPresent(present -> buf.writeUtf(present, MAX_NAME_CHARS));
    }

    private static Optional<String> readOptionalName(FriendlyByteBuf buf) {
        return buf.readBoolean() ? Optional.of(buf.readUtf(MAX_NAME_CHARS)) : Optional.empty();
    }

    private static void writePoint(FriendlyByteBuf buf, WorldPoint point) {
        buf.writeDouble(point.x());
        buf.writeDouble(point.y());
        buf.writeDouble(point.z());
    }

    private static WorldPoint readPoint(FriendlyByteBuf buf) {
        return new WorldPoint(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    private static void writeWorldVector(FriendlyByteBuf buf, WorldVector vector) {
        buf.writeDouble(vector.x());
        buf.writeDouble(vector.y());
        buf.writeDouble(vector.z());
    }

    private static WorldVector readWorldVector(FriendlyByteBuf buf) {
        return new WorldVector(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    private static void writeModelVector(FriendlyByteBuf buf, ModelVector vector) {
        buf.writeDouble(vector.x());
        buf.writeDouble(vector.y());
        buf.writeDouble(vector.z());
    }

    private static ModelVector readModelVector(FriendlyByteBuf buf) {
        return new ModelVector(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    private static void writeCell(FriendlyByteBuf buf, BlockCell cell) {
        buf.writeInt(cell.x());
        buf.writeInt(cell.y());
        buf.writeInt(cell.z());
    }

    private static BlockCell readCell(FriendlyByteBuf buf) {
        return new BlockCell(buf.readInt(), buf.readInt(), buf.readInt());
    }

    private static <T> T required(Optional<T> value) {
        return value.orElseThrow(
                () -> new IllegalArgumentException("an alert must name its own source target"));
    }

    private static int boundedCount(FriendlyByteBuf buf, int maximum) {
        int count = buf.readUnsignedByte();
        if (count > maximum) {
            throw new IllegalArgumentException("bridge readout row count exceeds contract");
        }
        return count;
    }

    private static <E> E value(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown bridge readout enum ordinal " + ordinal);
        }
        return values[ordinal];
    }

    /**
     * The rendering id the client holds for the ship, plus a readout, or empty to erase one.
     *
     * @param shipId the id the receiving client holds for the ship
     * @param readout the readout, empty when the observer's entitlement was withdrawn
     */
    /**
     * The same readout with Damage Control's detail left out, for a readout that would not encode
     * whole: the ship condition and every other console's detail still reach the seat (ADR-0068).
     *
     * @param payload a payload
     * @return the reduced payload, empty when there is nothing to reduce
     */
    public static Optional<Payload> withoutDamageControl(Payload payload) {
        Objects.requireNonNull(payload, "payload");
        if (payload.readout().isEmpty() || !payload.readout().get().damageControl().present()) {
            return Optional.empty();
        }
        BridgeReadoutProjection full = payload.readout().get();
        return Optional.of(Payload.readout(payload.shipId(), new BridgeReadoutProjection(
                true, full.stateVersion(), full.alerts(), full.helm(), full.engineering(), full.crew(),
                full.omittedCrewCount(), full.control(), full.tactical(), full.science(),
                DamageControlStationProjection.omitted())));
    }

    public record Payload(long shipId, Optional<BridgeReadoutProjection> readout) {

        public Payload {
            Objects.requireNonNull(readout, "readout");
            readout.ifPresent(projection -> {
                if (!projection.available()) {
                    throw new IllegalArgumentException("only available readouts go on the wire");
                }
            });
        }

        public static Payload readout(long shipId, BridgeReadoutProjection projection) {
            return new Payload(shipId, Optional.of(projection));
        }

        public static Payload clear(long shipId) {
            return new Payload(shipId, Optional.empty());
        }
    }
}
