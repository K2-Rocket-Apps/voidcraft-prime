package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Contact;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Emitter;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Heard;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Inputs;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleFeed.Place;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.client.tractor.TractorEmitterStates;
import dev.voidcraft.client.tractor.TractorGroupCueLog;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4dc;

/**
 * The Tractor console's {@link TractorConsoleSource} on the client: it gathers what this seat is told, on the client
 * thread where the screen asks, hands it to {@link TractorConsoleFeed}, and sends the console's keys through the
 * menu as every console does. One per open screen.
 *
 * <p>Two things only the client can do are done here. The server's menu turns its emitter page only by Next Emitters,
 * so the page an order leaves it on is remembered until the menu's synced page catches up. And Operations designates
 * only by Next Target, so a click on a ship steps Next Target one press at a time, each after the seat's own report
 * shows the last one, until the seat holds her or every designatable contact was tried.
 */
final class TractorConsoleLink implements TractorConsoleSource {

    /** Client ticks the page an order left the menu on is trusted over the synced one. */
    static final long PAGE_TRUST_TICKS = 10;

    /** Client ticks one Next Target press is given to show in the seat's report before the next is sent. */
    static final long AIM_PATIENCE_TICKS = 20;

    /** Client ticks a click on a ship is pursued at most. */
    static final long AIM_GIVE_UP_TICKS = 200;

    /** How far a beam's emitter point may be from its emitter's cell centre and still be its beam, metres. */
    private static final double BEAM_MATCH_METRES = 2.0;

    /** How far back a cue may name a group's hull, client ticks. */
    private static final long CUE_TARGET_TICKS = 600;

    private final OperationsConsoleMenu menu;
    private Inputs last = Inputs.NONE;
    private int page;
    private long pageSentTick = Long.MIN_VALUE / 2;
    private Aiming aiming;

    TractorConsoleLink(OperationsConsoleMenu menu) {
        this.menu = menu;
    }

    /** A click on a ship being carried out by Next Target presses. */
    private static final class Aiming {
        final long token;
        final long started;
        final int limit;
        int presses;
        long lastPress = Long.MIN_VALUE / 2;
        OptionalLong lastSeen;

        Aiming(long token, long started, int limit, OptionalLong seen) {
            this.token = token;
            this.started = started;
            this.limit = limit;
            this.lastSeen = seen;
        }
    }

    @Override
    public TractorConsoleView view(OptionalInt group, OptionalInt emitter) {
        last = gather();
        stepAim();
        return TractorConsoleFeed.view(last, group, emitter);
    }

    @Override
    public void order(TractorConsoleDesk.Order order, TractorConsoleView view) {
        TractorConsoleFeed.Presses presses = TractorConsoleFeed.presses(order, view, last, page());
        for (int id : presses.ids()) {
            send(id);
            if (id == OperationsConsoleMenu.BUTTON_NEXT_EMITTERS) {
                pageSentTick = TractorEmitterClientState.tick();
            }
        }
        page = presses.pageAfter();
        presses.aim().ifPresent(token -> {
            int designatable = (int) last.contacts().stream().filter(Contact::designatable).count();
            aiming = new Aiming(token, TractorEmitterClientState.tick(), designatable + 1, designated(last));
        });
    }

    @Override
    public OptionalLong ship() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return OptionalLong.empty();
        }
        return ClientShips.engine().shipCarrying(client.player).map(OptionalLong::of).orElse(OptionalLong.empty());
    }

    @Override
    public OptionalLong target(TractorConsoleView view) {
        return TractorConsoleFeed.target(last, view);
    }

    /** The page the server's menu is on: the one the last order left it on, until the synced one has caught up. */
    private int page() {
        if (TractorEmitterClientState.tick() - pageSentTick > PAGE_TRUST_TICKS) {
            page = menu.emitterPage();
        }
        return page;
    }

    private void send(int id) {
        Minecraft client = Minecraft.getInstance();
        if (client.gameMode != null) {
            client.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private static OptionalLong designated(Inputs in) {
        return in.contacts().stream().filter(Contact::designated).mapToLong(Contact::token).findFirst();
    }

    /** One Next Target press at a time, each once the report shows the last, until the seat holds her. */
    private void stepAim() {
        if (aiming == null) {
            return;
        }
        long now = TractorEmitterClientState.tick();
        OptionalLong seen = designated(last);
        boolean there = seen.isPresent() && seen.getAsLong() == aiming.token;
        boolean known = last.contacts().stream().anyMatch(contact -> contact.token() == aiming.token
                && contact.designatable());
        if (there || !known || aiming.presses >= aiming.limit || now - aiming.started > AIM_GIVE_UP_TICKS) {
            aiming = null;
            return;
        }
        boolean moved = !seen.equals(aiming.lastSeen);
        if (aiming.presses == 0 || moved || now - aiming.lastPress > AIM_PATIENCE_TICKS) {
            send(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
            aiming.presses++;
            aiming.lastPress = now;
            aiming.lastSeen = seen;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // What this seat was told, gathered on the client thread
    // ---------------------------------------------------------------------------------------------------------

    private Inputs gather() {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        OptionalLong carried = ship();
        if (level == null || carried.isEmpty()) {
            return Inputs.NONE;
        }
        long ship = carried.getAsLong();
        long tick = TractorEmitterClientState.tick();
        double partial = client.getFrameTime();
        Optional<Matrix4dc> pose = ClientShips.engine().renderShipToWorld(level, ship);
        Optional<BlockRegion> extent = ClientShips.engine().blockExtent(level, ship);
        double[] centre = extent.map(TractorConsoleLink::middle).orElse(null);

        Collection<TractorEmitterStates.View> views = TractorEmitterClientState.emitters().forShip(ship);
        List<Emitter> emitters = new ArrayList<>(views.size());
        for (TractorEmitterStates.View view : views) {
            BlockCell cell = view.sample().cell();
            Optional<Place> place = centre == null ? Optional.empty() : facing(level, cell)
                    .map(face -> TractorConsoleFeed.emitterPlace(cell, face.getStepX(), face.getStepY(),
                            face.getStepZ(), centre[0], centre[1], centre[2]));
            emitters.add(new Emitter(Optional.of(view.sample()), view.progress(tick, partial),
                    view.remainingSeconds(tick, partial), place));
        }

        List<Contact> contacts = new ArrayList<>();
        Optional<ScienceProjection> report = ScienceClientState.current();
        if (report.isPresent() && pose.isPresent() && centre != null) {
            Set<Long> designatable = new HashSet<>();
            for (ContactProjection contact : report.get().knowledge().contacts()) {
                if (contact.state().plotted() && contact.tier() != ScanTier.NONE) {
                    designatable.add(contact.token().value());
                }
            }
            for (OverlayContact contact : OverlayContacts.of(report.get()).contacts()) {
                if (!contact.state().plotted() || !contact.positioned()) {
                    continue;
                }
                Place place = TractorConsoleFeed.inShipFrame(pose.get(), centre[0], centre[1], centre[2],
                        contact.positionX(), contact.positionY(), contact.positionZ());
                contacts.add(new Contact(contact.token().value(), place, contact.relation(), contact.selected(),
                        designatable.contains(contact.token().value())));
            }
        }

        Map<BlockCell, Long> beams = new HashMap<>();
        for (TractorBeamEffects.Beam beam : TractorBeamClientState.effects().live(TractorBeamClientState.tick(),
                partial)) {
            if (beam.sourceId() != ship || beam.ending()) {
                continue;
            }
            nearest(views, beam.sample().emitter()).ifPresent(cell -> beams.put(cell, beam.sample().targetId()));
        }

        Map<Integer, Long> groupTargets = new HashMap<>();
        Optional<Heard> cameIn = Optional.empty();
        for (TractorGroupCueLog.Heard heard : TractorEmitterClientState.cues().recent()) {
            TractorGroupCue cue = heard.cue();
            if (cue.sourceId() != ship) {
                continue;
            }
            if (cue.groupId() > 0 && cue.targetId() != 0 && tick - heard.clientTick() <= CUE_TARGET_TICKS) {
                groupTargets.put(cue.groupId(), cue.targetId());
            }
            if (cue.kind() == TractorGroupEventKind.LATCH || cue.kind() == TractorGroupEventKind.SYNC_LATCH
                    || cue.kind() == TractorGroupEventKind.HANDOVER) {
                for (BlockCell called : cue.called()) {
                    if (cue.lead().map(lead -> !lead.equals(called)).orElse(true)) {
                        cameIn = Optional.of(new Heard(called, heard.clientTick()));
                        break;
                    }
                }
            }
        }
        return new Inputs(TacticalReadinessClientState.report(ship), emitters, contacts, beams, groupTargets, cameIn,
                tick);
    }

    private static double[] middle(BlockRegion region) {
        return new double[] {
            (region.min().x() + region.max().x() + 1) / 2.0,
            (region.min().y() + region.max().y() + 1) / 2.0,
            (region.min().z() + region.max().z() + 1) / 2.0,
        };
    }

    /** The way an emitter's block faces, read off the block this client has at its cell. */
    private static Optional<Direction> facing(ClientLevel level, BlockCell cell) {
        BlockState state = level.getBlockState(new BlockPos(cell.x(), cell.y(), cell.z()));
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return Optional.of(state.getValue(BlockStateProperties.FACING));
        }
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return Optional.of(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        }
        return Optional.empty();
    }

    /** The emitter a beam starts at: the one whose cell centre is nearest its emitter point, within reach. */
    private static Optional<BlockCell> nearest(Collection<TractorEmitterStates.View> views, ModelPoint point) {
        BlockCell best = null;
        double bestDistance = BEAM_MATCH_METRES * BEAM_MATCH_METRES;
        for (TractorEmitterStates.View view : views) {
            BlockCell cell = view.sample().cell();
            double dx = cell.x() + 0.5 - point.x();
            double dy = cell.y() + 0.5 - point.y();
            double dz = cell.z() + 0.5 - point.z();
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = cell;
            }
        }
        return Optional.ofNullable(best);
    }
}
