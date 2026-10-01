package dev.voidcraft.bootstrap.scenario.cosco;

/**
 * The neck's deck plan: on every deck between the secondary hull's back and the saucer's belly, a
 * connecting corridor four wide runs fore and aft on the centreline past the stair tower's doors, with
 * rooms either side of it out to the neck's skin.
 *
 * <p>Room walls fall on fixed stations along the keel, so rooms stack from deck to deck even though
 * the neck leans forward as it rises.
 */
final class NeckPlan {

    static final int ROOM_PITCH = 11;

    /** What a cell of the neck is. */
    enum Kind {
        CORRIDOR, WALL, DOORWAY, ROOM
    }

    private final CoscoShape.Neck neck;
    private final int wallPhase;

    NeckPlan(CoscoShape shape) {
        this.neck = shape.neck();
        this.wallPhase = Math.floorMod((int) Math.round(neck.topZ()), ROOM_PITCH);
    }

    CoscoShape.Neck neck() {
        return neck;
    }

    /** @return the room index along the keel a station belongs to */
    int roomIndex(int z) {
        return Math.floorDiv(z - wallPhase, ROOM_PITCH);
    }

    boolean isRoomWall(int z) {
        return Math.floorMod(z - wallPhase, ROOM_PITCH) == 0;
    }

    Kind locate(int x, int y, int z) {
        int px = SecondaryPlan.portX(x);
        int level = CoscoSpec.levelOf(y);
        if (px <= 1) {
            return Kind.CORRIDOR;
        }
        if (isRoomWall(z)) {
            return Kind.WALL;
        }
        if (px == 2) {
            int offset = Math.floorMod(z - wallPhase, ROOM_PITCH);
            boolean doorRow = (offset == ROOM_PITCH / 2 || offset == ROOM_PITCH / 2 + 1) && level >= 1 && level <= 3;
            return doorRow ? Kind.DOORWAY : Kind.WALL;
        }
        return Kind.ROOM;
    }
}
