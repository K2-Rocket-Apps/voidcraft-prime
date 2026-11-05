package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.CommunicatorItem;
import dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.TransportRecallService;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * The server's side of the communicator (ADR-0152 Amendment 8): pairing at a core of the ship the holder is aboard,
 * recall and distress from the item, and the answers to beam-up prompts, each through {@link TransportRecallService}.
 * The item's tag is only a sealed copy of its pairing, rewritten at every pairing.
 */
public final class TransporterCommunicatorSource implements TransporterCommunicators.Source {

    private final CommunicatorRegistry registry;
    private final TransportRecallService recalls;
    private final ShipLocatorPort locator;
    private final Function<UUID, Optional<ShipKey>> aboard;
    private final LongSupplier tick;

    /**
     * @param registry the pairings
     * @param recalls the recall service
     * @param locator which ship owns a placed block
     * @param aboard the ship a player is aboard
     * @param tick the server tick now
     */
    public TransporterCommunicatorSource(CommunicatorRegistry registry, TransportRecallService recalls,
            ShipLocatorPort locator, Function<UUID, Optional<ShipKey>> aboard, LongSupplier tick) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.recalls = Objects.requireNonNull(recalls, "recalls");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.aboard = Objects.requireNonNull(aboard, "aboard");
        this.tick = Objects.requireNonNull(tick, "tick");
    }

    @Override
    public TransporterCommunicators.Reply pair(ServerPlayer player, ItemStack stack, ServerLevel level, BlockPos core) {
        ResourceLocation location = level.dimension().location();
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(core.getX(), core.getY(), core.getZ()));
        if (site.isEmpty() || !aboard.apply(player.getUUID()).equals(Optional.of(site.get().ship().ship()))) {
            return reply("voidcraft.transporter.communicator.not_aboard");
        }
        if (!recalls.mayPair(player.getUUID(), site.get().ship().ship())) {
            return refused(TransportFaultCode.NOT_CREW);
        }
        ShipKey home = site.get().ship().ship();
        Optional<TransportRecallService.ItemCopy> held = copyIn(stack);
        Optional<CommunicatorRegistry.Pairing> pairing = held.isPresent()
                && registry.find(held.get().id()).filter(old -> old.holder().equals(player.getUUID())).isPresent()
                ? registry.repair(held.get().id(), player.getUUID(), home)
                : registry.pair(player.getUUID(), home);
        if (pairing.isEmpty()) {
            return refused(TransportFaultCode.RATE_LIMITED);
        }
        TransportRecallService.ItemCopy copy = recalls.copyOf(pairing.get());
        CompoundTag tag = stack.getOrCreateTagElement(CommunicatorItem.TAG);
        tag.putLong("id", copy.id());
        tag.putLong("epoch", copy.epoch());
        tag.putLong("home", copy.home());
        tag.putString("seal", copy.seal());
        return reply("voidcraft.transporter.communicator.paired");
    }

    @Override
    public TransporterCommunicators.Reply use(ServerPlayer player, ItemStack stack, boolean distress) {
        Optional<TransportRecallService.ItemCopy> copy = copyIn(stack);
        if (copy.isEmpty()) {
            return reply("tooltip.voidcraft.communicator.unpaired");
        }
        Optional<TransportFaultCode> refused = distress ? recalls.distress(player.getUUID(), copy.get(),
                tick.getAsLong()) : recalls.recall(player.getUUID(), copy.get(), tick.getAsLong());
        if (refused.isPresent()) {
            return refused(refused.get());
        }
        return reply(distress ? "voidcraft.transporter.communicator.distress"
                : "voidcraft.transporter.communicator.recalling");
    }

    @Override
    public TransporterCommunicators.Reply answer(ServerPlayer player, long request, boolean accept) {
        Optional<TransportFaultCode> refused = recalls.answer(player.getUUID(), request, accept, tick.getAsLong());
        return refused.map(TransporterCommunicatorSource::refused)
                .orElse(reply("voidcraft.transporter.communicator.accepted"));
    }

    /**
     * Tells a holder they are asked to be beamed up.
     *
     * @param server the server
     * @param prompt the prompt
     */
    public static void prompt(MinecraftServer server, TransportRecallService.Prompt prompt) {
        TransporterCommunicators.prompt(server, prompt.holder(), prompt.request(), prompt.home().value());
    }

    private static TransporterCommunicators.Reply reply(String key) {
        return new TransporterCommunicators.Reply(key, null, false);
    }

    private static Optional<TransportRecallService.ItemCopy> copyIn(ItemStack stack) {
        CompoundTag tag = stack.getTagElement(CommunicatorItem.TAG);
        if (tag == null || !tag.contains("id") || !tag.contains("seal")) {
            return Optional.empty();
        }
        return Optional.of(new TransportRecallService.ItemCopy(tag.getLong("id"), tag.getLong("epoch"),
                tag.getLong("home"), tag.getString("seal")));
    }

    private static TransporterCommunicators.Reply refused(TransportFaultCode fault) {
        return new TransporterCommunicators.Reply("voidcraft.transporter.communicator.refused", fault.translationKey(),
                true);
    }
}
