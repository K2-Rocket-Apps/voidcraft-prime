package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;

/** What a break-in goes by, from the running game. */
final class WarpBreachSight implements WarpBreach.Sight {

    @Override
    public List<WarpBreachCues.View> views(long now) {
        return WarpChaseClient.cues().views(now);
    }

    @Override
    public boolean transit() {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.level != null && client.player != null
                && WarpClient.visuals().current().state() == Warp.State.TRANSIT;
    }

    @Override
    public WarpCamera.Act act(long now) {
        return WarpCamera.on() ? WarpCamera.act(now) : WarpCamera.Act.UNDER_WAY;
    }

    @Override
    public Warp.Kind way() {
        return WarpClient.visuals().way();
    }

    @Override
    public long aboard() {
        return WarpHold.aboard(Minecraft.getInstance().player).orElse(-1L);
    }

    @Override
    public Optional<WarpHull> hull(long id) {
        return WarpHull.of(Minecraft.getInstance().level, id, true);
    }

    @Override
    public List<Long> broken() {
        return WarpMates.broken();
    }

    @Override
    public List<Long> formation() {
        return WarpMates.formation();
    }

    @Override
    public long host() {
        return WarpMates.host();
    }

    @Override
    public boolean hides(long id) {
        return ClientShips.engine().hides(id);
    }

    @Override
    public boolean calm() {
        return AccessibilityHolder.get().motionReduced();
    }

    @Override
    public WarpShots.Flock flock(WarpHull own, long now) {
        return WarpMates.flock(own, now);
    }

    @Override
    public WarpShots.Angle watched(long now) {
        return WarpCamera.on() && WarpCamera.transit(now) ? WarpCamera.angle() : null;
    }

    @Override
    public double aspect() {
        return WarpCamera.aspect();
    }
}
