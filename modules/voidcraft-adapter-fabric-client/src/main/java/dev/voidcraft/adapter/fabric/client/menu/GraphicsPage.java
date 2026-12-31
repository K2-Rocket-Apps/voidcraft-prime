package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.client.graphics.GraphicsPreset;
import dev.voidcraft.client.graphics.GraphicsSettings;
import dev.voidcraft.client.graphics.GraphicsTargets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntFunction;
import net.minecraft.network.chat.Component;

/** Graphics settings and their current renderer limitations. */
final class GraphicsPage implements MenuPage {
    private final VoidcraftMenuScreen screen;

    GraphicsPage(VoidcraftMenuScreen screen) { this.screen = screen; }

    private static Component text(String key) {
        return Component.translatable("screen.voidcraft.menu.graphics." + key);
    }

    @Override
    public void build(MenuForm form) {
        GraphicsSettings settings = GraphicsSettingsHolder.get();
        form.heading(text("title"), text("subtitle"));
        form.card(text("preset.card"), () -> {
            List<Component> choices = new ArrayList<>();
            for (GraphicsPreset preset : GraphicsPreset.values()) {
                choices.add(text("preset." + preset.id()));
            }
            form.row(text("preset"), box -> MenuPage.choice(box, choices, settings.selected().ordinal(), index -> {
                GraphicsPreset selected = GraphicsPreset.values()[index];
                GraphicsSettingsHolder.set(selected == GraphicsPreset.CUSTOM
                        ? GraphicsSettingsHolder.get().asCustom() : GraphicsSettings.forPreset(selected)
                                .withLegacyShieldEffects(GraphicsSettingsHolder.get().legacyShieldEffects())
                                .withTerrainLod(GraphicsSettingsHolder.get().terrainLod()));
                screen.rebuild();
            }));
            form.help(text("preset.detail." + settings.selected().id()));
            TreeSet<Integer> widths = new TreeSet<>(List.of(512, 768, 1280, 1920, 2560, 3840));
            widths.add(settings.profile().viewscreenWidth());
            List<Integer> values = List.copyOf(widths);
            List<Component> resolutions = values.stream()
                    .<Component>map(width -> Component.literal(width + " × " + width / 16 * 9)).toList();
            form.row(text("cap.label"), box -> MenuPage.choice(box, resolutions,
                    values.indexOf(settings.profile().viewscreenWidth()), index -> {
                        int width = values.get(index);
                        GraphicsSettingsHolder.set(GraphicsSettingsHolder.get().withViewscreenCap(width,
                                width / 16 * 9));
                        screen.rebuild();
                    }));
            form.help(text("cap.help"));
            form.liveParagraph(2, () -> Component.translatable("screen.voidcraft.menu.graphics.cap.effective",
                    GraphicsSettingsHolder.effective().viewscreenWidth(),
                    GraphicsSettingsHolder.effective().viewscreenHeight()), () -> MenuForm.NOTE);
            form.liveParagraph(3, () -> {
                var slots = dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer.targetStatus();
                String pictures = slots.stream().filter(slot -> slot.ready())
                        .map(slot -> slot.pictureWidth() + " × " + slot.pictureHeight())
                        .collect(java.util.stream.Collectors.joining(", "));
                boolean fallback = slots.stream().anyMatch(slot -> slot.panelId() != 0
                        && slot.allocationLimit() < GraphicsSettingsHolder.effective().viewscreenWidth());
                String state = "off".equalsIgnoreCase(System.getProperty("voidcraft.viewscreen.pass", "on"))
                        ? "disabled" : !dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer.supported()
                        ? "unsupported" : fallback ? "fallback" : pictures.isEmpty() ? "idle" : "active";
                return Component.translatable("screen.voidcraft.menu.graphics.viewscreen." + state, pictures);
            }, () -> MenuForm.NOTE);
            targetChoice(form, "coverage", settings.profile().targets().coveragePercent(),
                    new int[] {50, 75, 100}, "%", value -> currentTargets().withCoveragePercent(value));
            List<Component> shares = List.of(Component.literal("5%"), Component.literal("6%"),
                    Component.literal("7%"), Component.literal("8%"), Component.literal("9%"),
                    Component.literal("10%"));
            int selectedShare = settings.profile().workSharePercent() - 5;
            form.row(text("work"), box -> MenuPage.choice(box, shares, selectedShare, index -> {
                GraphicsSettingsHolder.set(GraphicsSettingsHolder.get().withWorkSharePercent(index + 5));
                screen.rebuild();
            }));
            form.help(text("work.help"));
        });
        form.card(text("detail.card"), () -> {
            GraphicsTargets targets = settings.profile().targets();
            targetChoice(form, "holograms", targets.hologramPixelsPerMetre(), new int[] {600, 900, 1200},
                    " px/m", value -> currentTargets().withHologramPixelsPerMetre(value));
            targetChoice(form, "combat", targets.impactSequences(), new int[] {8, 16, 24}, "",
                    value -> currentTargets().withImpactSequences(value));
            targetChoice(form, "trails", targets.trailPoints(), new int[] {128, 256, 512}, "",
                    value -> currentTargets().withTrailPoints(value));
            targetChoice(form, "shields", targets.shieldEffects(), new int[] {6, 12, 24}, "",
                    value -> currentTargets().withShieldEffects(value));
            targetChoice(form, "hull", targets.hullSparksPerTick(), new int[] {12, 24, 36}, " / tick",
                    value -> currentTargets().withHullSparksPerTick(value));
        });
        form.card(text("terrain.card"), () -> {
            TreeSet<Integer> distances = new TreeSet<>(List.of(0, 32, 64, 96, 128, 192, 256, 384, 512));
            distances.add(settings.terrainLod().chunks());
            List<Integer> values = List.copyOf(distances);
            List<Component> options = values.stream()
                    .map(value -> value == 0 ? text("off") : Component.translatable("options.chunks", value))
                    .toList();
            form.row(text("terrain.distance"), box -> MenuPage.choice(box, options,
                    values.indexOf(settings.terrainLod().chunks()), index -> {
                        GraphicsSettings current = GraphicsSettingsHolder.get();
                        GraphicsSettingsHolder.set(current.withTerrainLod(
                                current.terrainLod().withChunks(values.get(index))));
                        screen.rebuild();
                    }));
            form.help(text("terrain.distance.help"));
            form.liveParagraph(2, dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass::status,
                    () -> MenuForm.NOTE);
            List<Integer> targets = List.of(0, 60, 120, 144);
            List<Component> rates = targets.stream().<Component>map(fps -> fps == 0
                    ? text("off") : Component.translatable("screen.voidcraft.menu.graphics.terrain.fps", fps)).toList();
            form.row(text("terrain.adaptive"), box -> MenuPage.choice(box, rates,
                    targets.indexOf(settings.terrainLod().targetFps()), index -> {
                        GraphicsSettings current = GraphicsSettingsHolder.get();
                        GraphicsSettingsHolder.set(current.withTerrainLod(
                                current.terrainLod().withTargetFps(targets.get(index))));
                        screen.rebuild();
                    }));
            form.help(text("terrain.adaptive.help"));
            if (settings.terrainLod().targetFps() != 0) {
                form.liveParagraph(2, () -> {
                    var budget = dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass.adaptiveBudget();
                    return Component.translatable("screen.voidcraft.menu.graphics.terrain.adaptive.status",
                            budget.cpuPressure(), budget.gpuPressure(), text("terrain.adaptive."
                                    + budget.bottleneck().name().toLowerCase(java.util.Locale.ROOT)));
                }, () -> MenuForm.NOTE);
            }
        });
        // Issue #999: how far away ships are drawn by the far-hull pass, and why they are not when they cannot be.
        form.card(text("ships.card"), () -> {
            var ships = dev.voidcraft.adapter.fabric.client.farhull.ShipLodSettingsStore.get();
            int[] choices = dev.voidcraft.client.farhull.ShipLodSettings.CHOICES;
            List<Component> labels = java.util.Arrays.stream(choices).<Component>mapToObj(km -> km == 0
                    ? text("off") : Component.translatable("screen.voidcraft.menu.graphics.ships.km", km)).toList();
            int selected = java.util.stream.IntStream.range(0, choices.length)
                    .filter(i -> choices[i] == ships.distanceKm()).findFirst().orElse(0);
            form.row(text("ships.distance"), box -> MenuPage.choice(box, labels, selected, chosen -> {
                dev.voidcraft.adapter.fabric.client.farhull.ShipLodSettingsStore.set(
                        new dev.voidcraft.client.farhull.ShipLodSettings(choices[chosen]));
                screen.rebuild();
            }));
            form.help(text("ships.distance.help"));
            form.liveParagraph(2, dev.voidcraft.adapter.fabric.client.farhull.FarHullClient::status,
                    () -> MenuForm.NOTE);
        });
        form.card(text("effects.card"), () -> {
            form.row(text("shield.style"), box -> MenuPage.choice(box,
                    List.of(text("shield.style.plasma"), text("shield.style.legacy")),
                    settings.legacyShieldEffects() ? 1 : 0, index -> {
                        GraphicsSettingsHolder.set(GraphicsSettingsHolder.get()
                                .withLegacyShieldEffects(index == 1));
                        screen.rebuild();
                    }));
            form.help(text("shield.style.help"));
            form.liveParagraph(2, () -> text(GraphicsSettingsHolder.get().legacyShieldEffects()
                    ? "shield.style.status.legacy"
                    : dev.voidcraft.adapter.fabric.client.shield.ShieldPlasmaShaders.loaded()
                    ? "shield.style.status.plasma" : "shield.style.status.fallback"),
                    () -> MenuForm.NOTE);
            form.row(text("motes"), box -> MenuPage.toggle(box, settings.profile().motes(), value -> {
                GraphicsSettingsHolder.set(GraphicsSettingsHolder.get().withMotes(value));
                screen.rebuild();
            }));
            form.help(text("motes.help"));
            form.row(text("sunlight"), box -> MenuPage.toggle(box, settings.profile().sunlight(), value -> {
                GraphicsSettingsHolder.set(GraphicsSettingsHolder.get().withSunlight(value));
                screen.rebuild();
            }));
            form.help(text("sunlight.help"));
            form.liveParagraph(2, () -> Component.translatable("screen.voidcraft.menu.graphics.effective",
                    text(GraphicsSettingsHolder.effective().motes() ? "on" : "off"),
                    text(GraphicsSettingsHolder.effective().sunlight() ? "on" : "off")), () -> MenuForm.NOTE);
            form.liveParagraph(2, () -> text(GraphicsSettingsHolder.effective().shaderFallback()
                    ? "shader.active" : "shader.inactive"), () -> MenuForm.NOTE);
            form.liveParagraph(2, () -> Component.translatable("screen.voidcraft.menu.graphics.reload.status",
                    reloadStatus(GraphicsSettingsHolder.viewReloads()),
                    reloadStatus(GraphicsSettingsHolder.hologramReloads())),
                    () -> MenuForm.NOTE);
            form.liveParagraph(2, () -> text(GraphicsSettingsHolder.saveFailed() ? "save.failed"
                    : GraphicsSettingsHolder.isSaving() ? "save.pending" : "save.ok"),
                    () -> GraphicsSettingsHolder.saveFailed() ? MenuForm.BAD : MenuForm.NOTE);
        });
    }
    private static Component reloadStatus(dev.voidcraft.client.graphics.GraphicsResourceReloads reloads) {
        return text("reload." + reloads.status().name().toLowerCase(java.util.Locale.ROOT));
    }

    private static GraphicsTargets currentTargets() {
        return GraphicsSettingsHolder.get().profile().targets();
    }

    private void targetChoice(MenuForm form, String id, int current, int[] suggestions, String unit,
            IntFunction<GraphicsTargets> update) {
        TreeSet<Integer> all = new TreeSet<>();
        for (int value : suggestions) {
            all.add(value);
        }
        all.add(current);
        List<Integer> values = List.copyOf(all);
        List<Component> options = values.stream().<Component>map(value -> Component.literal(value + unit)).toList();
        form.row(text(id), box -> MenuPage.choice(box, options, values.indexOf(current), index -> {
            GraphicsSettingsHolder.set(GraphicsSettingsHolder.get().withTargets(update.apply(values.get(index))));
            screen.rebuild();
        }));
        form.help(text(id + ".help"));
    }

}
