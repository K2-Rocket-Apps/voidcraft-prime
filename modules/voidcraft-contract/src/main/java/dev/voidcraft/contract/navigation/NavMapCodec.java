package dev.voidcraft.contract.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.NavDetails;
import dev.voidcraft.model.navigation.NavFeature;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.SecurityLevel;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.planet.CubeFace;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The bytes of ADR-0169 D7's Helm map: {@code voidcraft:nav_map_request} serverbound and {@code voidcraft:nav_map}
 * clientbound.
 *
 * <p>Both ends run one build and {@link #WIRE_VERSION} is checked, so enums ride as ordinals, each checked against
 * its constants. Every list is bounded before it is allocated, every string is checked against the model's own
 * limits, every record is rebuilt through its constructor, and trailing bytes are refused: what decodes is a value
 * the model would have built. Every failure is an {@link IllegalArgumentException}.
 */
public final class NavMapCodec {

    /** The format this build writes, and the only one it reads: 4 since ADR-0194's drive a lane needs. */
    public static final int WIRE_VERSION = 4;
    /** The largest request a client may send. */
    public static final int MAX_REQUEST_BYTES = 512;
    /**
     * The largest view the server sends one seat: under ADR-0003 D5's 16 KiB hard per-tick ceiling, with room for
     * the frame around it. A view that does not fit is sent {@link NavMapView#withoutLegs()} instead.
     */
    public static final int MAX_VIEW_BYTES = 14_336 + 1 + NavMapView.MAX_CONTACTS * 17 + 1
            + NavMapView.MAX_MARKERS * (16 + 2 + 3 * NavMapView.MAX_MARKER_LABEL) + 1
            + NavMapView.MAX_WARP * (16 + 1 + 4 + 1 + 2 + 2) + NavMapView.MAX_LANES;

    private NavMapCodec() {
    }

    /**
     * @param request a request
     * @return its bytes
     */
    public static byte[] encodeRequest(NavMapRequest request) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(WIRE_VERSION);
            writeOptionalKey(out, request.focus());
            writeOptionalKey(out, request.selection());
            out.writeShort(request.page());
            out.flush();
            return bounded(bytes.toByteArray(), MAX_REQUEST_BYTES, "request");
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param bytes a request's bytes
     * @return the request
     * @throws IllegalArgumentException when they are not one this build wrote
     */
    public static NavMapRequest decodeRequest(byte[] bytes) {
        bounded(bytes, MAX_REQUEST_BYTES, "request");
        return read(bytes, in -> {
            requireVersion(in);
            return new NavMapRequest(readOptionalKey(in), readOptionalKey(in), in.readUnsignedShort());
        });
    }

    /**
     * @param order a route order: confirm a reviewed route, or clear the ship's
     * @return its bytes
     */
    public static byte[] encodeOrder(dev.voidcraft.model.station.CommandPayload.RoutePayload order) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(WIRE_VERSION);
            writeOptionalKey(out, order.destination());
            out.writeByte(order.preference().ordinal());
            out.writeLong(order.catalogRevision());
            out.writeLong(order.routeDigest());
            out.flush();
            return bounded(bytes.toByteArray(), MAX_REQUEST_BYTES, "order");
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param bytes an order's bytes
     * @return the order, as the payload of a {@code nav.set_route} station command
     * @throws IllegalArgumentException when they are not one this build wrote
     */
    public static dev.voidcraft.model.station.CommandPayload.RoutePayload decodeOrder(byte[] bytes) {
        bounded(bytes, MAX_REQUEST_BYTES, "order");
        return read(bytes, in -> {
            requireVersion(in);
            return new dev.voidcraft.model.station.CommandPayload.RoutePayload(readOptionalKey(in),
                    readEnum(in, RoutePreference.class), in.readLong(), in.readLong());
        });
    }

    /**
     * @param view a view
     * @return its bytes
     * @throws IllegalArgumentException when they would exceed {@link #MAX_VIEW_BYTES}
     */
    public static byte[] encodeView(NavMapView view) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(WIRE_VERSION);
            out.writeLong(view.catalogRevision());
            out.writeLong(view.chartsRevision());
            writePlace(out, view.focus());
            out.writeByte(view.frame().ordinal());
            out.writeLong(view.worldScale());
            out.writeByte(view.breadcrumb().size());
            for (NavMapView.Place place : view.breadcrumb()) {
                writePlace(out, place);
            }
            out.writeByte(view.children().size());
            for (NavMapView.MapNode node : view.children()) {
                writePlace(out, node.place());
                writePoint(out, node.at());
                out.writeDouble(node.ringMetres());
                out.writeByte(node.face().map(face -> face.ordinal() + 1).orElse(0));
                out.writeBoolean(node.browsable());
                out.writeByte(Math.min(node.knownFeatures(), 255));
                out.writeByte(Math.min(node.suspectedFeatures(), 255));
                writeOptionalEnum(out, node.security());
                writeOptionalEnum(out, node.category());
                out.writeInt(node.tintRgb());
            }
            out.writeShort(view.page());
            out.writeShort(view.pages());
            out.writeBoolean(view.shipAt().isPresent());
            if (view.shipAt().isPresent()) {
                writePoint(out, view.shipAt().get());
            }
            out.writeBoolean(view.shipPlace().isPresent());
            if (view.shipPlace().isPresent()) {
                writePlace(out, view.shipPlace().get());
            }
            out.writeByte(view.lanes().size());
            for (NavMapView.MapLane lane : view.lanes()) {
                out.writeByte(lane.from());
                out.writeByte(lane.to());
                out.writeByte(lane.level().ordinal());
                out.writeBoolean(lane.blocked());
                writeOptionalEnum(out, lane.requiredDrive());
            }
            out.writeBoolean(view.selection().isPresent());
            if (view.selection().isPresent()) {
                writeSelection(out, view.selection().get());
            }
            out.writeBoolean(view.confirmed().isPresent());
            if (view.confirmed().isPresent()) {
                NavMapView.Confirmed confirmed = view.confirmed().get();
                writePlace(out, confirmed.destination());
                out.writeByte(confirmed.preference().ordinal());
                out.writeByte(confirmed.status().ordinal());
                out.writeByte(confirmed.reason().ordinal());
                writeLegs(out, confirmed.legs());
                out.writeLong(confirmed.seconds());
                out.writeLong(confirmed.digest());
            }
            out.writeByte(view.contacts().size());
            for (NavMapView.MapContact contact : view.contacts()) {
                writePoint(out, contact.at());
                out.writeByte(contact.relation().ordinal());
            }
            out.writeByte(view.markers().size());
            for (NavMapView.MapMarker marker : view.markers()) {
                writePoint(out, marker.at());
                out.writeUTF(marker.label());
            }
            out.writeByte(view.warp().size());
            for (NavMapView.MapWarpTrace trace : view.warp()) {
                writePoint(out, trace.at());
                out.writeByte(trace.kind().ordinal());
                out.writeInt(trace.ageTicks());
                out.writeByte(trace.sensor().ordinal());
                writeOptionalEnum(out, trace.drive());
                out.writeShort(trace.lane());
            }
            out.flush();
            return bounded(bytes.toByteArray(), MAX_VIEW_BYTES, "view");
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param bytes a view's bytes
     * @return the view
     * @throws IllegalArgumentException when they are not one this build wrote
     */
    public static NavMapView decodeView(byte[] bytes) {
        bounded(bytes, MAX_VIEW_BYTES, "view");
        return read(bytes, in -> {
            requireVersion(in);
            long catalogRevision = in.readLong();
            long chartsRevision = in.readLong();
            NavMapView.Place focus = readPlace(in);
            NavMapView.Frame frame = readEnum(in, NavMapView.Frame.class);
            long worldScale = in.readLong();
            int crumbs = count(in.readUnsignedByte(), NavMapView.MAX_BREADCRUMB, "breadcrumb");
            List<NavMapView.Place> breadcrumb = new ArrayList<>(crumbs);
            for (int i = 0; i < crumbs; i++) {
                breadcrumb.add(readPlace(in));
            }
            int childCount = count(in.readUnsignedByte(), NavMapView.MAX_CHILDREN, "children");
            List<NavMapView.MapNode> children = new ArrayList<>(childCount);
            for (int i = 0; i < childCount; i++) {
                NavMapView.Place place = readPlace(in);
                NavMapView.MapPoint at = readPoint(in);
                double ring = in.readDouble();
                int face = in.readUnsignedByte();
                if (face > CubeFace.values().length) {
                    throw new IllegalArgumentException("bad face");
                }
                children.add(new NavMapView.MapNode(place, at, ring,
                        face == 0 ? Optional.empty() : Optional.of(CubeFace.values()[face - 1]), in.readBoolean(),
                        in.readUnsignedByte(), in.readUnsignedByte(), readOptionalEnum(in, SecurityLevel.class),
                        readOptionalEnum(in, dev.voidcraft.model.celestial.SurfaceCategory.class), in.readInt()));
            }
            int page = in.readUnsignedShort();
            int pages = in.readUnsignedShort();
            Optional<NavMapView.MapPoint> shipAt = in.readBoolean() ? Optional.of(readPoint(in)) : Optional.empty();
            Optional<NavMapView.Place> shipPlace = in.readBoolean() ? Optional.of(readPlace(in)) : Optional.empty();
            int laneCount = count(in.readUnsignedByte(), NavMapView.MAX_LANES, "lanes");
            List<NavMapView.MapLane> lanes = new ArrayList<>(laneCount);
            for (int i = 0; i < laneCount; i++) {
                lanes.add(new NavMapView.MapLane(in.readUnsignedByte(), in.readUnsignedByte(),
                        readEnum(in, ChartLevel.class), in.readBoolean(),
                        readOptionalEnum(in, dev.voidcraft.model.warp.Warp.Kind.class)));
            }
            Optional<NavMapView.Selection> selection = in.readBoolean() ? Optional.of(readSelection(in))
                    : Optional.empty();
            Optional<NavMapView.Confirmed> confirmed = Optional.empty();
            if (in.readBoolean()) {
                NavMapView.Place destination = readPlace(in);
                RoutePreference preference = readEnum(in, RoutePreference.class);
                PlanStatus status = readEnum(in, PlanStatus.class);
                StaleReason reason = readEnum(in, StaleReason.class);
                List<NavMapView.Leg> legs = readLegs(in);
                confirmed = Optional.of(new NavMapView.Confirmed(destination, preference, status, reason, legs,
                        in.readLong(), in.readLong()));
            }
            int contactCount = count(in.readUnsignedByte(), NavMapView.MAX_CONTACTS, "contacts");
            List<NavMapView.MapContact> contacts = new ArrayList<>(contactCount);
            for (int i = 0; i < contactCount; i++) {
                contacts.add(new NavMapView.MapContact(readPoint(in),
                        readEnum(in, NavMapView.ContactRelation.class)));
            }
            int markerCount = count(in.readUnsignedByte(), NavMapView.MAX_MARKERS, "markers");
            List<NavMapView.MapMarker> markers = new ArrayList<>(markerCount);
            for (int i = 0; i < markerCount; i++) {
                NavMapView.MapPoint at = readPoint(in);
                String label = in.readUTF();
                if (label.length() > NavMapView.MAX_MARKER_LABEL) {
                    throw new IllegalArgumentException("marker label too long");
                }
                markers.add(new NavMapView.MapMarker(at, label));
            }
            int traceCount = count(in.readUnsignedByte(), NavMapView.MAX_WARP, "warp traces");
            List<NavMapView.MapWarpTrace> warp = new ArrayList<>(traceCount);
            for (int i = 0; i < traceCount; i++) {
                warp.add(new NavMapView.MapWarpTrace(readPoint(in), readEnum(in, NavMapView.WarpTraceKind.class),
                        in.readInt(), readEnum(in, dev.voidcraft.model.component.ComponentGrade.class),
                        readOptionalEnum(in, dev.voidcraft.model.warp.Warp.Kind.class), in.readShort()));
            }
            return new NavMapView(catalogRevision, chartsRevision, focus, frame, worldScale, breadcrumb, children,
                    page, pages, shipAt, shipPlace, lanes, selection, confirmed, contacts, markers, warp);
        });
    }

    private static void writeSelection(DataOutputStream out, NavMapView.Selection selection) throws IOException {
        writePlace(out, selection.place());
        out.writeByte(selection.features().size());
        for (DisclosedFeature feature : selection.features()) {
            out.writeByte(feature.category().ordinal());
            out.writeByte(feature.state().ordinal());
            out.writeUTF(feature.label());
            out.writeByte(feature.severity());
            out.writeBoolean(feature.blocking());
        }
        out.writeByte(selection.securityState().ordinal());
        writeOptionalEnum(out, selection.security());
        out.writeByte(selection.factionState().ordinal());
        out.writeBoolean(selection.faction().isPresent());
        if (selection.faction().isPresent()) {
            out.writeUTF(selection.faction().get());
        }
        out.writeBoolean(selection.routable());
        out.writeByte(selection.options().size());
        for (NavMapView.RouteOption option : selection.options()) {
            out.writeByte(option.preference().ordinal());
            writeOptionalEnum(out, option.fault());
            writeLegs(out, option.legs());
            out.writeLong(option.seconds());
            out.writeBoolean(option.energyJoules().isPresent());
            if (option.energyJoules().isPresent()) {
                out.writeDouble(option.energyJoules().getAsDouble());
            }
            out.writeBoolean(option.warpRequired());
            out.writeLong(option.digest());
        }
    }

    private static NavMapView.Selection readSelection(DataInputStream in) throws IOException {
        NavMapView.Place place = readPlace(in);
        int featureCount = count(in.readUnsignedByte(), NavMapView.MAX_FEATURES, "features");
        List<DisclosedFeature> features = new ArrayList<>(featureCount);
        for (int i = 0; i < featureCount; i++) {
            FeatureCategory category = readEnum(in, FeatureCategory.class);
            KnowledgeState state = readEnum(in, KnowledgeState.class);
            String label = readText(in, NavFeature.MAX_LABEL_CHARS, true);
            features.add(new DisclosedFeature(category, state, label, in.readUnsignedByte(), in.readBoolean()));
        }
        KnowledgeState securityState = readEnum(in, KnowledgeState.class);
        Optional<SecurityLevel> security = readOptionalEnum(in, SecurityLevel.class);
        KnowledgeState factionState = readEnum(in, KnowledgeState.class);
        Optional<String> faction = in.readBoolean() ? Optional.of(readText(in, NavDetails.MAX_FACTION_CHARS, false))
                : Optional.empty();
        boolean routable = in.readBoolean();
        int optionCount = count(in.readUnsignedByte(), RoutePreference.values().length, "options");
        List<NavMapView.RouteOption> options = new ArrayList<>(optionCount);
        for (int i = 0; i < optionCount; i++) {
            RoutePreference preference = readEnum(in, RoutePreference.class);
            Optional<RouteFault> fault = readOptionalEnum(in, RouteFault.class);
            List<NavMapView.Leg> legs = readLegs(in);
            long seconds = in.readLong();
            OptionalDouble energy = in.readBoolean() ? OptionalDouble.of(finite(in.readDouble()))
                    : OptionalDouble.empty();
            options.add(new NavMapView.RouteOption(preference, fault, legs, seconds, energy, in.readBoolean(),
                    in.readLong()));
        }
        return new NavMapView.Selection(place, features, securityState, security, factionState, faction, routable,
                options);
    }

    private static void writeLegs(DataOutputStream out, List<NavMapView.Leg> legs) throws IOException {
        out.writeByte(legs.size());
        for (NavMapView.Leg leg : legs) {
            writePlace(out, leg.to());
            out.writeByte(leg.mode().ordinal());
            out.writeByte(leg.frame().ordinal());
            out.writeDouble(leg.distanceMetres());
            out.writeLong(leg.seconds());
            out.writeBoolean(leg.warpRequired());
            out.writeByte(Math.min(leg.knownFeatures(), 255));
            out.writeByte(Math.min(leg.suspectedFeatures(), 255));
        }
    }

    private static List<NavMapView.Leg> readLegs(DataInputStream in) throws IOException {
        int count = count(in.readUnsignedByte(), NavMapView.MAX_LEGS, "legs");
        List<NavMapView.Leg> legs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            legs.add(new NavMapView.Leg(readPlace(in), readEnum(in, LegMode.class), readEnum(in, DistanceFrame.class),
                    finite(in.readDouble()), in.readLong(), in.readBoolean(), in.readUnsignedByte(),
                    in.readUnsignedByte()));
        }
        return legs;
    }

    private static void writePlace(DataOutputStream out, NavMapView.Place place) throws IOException {
        writeKey(out, place.key());
        out.writeByte(place.tier().ordinal());
        out.writeUTF(place.name());
        out.writeByte(place.level().ordinal());
    }

    private static NavMapView.Place readPlace(DataInputStream in) throws IOException {
        return new NavMapView.Place(readKey(in), readEnum(in, DestinationTier.class),
                readText(in, Destination.MAX_NAME_CHARS, false), readEnum(in, ChartLevel.class));
    }

    private static void writePoint(DataOutputStream out, NavMapView.MapPoint point) throws IOException {
        out.writeDouble(point.x());
        out.writeDouble(point.z());
    }

    private static NavMapView.MapPoint readPoint(DataInputStream in) throws IOException {
        return new NavMapView.MapPoint(finite(in.readDouble()), finite(in.readDouble()));
    }

    private static void writeKey(DataOutputStream out, CelestialKey key) throws IOException {
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("not a replicable key: " + key);
        }
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static CelestialKey readKey(DataInputStream in) throws IOException {
        CelestialKey key = new CelestialKey(readText(in, CelestialKey.MAX_REPLICABLE_PART_CHARS, false),
                readText(in, CelestialKey.MAX_REPLICABLE_PART_CHARS, false));
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("not a replicable key");
        }
        return key;
    }

    private static void writeOptionalKey(DataOutputStream out, Optional<CelestialKey> key) throws IOException {
        out.writeBoolean(key.isPresent());
        if (key.isPresent()) {
            writeKey(out, key.get());
        }
    }

    private static Optional<CelestialKey> readOptionalKey(DataInputStream in) throws IOException {
        return in.readBoolean() ? Optional.of(readKey(in)) : Optional.empty();
    }

    private static String readText(DataInputStream in, int maxChars, boolean mayBeEmpty) throws IOException {
        String text = in.readUTF();
        if (text.length() > maxChars || (!mayBeEmpty && text.isEmpty())) {
            throw new IllegalArgumentException("text out of bounds");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c >= 0x7f) {
                throw new IllegalArgumentException("text is not printable ASCII");
            }
        }
        return text;
    }

    private static <E extends Enum<E>> void writeOptionalEnum(DataOutputStream out, Optional<E> value)
            throws IOException {
        out.writeByte(value.map(constant -> constant.ordinal() + 1).orElse(0));
    }

    private static <E extends Enum<E>> Optional<E> readOptionalEnum(DataInputStream in, Class<E> type)
            throws IOException {
        int code = in.readUnsignedByte();
        E[] constants = type.getEnumConstants();
        if (code > constants.length) {
            throw new IllegalArgumentException("bad " + type.getSimpleName());
        }
        return code == 0 ? Optional.empty() : Optional.of(constants[code - 1]);
    }

    private static <E extends Enum<E>> E readEnum(DataInputStream in, Class<E> type) throws IOException {
        int code = in.readUnsignedByte();
        E[] constants = type.getEnumConstants();
        if (code >= constants.length) {
            throw new IllegalArgumentException("bad " + type.getSimpleName());
        }
        return constants[code];
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("not finite");
        }
        return value;
    }

    private static int count(int value, int max, String what) {
        if (value > max) {
            throw new IllegalArgumentException(what + " over " + max);
        }
        return value;
    }

    private static void requireVersion(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version != WIRE_VERSION) {
            throw new IllegalArgumentException("wire version " + version + " is not " + WIRE_VERSION);
        }
    }

    private static byte[] bounded(byte[] bytes, int max, String what) {
        if (bytes == null || bytes.length > max) {
            throw new IllegalArgumentException(what + " over " + max + " bytes");
        }
        return bytes;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static <T> T read(byte[] bytes, Reader<T> reader) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            T value = reader.read(in);
            if (in.available() > 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return value;
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated: " + truncated.getMessage());
        } catch (RuntimeException bad) {
            if (bad instanceof IllegalArgumentException) {
                throw bad;
            }
            throw new IllegalArgumentException(bad.getMessage(), bad);
        }
    }
}
