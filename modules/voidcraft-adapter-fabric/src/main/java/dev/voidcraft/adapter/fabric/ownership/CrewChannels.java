package dev.voidcraft.adapter.fabric.ownership;

import net.minecraft.resources.ResourceLocation;

/**
 * The crew page's channels. The client asks and presses; the server answers with the book it already has. None of
 * these packets names a ship.
 */
public final class CrewChannels {

    public static final ResourceLocation NOTICE = new ResourceLocation("voidcraft", "crew_notice");
    public static final ResourceLocation QUERY = new ResourceLocation("voidcraft", "crew_query");
    public static final ResourceLocation ACTION = new ResourceLocation("voidcraft", "crew_action");
    public static final ResourceLocation SNAPSHOT = new ResourceLocation("voidcraft", "crew_snapshot");

    public static final int INBOX = 1;
    public static final int DESK = 2;
    public static final int REPLY = 3;

    public static final int INVITE = 1;
    public static final int CANCEL = 2;
    public static final int REMOVE = 3;
    public static final int ROLE = 4;
    public static final int LEAVE = 5;
    public static final int TRANSFER = 6;
    public static final int TRANSFER_ACCEPT = 7;
    public static final int TRANSFER_DECLINE = 8;
    public static final int ACCEPT = 9;
    public static final int DECLINE = 10;
    public static final int POLICY = 11;

    /** How many invitations one snapshot carries. */
    public static final int MAX_INVITES = 32;
    /** The longest a roster or a reply may be. */
    public static final int MAX_TEXT = 2_000;
    public static final int MAX_NAME = 32;
    public static final int MAX_ROLE = 16;

    private CrewChannels() {
    }
}
