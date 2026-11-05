package dev.voidcraft.model.transporter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;

/**
 * What one observer's client draws over a Transporter Operations console (ADR-0152 Amendment 6, plan section 6.7), on
 * {@code voidcraft:transporter_projection}. The server builds it per observer: the operator and their crew are sent the
 * chosen ship and the operator's camera; anyone else is sent only the console's own ship, in Technical mode, with no
 * stage. The client draws what it is sent and nothing else.
 *
 * @param consoleShip the console's ship, by its client-facing id
 * @param x the console's cell, in that ship's blocks
 * @param y the console's cell
 * @param z the console's cell
 * @param drawnShip the ship to draw, by its client-facing id
 * @param target whether it is the chosen target rather than the console's own ship
 * @param camera the camera to mirror
 * @param stage the operation's stage, empty when idle or not disclosed
 */
public record TransporterProjectionView(long consoleShip, int x, int y, int z, long drawnShip, boolean target,
        TransporterCameraReport camera, Optional<TransportStage> stage) {

    /** The wire version. */
    public static final int VERSION = 1;
    /** The most bytes a view may take. */
    public static final int MAX_BYTES = 96;

    public TransporterProjectionView {
        Objects.requireNonNull(camera, "camera");
        Objects.requireNonNull(stage, "stage");
    }

    /**
     * @param ownShip the console's own ship's client-facing id
     * @return what someone not entitled to the operator's picture is shown: the console's own ship, schematic, still
     */
    public TransporterProjectionView outsider(long ownShip) {
        return new TransporterProjectionView(consoleShip, x, y, z, ownShip, false,
                new TransporterCameraReport(TransporterHoloMode.TECHNICAL, TransporterCameraReport.DEFAULT.yaw(),
                        TransporterCameraReport.DEFAULT.pitch(), 1.0f, -1), Optional.empty());
    }

    /** @return the view's bytes */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeLong(consoleShip);
            out.writeInt(x);
            out.writeInt(y);
            out.writeInt(z);
            out.writeLong(drawnShip);
            out.writeBoolean(target);
            byte[] report = camera.encode();
            out.writeByte(report.length);
            out.write(report);
            out.writeByte(stage.map(Enum::ordinal).orElse(-1));
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a view's bytes, from the server
     * @return the view
     * @throws IllegalArgumentException when the bytes are not a view this version reads
     */
    public static TransporterProjectionView decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a projection view is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unknown projection view version " + version);
            }
            long consoleShip = in.readLong();
            int x = in.readInt();
            int y = in.readInt();
            int z = in.readInt();
            long drawnShip = in.readLong();
            boolean target = in.readBoolean();
            int length = in.readByte();
            if (length < 0 || length > TransporterCameraReport.MAX_BYTES) {
                throw new IllegalArgumentException("camera length out of range: " + length);
            }
            byte[] report = in.readNBytes(length);
            if (report.length != length) {
                throw new IllegalArgumentException("truncated projection view");
            }
            int stageOrdinal = in.readByte();
            TransportStage[] stages = TransportStage.values();
            if (stageOrdinal < -1 || stageOrdinal >= stages.length) {
                throw new IllegalArgumentException("stage out of range: " + stageOrdinal);
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a projection view");
            }
            return new TransporterProjectionView(consoleShip, x, y, z, drawnShip, target,
                    TransporterCameraReport.decode(report),
                    stageOrdinal < 0 ? Optional.empty() : Optional.of(stages[stageOrdinal]));
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated projection view", truncated);
        }
    }
}
