package dev.voidcraft.adapter.fabric.economy;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.economy.EconomyDesk;
import dev.voidcraft.model.economy.Credits;
import dev.voidcraft.model.economy.ItemBlob;
import dev.voidcraft.model.economy.PriceTable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Survival economy's commands (ADR-0196): {@code /sell}, {@code /worth}, {@code /bal}, {@code /ah} and the
 * operator's {@code /vceconomy}. Every price and every check is the server's; the client sends only the command and
 * its clicks. Trades are open to players in Survival only.
 */
public final class EconomyCommands {

    /** The operator level {@code /vceconomy} needs. */
    public static final int OPERATOR_LEVEL = 3;

    private static final int PAGE = 45;
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/economy");

    private final Supplier<Optional<EconomyDesk>> desks;
    private final Runnable rederive;
    private final Runnable pricesChanged;

    /**
     * @param desks the world's desk, empty while none is open
     * @param rederive reprices from the loaded recipes
     * @param pricesChanged called after a reprice, to tell clients
     */
    public EconomyCommands(Supplier<Optional<EconomyDesk>> desks, Runnable rederive, Runnable pricesChanged) {
        this.desks = desks;
        this.rederive = rederive;
        this.pricesChanged = pricesChanged;
    }

    /** Registers every command. */
    public void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        dispatcher.register(Commands.literal("sell")
                .executes(c -> openSell(c.getSource().getPlayerOrException()))
                .then(Commands.literal("hand").executes(c -> sellHand(c.getSource().getPlayerOrException())))
                .then(Commands.literal("all").executes(c -> sellAll(c.getSource().getPlayerOrException()))));
        dispatcher.register(Commands.literal("worth")
                .executes(c -> worth(c.getSource(), c.getSource().getPlayerOrException().getMainHandItem()))
                .then(Commands.argument("item", ItemArgument.item(context)).executes(c -> worth(c.getSource(),
                        ItemArgument.getItem(c, "item").createItemStack(1, false)))));
        for (String name : List.of("bal", "balance")) {
            dispatcher.register(Commands.literal(name)
                    .executes(c -> balance(c.getSource(), c.getSource().getPlayerOrException()))
                    .then(Commands.argument("player", EntityArgument.player()).executes(c -> balance(c.getSource(),
                            EntityArgument.getPlayer(c, "player")))));
        }
        dispatcher.register(Commands.literal("ah")
                .executes(c -> browse(c.getSource().getPlayerOrException(), 0))
                .then(Commands.literal("sell").then(Commands.argument("price", StringArgumentType.word())
                        .executes(c -> listHand(c.getSource().getPlayerOrException(),
                                StringArgumentType.getString(c, "price")))))
                .then(Commands.literal("mine").executes(c -> mine(c.getSource().getPlayerOrException()))));
        dispatcher.register(Commands.literal("vceconomy")
                .requires(source -> source.hasPermission(OPERATOR_LEVEL))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(Commands.literal("ships").executes(c -> ships(c.getSource())))
                .then(Commands.literal("price").then(Commands.argument("item", ItemArgument.item(context))
                        .executes(c -> worth(c.getSource(), ItemArgument.getItem(c, "item")
                                .createItemStack(1, false)))))
                .then(Commands.literal("balance").then(Commands.argument("player", EntityArgument.player())
                        .executes(c -> balance(c.getSource(), EntityArgument.getPlayer(c, "player")))))
                .then(Commands.literal("give").then(adjust(1)))
                .then(Commands.literal("take").then(adjust(-1)))
                .then(Commands.literal("rederive").executes(c -> {
                    rederive.run();
                    pricesChanged.run();
                    return status(c.getSource());
                })));
    }

    private com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack,
            net.minecraft.commands.arguments.selector.EntitySelector> adjust(int sign) {
        return Commands.argument("player", EntityArgument.player()).then(Commands.argument("amount",
                StringArgumentType.word()).executes(c -> adjust(c, sign)));
    }

    // ------------------------------------------------------------------ selling

    private int openSell(ServerPlayer player) {
        if (refuseOutsideSurvival(player).isPresent()) {
            return 0;
        }
        EconomyMenus.openSell(player, Component.literal("Sell to the server"), this::sellContainer);
        return 1;
    }

    /** The sell chest closed: sell what the server buys, hand back everything else. */
    private void sellContainer(ServerPlayer player, Container container) {
        List<Integer> slots = new ArrayList<>();
        List<EconomyDesk.Offered> offered = new ArrayList<>();
        Optional<EconomyDesk> desk = desks.get();
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty() || desk.isEmpty() || !desk.get().prices().sellable(EconomyItems.id(stack))
                    || EconomyItems.refusedForSale(stack).isPresent()) {
                continue;
            }
            slots.add(slot);
            offered.add(EconomyItems.offered(stack));
        }
        if (!offered.isEmpty() && refuseOutsideSurvival(player).isEmpty()) {
            EconomyDesk.Outcome outcome = desk.get().sell(UUID.randomUUID().toString(), player.getUUID(), offered,
                    () -> slots.forEach(slot -> container.setItem(slot, ItemStack.EMPTY)));
            tell(player, outcome, "Sold " + count(offered) + " items for ");
        }
        boolean handedBack = false;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack left = container.removeItemNoUpdate(slot);
            if (!left.isEmpty()) {
                player.getInventory().placeItemBackInInventory(left);
                handedBack = true;
            }
        }
        if (handedBack) {
            EconomySaves.saveIfLeaving(player);
        }
    }

    private int sellHand(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            player.sendSystemMessage(Component.literal("Hold what you want to sell.").withStyle(ChatFormatting.RED));
            return 0;
        }
        return sellSlots(player, List.of(player.getInventory().selected));
    }

    /**
     * Sells every stack in the main inventory and hotbar the server buys, except tools, weapons and armour (anything
     * that wears), which must be sold from the hand or the sell chest on purpose.
     */
    private int sellAll(ServerPlayer player) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            return closed(player);
        }
        List<Integer> slots = new ArrayList<>();
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.items.size(); slot++) {
            ItemStack stack = inventory.items.get(slot);
            if (!stack.isEmpty() && !stack.isDamageableItem() && desk.get().prices().sellable(EconomyItems.id(stack))
                    && EconomyItems.refusedForSale(stack).isEmpty()) {
                slots.add(slot);
            }
        }
        if (slots.isEmpty()) {
            player.sendSystemMessage(Component.literal("Nothing in your inventory sells.")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        return sellSlots(player, slots);
    }

    private int sellSlots(ServerPlayer player, List<Integer> slots) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            return closed(player);
        }
        if (refuseOutsideSurvival(player).isPresent()) {
            return 0;
        }
        Inventory inventory = player.getInventory();
        List<EconomyDesk.Offered> offered = new ArrayList<>();
        List<ItemStack> expected = new ArrayList<>();
        for (int slot : slots) {
            ItemStack stack = inventory.items.get(slot);
            Optional<String> refused = EconomyItems.refusedForSale(stack);
            if (refused.isPresent()) {
                player.sendSystemMessage(Component.literal(refused.get()).withStyle(ChatFormatting.RED));
                return 0;
            }
            offered.add(EconomyItems.offered(stack));
            expected.add(stack);
        }
        EconomyDesk.Outcome outcome = desk.get().sell(UUID.randomUUID().toString(), player.getUUID(), offered, () -> {
            for (int i = 0; i < slots.size(); i++) {
                if (inventory.items.get(slots.get(i)) != expected.get(i)) {
                    throw new IllegalStateException("the inventory changed during a sale");
                }
            }
            slots.forEach(slot -> inventory.items.set(slot, ItemStack.EMPTY));
            inventory.setChanged();
        });
        tell(player, outcome, "Sold " + count(offered) + " items for ");
        return outcome.done() ? 1 : 0;
    }

    private int worth(CommandSourceStack source, ItemStack stack) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            source.sendFailure(Component.literal("The economy is not running."));
            return 0;
        }
        if (stack.isEmpty()) {
            source.sendFailure(Component.literal("Hold an item, or name one: /worth minecraft:diamond"));
            return 0;
        }
        String id = EconomyItems.id(stack);
        PriceTable prices = desk.get().prices();
        long unit = prices.unitPrice(id);
        if (unit <= 0) {
            source.sendSuccess(() -> Component.literal(id + ": the server does not buy it ("
                    + prices.source(id).name().toLowerCase(java.util.Locale.ROOT) + ")"), false);
            return 1;
        }
        int stackSize = stack.getMaxStackSize();
        source.sendSuccess(() -> Component.literal(id + ": " + unitText(unit) + " each, "
                + Credits.format(unit * stackSize / PriceTable.UNITS_PER_CENT) + " for " + stackSize + " ("
                + prices.source(id).name().toLowerCase(java.util.Locale.ROOT) + ")"), false);
        return 1;
    }

    private int balance(CommandSourceStack source, ServerPlayer player) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            source.sendFailure(Component.literal("The economy is not running."));
            return 0;
        }
        long cents = desk.get().balance(player.getUUID());
        source.sendSuccess(() -> Component.literal(player.getGameProfile().getName() + ": " + Credits.format(cents)),
                false);
        return 1;
    }

    // ------------------------------------------------------------------ auction house

    private int listHand(ServerPlayer player, String priceText) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            return closed(player);
        }
        if (refuseOutsideSurvival(player).isPresent()) {
            return 0;
        }
        long cents;
        try {
            cents = Credits.parse(priceText);
        } catch (IllegalArgumentException bad) {
            player.sendSystemMessage(Component.literal("Not a price: " + priceText + " (try 150, 2.5k or 1m)")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            player.sendSystemMessage(Component.literal("Hold what you want to list.").withStyle(ChatFormatting.RED));
            return 0;
        }
        ItemBlob blob = EconomyItems.blob(held);
        if (blob.nbt().length() > EconomyItems.MAX_NBT) {
            player.sendSystemMessage(Component.literal("That item carries too much data to list.")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        EconomyDesk.Outcome outcome = desk.get().list(UUID.randomUUID().toString(), player.getUUID(), blob, cents,
                () -> {
                    if (player.getMainHandItem() != held) {
                        throw new IllegalStateException("the held stack changed while listing");
                    }
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                });
        tell(player, outcome, "Listed for ");
        return outcome.done() ? 1 : 0;
    }

    private int browse(ServerPlayer player, int page) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            return closed(player);
        }
        List<EconomyDesk.ListingView> listings = desk.get().activeListings();
        int pages = Math.max(1, (listings.size() + PAGE - 1) / PAGE);
        int shown = Math.max(0, Math.min(page, pages - 1));
        List<EconomyDesk.ListingView> onPage = listings.subList(shown * PAGE,
                Math.min(listings.size(), shown * PAGE + PAGE));
        EconomyMenus.openDisplay(player, Component.literal("Auction house " + (shown + 1) + "/" + pages), 6,
                container -> {
                    for (int i = 0; i < onPage.size(); i++) {
                        EconomyDesk.ListingView listing = onPage.get(i);
                        container.setItem(i, EconomyItems.withLore(EconomyItems.stack(listing.item()), List.of(
                                Component.literal("Price: " + Credits.format(listing.priceCents()))
                                        .withStyle(ChatFormatting.GOLD),
                                Component.literal("Seller: " + name(player, listing.seller()))
                                        .withStyle(ChatFormatting.GRAY),
                                Component.literal("Click to buy").withStyle(ChatFormatting.GREEN))));
                    }
                    if (shown > 0) {
                        container.setItem(45, EconomyItems.named(Items.ARROW, Component.literal("Previous page"),
                                List.of()));
                    }
                    container.setItem(49, EconomyItems.named(Items.CHEST, Component.literal("Your listings"),
                            List.of(Component.literal("Balance: " + Credits.format(desk.get()
                                    .balance(player.getUUID()))).withStyle(ChatFormatting.GOLD))));
                    if (shown < pages - 1) {
                        container.setItem(53, EconomyItems.named(Items.ARROW, Component.literal("Next page"),
                                List.of()));
                    }
                }, (who, slot) -> {
                    if (slot < onPage.size()) {
                        confirm(who, onPage.get(slot).id());
                    } else if (slot == 45 && shown > 0) {
                        browse(who, shown - 1);
                    } else if (slot == 53 && shown < pages - 1) {
                        browse(who, shown + 1);
                    } else if (slot == 49) {
                        mine(who);
                    }
                });
        return 1;
    }

    private void confirm(ServerPlayer player, long listingId) {
        Optional<EconomyDesk> desk = desks.get();
        Optional<EconomyDesk.ListingView> listing = desk.flatMap(d -> d.listing(listingId));
        if (listing.isEmpty() || !"ACTIVE".equals(listing.get().state())) {
            player.sendSystemMessage(Component.literal("That listing is gone.").withStyle(ChatFormatting.RED));
            browse(player, 0);
            return;
        }
        EconomyDesk.ListingView shown = listing.get();
        EconomyMenus.openDisplay(player, Component.literal("Buy for " + Credits.format(shown.priceCents()) + "?"), 3,
                container -> {
                    container.setItem(13, EconomyItems.stack(shown.item()));
                    container.setItem(11, EconomyItems.named(Items.LIME_STAINED_GLASS_PANE,
                            Component.literal("Buy for " + Credits.format(shown.priceCents()))
                                    .withStyle(ChatFormatting.GREEN), List.of()));
                    container.setItem(15, EconomyItems.named(Items.RED_STAINED_GLASS_PANE,
                            Component.literal("Cancel").withStyle(ChatFormatting.RED), List.of()));
                }, (who, slot) -> {
                    if (slot == 11) {
                        who.closeContainer();
                        buy(who, shown);
                    } else if (slot == 15) {
                        browse(who, 0);
                    }
                });
    }

    private void buy(ServerPlayer player, EconomyDesk.ListingView shown) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            closed(player);
            return;
        }
        if (refuseOutsideSurvival(player).isPresent()) {
            return;
        }
        if (player.getInventory().getFreeSlot() < 0) {
            player.sendSystemMessage(Component.literal("Make room in your inventory first.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        EconomyDesk.Outcome outcome = desk.get().buy(UUID.randomUUID().toString(), player.getUUID(), shown.id(),
                blob -> give(player, blob));
        tell(player, outcome, "Bought for ");
        if (outcome.done()) {
            ServerPlayer seller = player.server.getPlayerList().getPlayer(shown.seller());
            if (seller != null) {
                seller.sendSystemMessage(Component.literal(player.getGameProfile().getName() + " bought your "
                        + shown.item().itemId() + " for " + Credits.format(shown.priceCents()))
                        .withStyle(ChatFormatting.GOLD));
            }
        }
    }

    private int mine(ServerPlayer player) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            return closed(player);
        }
        List<EconomyDesk.ListingView> own = desk.get().openListingsOf(player.getUUID());
        EconomyMenus.openDisplay(player, Component.literal("Your listings"), 6, container -> {
            for (int i = 0; i < Math.min(own.size(), PAGE); i++) {
                EconomyDesk.ListingView listing = own.get(i);
                boolean expired = "EXPIRED".equals(listing.state());
                container.setItem(i, EconomyItems.withLore(EconomyItems.stack(listing.item()), List.of(
                        Component.literal("Price: " + Credits.format(listing.priceCents()))
                                .withStyle(ChatFormatting.GOLD),
                        Component.literal(expired ? "Expired: click to collect" : "Click to take it back")
                                .withStyle(expired ? ChatFormatting.YELLOW : ChatFormatting.GRAY))));
            }
            container.setItem(49, EconomyItems.named(Items.ARROW, Component.literal("Back to the auction house"),
                    List.of(Component.literal("Balance: " + Credits.format(desk.get().balance(player.getUUID())))
                            .withStyle(ChatFormatting.GOLD))));
        }, (who, slot) -> {
            if (slot == 49) {
                browse(who, 0);
            } else if (slot < Math.min(own.size(), PAGE)) {
                reclaim(who, own.get(slot).id());
                mine(who);
            }
        });
        return 1;
    }

    private void reclaim(ServerPlayer player, long listingId) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            closed(player);
            return;
        }
        if (player.getInventory().getFreeSlot() < 0) {
            player.sendSystemMessage(Component.literal("Make room in your inventory first.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        EconomyDesk.Outcome outcome = desk.get().reclaim(UUID.randomUUID().toString(), player.getUUID(), listingId,
                blob -> give(player, blob));
        tell(player, outcome, "Taken back");
    }

    private static void give(ServerPlayer player, ItemBlob blob) {
        ItemStack stack = EconomyItems.stack(blob);
        if (!player.getInventory().add(stack) || !stack.isEmpty()) {
            throw new IllegalStateException("no room for a bought stack; the inventory changed during the trade");
        }
    }

    // ------------------------------------------------------------------ operator

    private int status(CommandSourceStack source) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            source.sendFailure(Component.literal("The economy is not running."));
            return 0;
        }
        EconomyDesk d = desk.get();
        List<String> lines = new ArrayList<>();
        lines.add("economy " + (d.open() ? "OPEN" : "CLOSED: " + d.closedReason().orElse("?")));
        lines.add("mining hour " + Credits.format(d.settings().miningHourCredits() * Credits.CENTS_PER_CREDIT)
                + ", allowance " + d.settings().allowanceHours() + " h per item a day, then "
                + d.settings().overPermille() + " permille");
        long priced = d.prices().prices().values().stream().filter(p -> p > 0).count();
        lines.add("prices " + priced + " items priced of " + d.prices().size());
        lines.add("listings " + d.activeListings().size() + " active, records " + d.records() + ", pending "
                + d.pending().size());
        lines.add("money " + Credits.format(d.balances().values().stream().mapToLong(Long::longValue).sum())
                + " held by " + d.balances().size() + " players, fingerprint " + d.fingerprint());
        lines.forEach(line -> source.sendSuccess(() -> Component.literal(line), false));
        return 1;
    }

    private int ships(CommandSourceStack source) {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            source.sendFailure(Component.literal("The economy is not running."));
            return 0;
        }
        for (EconomyDesk.ShipPrice ship : desk.get().shipPrices()) {
            String line = ship.grade().name().toLowerCase(java.util.Locale.ROOT) + ": " + ship.state()
                    .toLowerCase(java.util.Locale.ROOT) + (ship.cents() > 0 ? ", " + Credits.format(ship.cents())
                    + " (" + ship.hours() + " mining hours)" : ", never sold");
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private int adjust(CommandContext<CommandSourceStack> c, int sign) throws CommandSyntaxException {
        Optional<EconomyDesk> desk = desks.get();
        if (desk.isEmpty()) {
            c.getSource().sendFailure(Component.literal("The economy is not running."));
            return 0;
        }
        ServerPlayer target = EntityArgument.getPlayer(c, "player");
        long cents;
        try {
            cents = Credits.parse(StringArgumentType.getString(c, "amount"));
        } catch (IllegalArgumentException bad) {
            c.getSource().sendFailure(Component.literal("Not an amount: " + bad.getMessage()));
            return 0;
        }
        EconomyDesk.Outcome outcome = desk.get().adjust(UUID.randomUUID().toString(), target.getUUID(),
                sign * cents, c.getSource().getTextName(), sign > 0 ? "operator give" : "operator take");
        if (!outcome.done()) {
            c.getSource().sendFailure(Component.literal("Refused: " + outcome.refusal().map(Enum::name).orElse("?")
                    + " " + outcome.detail()));
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal(target.getGameProfile().getName() + " now has "
                + Credits.format(desk.get().balance(target.getUUID()))), true);
        return 1;
    }

    // ------------------------------------------------------------------ helpers

    private static Optional<String> refuseOutsideSurvival(ServerPlayer player) {
        if (player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL) {
            return Optional.empty();
        }
        String why = "Trading is for Survival players.";
        LOGGER.info("trade player={} refused=NOT_SURVIVAL mode={}", player.getGameProfile().getName(),
                player.gameMode.getGameModeForPlayer().getName());
        player.sendSystemMessage(Component.literal(why).withStyle(ChatFormatting.RED));
        return Optional.of(why);
    }

    private static int closed(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("The economy is not running.").withStyle(ChatFormatting.RED));
        return 0;
    }

    private static void tell(ServerPlayer player, EconomyDesk.Outcome outcome, String done) {
        LOGGER.info("trade player={} what=\"{}\" done={} cents={} refusal={} detail={}",
                player.getGameProfile().getName(), done.trim(), outcome.done(), outcome.cents(),
                outcome.refusal().map(Enum::name).orElse("-"), outcome.detail());
        if (outcome.done()) {
            String amount = done.endsWith(" ") ? Credits.format(outcome.cents()) : "";
            player.sendSystemMessage(Component.literal(done + amount).withStyle(ChatFormatting.GREEN));
        } else {
            player.sendSystemMessage(Component.literal(refusalText(outcome)).withStyle(ChatFormatting.RED));
        }
    }

    static String refusalText(EconomyDesk.Outcome outcome) {
        return switch (outcome.refusal().orElseThrow()) {
            case CLOSED -> "The economy is closed: " + outcome.detail();
            case TOO_FAST -> "Slow down a moment.";
            case DUPLICATE -> "That trade was already made.";
            case BUSY -> "Your last trade is still being saved; try again in a moment.";
            case NOTHING_SELLABLE -> "The server does not buy that.";
            case UNSELLABLE_INCLUDED -> "Take out what the server does not buy first.";
            case INSUFFICIENT_FUNDS -> "You cannot afford that.";
            case NO_SUCH_LISTING, UNAVAILABLE -> "That listing is gone.";
            case OWN_LISTING -> "That is your own listing: take it back from /ah mine.";
            case NOT_YOURS -> "That is not your listing.";
            case LISTING_LIMIT -> "You have as many listings as you may.";
            case PRICE_OUT_OF_RANGE -> "That price is out of range.";
            case JOURNAL_FAILED -> "The trade could not be recorded; nothing changed.";
            case INVENTORY_CHANGED -> "Your inventory changed during the trade; nothing changed.";
        };
    }

    private static String unitText(long units) {
        long whole = units / PriceTable.SCALE;
        long frac = units % PriceTable.SCALE;
        String text = String.format(java.util.Locale.ROOT, "%,d.%04d", whole, frac).replaceAll("0{1,2}$", "");
        return text + " cr";
    }

    private static int count(List<EconomyDesk.Offered> offered) {
        return offered.stream().mapToInt(EconomyDesk.Offered::count).sum();
    }

    private static String name(ServerPlayer viewer, UUID player) {
        ServerPlayer online = viewer.server.getPlayerList().getPlayer(player);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        return viewer.server.getProfileCache() == null ? player.toString() : viewer.server.getProfileCache()
                .get(player).map(com.mojang.authlib.GameProfile::getName).orElse(player.toString());
    }
}
