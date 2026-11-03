package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The three personal-weapon channels' payloads (ADR-0149), strictly decoded with fixed sizes.
 *
 * <p>The client sends only intent: which key, and where it is looking. It never sends energy, a setting's numbers, a
 * target or a hit. The server sends committed outcomes.
 */
public final class PersonalWeaponPackets {

    /** Bytes of an action payload. */
    public static final int ACTION_BYTES = 11;

    /** Client to server: fire, cut, select a setting, swap a cell. */
    public static final ResourceLocation ACTION_CHANNEL = PersonalCombatIds.id("personal_weapon_action");

    /** Server to clients: a resolved handheld shot. */
    public static final ResourceLocation SHOT_CHANNEL = PersonalCombatIds.id("personal_weapon_shot");

    /** Server to the holder: the weapon's state and the last refusal. */
    public static final ResourceLocation STATUS_CHANNEL = PersonalCombatIds.id("personal_weapon_status");

    /** Bytes of a shot payload. */
    public static final int SHOT_BYTES = 4 + 1 + 1 + 1 + 1 + 48;

    /** Bytes of a status payload. */
    public static final int STATUS_BYTES = 3;

    private PersonalWeaponPackets() {
    }

    /** What the holder asked for. */
    public enum Kind {
        /** Pull the trigger once. */
        FIRE,
        /** The trigger is held on a cutting beam: keep it going. */
        CUT_HOLD,
        /** The trigger was released. */
        CUT_RELEASE,
        /** Select a setting. */
        SET_SETTING,
        /** Replace the cell with the fullest one carried. */
        SWAP_CELL,
        /** Step to the next or previous setting. */
        CYCLE_SETTING
    }

    /**
     * @param kind the request
     * @param setting the setting's wire code, for {@link Kind#SET_SETTING}
     * @param step +1 or -1, for {@link Kind#CYCLE_SETTING}
     * @param yaw the holder's view yaw, degrees
     * @param pitch the holder's view pitch, degrees
     */
    public record Action(Kind kind, int setting, int step, float yaw, float pitch) {
    }

    /**
     * @param shooterEntityId the shooter's entity id
     * @param family the weapon family
     * @param setting the setting fired
     * @param end what stopped it
     * @param bodies how many bodies took a share, capped at 255
     * @param fromX eye x
     * @param fromY eye y
     * @param fromZ eye z
     * @param toX end x
     * @param toY end y
     * @param toZ end z
     */
    public record Shot(int shooterEntityId, PersonalWeaponFamily family, PersonalFireSetting setting,
            PersonalShotOutcome.End end, int bodies, double fromX, double fromY, double fromZ, double toX,
            double toY, double toZ) {
    }

    /** What the server tells the holder. */
    public enum StatusKind {
        /** A shot was refused; detail is a {@link dev.voidcraft.model.personal.PersonalEnergyMath.Refusal} ordinal. */
        REFUSED,
        /** A shot resolved; detail is a {@link PersonalShotOutcome.End} wire code. */
        RESOLVED,
        /** The cell was replaced. */
        CELL_SWAPPED,
        /** There was no better cell to put in. */
        NO_BETTER_CELL,
        /** The holder is stunned and can do nothing. */
        STUNNED,
        /** The setting changed; detail is its wire code. */
        SETTING
    }

    /**
     * @param kind what happened
     * @param detail its detail
     */
    public record Status(StatusKind kind, int detail) {
    }

    /** Encodes an action. */
    public static void write(FriendlyByteBuf buf, Action action) {
        buf.writeByte(action.kind().ordinal());
        buf.writeByte(action.setting());
        buf.writeByte(action.step());
        buf.writeFloat(action.yaw());
        buf.writeFloat(action.pitch());
    }

    /**
     * Decodes an action, refusing anything malformed.
     *
     * @param buf the buffer
     * @return the action, empty when malformed
     */
    public static Optional<Action> readAction(FriendlyByteBuf buf) {
        if (buf.readableBytes() != ACTION_BYTES) {
            return Optional.empty();
        }
        int kind = buf.readUnsignedByte();
        int setting = buf.readUnsignedByte();
        int step = buf.readByte();
        float yaw = buf.readFloat();
        float pitch = buf.readFloat();
        if (kind >= Kind.values().length || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || Math.abs(pitch) > 90.5f || Math.abs(step) > 1) {
            return Optional.empty();
        }
        return Optional.of(new Action(Kind.values()[kind], setting, step, yaw, pitch));
    }

    /** Encodes a shot. */
    public static void write(FriendlyByteBuf buf, Shot shot) {
        buf.writeInt(shot.shooterEntityId());
        buf.writeByte(shot.family().wireCode());
        buf.writeByte(shot.setting().wireCode());
        buf.writeByte(shot.end().wireCode());
        buf.writeByte(Math.min(255, Math.max(0, shot.bodies())));
        buf.writeDouble(shot.fromX());
        buf.writeDouble(shot.fromY());
        buf.writeDouble(shot.fromZ());
        buf.writeDouble(shot.toX());
        buf.writeDouble(shot.toY());
        buf.writeDouble(shot.toZ());
    }

    /**
     * Decodes a shot, refusing anything malformed.
     *
     * @param buf the buffer
     * @return the shot, empty when malformed
     */
    public static Optional<Shot> readShot(FriendlyByteBuf buf) {
        if (buf.readableBytes() != SHOT_BYTES) {
            return Optional.empty();
        }
        int shooter = buf.readInt();
        PersonalWeaponFamily family = PersonalWeaponFamily.fromWireCode(buf.readUnsignedByte());
        PersonalFireSetting setting = PersonalFireSetting.fromWireCode(buf.readUnsignedByte());
        PersonalShotOutcome.End end = PersonalShotOutcome.End.fromWireCode(buf.readUnsignedByte());
        int bodies = buf.readUnsignedByte();
        double[] values = new double[6];
        for (int i = 0; i < values.length; i++) {
            values[i] = buf.readDouble();
            if (!Double.isFinite(values[i])) {
                return Optional.empty();
            }
        }
        return Optional.of(new Shot(shooter, family, setting, end, bodies, values[0], values[1], values[2],
                values[3], values[4], values[5]));
    }

    /** Encodes a status. */
    public static void write(FriendlyByteBuf buf, Status status) {
        buf.writeByte(status.kind().ordinal());
        buf.writeShort(status.detail());
    }

    /**
     * Decodes a status.
     *
     * @param buf the buffer
     * @return the status, empty when malformed
     */
    public static Optional<Status> readStatus(FriendlyByteBuf buf) {
        if (buf.readableBytes() != STATUS_BYTES) {
            return Optional.empty();
        }
        int kind = buf.readUnsignedByte();
        int detail = buf.readUnsignedShort();
        if (kind >= StatusKind.values().length) {
            return Optional.empty();
        }
        return Optional.of(new Status(StatusKind.values()[kind], detail));
    }
}
