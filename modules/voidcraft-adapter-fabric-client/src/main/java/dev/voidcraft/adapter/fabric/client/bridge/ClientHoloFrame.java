package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Gathers a holographic frame outside the Tactical console (Issue #505): for the standing combat HUD's miniature
 * holotank and the Science console's target card. It reads what the console reads for the parts they draw: this
 * player's Science report and locks, their ship's readiness report and fire results, the transform this client renders
 * her with, and the target page's own fold of the designated contact. It keeps the report it last decoded, so a frame
 * between reports decodes nothing.
 */
final class ClientHoloFrame {

    private ScienceProjection decoded;
    private OverlayContacts contacts = OverlayContacts.EMPTY;

    /**
     * @param graphics the surface's graphics, its pose in the surface's own units
     * @param minecraft the client
     * @param unit real pixels per surface unit
     * @param config the viewer's settings
     * @param tank the surface's own tank state, whose motion, trails and fire effects this frame advances
     * @param uses what the surface draws, so nothing else is gathered for it
     * @return the frame
     */
    TacticalHoloFrame gather(GuiGraphics graphics, Minecraft minecraft, double unit, AccessibilityConfig config,
            HoloTank tank, Uses uses) {
        return gather(graphics, minecraft, unit, config, tank, uses, Source.SEAT);
    }

    /**
     * @param source whose picture: this player's own seat's, or their ship's Tactical seat's as it is sent to the crew
     *     aboard (ADR-0066)
     * @return the frame
     */
    TacticalHoloFrame gather(GuiGraphics graphics, Minecraft minecraft, double unit, AccessibilityConfig config,
            HoloTank tank, Uses uses, Source source) {
        TacticalHoloFrame f = new TacticalHoloFrame();
        f.pen = new HoloPen(graphics, minecraft.font, unit, minecraft.getWindow().getGuiScale());
        f.nowMs = Util.getMillis();
        f.config = config;
        f.boot = 1.0;
        f.motion = tank.motion;
        f.trails = tank.trails;
        Optional<Long> carrying = minecraft.player == null ? Optional.empty()
                : VsClientShipTransforms.shipCarrying(minecraft.player);
        f.science = source == Source.SEAT ? ScienceClientState.current() : shipPicture(carrying);
        ScienceProjection current = f.science.orElse(null);
        if (current != decoded) {
            decoded = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
            tank.trails.observe(contacts);
        }
        f.contacts = contacts;
        f.locks = source == Source.SEAT ? ScienceClientState.locks()
                : dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState.locks();
        List<Readout> readouts = new ArrayList<>(f.locks.size());
        for (int index = 0; index < f.locks.size(); index++) {
            readouts.add(f.locks.track(index).readout());
        }
        f.readouts = readouts;
        f.reportHeldTicks = source == Source.SEAT ? ScienceClientState.ticksSinceReport()
                : dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState.ticksSincePicture();
        f.ship = carrying;
        f.readiness = f.ship.flatMap(TacticalReadinessClientState::report);
        f.latest = f.ship.flatMap(FireResultClientState::latest);
        if (uses == Uses.TARGET_CARD) {
            Window window = new Window(minecraft);
            Optional<ViewPose> pose = CameraViewPose.of(minecraft, window.width, window.height);
            Optional<TargetStatus.Viewpoint> eye = pose.map(p -> new TargetStatus.Viewpoint(p.eyeX(), p.eyeY(),
                    p.eyeZ(), p.observerVelocityKnown(), p.observerVelocityX(), p.observerVelocityY(),
                    p.observerVelocityZ()));
            f.target = TargetPageModel.of(f.science, readouts, eye, f.reportHeldTicks);
            // Ranges from the operator's eye, as the Target page words them; her own hull is not drawn on a card.
            if (minecraft.player != null) {
                f.ownX = minecraft.player.getX();
                f.ownY = minecraft.player.getEyeY();
                f.ownZ = minecraft.player.getZ();
            }
        } else {
            TacticalHoloScreen.ownShip(minecraft, f);
        }
        for (OverlayContact contact : contacts.contacts()) {
            if (contact.selected()) {
                f.designated = contact;
                f.lock = contact.lock().orElse(LockState.UNLOCKED);
                f.lockProgress = contact.lockProgressPermille() / 1000.0;
            }
        }
        for (int index = 0; index < f.locks.size(); index++) {
            LockTracker.Track track = f.locks.track(index);
            if (f.designated != null && track.readout().contact().equals(f.designated.token())
                    && f.lock == LockState.ACQUIRING) {
                f.lockProgress = Math.max(0.0, Math.min(1.0, track.shownProgress()));
            }
        }
        long token = f.designated == null ? ReticleMotion.NONE : f.designated.token().value();
        tank.motion.update(token, f.lock, f.nowMs);
        // The HUD's tank keeps north where it was: its legend words bearings north-up, and a corner of the screen
        // that swings with every designation would be read as the contacts moving.
        tank.observe(f);
        return f;
    }

    /** @return the ship's Tactical seat's picture as this client was sent it, while somebody is seated there */
    static Optional<ScienceProjection> shipPicture(Optional<Long> ship) {
        return ship.flatMap(dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState::pictureFor)
                .filter(dev.voidcraft.contract.sensor.TacticalPictureProjection::manned)
                .map(dev.voidcraft.contract.sensor.TacticalPictureProjection::picture);
    }

    /** Whose picture a frame is gathered from. */
    enum Source {
        /** This player's own seat's report. */
        SEAT,
        /** The ship's Tactical seat's picture, as it is sent to the crew aboard (ADR-0066). */
        SHIP_TACTICAL
    }

    /** What a surface draws from the frame. */
    enum Uses {
        /** A holotank: her own hull and every contact, placed. */
        TANK,
        /** The designated contact's card: the Target page's fold of it, and no hull of her own. */
        TARGET_CARD
    }

    /** The window's size in GUI pixels, which the camera's view pose is taken at. */
    private record Window(int width, int height) {
        Window(Minecraft minecraft) {
            this(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
        }
    }
}
