package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Set;

/**
 * A single-ship {@link ShipDirectory}/{@link ShipStatePort} test double for
 * {@link WeaponSystemFireTest}. {@code DamageEngine.beginTick} reads both to bind this tick's
 * frame per active ship; nothing else in this suite exercises kinematics.
 */
final class WeaponFireTestShipPorts implements ShipDirectory, ShipStatePort {

    private ShipHandle handle;
    private final ShipFrame frame;

    WeaponFireTestShipPorts(ShipHandle handle, ShipFrame frame) {
        this.handle = handle;
        this.frame = frame;
    }

    void advanceTo(ShipHandle successor) {
        if (!successor.ship().equals(handle.ship()) || !successor.epoch().isAfter(handle.epoch())) {
            throw new IllegalArgumentException("successor must advance this ship's epoch");
        }
        handle = successor;
    }

    @Override
    public ShipResult<ShipHandle> resolve(ShipKey ship) {
        return ship.equals(handle.ship())
                ? ShipResult.of(handle)
                : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
    }

    @Override
    public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
        return ShipResult.of(ShipLifecycleState.ACTIVE);
    }

    @Override
    public Set<ShipHandle> activeShips() {
        return Set.of(handle);
    }

    @Override
    public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
        return ShipResult.of(frame);
    }

    @Override
    public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
        throw new UnsupportedOperationException("not needed by WeaponSystemFireTest");
    }
}
