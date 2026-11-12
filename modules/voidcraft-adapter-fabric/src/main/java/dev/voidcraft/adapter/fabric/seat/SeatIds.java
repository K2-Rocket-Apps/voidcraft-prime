package dev.voidcraft.adapter.fabric.seat;

import net.minecraft.resources.ResourceLocation;

/** Registry ids and channels of the physical chairs (ADR-0129, ADR-0130). */
public final class SeatIds {

    /** A single-seat ship's Conn chair (ADR-0130): every domain, from one seat. */
    public static final ResourceLocation CONN_SEAT = new ResourceLocation("voidcraft", "conn_seat");

    /** A crewed bridge's Captain's chair (ADR-0129): the Captain's station, sat in. */
    public static final ResourceLocation COMMAND_CHAIR = new ResourceLocation("voidcraft", "command_chair");

    /** The Conn seat's backrest. */
    public static final ResourceLocation CONN_SEAT_BACK = new ResourceLocation("voidcraft", "conn_seat_back");

    /** The Captain's chair's backrest. */
    public static final ResourceLocation COMMAND_CHAIR_BACK = new ResourceLocation("voidcraft", "command_chair_back");

    /** The invisible entity a seated player rides, placed at the chair in the ship's own shipyard frame. */
    public static final ResourceLocation SEAT_ENTITY = new ResourceLocation("voidcraft", "seat");

    /** Serverbound: a seated player's requests (ADR-0130 D4). */
    public static final ResourceLocation SEAT_COMMAND = new ResourceLocation("voidcraft", "seat_command");

    /** Clientbound: the occupant's own console status words (ADR-0130 D5). */
    public static final ResourceLocation SEAT_STATUS = new ResourceLocation("voidcraft", "seat_status");

    /** Clientbound: a chair's public state, for everyone near it (ADR-0131 D6). */
    public static final ResourceLocation SEAT_STATE = new ResourceLocation("voidcraft", "seat_state");

    private SeatIds() {
    }
}
