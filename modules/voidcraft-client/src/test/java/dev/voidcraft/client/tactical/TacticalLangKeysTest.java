package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: every key the Tactical presentation can build from an enum has a string, so no
 * value on the console ever renders as its own key. Literal keys are checked from source by
 * {@code ConsoleScreenLiteralsTest}; this covers the ones assembled from enum names.
 */
class TacticalLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                TacticalLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    @DisplayName("every enum-built Tactical key has a string")
    void everyEnumBuiltKeyHasAString() throws IOException {
        List<String> keys = new ArrayList<>();
        for (TacticalSection.Id id : TacticalSection.Id.values()) {
            keys.add(id.titleKey());
        }
        for (UnknownReason reason : UnknownReason.values()) {
            keys.add(reason.tagKey());
        }
        // ADR-0135 Amendment 2: the radar's rows name every lock state but released, which is left off.
        for (dev.voidcraft.model.lock.LockState state : dev.voidcraft.model.lock.LockState.values()) {
            if (state != dev.voidcraft.model.lock.LockState.RELEASED) {
                keys.add(key("voidcraft.tactical.radar.lock", state));
            }
        }
        // The caption names what is up the disc, both ways the screen builds it.
        for (dev.voidcraft.client.tactical.PlotRadar.Up up : dev.voidcraft.client.tactical.PlotRadar.Up.values()) {
            keys.add(key("voidcraft.tactical.radar.caption", up));
        }
        for (ScanTier tier : ScanTier.values()) {
            keys.add(key("voidcraft.tactical.tier", tier));
        }
        for (SubsystemClass subsystem : SubsystemClass.values()) {
            keys.add(key("voidcraft.tactical.subsystem", subsystem));
        }
        for (WeaponKind kind : WeaponKind.values()) {
            keys.add(key("voidcraft.tactical.weapon_kind", kind));
        }
        for (MunitionKind kind : MunitionKind.values()) {
            keys.add(key("voidcraft.tactical.munition", kind));
        }
        for (FireOutcome outcome : FireOutcome.values()) {
            keys.add(key("voidcraft.fire.outcome", outcome));
        }
        for (PowerFeed feed : PowerFeed.values()) {
            keys.add(key("voidcraft.tactical.power", feed));
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            keys.add(key("voidcraft.tactical.region_short", region));
        }
        for (AlertSource source : AlertSource.values()) {
            keys.add(key("voidcraft.tactical.alert_source", source));
        }
        for (ShieldAlarmCause cause : ShieldAlarmCause.values()) {
            keys.add(key("voidcraft.tactical.alert_cause.shields", cause));
        }
        // BridgeAlertSystem's two shield causes that are not ShieldAlarmCause constants.
        keys.add("voidcraft.tactical.alert_cause.shields.collapse");
        keys.add("voidcraft.tactical.alert_cause.shields.trip");
        for (int band = 0; band < 5; band++) {
            keys.add("voidcraft.tactical.uncertainty." + band);
        }
        // ADR-0063 D13: the shield colour control names every colour, and says UNKNOWN before a report.
        for (ShieldColour colour : ShieldColour.values()) {
            keys.add(ShieldColourControl.nameKey(colour));
        }
        keys.add(ShieldColourControl.LABEL_KEY);
        keys.add(ShieldColourControl.TOOLTIP_KEY);
        keys.add(ShieldColourControl.TOOLTIP_UNKNOWN_KEY);
        keys.add(ShieldColourControl.UNKNOWN_KEY);
        // ADR-0119's page tabs name every page, and each tab's tooltip names its number key.
        for (TacticalPage page : TacticalPage.values()) {
            keys.add(page.nameKey());
        }
        keys.add(TacticalPage.TAB_TOOLTIP_KEY);
        // ADR-0135's target viewport captions.
        for (TargetViewportCaption caption : TargetViewportCaption.values()) {
            keys.add(caption.key());
        }
        // Issue #276's Tractor page: every state, fault, alarm and key word it builds from an enum.
        for (TractorFaultCode fault : TractorFaultCode.values()) {
            keys.add(key("voidcraft.tactical.tractor.fault", fault));
        }
        for (ThermalAlarmLevel alarm : ThermalAlarmLevel.values()) {
            keys.add(key("voidcraft.tactical.tractor.alarm", alarm));
        }
        for (TractorMode mode : List.of(TractorMode.HOLD,
                TractorMode.PULL, TractorMode.PUSH)) {
            keys.add(key("voidcraft.tactical.tractor.state", mode));
            keys.add(key("voidcraft.tactical.tractor.does", mode));
        }
        for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
            keys.add(key("voidcraft.tactical.tractor.key", kind));
        }
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (String key : keys) {
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "Tactical keys with no string: " + missing);
    }

    private static String key(String prefix, Enum<?> constant) {
        return prefix + "." + constant.name().toLowerCase(Locale.ROOT);
    }
}
