package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.Optional;

/** The appearance byte used by section snapshots, saved hulls and edits in flight. */
public record CellLook(byte value) {

    public enum Stage {
        WHOLE, SCUFFED, BUCKLED, TORN, GONE
    }

    public CellLook {
        if (!valid(value)) {
            throw new IllegalArgumentException("unknown cell appearance " + Byte.toUnsignedInt(value));
        }
    }

    static boolean valid(byte value) {
        return Byte.toUnsignedInt(value) <= 21 || value == (byte) 255;
    }

    /** Without a depressed face, including damage from heat or weapons. */
    public static CellLook plain(Stage stage) {
        return switch (stage) {
            case WHOLE -> new CellLook((byte) 0);
            case GONE -> new CellLook((byte) 255);
            default -> new CellLook((byte) (18 + damage(stage)));
        };
    }

    /** Face numbers are part of the file and wire format and independent of enum order. */
    public static CellLook pushed(BlockFacing face, Stage stage) {
        int index = switch (Objects.requireNonNull(face)) {
            case DOWN -> 0;
            case UP -> 1;
            case NORTH -> 2;
            case SOUTH -> 3;
            case WEST -> 4;
            case EAST -> 5;
        };
        return new CellLook((byte) (3 * index + damage(stage)));
    }

    private static int damage(Stage stage) {
        return switch (stage) {
            case SCUFFED -> 1;
            case BUCKLED -> 2;
            case TORN -> 3;
            case WHOLE, GONE -> throw new IllegalArgumentException("only damaged cells have a depressed face");
        };
    }

    public Stage stage() {
        if (value == 0) {
            return Stage.WHOLE;
        }
        if (value == (byte) 255) {
            return Stage.GONE;
        }
        return switch (value % 3) {
            case 1 -> Stage.SCUFFED;
            case 2 -> Stage.BUCKLED;
            default -> Stage.TORN;
        };
    }

    public Optional<BlockFacing> face() {
        if (value < 1 || value > 18) {
            return Optional.empty();
        }
        return Optional.of(switch ((value - 1) / 3) {
            case 0 -> BlockFacing.DOWN;
            case 1 -> BlockFacing.UP;
            case 2 -> BlockFacing.NORTH;
            case 3 -> BlockFacing.SOUTH;
            case 4 -> BlockFacing.WEST;
            default -> BlockFacing.EAST;
        });
    }
}
