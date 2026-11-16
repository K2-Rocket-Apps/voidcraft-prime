package dev.voidcraft.domain.launcher;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.projectile.MunitionKind;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Optional;

/**
 * Codec for {@link MagazineExtension}: schema 1 is a fixed-width big-endian long (the fed-launcher
 * key, or {@code 0} when unassociated — {@link ComponentKey} itself refuses zero, so it is safe as
 * an "empty" sentinel here) followed by ints.
 *
 * <p>Unlike {@code WeaponExtensionCodec}, which serves two mount types (beam and spinal) and so
 * takes the type id as a constructor argument to validate against, this codec serves exactly one
 * type — there is only ever one valid {@link ComponentTypeId} for it to be constructed with, so a
 * constructor parameter would have nothing to validate against. It takes no arguments and hardcodes
 * {@link LauncherTypes#MAGAZINE} instead.
 */
public final class MagazineExtensionCodec implements ComponentExtensionCodec {

    private static final int LENGTH = Long.BYTES + Integer.BYTES * 3;

    @Override
    public ComponentTypeId typeId() {
        return LauncherTypes.MAGAZINE;
    }

    @Override
    public int schemaVersion() {
        return MagazineExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof MagazineExtension magazine)) {
            throw new IllegalArgumentException("not a magazine extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putLong(magazine.feedsLauncher().map(ComponentKey::value).orElse(0L));
        buffer.putInt(kindCode(magazine.loadedKind()));
        buffer.putInt(magazine.state().roundsLoaded());
        buffer.putInt(magazine.state().reloadTicksRemaining());
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != MagazineExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported magazine extension schema " + schemaVersion
                            + "; this codec reads version " + MagazineExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException(
                    "magazine extension payload must be " + LENGTH + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        long feedsLauncherRaw = buffer.getLong();
        Optional<ComponentKey> feedsLauncher =
                feedsLauncherRaw == 0L ? Optional.empty() : Optional.of(new ComponentKey(feedsLauncherRaw));
        MunitionKind kind = kindFor(buffer.getInt());
        int rounds = buffer.getInt();
        int reloadTicks = buffer.getInt();
        return new MagazineExtension(
                LauncherTypes.MAGAZINE, feedsLauncher, kind, new MagazineState(rounds, reloadTicks, kind));
    }

    private static int kindCode(MunitionKind kind) {
        return switch (kind) {
            case TORPEDO -> 0;
            case MISSILE -> 1;
            case NULLSTAR -> throw new IllegalArgumentException(
                    "a Nullstar is fired by a weapon mount and never encoded here");
            case FLAK -> throw new IllegalArgumentException(
                    "a flak shell is fired by a weapon mount and never encoded here");
        };
    }

    private static MunitionKind kindFor(int code) {
        return switch (code) {
            case 0 -> MunitionKind.TORPEDO;
            case 1 -> MunitionKind.MISSILE;
            default -> throw new IllegalArgumentException("unknown munition kind code " + code);
        };
    }
}
