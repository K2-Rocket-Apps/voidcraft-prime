package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.transporter.TransporterSettingsHolder;
import dev.voidcraft.client.transporter.TransporterVisualSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import net.minecraft.network.chat.Component;

/**
 * The client's Transporter settings (plan section 14.6): effect intensity, reduced flashes and motion, particle
 * density, the first-person effect and a colour-safe palette. The accessibility page's own switches reduce flashes and
 * motion and make the palette colour-safe whatever this page says. A change applies at once.
 */
final class TransporterPage implements MenuPage {

    @Override
    public void build(MenuForm form) {
        TransporterVisualSettings settings = TransporterSettingsHolder.get();
        form.heading(Component.translatable("screen.voidcraft.menu.transporter.title"),
                Component.translatable("screen.voidcraft.menu.transporter.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.transporter.card.effects"), () -> {
            List<Component> intensities = new ArrayList<>();
            for (TransporterVisualSettings.Intensity each : TransporterVisualSettings.Intensity.values()) {
                intensities.add(Component.translatable(intensityKey(each)));
            }
            form.row(Component.translatable("screen.voidcraft.menu.transporter.intensity"), box -> MenuPage.choice(box,
                    intensities, settings.intensity().ordinal(), chosen -> with(old -> new TransporterVisualSettings(
                            TransporterVisualSettings.Intensity.values()[chosen], old.reducedFlashes(),
                            old.reducedMotion(), old.particleDensity(), old.firstPerson(), old.colourSafe()))));
            form.help(Component.translatable("screen.voidcraft.menu.transporter.intensity.help"));
            List<Component> densities = new ArrayList<>();
            int selected = 0;
            for (int i = 0; i < TransporterVisualSettings.DENSITIES.length; i++) {
                densities.add(Component.literal(TransporterVisualSettings.DENSITIES[i] + "%"));
                if (TransporterVisualSettings.DENSITIES[i] == settings.particleDensity()) {
                    selected = i;
                }
            }
            int density = selected;
            form.row(Component.translatable("screen.voidcraft.menu.transporter.particles"), box -> MenuPage.choice(box,
                    densities, density, chosen -> with(old -> new TransporterVisualSettings(old.intensity(),
                            old.reducedFlashes(), old.reducedMotion(), TransporterVisualSettings.DENSITIES[chosen],
                            old.firstPerson(), old.colourSafe()))));
            form.help(Component.translatable("screen.voidcraft.menu.transporter.particles.help"));
        });
        form.card(Component.translatable("screen.voidcraft.menu.transporter.card.comfort"), () -> {
            toggle(form, "flashes", settings.reducedFlashes(), on -> with(old -> new TransporterVisualSettings(
                    old.intensity(), on, old.reducedMotion(), old.particleDensity(), old.firstPerson(),
                    old.colourSafe())));
            toggle(form, "motion", settings.reducedMotion(), on -> with(old -> new TransporterVisualSettings(
                    old.intensity(), old.reducedFlashes(), on, old.particleDensity(), old.firstPerson(),
                    old.colourSafe())));
            toggle(form, "first_person", settings.firstPerson(), on -> with(old -> new TransporterVisualSettings(
                    old.intensity(), old.reducedFlashes(), old.reducedMotion(), old.particleDensity(), on,
                    old.colourSafe())));
            toggle(form, "colour", settings.colourSafe(), on -> with(old -> new TransporterVisualSettings(
                    old.intensity(), old.reducedFlashes(), old.reducedMotion(), old.particleDensity(),
                    old.firstPerson(), on)));
        });
    }

    private static String intensityKey(TransporterVisualSettings.Intensity intensity) {
        return "screen.voidcraft.menu.transporter.intensity" + "." + intensity.name().toLowerCase(Locale.ROOT);
    }

    private static void toggle(MenuForm form, String id, boolean on, java.util.function.Consumer<Boolean> changed) {
        form.row(Component.translatable("screen.voidcraft.menu.transporter." + id), box -> MenuPage.toggle(box, on,
                changed));
        form.help(Component.translatable("screen.voidcraft.menu.transporter." + id + ".help"));
    }

    private static void with(UnaryOperator<TransporterVisualSettings> change) {
        TransporterSettingsHolder.set(change.apply(TransporterSettingsHolder.get()));
    }
}
