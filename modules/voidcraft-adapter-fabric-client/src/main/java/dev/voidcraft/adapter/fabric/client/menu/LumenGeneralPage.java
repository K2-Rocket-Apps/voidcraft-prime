package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.agent.Persona;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.menu.MenuSection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Lumen's General page: whether its AI is on, what it calls itself, how it addresses the player, its tone and the
 * player's standing instructions, whether it says alerts aloud, and whether the conversation is kept (ADR-0136 D12).
 *
 * <p><b>AI on or off.</b> Off is the typed console only. Turning it on returns to the source the player last used this
 * session, or else to the one already set up (a downloaded local model, or a cloud provider they consented to), or
 * else opens the AI page to choose one: Lumen's AI is never switched to a source that cannot answer.
 */
final class LumenGeneralPage implements MenuPage {

    /** The source the player turned AI off from this session. */
    private static LumenSettings.Mode lastSource;

    private final VoidcraftMenuScreen screen;
    private HoloTextField name;
    private HoloTextField address;
    private HoloTextField notes;

    LumenGeneralPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        LumenSettings settings = LumenClient.get().settings();
        Persona persona = settings.persona();
        form.heading(Component.translatable("screen.voidcraft.menu.general.title"),
                Component.translatable("screen.voidcraft.menu.general.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.general.card.ai"), () -> {
            boolean on = settings.mode() != LumenSettings.Mode.CONSOLE_ONLY;
            form.row(Component.translatable("screen.voidcraft.menu.general.ai"),
                    box -> MenuPage.toggle(box, on, this::ai));
            form.help(on ? Component.translatable("screen.voidcraft.menu.general.ai.on", source(settings))
                    : Component.translatable("screen.voidcraft.menu.general.ai.off"));
        });
        form.card(Component.translatable("screen.voidcraft.menu.general.card.persona"), () -> {
            name = form.row(Component.translatable("screen.voidcraft.lumen_settings.name"), box -> MenuPage.field(
                    form.font(), box, Persona.MAX_NAME_CHARS, persona.name(),
                    Component.translatable("screen.voidcraft.menu.general.name.hint")));
            address = form.row(Component.translatable("screen.voidcraft.lumen_settings.address"),
                    box -> MenuPage.field(form.font(), box, Persona.MAX_NAME_CHARS, persona.address(),
                            Component.translatable("screen.voidcraft.menu.general.address.hint")));
            List<Component> tones = new ArrayList<>();
            for (Persona.Tone tone : Persona.Tone.values()) {
                tones.add(Component.translatable("screen.voidcraft.lumen_settings.tone." + tone.id()));
            }
            form.row(Component.translatable("screen.voidcraft.lumen_settings.tone"), box -> MenuPage.choice(box, tones,
                    persona.tone().ordinal(), index -> {
                        keep();
                        Persona now = LumenClient.get().settings().persona();
                        save(LumenClient.get().settings().withPersona(new Persona(now.name(),
                                Persona.Tone.values()[index], now.address(), now.notes())));
                    }));
            notes = form.row(Component.translatable("screen.voidcraft.lumen_settings.notes"), box -> MenuPage.field(
                    form.font(), box, Persona.MAX_NOTES_CHARS, persona.notes(),
                    Component.translatable("screen.voidcraft.menu.general.notes.hint")));
            form.help(Component.translatable("screen.voidcraft.menu.general.notes.help"));
        });
        form.card(Component.translatable("screen.voidcraft.menu.general.card.habits"), () -> {
            form.row(Component.translatable("screen.voidcraft.lumen_settings.alerts"), box -> MenuPage.toggle(box,
                    settings.proactiveAlerts(), on -> save(LumenClient.get().settings().withProactiveAlerts(on))));
            form.help(Component.translatable("screen.voidcraft.menu.general.alerts.help"));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.history"), box -> MenuPage.toggle(box,
                    settings.keepHistory(), on -> save(LumenClient.get().settings().withKeepHistory(on))));
            form.help(Component.translatable("screen.voidcraft.menu.general.history.help"));
        });
        form.paragraph(Component.translatable("screen.voidcraft.menu.local_only"), MenuForm.NOTE);
    }

    private void ai(boolean on) {
        keep();
        LumenSettings settings = LumenClient.get().settings();
        if (!on) {
            lastSource = settings.mode();
            save(settings.withMode(LumenSettings.Mode.CONSOLE_ONLY));
            screen.rebuild();
            return;
        }
        Optional<LumenSettings.Mode> next = Optional.ofNullable(lastSource).or(() -> ready(settings));
        if (next.isEmpty()) {
            screen.say(Component.translatable("screen.voidcraft.menu.general.ai.choose"), MenuForm.WARN);
            screen.show(MenuSection.LUMEN_AI);
            return;
        }
        save(settings.withMode(next.get()));
        screen.rebuild();
    }

    /** @return a source already set up: a downloaded local model, or a cloud provider the player consented to */
    private static Optional<LumenSettings.Mode> ready(LumenSettings settings) {
        Optional<LumenServices.LocalRuntime> local = LumenClient.get().local();
        boolean downloaded = local.map(runtime -> runtime.models().stream().anyMatch(model ->
                model.id().equals(settings.local().model()) && model.downloadBytes() == 0)).orElse(false);
        if (downloaded) {
            return Optional.of(LumenSettings.Mode.LOCAL);
        }
        return settings.consentedTo(settings.cloud().provider()) ? Optional.of(LumenSettings.Mode.CLOUD)
                : Optional.empty();
    }

    /**
     * @param settings the settings
     * @return where answers come from now, in words
     */
    static Component source(LumenSettings settings) {
        return switch (settings.mode()) {
            case CONSOLE_ONLY -> Component.translatable("screen.voidcraft.lumen_settings.mode.console_only");
            case LOCAL -> Component.translatable("screen.voidcraft.menu.source.local", settings.local().model());
            case CLOUD -> Component.translatable("screen.voidcraft.menu.source.cloud",
                    LumenCloudPage.providerName(settings.cloud().provider()), settings.cloud().model());
        };
    }

    @Override
    public void keep() {
        if (name == null || address == null || notes == null) {
            return;
        }
        LumenSettings settings = LumenClient.get().settings();
        Persona now = settings.persona();
        Persona typed = new Persona(name.getValue(), now.tone(), address.getValue(), notes.getValue());
        if (!typed.equals(now)) {
            save(settings.withPersona(typed));
        }
    }

    private static void save(LumenSettings next) {
        LumenClient.get().saveSettings(next);
    }
}
