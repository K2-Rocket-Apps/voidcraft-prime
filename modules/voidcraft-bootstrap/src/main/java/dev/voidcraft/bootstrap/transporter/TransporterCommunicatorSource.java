package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.CommunicatorItem;
import dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators;
import dev.voidcraft.adapter.fabric.transporter.TransporterIds;
import dev.voidcraft.application.transporter.CommunicatorBind;
import dev.voidcraft.application.transporter.CommunicatorPairingGate;
import dev.voidcraft.application.transporter.CommunicatorPairingGate.Input;
import dev.voidcraft.application.transporter.CommunicatorPairingGate.Refusal;
import dev.voidcraft.application.transporter.CommunicatorReach;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.TransportRecallService;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's side of the communicator (ADR-0152 Amendment 8): pairing at a core of the ship the holder is aboard,
 * recall and distress from the item, and the answers to beam-up prompts, each through {@link TransportRecallService}.
 * The item's tag is only a sealed copy of its pairing, rewritten at every pairing.
 *
 * <p>Pairing asks {@link CommunicatorPairingGate} with the live ship that carries the player and the core's world
 * position from the ship's frame. It does not read hull-field occupancy, which waits on compartment classification.
 */
public final class TransporterCommunicatorSource implements TransporterCommunicators.Source {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/transporter");

    private final CommunicatorRegistry registry;
    private final TransportRecallService recalls;
    private final ShipLocatorPort locator;
    private final Function<ServerPlayer, Optional<ShipKey>> carrying;
    private final BiPredicate<ServerLevel, BlockPos> shipyard;
    private final Function<ShipBlockSite, Optional<WorldPoint>> coreWorld;
    private final LongSupplier tick;
    private dev.voidcraft.domain.transporter.TransportRequestLimits limits =
            new dev.voidcraft.domain.transporter.TransportRequestLimits();
    private java.util.function.BiFunction<Long, Integer, Optional<TransporterCommunicators.Status>> statusOf =
            (communicator, charges) -> Optional.empty();

    /**
     * @param registry the pairings
     * @param recalls the recall service
     * @param locator which ship owns a placed block
     * @param carrying the active ship carrying the player, from the live transform
     * @param shipyard whether a stored block position is in a shipyard chunk
     * @param coreWorld the core cell's centre in world metres, empty when the frame is not ready
     * @param tick the server tick now
     */
    public TransporterCommunicatorSource(CommunicatorRegistry registry, TransportRecallService recalls,
            ShipLocatorPort locator, Function<ServerPlayer, Optional<ShipKey>> carrying,
            BiPredicate<ServerLevel, BlockPos> shipyard, Function<ShipBlockSite, Optional<WorldPoint>> coreWorld,
            LongSupplier tick) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.recalls = Objects.requireNonNull(recalls, "recalls");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.carrying = Objects.requireNonNull(carrying, "carrying");
        this.shipyard = Objects.requireNonNull(shipyard, "shipyard");
        this.coreWorld = Objects.requireNonNull(coreWorld, "coreWorld");
        this.tick = Objects.requireNonNull(tick, "tick");
    }

    /**
     * @param shared the transporter's request limits, so a communicator request counts against its holder (4.5)
     */
    public void useLimits(dev.voidcraft.domain.transporter.TransportRequestLimits shared) {
        this.limits = Objects.requireNonNull(shared, "shared");
    }

    /**
     * @param status what a communicator's overlay shows, from its id and its charges
     */
    public void useStatus(
            java.util.function.BiFunction<Long, Integer, Optional<TransporterCommunicators.Status>> status) {
        this.statusOf = Objects.requireNonNull(status, "status");
    }

    @Override
    public TransporterCommunicators.Reply pair(ServerPlayer player, ItemStack stack, ServerLevel level, BlockPos core) {
        ResourceLocation location = level.dimension().location();
        boolean coreBlock = TransporterIds.isCore(level.getBlockState(core).getBlock());
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(core.getX(), core.getY(), core.getZ()));
        Optional<WorldPoint> world = site.flatMap(coreWorld);
        WorldPoint eye = new WorldPoint(player.getX(), player.getEyeY(), player.getZ());
        boolean withinReach = world.isPresent() && CommunicatorReach.within(eye, world.get(),
                CommunicatorReach.allowedMetres(player.isCreative()));
        Optional<ShipKey> homeShip = site.map(found -> found.ship().ship());
        boolean present = player.isAlive() && !player.isSpectator();
        Optional<Refusal> structural = CommunicatorPairingGate.refusal(new Input(coreBlock,
                shipyard.test(level, core), homeShip, world.isPresent(), withinReach,
                present ? carrying.apply(player) : Optional.empty(), true));
        if (structural.isPresent()) {
            return told(player, reply(structural.get().translationKey()));
        }
        ShipKey home = homeShip.orElseThrow();
        boolean permitted = recalls.mayPair(player.getUUID(), home);
        if (!permitted) {
            return told(player, reply(Refusal.NOT_PERMITTED.translationKey()));
        }
        Optional<TransportRecallService.ItemCopy> held = copyIn(stack);
        CommunicatorBind.Result bound = CommunicatorBind.apply(registry, player.getUUID(),
                held.map(TransportRecallService.ItemCopy::id), home, true);
        if (bound.pairing().isEmpty()) {
            return told(player, bound.outcome() == CommunicatorBind.Outcome.NOT_PERMITTED
                    ? reply(Refusal.NOT_PERMITTED.translationKey())
                    : refused(TransportFaultCode.RATE_LIMITED));
        }
        CommunicatorRegistry.Pairing pairing = bound.pairing().orElseThrow();
        TransportRecallService.ItemCopy copy = recalls.copyOf(pairing);
        CompoundTag tag = stack.getOrCreateTagElement(CommunicatorItem.TAG);
        tag.putLong("id", copy.id());
        tag.putLong("epoch", copy.epoch());
        tag.putLong("home", copy.home());
        tag.putString("seal", copy.seal());
        return told(player, reply("voidcraft.transporter.communicator.paired"));
    }

    @Override
    public TransporterCommunicators.Reply act(ServerPlayer player, ItemStack stack,
            TransporterCommunicators.Action action, boolean standing, boolean emergency) {
        Optional<TransportRecallService.ItemCopy> copy = copyIn(stack);
        if (copy.isEmpty()) {
            return reply("tooltip.voidcraft.communicator.unpaired");
        }
        UUID holder = player.getUUID();
        long now = tick.getAsLong();
        if (!limits.admitCommunicator(holder, now)) {
            // Plan section 4.5: at most 4 communicator requests in 5 s a player.
            return refused(TransportFaultCode.RATE_LIMITED);
        }
        switch (action) {
            case RECALL, DISTRESS -> {
                // The holder's own signal spends a charge of the cell (plan section 5.10); an empty cell sends nothing.
                if (CommunicatorItem.charges(stack) <= 0) {
                    return refused(TransportFaultCode.COMMUNICATOR_DEPLETED);
                }
                boolean distress = action == TransporterCommunicators.Action.DISTRESS;
                Optional<TransportFaultCode> refused = distress ? recalls.distress(holder, copy.get(), now)
                        : recalls.recall(holder, copy.get(), now);
                if (refused.isPresent()) {
                    return told(player, refused(refused.get()));
                }
                CommunicatorItem.spend(stack);
                return told(player, reply(distress ? "voidcraft.transporter.communicator.distress"
                        : "voidcraft.transporter.communicator.recalling"));
            }
            case CANCEL -> {
                return recalls.cancel(holder, copy.get(), now).map(TransporterCommunicatorSource::refused)
                        .orElse(reply("voidcraft.transporter.communicator.cancelled"));
            }
            case UNPAIR -> {
                Optional<TransportFaultCode> refused = recalls.unpair(holder, copy.get());
                if (refused.isPresent()) {
                    return refused(refused.get());
                }
                stack.removeTagKey(CommunicatorItem.TAG);
                return reply("voidcraft.transporter.communicator.unpaired");
            }
            case CONSENT -> {
                return recalls.consent(holder, copy.get(), standing, emergency)
                        .map(TransporterCommunicatorSource::refused)
                        .orElse(reply("voidcraft.transporter.communicator.consent_set"));
            }
            default -> throw new IllegalStateException("unhandled action " + action);
        }
    }

    @Override
    public TransporterCommunicators.Reply recharge(ServerPlayer player, ItemStack stack, ServerLevel level,
            BlockPos console) {
        ResourceLocation location = level.dimension().location();
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(console.getX(), console.getY(), console.getZ()));
        if (site.isEmpty()) {
            return reply("voidcraft.transporter.communicator.console_unpowered");
        }
        // Plan section 5.10: any powered Transporter console, one bound to an installation served its watts now.
        boolean powered = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                .map(source -> source.view(site.get().ship().ship(), site.get().cell(), tick.getAsLong()))
                .filter(view -> view.bound() && view.online()).isPresent();
        if (!powered) {
            return reply("voidcraft.transporter.communicator.console_unpowered");
        }
        CommunicatorItem.recharge(stack, CommunicatorItem.CELL);
        return reply("voidcraft.transporter.communicator.recharged");
    }

    @Override
    public Optional<TransporterCommunicators.Status> status(ServerPlayer player, ItemStack stack) {
        Optional<TransportRecallService.ItemCopy> copy = copyIn(stack);
        if (copy.isEmpty()) {
            return Optional.empty();
        }
        Optional<CommunicatorRegistry.Pairing> pairing = recalls.verify(player.getUUID(), copy.get());
        if (pairing.isEmpty()) {
            return Optional.empty();
        }
        return statusOf.apply(pairing.get().id(), CommunicatorItem.charges(stack));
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

    /** The server's own line for a pairing or recall answer, so a live run can judge it. */
    private static TransporterCommunicators.Reply told(ServerPlayer player, TransporterCommunicators.Reply answer) {
        LOGGER.info("pairing {} {}", player.getGameProfile().getName(),
                answer.argument() == null ? answer.key() : answer.key() + " " + answer.argument());
        return answer;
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
