package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProviderFactory;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.provider.JdkHttpTransport;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Lumen's Cloud AI page (ADR-0136 D10, D11): the provider (Gemini, OpenRouter, Claude, Mistral, or the player's own
 * OpenAI-compatible endpoint) and its model (picked from the provider's list, or typed), the API key, the consent, and
 * a connection test.
 *
 * <p><b>The key.</b> Typed into a masked field, stored by the operating system's credential store when Save is pressed,
 * and never shown, logged or written to Voidcraft's files. Every credential-store call runs off the game's thread: a
 * keyring's unlock prompt or a PowerShell start can take seconds.
 *
 * <p><b>Consent.</b> A cloud provider is used only after the player has read what is sent and agreed, per provider. The
 * text says what leaves the machine and what never does. The connection test sends one short request, so it asks for
 * the same consent first.
 */
final class LumenCloudPage implements MenuPage {

    /** The credential store and the connection test, off the game's thread. */
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "voidcraft-lumen-keys");
        thread.setDaemon(true);
        return thread;
    });

    private final VoidcraftMenuScreen screen;
    /** Whether each account has a key stored, as last read; absent while it is being read. */
    private final Map<String, Boolean> keyStored = new HashMap<>();
    /** Whether the player chose Other in the model picker, to type an id the list does not hold. */
    private boolean typingModel;
    private HoloTextField model;
    private HoloTextField url;
    private HoloTextField key;
    /** The account the key field was built for. */
    private String keyAccount = "";
    private volatile Component testLine = Component.empty();
    private volatile int testArgb = MenuForm.NOTE;
    private volatile boolean testing;

    LumenCloudPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    /**
     * @param provider a provider
     * @return its name, as the page shows it
     */
    static Component providerName(LumenSettings.CloudProvider provider) {
        return Component.translatable("screen.voidcraft.menu.cloud.provider."
                + provider.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public void build(MenuForm form) {
        LumenSettings settings = LumenClient.get().settings();
        LumenSettings.CloudProvider provider = settings.cloud().provider();
        String account = provider.name().toLowerCase(Locale.ROOT);
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        form.heading(Component.translatable("screen.voidcraft.menu.cloud.title"),
                Component.translatable("screen.voidcraft.menu.cloud.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.cloud.card.provider"), () -> {
            List<Component> providers = new ArrayList<>();
            for (LumenSettings.CloudProvider each : LumenSettings.CloudProvider.values()) {
                providers.add(providerName(each));
            }
            form.row(Component.translatable("screen.voidcraft.lumen_settings.provider"), box -> MenuPage.choice(box,
                    providers, provider.ordinal(), index -> {
                        keep();
                        LumenSettings.CloudProvider chosen = LumenSettings.CloudProvider.values()[index];
                        LumenClient.get().saveSettings(LumenClient.get().settings()
                                .withCloud(new LumenSettings.Cloud(chosen, chosen.defaultModel())));
                        testLine = Component.empty();
                        typingModel = false;
                        // The fields hold the old provider's model and address: not to be folded into the new one.
                        model = null;
                        url = null;
                        screen.rebuild();
                    }));
            // A picker of the provider's known models, with "Other" to type any id the provider accepts. An id that is
            // not on the list is shown as Other, so a model chosen before the picker existed is never hidden.
            List<String> known = provider.knownModels();
            String current = settings.cloud().model();
            boolean typed = known.isEmpty() || typingModel || !known.contains(current);
            model = null;
            if (!known.isEmpty()) {
                List<Component> options = new ArrayList<>();
                known.forEach(id -> options.add(Component.literal(id)));
                options.add(Component.translatable("screen.voidcraft.menu.cloud.model.other"));
                form.row(Component.translatable("screen.voidcraft.menu.cloud.model.pick"), box -> MenuPage.choice(box,
                        options, typed ? known.size() : known.indexOf(current), index -> {
                            keep();
                            typingModel = index == known.size();
                            if (!typingModel) {
                                LumenClient.get().saveSettings(LumenClient.get().settings().withCloud(
                                        new LumenSettings.Cloud(provider, known.get(index))));
                                testLine = Component.empty();
                            }
                            model = null;
                            screen.rebuild();
                        }));
            }
            if (typed) {
                model = form.row(Component.translatable("screen.voidcraft.lumen_settings.model"), box -> MenuPage.field(
                        form.font(), box, LumenSettings.MAX_TEXT_CHARS, current,
                        Component.literal(provider.defaultModel())));
            }
            form.help(Component.translatable("screen.voidcraft.menu.cloud.model.help." + account));
            if (provider == LumenSettings.CloudProvider.CUSTOM) {
                url = form.row(Component.translatable("screen.voidcraft.lumen_settings.url"), box -> MenuPage.field(
                        form.font(), box, LumenSettings.MAX_TEXT_CHARS, settings.customUrl(),
                        Component.translatable("screen.voidcraft.menu.cloud.url.hint")));
            } else {
                url = null;
            }
        });
        form.card(Component.translatable("screen.voidcraft.menu.cloud.card.key"), () -> {
            // A key typed and not yet saved survives the page being built again (a resize, a switch), but never moves
            // to another provider's field.
            String typed = key != null && account.equals(keyAccount) ? key.getValue() : "";
            keyAccount = account;
            key = form.row(Component.translatable("screen.voidcraft.lumen_settings.key"), box -> MenuPage.field(
                    form.font(), box, 512, typed, Component.translatable("screen.voidcraft.menu.cloud.key.hint"))
                    .secret());
            form.keys(null,
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.cloud.key.save"),
                            Component.translatable("screen.voidcraft.menu.cloud.key.save.hint"), 0x7CE38B,
                            button -> saveKey(account)),
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.cloud.key.remove"),
                            Component.translatable("screen.voidcraft.menu.cloud.key.remove.hint"), 0xFF8A65,
                            button -> vault.ifPresent(keys -> work(account, () -> keys.delete(account)
                                    ? Component.translatable("screen.voidcraft.menu.cloud.key.removed")
                                    : Component.translatable("screen.voidcraft.menu.cloud.key.none")))));
            form.live(Component.translatable("screen.voidcraft.menu.cloud.key.stored"),
                    () -> stored(account, vault), () -> Boolean.TRUE.equals(keyStored.get(account)) ? MenuForm.GOOD
                            : MenuForm.WARN, 4);
            form.help(Component.translatable("screen.voidcraft.menu.cloud.key.help", providerName(provider)));
        });
        if (vault.isPresent() && !keyStored.containsKey(account)) {
            work(account, () -> null);
        }
        form.card(Component.translatable("screen.voidcraft.menu.cloud.card.consent"), () -> {
            Component name = provider == LumenSettings.CloudProvider.CUSTOM
                    ? Component.translatable("screen.voidcraft.menu.cloud.your_endpoint") : providerName(provider);
            form.paragraph(Component.translatable("screen.voidcraft.menu.cloud.consent_text", name, name),
                    MenuForm.TEXT);
            boolean consented = settings.consentedTo(provider);
            form.paragraph(Component.translatable(consented ? "screen.voidcraft.menu.cloud.consent.given"
                    : "screen.voidcraft.menu.cloud.consent.needed"), consented ? MenuForm.GOOD : MenuForm.WARN);
            form.wide(box -> MenuPage.key(box, Component.translatable(consented
                            ? "screen.voidcraft.lumen_settings.withdraw" : "screen.voidcraft.lumen_settings.consent"),
                    Component.translatable(consented ? "screen.voidcraft.menu.cloud.withdraw.hint"
                            : "screen.voidcraft.menu.cloud.consent.hint"), consented ? 0xFF8A65 : 0x7CE38B, button -> {
                                keep();
                                LumenClient.get().saveSettings(LumenClient.get().settings()
                                        .withConsent(provider, !consented));
                                screen.rebuild();
                            }));
        });
        form.card(Component.translatable("screen.voidcraft.menu.cloud.card.test"), () -> {
            form.paragraph(Component.translatable("screen.voidcraft.menu.cloud.test.about", providerName(provider)),
                    MenuForm.NOTE);
            form.wide(box -> {
                var test = MenuPage.key(box, Component.translatable("screen.voidcraft.menu.cloud.test"),
                        Component.translatable("screen.voidcraft.menu.cloud.test.hint"), 0x38E1FF, button -> test());
                test.active = !testing;
                return test;
            });
            form.liveParagraph(3, () -> testLine, () -> testArgb);
        });
    }

    private Component stored(String account, Optional<LumenServices.KeyVault> vault) {
        if (vault.isEmpty()) {
            return Component.translatable("screen.voidcraft.menu.cloud.key.no_store");
        }
        Boolean has = keyStored.get(account);
        String where = vault.get().describe();
        if (has == null) {
            return Component.translatable("screen.voidcraft.menu.cloud.key.looking", where);
        }
        return Component.translatable(has ? "screen.voidcraft.menu.cloud.key.yes"
                : "screen.voidcraft.menu.cloud.key.no", where);
    }

    private void saveKey(String account) {
        if (key == null) {
            return;
        }
        String secret = key.getValue().strip();
        key.setValue("");
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        if (secret.isEmpty()) {
            screen.say(Component.translatable("screen.voidcraft.menu.cloud.key.empty"), MenuForm.WARN);
            return;
        }
        if (vault.isEmpty()) {
            screen.say(Component.translatable("screen.voidcraft.menu.cloud.key.no_store"), MenuForm.BAD);
            return;
        }
        LumenServices.KeyVault keys = vault.get();
        work(account, () -> keys.write(account, secret)
                ? Component.translatable("screen.voidcraft.menu.cloud.key.saved", keys.describe())
                : Component.translatable("screen.voidcraft.menu.cloud.key.unsaved"));
    }

    /**
     * Runs a credential-store task off the game's thread, then reads whether a key is stored.
     *
     * @param account the key's account
     * @param task what to do, answering what to say, or null to say nothing
     */
    private void work(String account, Supplier<Component> task) {
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        if (vault.isEmpty()) {
            return;
        }
        keyStored.put(account, null);
        CompletableFuture.supplyAsync(() -> {
            Component said;
            try {
                said = task.get();
            } catch (RuntimeException refused) {
                // A key the store cannot hold, such as one with a character outside printable ASCII. The message
                // never quotes the key.
                said = Component.translatable("screen.voidcraft.menu.cloud.key.refused",
                        refused.getClass().getSimpleName());
            }
            boolean has;
            try {
                has = vault.get().has(account);
            } catch (RuntimeException unreadable) {
                has = false;
            }
            return new KeyAnswer(said, has);
        }, WORK).thenAccept(done -> Minecraft.getInstance().execute(() -> {
            if (done.said() != null) {
                screen.say(done.said(), done.stored() ? MenuForm.GOOD : MenuForm.WARN);
            }
            keyStored.put(account, done.stored());
        }));
    }

    /** Sends one short request to the chosen provider, with the player's consent, and says how it went. */
    private void test() {
        keep();
        LumenSettings settings = LumenClient.get().settings();
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        ProviderFactory.Choice choice = new ProviderFactory(new JdkHttpTransport(),
                account -> vault.flatMap(keys -> keys.read(account)), Optional::empty).choose(settings.withMode(
                        LumenSettings.Mode.CLOUD));
        if (choice.provider().isEmpty()) {
            testLine = Component.literal(choice.problem().orElse(""));
            testArgb = MenuForm.WARN;
            return;
        }
        ChatProvider provider = choice.provider().get();
        testing = true;
        testLine = Component.translatable("screen.voidcraft.menu.cloud.test.running", provider.describe());
        testArgb = MenuForm.NOTE;
        screen.rebuild();
        CompletableFuture.runAsync(() -> {
            long started = System.nanoTime();
            Component said;
            int argb;
            try {
                provider.complete(new ChatProvider.Request(List.of(
                        new ChatMessage.System("This is a connection test. Reply with the single word OK."),
                        new ChatMessage.User("OK?")), List.of(), 16), new CancelToken());
                said = Component.translatable("screen.voidcraft.menu.cloud.test.ok", provider.describe(),
                        String.format(Locale.ROOT, "%.1f", (System.nanoTime() - started) / 1e9));
                argb = MenuForm.GOOD;
            } catch (ProviderException failed) {
                said = Component.translatable("screen.voidcraft.menu.cloud.test.failed." + failed.kind().name()
                        .toLowerCase(Locale.ROOT), failed.getMessage());
                argb = MenuForm.BAD;
            } catch (RuntimeException failed) {
                said = Component.translatable("screen.voidcraft.menu.cloud.test.failed.bad_response",
                        failed.getClass().getSimpleName());
                argb = MenuForm.BAD;
            }
            Component line = said;
            int colour = argb;
            Minecraft.getInstance().execute(() -> {
                testLine = line;
                testArgb = colour;
                testing = false;
                if (Minecraft.getInstance().screen == screen) {
                    screen.rebuild();
                }
            });
        }, WORK);
    }

    @Override
    public void keep() {
        LumenSettings settings = LumenClient.get().settings();
        LumenSettings next = settings;
        if (model != null) {
            next = next.withCloud(new LumenSettings.Cloud(settings.cloud().provider(), model.getValue()));
        }
        if (url != null) {
            next = next.withCustomUrl(url.getValue());
        }
        if (!next.equals(settings)) {
            LumenClient.get().saveSettings(next);
        }
    }

    /** What a credential-store task said, and whether a key is stored after it. */
    private record KeyAnswer(Component said, boolean stored) {
    }
}
