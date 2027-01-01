package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.domain.collision.CollisionCommand;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;

/**
 * Range commands only address live bodies. An unloaded ship cannot be moved, damaged or made to
 * generate observations. The range still needs to clear its selections when the server shuts down.
 */
final class StoredRange implements CollisionBodyPort {

    private static IllegalArgumentException inactive() {
        return new IllegalArgumentException("The crash range requires a loaded ship body");
    }

    @Override
    public Body body(String token) {
        throw new IllegalArgumentException("No loaded ship body for " + token);
    }

    @Override
    public BlockCell referenceCell(Body body) {
        throw inactive();
    }

    @Override
    public void struckFace(Body body, String axis, double direction) {
        throw inactive();
    }

    @Override
    public double supportHeight(Body body) {
        throw inactive();
    }

    @Override
    public void move(Body body, WorldPoint position, WorldVector velocity, WorldVector spin) {
        throw inactive();
    }

    @Override
    public String fixture(CollisionCommand.Fixture request, DimensionKey dimension) {
        throw new IllegalArgumentException("A fixture needs a private ship level");
    }

    @Override
    public Blocks blocks(Body body) {
        throw inactive();
    }

    @Override
    public int carve(Body body, int count, String face) {
        throw inactive();
    }

    @Override
    public void observe(List<ShipHandle> bodies) {
        if (!bodies.isEmpty()) {
            throw inactive();
        }
    }

    @Override
    public List<Observation> drain() {
        return List.of();
    }

    @Override
    public long dropped() {
        return 0;
    }

    @Override
    public List<Contact> drainContacts() {
        return List.of();
    }

    @Override
    public long contactsDropped() {
        return 0;
    }

    @Override
    public long contactsUnselected() {
        return 0;
    }

    @Override
    public List<String> ownedShips() {
        return List.of();
    }

    @Override
    public String reset() {
        return "No range ships to retire";
    }
}
