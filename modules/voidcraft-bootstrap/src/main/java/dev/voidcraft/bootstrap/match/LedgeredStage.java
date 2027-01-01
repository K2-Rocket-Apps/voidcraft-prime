package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * The stage a match stages through (Issue #315): the server's own stage, with every ship it assembles and every
 * chunk it forces written to the {@link MatchArenaLedger} before the call returns, and crossed off as they are given
 * back. Everything else passes straight through.
 */
final class LedgeredStage implements ScenarioStage {

    private final ScenarioStage stage;
    private final MatchArenaLedger ledger;

    LedgeredStage(ScenarioStage stage, MatchArenaLedger ledger) {
        this.stage = Objects.requireNonNull(stage, "stage");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    @Override
    public Optional<BuildTuning> buildTuning() {
        return stage.buildTuning();
    }

    @Override
    public ForcedChunks forceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        ForcedChunks forced = stage.forceLoad(dimension, minX, minZ, maxX, maxZ);
        ledger.forced(forced.dimension(), forced.chunks());
        return forced;
    }

    @Override
    public ForcedChunks forceLoadInBackground(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        ForcedChunks forced = stage.forceLoadInBackground(dimension, minX, minZ, maxX, maxZ);
        ledger.forced(forced.dimension(), forced.chunks());
        return forced;
    }

    @Override
    public boolean readyToForceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return stage.readyToForceLoad(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public void release(ForcedChunks forced) {
        stage.release(forced);
        ledger.released(forced.dimension(), forced.chunks());
    }

    @Override
    public PlateTicket spawnPlate(DimensionKey dimension, int centreX, int centreY, int centreZ) {
        PlateTicket ticket = stage.spawnPlate(dimension, centreX, centreY, centreZ);
        ledger.ship(ticket.engineShipId(), "plate at " + centreX + " " + centreY + " " + centreZ + " in " + dimension);
        return ticket;
    }

    @Override
    public boolean deleteShip(PlateTicket ticket) {
        // Her claim is read while the engine still has her; once she is gone her saved chunks are to be purged.
        Optional<ShipyardClaim> claim = stage.shipyardOf(ticket);
        boolean gone = stage.deleteShip(ticket);
        if (gone) {
            claim.ifPresent(ledger::purge);
            ledger.shipGone(ticket.engineShipId());
        }
        return gone;
    }

    @Override
    public Optional<ShipyardClaim> shipyardOf(PlateTicket ticket) {
        return stage.shipyardOf(ticket);
    }

    @Override
    public Purge purgeShipyard(ShipyardClaim claim) {
        return stage.purgeShipyard(claim);
    }

    // ------------------------------------------------------------------ everything else passes through

    @Override
    public Optional<BuildLimits> buildLimits(DimensionKey dimension) {
        return stage.buildLimits(dimension);
    }

    @Override
    public boolean areaLoaded(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return stage.areaLoaded(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public boolean finishLoading(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return stage.finishLoading(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public OptionalInt highestSurface(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return stage.highestSurface(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public Optional<String> reservedContent(DimensionKey dimension, BlockRegion region) {
        return stage.reservedContent(dimension, region);
    }

    @Override
    public Optional<String> obstruction(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        return stage.obstruction(dimension, region, except);
    }

    @Override
    public Optional<String> occupant(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        return stage.occupant(dimension, region, except);
    }

    @Override
    public boolean touchesShipyard(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return stage.touchesShipyard(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public LaidPad layPad(DimensionKey dimension, BlockRegion region, BlockTypeId block) {
        return stage.layPad(dimension, region, block);
    }

    @Override
    public int removePad(LaidPad pad) {
        return stage.removePad(pad);
    }

    @Override
    public Optional<ShipKey> shipOf(PlateTicket ticket) {
        return stage.shipOf(ticket);
    }

    @Override
    public boolean nameShip(ShipKey ship, String name) {
        return stage.nameShip(ship, name);
    }

    @Override
    public ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box) {
        return stage.keepLoaded(ship, box);
    }

    @Override
    public boolean holdStill(ShipKey ship, HoldOwner owner, boolean still) {
        return stage.holdStill(ship, owner, still);
    }

    @Override
    public boolean turnShip(ShipKey ship, double yawDegrees) {
        return stage.turnShip(ship, yawDegrees);
    }

    @Override
    public List<Long> engineShipsNamedWithPrefix(String prefix) {
        return stage.engineShipsNamedWithPrefix(prefix);
    }

    @Override
    public int removeTaggedEntities(String tag, Optional<String> unless) {
        return stage.removeTaggedEntities(tag, unless);
    }

    @Override
    public int countTaggedEntities(String tag) {
        return stage.countTaggedEntities(tag);
    }

    @Override
    public List<Long> forcedChunks(DimensionKey dimension) {
        return stage.forcedChunks(dimension);
    }

    @Override
    public int engineShipCount() {
        return stage.engineShipCount();
    }

    @Override
    public Optional<WorldPoint> observerPosition(UUID player, DimensionKey dimension) {
        return stage.observerPosition(player, dimension);
    }

    @Override
    public Optional<ObserverSnapshot> captureObserver(UUID player) {
        return stage.captureObserver(player);
    }

    @Override
    public boolean placeObserver(UUID player, DimensionKey dimension, WorldPoint eye, WorldPoint lookAt) {
        return stage.placeObserver(player, dimension, eye, lookAt);
    }

    @Override
    public boolean restoreObserver(ObserverSnapshot snapshot) {
        return stage.restoreObserver(snapshot);
    }

    @Override
    public Optional<ObserverSnapshot> secureObserver(UUID player) {
        return stage.secureObserver(player);
    }

    @Override
    public Optional<ObserverSnapshot> boardPlayer(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        return stage.boardPlayer(player, dimension, feet, lookAt);
    }

    @Override
    public boolean returnPlayer(ObserverSnapshot snapshot) {
        return stage.returnPlayer(snapshot);
    }

    @Override
    public Optional<ObserverSnapshot> boardPlayerAcross(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        return stage.boardPlayerAcross(player, dimension, feet, lookAt);
    }

    @Override
    public boolean returnPlayerAcross(ObserverSnapshot snapshot) {
        return stage.returnPlayerAcross(snapshot);
    }

    @Override
    public boolean restoreObserverGameMode(ObserverSnapshot snapshot) {
        return stage.restoreObserverGameMode(snapshot);
    }

    @Override
    public void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume) {
        stage.guardFromObserver(player, dimension, volume);
    }

    @Override
    public void clearObserverGuard() {
        stage.clearObserverGuard();
    }

    @Override
    public void announce(Optional<UUID> player, String line) {
        stage.announce(player, line);
    }

    @Override
    public void caption(Optional<UUID> player, dev.voidcraft.contract.scenario.ScenarioCaption caption) {
        stage.caption(player, caption);
    }

    @Override
    public OptionalLong lastServerTickNanos() {
        return stage.lastServerTickNanos();
    }

    @Override
    public long nanoTime() {
        return stage.nanoTime();
    }
}
