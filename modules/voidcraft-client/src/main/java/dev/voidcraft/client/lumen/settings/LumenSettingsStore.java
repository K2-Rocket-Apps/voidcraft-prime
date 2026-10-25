package dev.voidcraft.client.lumen.settings;

import dev.voidcraft.client.lumen.agent.Persona;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Reads and writes one player's {@link LumenSettings} as a small JSON file on their own machine.
 *
 * <p>Forgiving on read: a missing, unreadable or partly wrong file yields the defaults for whatever could not be read,
 * never an exception, because a settings file must not keep the game from starting. Consent is stored with the consent
 * text's version, and counts only at the current one. Written atomically, so a crash mid-write leaves the old file.
 */
public final class LumenSettingsStore {

    private static final JsonParser.Limits LIMITS = new JsonParser.Limits(65_536, 8, 64, 64, 4_096, 32);

    private final Path file;

    /**
     * @param file the settings file, such as {@code config/voidcraft-lumen/<player>.json}
     */
    public LumenSettingsStore(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /** @return the settings, or the defaults for anything missing or unreadable */
    public LumenSettings load() {
        if (!Files.isRegularFile(file)) {
            return LumenSettings.DEFAULTS;
        }
        try {
            return decode(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException unreadable) {
            return LumenSettings.DEFAULTS;
        }
    }

    /**
     * @param settings what to save
     * @throws IOException when it cannot be written
     */
    public void save(LumenSettings settings) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, encode(settings), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String encode(LumenSettings settings) {
        JsonValue.ObjBuilder consent = JsonValue.object();
        for (LumenSettings.CloudProvider provider : settings.consented()) {
            consent.put(provider.name().toLowerCase(Locale.ROOT), LumenSettings.CONSENT_VERSION);
        }
        LumenSettings.Voice voice = settings.voice();
        Persona persona = settings.persona();
        return JsonValue.object()
                .put("version", 1)
                .put("mode", settings.mode().name().toLowerCase(Locale.ROOT))
                .put("cloudProvider", settings.cloud().provider().name().toLowerCase(Locale.ROOT))
                .put("cloudModel", settings.cloud().model())
                .put("customUrl", settings.customUrl())
                .put("localModel", settings.local().model())
                .put("localThinking", settings.local().thinking())
                .put("localThreads", settings.local().threads())
                .put("localBackend", settings.local().backend().name().toLowerCase(Locale.ROOT))
                .put("localDevice", settings.local().device())
                .put("localGpuLayers", settings.local().gpuLayers())
                .put("consent", consent.build())
                .put("voice", JsonValue.object()
                        .put("speak", voice.speak())
                        .put("pushToTalk", voice.pushToTalk())
                        .put("voiceId", voice.voiceId())
                        .put("speed", voice.speed())
                        .put("volume", voice.volume())
                        .put("subtitles", voice.subtitles())
                        .put("wakeWord", voice.wakeWord())
                        .put("chime", voice.chime())
                        .put("acknowledge", voice.acknowledge()).build())
                .put("persona", JsonValue.object()
                        .put("name", persona.name())
                        .put("tone", persona.tone().id())
                        .put("address", persona.address())
                        .put("notes", persona.notes()).build())
                .put("proactiveAlerts", settings.proactiveAlerts())
                .put("keepHistory", settings.keepHistory())
                .build().toJson() + "\n";
    }

    static LumenSettings decode(String text) {
        JsonValue.Obj root;
        try {
            root = JsonParser.parseObject(text, LIMITS);
        } catch (JsonParser.JsonFormatException malformed) {
            return LumenSettings.DEFAULTS;
        }
        LumenSettings defaults = LumenSettings.DEFAULTS;
        LumenSettings.Mode mode = enumOf(LumenSettings.Mode.class, root.string("mode")).orElse(defaults.mode());
        LumenSettings.CloudProvider provider = enumOf(LumenSettings.CloudProvider.class, root.string("cloudProvider"))
                .orElse(defaults.cloud().provider());
        LumenSettings.Cloud cloud = new LumenSettings.Cloud(provider, root.string("cloudModel").orElse(""));
        LumenSettings.Local local;
        try {
            local = new LumenSettings.Local(root.string("localModel").orElse(defaults.local().model()),
                    root.bool("localThinking").orElse(false),
                    root.number("localThreads").map(BigDecimal::intValue).orElse(0));
        } catch (IllegalArgumentException wrong) {
            local = defaults.local();
        }
        // The backend override came later: a file without it, or with a value this version does not know, reads as
        // the recommendation's choice, and each field that is wrong on its own falls back alone.
        local = local.withBackend(enumOf(LumenSettings.Backend.class, root.string("localBackend"))
                .orElse(LumenSettings.Backend.AUTO));
        local = local.withDevice(root.string("localDevice").orElse(""));
        int layers = root.number("localGpuLayers").map(BigDecimal::intValue).orElse(LumenSettings.Local.AUTO_LAYERS);
        if (layers >= LumenSettings.Local.AUTO_LAYERS && layers <= LumenSettings.Local.MAX_GPU_LAYERS) {
            local = local.withGpuLayers(layers);
        }
        Set<LumenSettings.CloudProvider> consented = EnumSet.noneOf(LumenSettings.CloudProvider.class);
        if (root.get("consent").orElse(JsonValue.NULL) instanceof JsonValue.Obj consent) {
            for (LumenSettings.CloudProvider each : LumenSettings.CloudProvider.values()) {
                if (consent.number(each.name().toLowerCase(Locale.ROOT)).map(BigDecimal::intValue)
                        .filter(version -> version == LumenSettings.CONSENT_VERSION).isPresent()) {
                    consented.add(each);
                }
            }
        }
        LumenSettings.Voice voice = defaults.voice();
        if (root.get("voice").orElse(JsonValue.NULL) instanceof JsonValue.Obj v) {
            try {
                voice = new LumenSettings.Voice(v.bool("speak").orElse(voice.speak()),
                        v.bool("pushToTalk").orElse(voice.pushToTalk()), v.string("voiceId").orElse(voice.voiceId()),
                        v.number("speed").map(BigDecimal::doubleValue).orElse(voice.speed()),
                        v.number("volume").map(BigDecimal::doubleValue).orElse(voice.volume()),
                        v.bool("subtitles").orElse(voice.subtitles()),
                        v.bool("wakeWord").orElse(voice.wakeWord()),
                        // Issue #526: a file from before the chime and the acknowledgement reads both on.
                        v.bool("chime").orElse(voice.chime()),
                        v.bool("acknowledge").orElse(voice.acknowledge()));
            } catch (IllegalArgumentException wrong) {
                voice = defaults.voice();
            }
        }
        Persona persona = defaults.persona();
        if (root.get("persona").orElse(JsonValue.NULL) instanceof JsonValue.Obj p) {
            persona = new Persona(p.string("name").orElse(persona.name()),
                    enumOf(Persona.Tone.class, p.string("tone")).orElse(persona.tone()),
                    p.string("address").orElse(""), p.string("notes").orElse(""));
        }
        return new LumenSettings(mode, cloud, root.string("customUrl").orElse(""), local, consented, voice, persona,
                root.bool("proactiveAlerts").orElse(defaults.proactiveAlerts()),
                root.bool("keepHistory").orElse(defaults.keepHistory()));
    }

    private static <E extends Enum<E>> Optional<E> enumOf(Class<E> type, Optional<String> name) {
        if (name.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Enum.valueOf(type, name.get().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }
}
