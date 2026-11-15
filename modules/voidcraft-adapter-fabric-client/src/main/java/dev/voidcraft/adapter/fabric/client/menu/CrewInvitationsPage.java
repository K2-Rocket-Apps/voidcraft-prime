package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientState;
import dev.voidcraft.adapter.fabric.client.ownership.CrewInviteTexts;
import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import java.util.List;
import net.minecraft.network.chat.Component;

/**
 * The pause menu's crew invitations and ownership offers. Accept and decline send the invitation id, or the
 * transfer verbs, and nothing else that names a ship.
 */
final class CrewInvitationsPage implements MenuPage {

    private final VoidcraftMenuScreen screen;
    private int seen = -1;
    private int ticks;

    CrewInvitationsPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void tick() {
        if (!screen.inWorld()) {
            return;
        }
        if (ticks++ % 40 == 0) {
            CrewClientNetworking.query(CrewChannels.INBOX);
        }
        int generation = CrewClientState.generation();
        if (generation != seen) {
            seen = generation;
            screen.rebuild();
        }
    }

    @Override
    public void build(MenuForm form) {
        form.heading(Component.translatable("screen.voidcraft.menu.crew.title"),
                Component.translatable("screen.voidcraft.menu.crew.subtitle"));
        if (!screen.inWorld()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.crew.offline"), MenuForm.NOTE);
            return;
        }
        String reply = CrewClientState.reply();
        if (!reply.isEmpty()) {
            form.paragraph(Component.literal(reply), MenuForm.NOTE);
        }
        List<CrewClientState.TransferOffer> offers = CrewClientState.transfers();
        for (CrewClientState.TransferOffer offer : offers) {
            String ship = offer.ship();
            form.card(Component.translatable("screen.voidcraft.menu.crew.transfer.title", ship), () -> {
                form.paragraph(Component.translatable("screen.voidcraft.menu.crew.transfer.row", offer.from()),
                        MenuForm.TEXT);
                form.keys(null,
                        box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.crew.transfer.accept"),
                                button -> transferAccept(ship)),
                        box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.crew.transfer.decline"),
                                button -> transferDecline(ship)));
            });
        }
        List<CrewClientState.Invite> rows = CrewClientState.inbox();
        if (rows.isEmpty() && offers.isEmpty()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.crew.empty"), MenuForm.NOTE);
        }
        long now = System.currentTimeMillis();
        for (CrewClientState.Invite invite : rows) {
            long id = invite.id();
            boolean open = invite.expiresAtMillis() > now;
            form.card(Component.literal(invite.ship()), () -> {
                form.paragraph(Component.translatable("screen.voidcraft.menu.crew.row", invite.role(),
                        invite.inviter()), MenuForm.TEXT);
                form.paragraph(Component.literal(CrewInviteTexts.expiry(invite.expiresAtMillis(), now)),
                        MenuForm.NOTE);
                if (open) {
                    form.keys(null,
                            box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.crew.accept"),
                                    button -> accept(id)),
                            box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.crew.decline"),
                                    button -> decline(id)));
                }
            });
        }
        form.keys(null, box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.crew.leave"),
                button -> leave()));
    }

    /**
     * Accepts the first invitation showing. The inbox's Accept key uses {@link #accept(long)}.
     */
    void acceptFirst() {
        List<CrewClientState.Invite> rows = CrewClientState.inbox();
        if (!rows.isEmpty()) {
            accept(rows.get(0).id());
        }
    }

    private void accept(long id) {
        CrewClientNetworking.act(CrewChannels.ACCEPT, "", "", id);
    }

    private void decline(long id) {
        CrewClientNetworking.act(CrewChannels.DECLINE, "", "", id);
    }

    void transferAccept(String ship) {
        CrewClientNetworking.act(CrewChannels.TRANSFER_ACCEPT, ship == null ? "" : ship, "", 0L);
    }

    void transferDecline(String ship) {
        CrewClientNetworking.act(CrewChannels.TRANSFER_DECLINE, ship == null ? "" : ship, "", 0L);
    }

    /** The Leave key. The book refuses the owner. */
    void leave() {
        CrewClientNetworking.act(CrewChannels.LEAVE, "", "", 0L);
    }
}
