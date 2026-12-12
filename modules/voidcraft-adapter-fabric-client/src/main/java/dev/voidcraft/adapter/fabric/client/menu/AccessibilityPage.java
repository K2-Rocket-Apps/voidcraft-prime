package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.audio.CollisionAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.collision.CollisionClientSettings;
import java.util.function.UnaryOperator;
import net.minecraft.network.chat.Component;

/**
 * The client's accessibility switches ({@link AccessibilityConfig}, {@code config/voidcraft-accessibility.json}), each
 * with what it changes: reduced motion and flashing, the shield impact's jolt, the colour-safe palette, text labels on
 * alerts, and the volume of Voidcraft's own sounds. Every one is a gate a real effect reads; a change applies at once.
 */
final class AccessibilityPage implements MenuPage {

    @Override
    public void build(MenuForm form) {
        AccessibilityConfig config = AccessibilityHolder.get();
        form.heading(Component.translatable("screen.voidcraft.menu.access.title"),
                Component.translatable("screen.voidcraft.menu.access.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.access.card.motion"), () -> {
            toggle(form, "motion", config.motionReduced(), on -> with(old -> new AccessibilityConfig(on,
                    old.flashReduced(), old.shakeReduced(), old.volumeScale(), old.colorSafePalette(),
                    old.textAlternatives())));
            toggle(form, "flash", config.flashReduced(), on -> with(old -> new AccessibilityConfig(old.motionReduced(),
                    on, old.shakeReduced(), old.volumeScale(), old.colorSafePalette(), old.textAlternatives())));
            toggle(form, "shake", config.shakeReduced(), on -> with(old -> new AccessibilityConfig(old.motionReduced(),
                    old.flashReduced(), on, old.volumeScale(), old.colorSafePalette(), old.textAlternatives())));
        });
        form.card(Component.translatable("screen.voidcraft.menu.access.card.colour"), () -> {
            toggle(form, "colour", config.colorSafePalette(), on -> with(old -> new AccessibilityConfig(
                    old.motionReduced(), old.flashReduced(), old.shakeReduced(), old.volumeScale(), on,
                    old.textAlternatives())));
            toggle(form, "labels", config.textAlternatives(), on -> with(old -> new AccessibilityConfig(
                    old.motionReduced(), old.flashReduced(), old.shakeReduced(), old.volumeScale(),
                    old.colorSafePalette(), on)));
        });
        form.card(Component.translatable("screen.voidcraft.menu.access.card.sound"), () -> {
            form.row(Component.translatable("screen.voidcraft.menu.access.volume"), box -> new HoloSlider(box.x(),
                    box.y(), box.width(), box.height(), config.volumeScale(), value -> Component.literal(
                            Math.round(value * 100) + "%"), value -> {
                                double volume = Math.round(value * 100) / 100.0;
                                with(old -> new AccessibilityConfig(old.motionReduced(), old.flashReduced(),
                                        old.shakeReduced(), volume, old.colorSafePalette(), old.textAlternatives()));
                            }));
            form.help(Component.translatable("screen.voidcraft.menu.access.volume.help"));
            CollisionClientSettings collision = CollisionAudioClient.settings();
            form.row(Component.translatable("screen.voidcraft.menu.access.collision_volume"), box -> new HoloSlider(
                    box.x(), box.y(), box.width(), box.height(), collision.volume(), value -> Component.literal(
                            Math.round(value * 100) + "%"), value -> CollisionAudioClient.settings(
                                    new CollisionClientSettings(Math.round(value * 100) / 100.0,
                                            CollisionAudioClient.settings().shake()))));
            form.help(Component.translatable("screen.voidcraft.menu.access.collision_volume.help"));
            form.row(Component.translatable("screen.voidcraft.menu.access.collision_shake"), box -> new HoloSlider(
                    box.x(), box.y(), box.width(), box.height(), collision.shake(), value -> Component.literal(
                            value < 0.005 ? "0% (off)" : Math.round(value * 100) + "%"), value -> CollisionAudioClient
                                    .settings(new CollisionClientSettings(CollisionAudioClient.settings().volume(),
                                            Math.round(value * 100) / 100.0))));
            form.help(Component.translatable("screen.voidcraft.menu.access.collision_shake.help"));
            toggle(form, "classic_sounds", SoundSetHolder.get() == SoundSet.CLASSIC,
                    on -> SoundSetHolder.set(on ? SoundSet.CLASSIC : SoundSet.RECORDED));
        });
    }

    private static void toggle(MenuForm form, String id, boolean on, java.util.function.Consumer<Boolean> changed) {
        form.row(Component.translatable("screen.voidcraft.menu.access." + id), box -> MenuPage.toggle(box, on,
                changed));
        form.help(Component.translatable("screen.voidcraft.menu.access." + id + ".help"));
    }

    private static void with(UnaryOperator<AccessibilityConfig> change) {
        AccessibilityHolder.set(change.apply(AccessibilityHolder.get()));
    }
}
