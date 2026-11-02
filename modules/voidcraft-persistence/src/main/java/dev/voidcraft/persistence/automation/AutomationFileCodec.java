package dev.voidcraft.persistence.automation;

import dev.voidcraft.contract.automation.AutomationCodec;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.ship.ShipKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * The bytes of one ship's automation file (ADR-0146 D6).
 *
 * <p>Frame: a CRC32 of everything after it, the schema version, the ship's key, then the rule set as
 * {@link AutomationCodec#writeRuleSet} writes it, every enum by name. A file that fails its checksum, ends early,
 * carries trailing bytes or names a constant this build does not know is {@link UnreadableAutomationFileException};
 * a newer schema is too, so a file from a later build is set aside, never overwritten.
 */
public final class AutomationFileCodec {

    /** The schema this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /**
     * A ship's stored automation.
     *
     * @param ship the ship
     * @param set her rules and switches
     */
    public record Stored(ShipKey ship, AutomationRuleSet set) {
        public Stored {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(set, "set");
        }
    }

    /**
     * @param stored a ship's automation
     * @return the file's bytes
     */
    public byte[] encode(Stored stored) {
        Objects.requireNonNull(stored, "stored");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(VERSION);
            out.writeLong(stored.ship().value());
            AutomationCodec.writeRuleSet(out, stored.set());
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
     * @return the ship's automation
     * @throws UnreadableAutomationFileException when the bytes are not a file this build can read
     */
    public Stored decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < 12) {
            throw new UnreadableAutomationFileException("automation data is truncated");
        }
        long expected;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes, 0, 8))) {
            expected = in.readLong();
        } catch (IOException impossible) {
            throw new AssertionError("reading from memory cannot fail", impossible);
        }
        byte[] payload = Arrays.copyOfRange(bytes, 8, bytes.length);
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        if (checksum.getValue() != expected) {
            throw new UnreadableAutomationFileException("automation data fails its checksum");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnreadableAutomationFileException("unsupported automation schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            AutomationRuleSet set = AutomationCodec.readRuleSet(in);
            if (in.available() > 0) {
                throw new UnreadableAutomationFileException("automation data has trailing bytes");
            }
            return new Stored(ship, set);
        } catch (EOFException truncated) {
            throw new UnreadableAutomationFileException("automation data ends early", truncated);
        } catch (IllegalArgumentException malformed) {
            if (malformed instanceof UnreadableAutomationFileException unreadable) {
                throw unreadable;
            }
            throw new UnreadableAutomationFileException("automation data is malformed: " + malformed.getMessage(),
                    malformed);
        } catch (IOException impossible) {
            throw new AssertionError("reading from memory cannot fail", impossible);
        }
    }
}
