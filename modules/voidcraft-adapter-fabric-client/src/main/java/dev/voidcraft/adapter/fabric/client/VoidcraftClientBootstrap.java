package dev.voidcraft.adapter.fabric.client;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientNetworking;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertHud;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionAtmosphereClientState;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionClientNetworking;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionHud;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionVentingRenderer;
import dev.voidcraft.adapter.fabric.client.bridge.BridgeReadoutClientNetworking;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.EngineSoundClient;
import dev.voidcraft.adapter.fabric.client.audio.ShipSoundscapeClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.audio.TractorLoopClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.BridgeClientRegistrations;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientNetworking;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.adapter.fabric.client.pointdefense.PointDefenseClientNetworking;
import dev.voidcraft.adapter.fabric.client.pointdefense.PointDefenseClientState;
import dev.voidcraft.adapter.fabric.client.pointdefense.PointDefenseRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.ImpactRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientNetworking;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.PunchThroughRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.TorpedoTrailRenderer;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientNetworking;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeClientState;
import dev.voidcraft.adapter.fabric.client.propulsion.ThrusterPlumeRenderer;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPaging;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientNetworking;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientNetworking;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceHud;
import dev.voidcraft.adapter.fabric.client.shield.ShieldFieldRenderer;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientNetworking;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactHud;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientNetworking;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientNetworking;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientNetworking;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamRenderer;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponBeamRenderer;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientNetworking;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import dev.voidcraft.client.audio.CombatAudio;
import net.minecraft.client.Minecraft;

/**
 * Client entry point.
 *
 * <p>This class lives in the client source set, so Fabric Loom keeps it out of
 * the dedicated server's classpath rather than relying on a runtime environment
 * check. That separation is the point of the file: ADR-0002 split the Fabric
 * transport into server and client modules precisely so a client-only type
 * cannot be classloaded by a dedicated server, and the headless server smoke run
 * is what proves the split holds.</p>
 *
 * <p>ADR-0002 forbids this module {@code net.minecraft.server}. It decodes and
 * encodes client-side transport; it does not decide outcomes.</p>
 */
public final class VoidcraftClientBootstrap implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");

    @Override
    public void onInitializeClient() {
        dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.register();
        dev.voidcraft.adapter.fabric.client.model.StaticMeshModels.register();
        DecompressionClientNetworking.registerAll();
        // Issue #160's decompression presentation: the venting particle renderer and the
        // survival-cue HUD, both reading only what DecompressionClientNetworking above already
        // stored in DecompressionClientState — this is that store's first production reader.
        DecompressionVentingRenderer.registerAll();
        DecompressionHud.registerAll();
        AccessibilityHolder.load();
        SoundSetHolder.load();
        // Issue #161's per-severity cue, with the sample Issue #168 owed it: it follows the viewer, because an
        // alert belongs to the crew member and not to a place on the hull.
        ShipAlertClientState.setSoundSink((cue, kind) -> {
            if (Minecraft.getInstance().level != null) {
                CombatAudioClient.playToViewer(CombatAudio.alert(cue, AccessibilityHolder.get(), SoundSetHolder.get()));
            }
        });
        dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.load();
        dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass.register();
        // Issue #999: far hulls, seen kilometres away in space and over planets, and /voidcraftfar.
        dev.voidcraft.adapter.fabric.client.farhull.FarHullClient.registerAll();
        dev.voidcraft.adapter.fabric.client.farhull.FarHullCommand.registerAll();
        dev.voidcraft.adapter.fabric.client.transporter.TransporterSettingsHolder.load();
        BridgeClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.bugreport.BugRecorderClient.registerAll();
        dev.voidcraft.adapter.fabric.client.profile.ProfileHud.register();
        dev.voidcraft.adapter.fabric.client.orientation.OrientationClientRegistrations.registerAll();
        // The appearance tool: its panel, corners, outline, and the chunk mesher's restyled cells.
        dev.voidcraft.adapter.fabric.client.appearance.AppearanceClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.scenario.DevSettingsNetworking.registerAll();
        dev.voidcraft.adapter.fabric.client.transit.TurboliftClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.seat.SeatClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.hull.HullShapeClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.hangar.HangarClientRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.assembly.AssemblyClient.register();
        // ADR-0173: the repair drones' GeckoLib renderers (Stage 2: the PoC stand).
        dev.voidcraft.adapter.fabric.client.drone.RepairDroneClientRegistrations.registerAll();
        // ADR-0147: the Automation Console's screen and its view channel.
        dev.voidcraft.adapter.fabric.client.automation.AutomationClient.registerAll();
        dev.voidcraft.adapter.fabric.client.navigation.NavMapClient.registerAll();
        dev.voidcraft.adapter.fabric.client.defense.DefenseClient.registerAll();
        dev.voidcraft.adapter.fabric.client.drone.DroneConsoleClient.register();
        dev.voidcraft.adapter.fabric.client.power.PowerPanelClient.register();
        dev.voidcraft.adapter.fabric.client.transporter.TransporterClient.registerAll();
        dev.voidcraft.adapter.fabric.client.transporter.TransportEffects.registerAll();
        dev.voidcraft.adapter.fabric.client.defense.HullFieldClient.registerAll();
        // Issue #683 (E1): committed collisions drawn as bounded particle bursts on the struck hull.
        dev.voidcraft.adapter.fabric.client.collision.CollisionEffectsClient.registerAll();
        dev.voidcraft.adapter.fabric.client.audio.CollisionAudioClient.registerAll();
        dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClientNetworking.registerAll();
        dev.voidcraft.adapter.fabric.client.scenario.ScenarioCaptionClient.registerAll();
        // ADR-0136: Lumen, the ship computer: its channel, the Computer Station screen, the overlay and push-to-talk.
        dev.voidcraft.adapter.fabric.client.computer.LumenClientRegistrations.registerAll();
        // Issue #526: the Voidcraft key on the title screen and the pause menu, which opens the Voidcraft menu: Lumen's
        // setup, before any world, and the client's accessibility switches and controls.
        dev.voidcraft.adapter.fabric.client.menu.VoidcraftMenuRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking.registerAll();
        dev.voidcraft.adapter.fabric.client.ownership.CrewNoticeHud.registerAll();
        // Issue #37: the sky the server projects for this player in the space dimension.
        dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientNetworking.registerAll();
        // Issue #38, ADR-0060 D3: the sky and space background, through the dimension sky hook.
        dev.voidcraft.adapter.fabric.client.space.SpaceSkyRenderer.registerAll();
        // Issue #40: /voidcraftsky, what the last frame did with each planet, moon and star, and why.
        dev.voidcraft.adapter.fabric.client.space.SkyInspectionCommand.registerAll();
        // ADR-0126: black space, cube stars and planets, sunlight on hulls, and drifting dust.
        dev.voidcraft.adapter.fabric.client.space.SpaceDimensionEffects.registerAll();
        // ADR-0176 D7: Luna and Mars without Earth's clouds and sunrise colours.
        dev.voidcraft.adapter.fabric.client.space.PlanetSurfaceEffects.registerAll();
        dev.voidcraft.adapter.fabric.client.space.SpaceShaders.register();
        dev.voidcraft.adapter.fabric.client.space.SpaceSunlightPass.registerAll();
        dev.voidcraft.adapter.fabric.client.space.SpaceMotesRenderer.registerAll();
        net.minecraft.client.gui.screens.MenuScreens.register(
                dev.voidcraft.adapter.fabric.devcommand.ScenarioPickerMenu.menuType(),
                dev.voidcraft.adapter.fabric.client.scenario.ScenarioPickerScreen::new);
        net.minecraft.client.gui.screens.MenuScreens.register(
                dev.voidcraft.adapter.fabric.devcommand.ScenarioCastMenu.menuType(),
                dev.voidcraft.adapter.fabric.client.scenario.ScenarioCastScreen::new);
        net.minecraft.client.gui.screens.MenuScreens.register(
                dev.voidcraft.adapter.fabric.devcommand.DevSettingsMenu.menuType(),
                dev.voidcraft.adapter.fabric.client.scenario.DevSettingsScreen::new);
        ViewscreenRenderer.registerAll();
        // Issue #110's bridge readout channel. The alert list and the station detail a seat is
        // entitled to now arrive as server-scoped bytes rather than being derived here; the
        // receiver stores them and decides nothing.
        BridgeReadoutClientNetworking.registerAll();
        // Issue #161: the ship alert channel and the combat HUD drawn from it. Every console's alert
        // strip reads the same client state.
        ShipAlertClientNetworking.registerAll();
        ShipAlertHud.registerAll();
        // Issue #162's tactical readiness channel: a Tactical seat's own armament report, stored
        // here and drawn by the Tactical console; the receiver decides nothing.
        TacticalReadinessClientNetworking.registerAll();
        dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.registerFleet();
        dev.voidcraft.adapter.fabric.client.tactical.FireResultClientNetworking.registerAll();
        // Issue #716: the flak turret, laid and recoiled from the server's shots.
        dev.voidcraft.adapter.fabric.client.weapon.FlakTurretClient.registerAll();
        dev.voidcraft.adapter.fabric.client.match.MatchResultsClientNetworking.registerAll();
        // Issue #41, ADR-0170 D7: a planet crossing's stage, work and any refusal, from the server's records.
        dev.voidcraft.adapter.fabric.client.planet.PlanetTransitionClient.registerAll();
        // Issue #43, ADR-0171 D9: the warp drive's HUD strip, the sky's tunnel and the outside flashes.
        dev.voidcraft.adapter.fabric.client.warp.WarpClient.registerAll();
        // ADR-0187: the slipstream chase's cues and the Helm's chase page, stored for the look to read.
        dev.voidcraft.adapter.fabric.client.warp.WarpChaseClient.registerAll();
        // Issue #43: look at a star or planet and press N to sight it for the Helm's star map.
        dev.voidcraft.adapter.fabric.client.navigation.CelestialSighting.registerAll();
        // The whole-ship systems display (ADR-0061): a Captain seat's own hull, stored here and
        // drawn by the Captain's console; the receiver decides nothing.
        ShipSystemsClientNetworking.registerAll();
        ShieldImpactClientNetworking.registerAll();
        ShieldFieldRenderer.registerAll();
        ShieldImpactHud.registerAll();
        // Issue #158's hull-impact channel: the receiver feeds the capped effect store and spawns
        // one bounded spark/debris burst per committed hit; a Damage Control seat's region/system
        // readout is formatted by ScienceHud from the same store's last entitled payload.
        HullImpactClientNetworking.registerAll();
        // ADR-0108 Amendment 2: a torpedo or missile through the shield face it broke, beside the hull impacts.
        dev.voidcraft.adapter.fabric.client.projectile.PunchThroughClientNetworking.registerAll();
        WeaponFireClientNetworking.registerAll();
        WeaponBeamRenderer.registerAll();
        // ADR-0149: handheld phasers: trigger and keys, beams, impacts, HUD, settings, the armory rack's screen.
        dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponClient.registerAll();
        // Issue #157's exhaust channel. The receiver holds the authoritative per-actuator set and
        // the renderer draws it; neither derives a burn from this client's own velocity or input.
        ThrusterPlumeClientNetworking.registerAll();
        ThrusterPlumeRenderer.registerAll();
        // ADR-0073's tractor beam channel: the receiver holds each ship's authoritative beams and plays
        // the latch and break cues the store reports; the renderer draws the same store.
        TractorBeamClientNetworking.registerAll();
        // Tractor v2: every emitter's phase and progress, and the group events the cinematic cuts on.
        dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState.registerAll();
        TractorBeamRenderer.registerAll();
        // Issue #26's guided-weapon channels. ProjectileBroadcast gates every send on
        // ServerPlayNetworking.canSend, which is true only once a client has declared a receiver on
        // the channel, so this registration is what makes the server-side presentation chain reach
        // anybody at all.
        ProjectileClientNetworking.registerAll();
        // Issue #153 draws what that store holds: the renderer ADR-0036 Decision 1 named as
        // deferred follow-up. Registered after the receivers for the same reason the beam renderer
        // is — a renderer with no store behind it draws nothing.
        ProjectileRenderer.registerAll();
        // Issue #154's exhaust trail and launch flash: the receivers above already feed
        // ProjectileClientState's trail and launch-flash stores, so this is only the draw side.
        TorpedoTrailRenderer.registerAll();
        // Issue #155's layered impact presentation: flash, spark/debris, explosion, and residue for
        // a hull hit or a fizzled miss. ProjectileClientNetworking above already feeds
        // ProjectileClientState's impact-effect store on every IMPACT/MISS causal event, so this is
        // only the draw side, exactly like the trail renderer above it.
        ImpactRenderer.registerAll();
        PunchThroughRenderer.registerAll();
        // ADR-0151: Nullstar flash, shockwave ring and sampled break particles.
        dev.voidcraft.adapter.fabric.client.projectile.NullstarClientNetworking.registerAll();
        dev.voidcraft.adapter.fabric.client.projectile.NullstarRenderer.registerAll();
        // Issue #156's point-defense fire channel and the renderer that draws its tracers and the
        // kill flash a committed interception leaves. Same rule as the channels above: the server
        // sends only to a client that has declared a receiver, so this is what makes a mount's fire
        // visible to anybody. The flashes come from ProjectileClientNetworking's own store above.
        PointDefenseClientNetworking.registerAll();
        PointDefenseRenderer.registerAll();
        // Issue #35's Science publication path: the receiver holds this player's own last-received
        // picture and the HUD only formats it, mirroring ShieldImpactClientNetworking/ShieldImpactHud's
        // own split between decoding and presentation.
        ScienceClientNetworking.registerAll();
        // ADR-0066: the bridge tactical picture a main viewscreen draws its reticle and target
        // read-out from — the Tactical seat's own picture, sent only to players near a live screen.
        TacticalPictureClientNetworking.registerAll();
        ScienceHud.registerAll();
        // Issue #164: the key that turns the tactical plot's legend to its next page.
        ContactPlotPaging.registerAll();
        dev.voidcraft.adapter.fabric.client.sensor.HudLayout.registerAll();
        // Task #34 (ADR-0099): the Helm's flight view and its keys, listed under Controls.
        dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView.register();
        // Issue #168's audio: the one-shot playback helper (rate limit and reset), and ADR-0189's
        // engine sounds, which read the same plume store the exhaust renderer draws from.
        CombatAudioClient.registerAll();
        ShipSoundscapeClient.registerAll();
        EngineSoundClient.registerAll();
        TractorLoopClient.registerAll();
        dev.voidcraft.adapter.fabric.client.audio.TractorSoundClient.registerAll();
        // ADR-0152 Amendment 17: a transporter core's hum, scan and charge, and a part's failure spark.
        dev.voidcraft.adapter.fabric.client.audio.TransporterLoopClient.registerAll();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null) {
                ViewscreenRenderer.close();
            }
            // Issue #149's dimension-change leg. Fabric publishes no client dimension-change event,
            // and neither ClientPlayConnectionEvents callback fires when a portal or an /execute in
            // swaps Minecraft.level for a new instance — so the change is detected here, by
            // identity.
            //
            // Being first in this handler buys less than it looks: the store's only writer is
            // drained by Minecraft.runAllTasks() before the tick loop, and a frame can render
            // between ticks, so a level swap can be drawn once before this sees it. What actually
            // keeps that frame clean is WeaponBeamRenderer skipping any tracer whose ship id the
            // new level does not have — this reset is what stops it lingering afterwards.
            WeaponFireClientState.observeLevel(client.level);
            ShieldImpactClientState.observeLevel(client.level);
            ShieldImpactClientState.advanceTick();
            ShieldImpactClientState.pruneAbsentShips(client.level);
            HullImpactClientState.advanceTick();
            WeaponFireClientState.advanceTick();
            // False on a client tick that did not complete a projectile clock tick, which only
            // happens while the server's developer timescale is below 1.0 (ADR-0059): a trail point
            // is laid per clock tick, so a slowed round leaves the trail it leaves at 1.0.
            boolean projectileClockTicked = ProjectileClientState.advanceTick();
            if (projectileClockTicked && client.player != null) {
                // Issue #154's trail emission: per tick, not per frame, and needing the viewer's
                // position to resolve each round's distance-based level of detail, which is why it
                // is not folded into ProjectileClientState.advanceTick() above.
                ProjectileClientState.emitTrailPoints(
                        client.player.getX(), client.player.getY(), client.player.getZ());
            }
            PointDefenseClientState.advanceTick();
            ThrusterPlumeClientState.advanceTick();
            TractorBeamClientState.advanceTick();
            dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState.advanceTick();
            // Issue #163's lock animation: eases displayed values towards published ones and
            // nothing else. It cannot change a lock; only a received report does.
            ScienceClientState.advanceTick();
            TacticalPictureClientState.advanceTick(AccessibilityHolder.get());
            CombatAudioClient.advanceTick();
            // Issue #161: the alert board's clock stops while a singleplayer game is paused, because
            // the server's does, and an event alert counted down on a client clock that kept running
            // would expire while the server still held it.
            if (!client.isPaused()) {
                ShipAlertClientState.advanceTick(client.player == null
                        ? Optional.empty()
                        : ShieldImpactClientState.aboard(client.player));
            }
            EngineSoundClient.tick(client);
            ShipSoundscapeClient.tick(client);
            TractorLoopClient.tick(client);
            dev.voidcraft.adapter.fabric.client.audio.TractorSoundClient.tick(client);
            // Issue #160's venting presentation: advances the particle budget's own tick clock and
            // spawns this tick's directional venting particles for every ship with known
            // decompression state, reading DecompressionClientState fresh each tick so a sealed or
            // finished breach simply stops producing particles.
            DecompressionAtmosphereClientState.advanceTick();
            DecompressionVentingRenderer.tick(client);
        });
        LOGGER.info("Voidcraft Prime baseline initialised on the client entry point. "
                + "Bridge console screens, the shield impact renderer, the weapon beam renderer, "
                + "the thruster exhaust renderer, the Science console readout, and the "
                + "guided-weapon presentation receivers, projectile renderer, layered impact "
                + "renderer, and the point-defense tracer receiver and renderer are registered.");
    }
}
