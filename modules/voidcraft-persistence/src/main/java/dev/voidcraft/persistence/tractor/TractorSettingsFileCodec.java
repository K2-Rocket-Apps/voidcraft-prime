package dev.voidcraft.persistence.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * The bytes of one ship's tractor settings file (tractor v2, plan section 1.4).
 *
 * <p>Frame: a CRC32 of everything after it, the schema version, the ship's key, her level by name, each switched
 * emitter (its cell, then stay armed, the auto re-latch override as -1/0/1, and off), then each listed catch (the
 * ship's key and the mode by name). A file that fails its checksum, ends early, carries trailing bytes, names a
 * constant this build does not know, or is of a newer schema is {@link UnreadableTractorSettingsException}, so it is
 * set aside, never overwritten.
 */
public final class TractorSettingsFileCodec {

    /** The schema this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /**
     * A ship's stored settings.
     *
     * @param ship the ship
     * @param settings her settings
     */
    public record Stored(ShipKey ship, TractorShipSettings settings) {
        public Stored {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(settings, "settings");
        }
    }

    /**
     * @param ship the ship
     * @param settings her settings
     * @return the file's bytes
     */
    public byte[] encode(ShipKey ship, TractorShipSettings settings) {
        return frame(ship, settings, VERSION, settings.level().name());
    }

    /** A file of another schema, for the tests that a newer one is refused. */
    byte[] encodeVersion(ShipKey ship, TractorShipSettings settings, int version) {
        return frame(ship, settings, version, settings.level().name());
    }

    /** A file naming a level this build does not know. */
    byte[] encodeLevelName(ShipKey ship, TractorShipSettings settings, String level) {
        return frame(ship, settings, VERSION, level);
    }

    private static byte[] frame(ShipKey ship, TractorShipSettings settings, int version, String level) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(settings, "settings");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(version);
            out.writeLong(ship.value());
            out.writeUTF(level);
            out.writeInt(settings.switches().size());
            for (Map.Entry<BlockCell, TractorShipSettings.EmitterSwitches> entry : settings.switches().entrySet()) {
                out.writeInt(entry.getKey().x());
                out.writeInt(entry.getKey().y());
                out.writeInt(entry.getKey().z());
                TractorShipSettings.EmitterSwitches set = entry.getValue();
                out.writeBoolean(set.stayArmed());
                out.writeByte(set.autoReLatch().map(on -> on ? 1 : 0).orElse(-1));
                out.writeBoolean(set.off());
            }
            out.writeInt(settings.catches().size());
            for (Map.Entry<ShipKey, TractorMode> entry : settings.catches().entrySet()) {
                out.writeLong(entry.getKey().value());
                out.writeUTF(entry.getValue().name());
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        byte[] payload = body.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream(payload.length + 8);
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(payload);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }

    /**
     * @param bytes a file's bytes
     * @return the ship's settings
     * @throws UnreadableTractorSettingsException when the bytes are not a file this build can read
     */
    public Stored decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < 12) {
            throw new UnreadableTractorSettingsException("tractor settings are truncated");
        }
        long expected = 0L;
        for (int index = 0; index < 8; index++) {
            expected = (expected << 8) | (bytes[index] & 0xFFL);
        }
        byte[] payload = Arrays.copyOfRange(bytes, 8, bytes.length);
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        if (checksum.getValue() != expected) {
            throw new UnreadableTractorSettingsException("tractor settings fail their checksum");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnreadableTractorSettingsException("unsupported tractor settings schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            TractorAutoLevel level = TractorAutoLevel.valueOf(in.readUTF());
            int switched = in.readInt();
            if (switched < 0 || switched > TractorShipSettings.MAXIMUM_SWITCHED) {
                throw new UnreadableTractorSettingsException("tractor settings list " + switched + " emitters");
            }
            Map<BlockCell, TractorShipSettings.EmitterSwitches> switches = new LinkedHashMap<>();
            for (int index = 0; index < switched; index++) {
                BlockCell cell = new BlockCell(in.readInt(), in.readInt(), in.readInt());
                boolean stayArmed = in.readBoolean();
                byte reLatch = in.readByte();
                if (reLatch < -1 || reLatch > 1) {
                    throw new UnreadableTractorSettingsException("tractor settings carry re-latch " + reLatch);
                }
                Optional<Boolean> override = reLatch < 0 ? Optional.empty() : Optional.of(reLatch == 1);
                if (switches.put(cell, new TractorShipSettings.EmitterSwitches(stayArmed, override,
                        in.readBoolean())) != null) {
                    throw new UnreadableTractorSettingsException("tractor settings name a cell twice");
                }
            }
            int listed = in.readInt();
            if (listed < 0 || listed > TractorShipSettings.MAXIMUM_CATCHES) {
                throw new UnreadableTractorSettingsException("tractor settings list " + listed + " catches");
            }
            Map<ShipKey, TractorMode> catches = new LinkedHashMap<>();
            for (int index = 0; index < listed; index++) {
                if (catches.put(new ShipKey(in.readLong()), TractorMode.valueOf(in.readUTF())) != null) {
                    throw new UnreadableTractorSettingsException("tractor settings list a ship twice");
                }
            }
            if (in.available() > 0) {
                throw new UnreadableTractorSettingsException("tractor settings have trailing bytes");
            }
            return new Stored(ship, new TractorShipSettings(level, switches, catches));
        } catch (EOFException truncated) {
            throw new UnreadableTractorSettingsException("tractor settings end early", truncated);
        } catch (UnreadableTractorSettingsException unreadable) {
            throw unreadable;
        } catch (IllegalArgumentException malformed) {
            throw new UnreadableTractorSettingsException("tractor settings are malformed: " + malformed.getMessage(),
                    malformed);
        } catch (IOException impossible) {
            throw new AssertionError("reading from memory cannot fail", impossible);
        }
    }
}
