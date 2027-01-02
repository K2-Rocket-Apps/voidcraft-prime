package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereIds;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereRegistrations;
import dev.voidcraft.adapter.fabric.bridge.BridgeIds;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.ewar.EwarIds;
import dev.voidcraft.adapter.fabric.ewar.EwarRegistrations;
import dev.voidcraft.adapter.fabric.appearance.AppearanceIds;
import dev.voidcraft.adapter.fabric.appearance.AppearanceRegistrations;
import dev.voidcraft.adapter.fabric.computer.ComputerIds;
import dev.voidcraft.adapter.fabric.computer.ComputerRegistrations;
import dev.voidcraft.adapter.fabric.defense.DefenseIds;
import dev.voidcraft.adapter.fabric.defense.DefenseRegistrations;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import dev.voidcraft.adapter.fabric.gravity.GravityIds;
import dev.voidcraft.adapter.fabric.gravity.GravityRegistrations;
import dev.voidcraft.adapter.fabric.launcher.LauncherIds;
import dev.voidcraft.adapter.fabric.launcher.LauncherRegistrations;
import dev.voidcraft.adapter.fabric.hull.HullIds;
import dev.voidcraft.adapter.fabric.hull.HullRegistrations;
import dev.voidcraft.adapter.fabric.hangar.HangarIds;
import dev.voidcraft.adapter.fabric.hangar.HangarRegistrations;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseIds;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseRegistrations;
import dev.voidcraft.adapter.fabric.power.PowerIds;
import dev.voidcraft.adapter.fabric.power.PowerRegistrations;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionIds;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionRegistrations;
import dev.voidcraft.adapter.fabric.repair.RepairIds;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import dev.voidcraft.adapter.fabric.shield.ShieldIds;
import dev.voidcraft.adapter.fabric.shield.ShieldRegistrations;
import dev.voidcraft.adapter.fabric.sensor.SensorIds;
import dev.voidcraft.adapter.fabric.sensor.SensorRegistrations;
import dev.voidcraft.adapter.fabric.tractor.TractorIds;
import dev.voidcraft.adapter.fabric.tractor.TractorRegistrations;
import dev.voidcraft.adapter.fabric.transit.TurboliftIds;
import dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations;
import dev.voidcraft.adapter.fabric.weapon.WeaponIds;
import dev.voidcraft.adapter.fabric.weapon.WeaponRegistrations;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.SoundSet;
import dev.voidcraft.model.audio.CombatCue;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleConsumer;
import java.util.stream.Stream;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.Test;

/**
 * Issue #126: every {@code voidcraft:} block and item id declared by a {@code *Ids} class under
 * {@code dev.voidcraft.adapter.fabric} must have a resolvable blockstate/model and lang key, or it
 * renders as the missing-model checkerboard in game.
 *
 * <p>This lives in {@code voidcraft-bootstrap} rather than in {@code voidcraft-adapter-fabric-client}
 * — the only other module ADR-0002 D1's {@code module-rules.txt} also grants edges to both the
 * registration code ({@code voidcraft-adapter-fabric}) and the client asset resources ({@code
 * voidcraft-client}) — because {@code voidcraft-bootstrap} is the composition root that actually
 * calls every registration entry point ({@code RepairRegistrations#registerAll()}, {@code
 * BridgeRegistrations#registerAll()}); {@code voidcraft-adapter-fabric-client} never does (it only
 * wires {@code MenuScreens} in {@code BridgeClientRegistrations}), so it has no reason to see the
 * server-side registration classes this check reads.
 *
 * <p>This deliberately does NOT bootstrap Minecraft's registries or construct a real {@link Block}/
 * item: outside Fabric Loader's Mixin-transformed launch (which a plain {@code ./gradlew test} JVM
 * is not), {@code net.minecraft.world.level.block.Block}'s constructor fails calling
 * {@code MappedRegistry.createIntrusiveHolder}, and this repo has no {@code fabric-loader-junit} (or
 * equivalent) test-launch infrastructure to construct real game objects in a unit test. Instead it
 * reads {@code *Ids} classes' {@link ResourceLocation} constants (plain data, safe to construct
 * anywhere) via reflection, and classifies each id as a block by matching field NAMES and TYPES on
 * the corresponding {@code *Registrations} class using reflection metadata only ({@link
 * Field#getType()}/{@link Field#getName()}, never {@link Field#get}) — a {@link Field#get} call on a
 * static field would trigger that class's {@code <clinit>}, which is exactly what constructs a real
 * {@code Block} and crashes. A {@code *Registrations} field named {@code FOO_BLOCK} pairs with the
 * {@code *Ids} constant {@code FOO}.
 *
 * <p>Issue #168 extends the same gate to sounds: {@link #everyCombatCueHasRegisteredCompleteSoundAssets}
 * walks {@link CombatCue} — the one list the registration, {@code sounds.json}, and the files all key
 * off — so a cue with no {@code sounds.json} entry, no file, a non-mono or over-budget file, a missing
 * subtitle, or a stray unreferenced file fails the build instead of playing silence in a fight.
 *
 * <p>A future registration pair must be added to {@link #ID_CLASSES}/{@link #REGISTRATION_CLASSES}
 * or its ids are silently excluded from this check — the point of enumerating ids at all is to avoid
 * that kind of manual per-id upkeep, but a new *class* is a much rarer event than a new id.
 */
final class ClientAssetCompletenessTest {

    private static final String NAMESPACE = "voidcraft";
    private static final String BLOCK_FIELD_SUFFIX = "_BLOCK";

    /**
     * The most audio the recorded and classic combat cue sets together may hold, in bytes.
     *
     * <p>Issue #168: "audio assets must not bloat the jar unreasonably". The eight Issue #168 cues are
     * about 109 KiB and the three tractor cues (ADR-0072) another 37 KiB, so this leaves room for the
     * cues still to come while making a careless uncompressed drop-in fail rather than ship.
     */
    // ADR-0152 raised it from 256 KiB for the transporter's nine cues (about 62 KiB, render-transporter-sounds.py), and
    // its Amendment 15 to 384 KiB for the rest of plan section 15.1's cues (emergency_recall, intruder_alert,
    // inhibitor_blocked, and the loops to come), every one of them synthesized Ogg Vorbis at the set's quality.
    // Issue #716 raised it to 448 KiB for the flak cannon's seven cues (about 58 KiB, render-flak-sounds.py, encoded at
    // libvorbis quality 0), which the 384 KiB set had no room left for.
    // The recorded sound set (scripts/render-recorded-sounds.py) raised it to 768 KiB: seventeen cues layered from
    // CC0 recordings (about 235 KiB, libvorbis quality 2), and the eight samples they replaced are kept under
    // sounds/classic/ for the viewer's "use old sounds" setting rather than deleted.
    // The rest of the recorded set raised it again, to 1536 KiB: twenty-eight more cues (turret motors, charging,
    // venting, hull breach, explosions aboard, decompression, ship ambience loops, doors, the airlock, reactor start
    // and stop, the Nullstar in flight, phaser and beam classes), about 590 KiB. The ambience loops are several
    // seconds each because a short loop is heard repeating.
    // The warp proof of concept raised it to 2208 KiB: the bridge demo Movie's warp sound in five pieces (about
    // 716 KiB, scripts/warp-sound/render.mjs), rendered through the Movie's own mixing desk at 48 kHz. The owner asked
    // for them at full quality (libvorbis quality 10) rather than squeezed to fit, for now, so the budget grew to
    // hold them.
    // Transwarp and Riptide raised it to 4096 KiB: the Movie's sound for each in fourteen more pieces (six for
    // transwarp, about 977 KiB, and eight for Riptide, about 908 KiB; together about 1884 KiB, render.mjs t and m),
    // mono at 48 kHz and libvorbis quality 10 like the normal warp's. The owner asked for the Movie's sounds at full
    // quality and never to swap or squeeze them, so the budget grew to hold them. The 137 files total about 4082 KiB,
    // which leaves about 14 KiB: the next cue must raise it again.
    // ADR-0189's engine sounds raised it to 4480 KiB: sixteen files under sounds/engine/ (four 4-second loops, the
    // ignites, the surge, the cuts, three puffs and two coughs; about 332 KiB then, scripts/render-engine-sounds.py) in
    // place of the 18 KiB engine loop they replaced. The 152 files total about 4396 KiB.
    // The tractor's own sounds raised it to 4864 KiB: fifteen files (about 365 KiB, tools/tractor/render_sounds.py) in
    // place of the three (37 KiB) of ADR-0072, and AX-07's, which were already here. All of them total about 4782 KiB.
    // The rest of the tractor films' effects raised it to 4992 KiB: nine more files (about 161 KiB: the seek, the lock,
    // the alarm, a hot emitter, the second hum, the tow and a held ship's engines), so that every effect of the films
    // is in the game. The owner asked for all of them, and sounds here are not squeezed to fit: about 4943 KiB now.
    private static final long MAX_TOTAL_SOUND_BYTES = 4992 * 1024;

    // AX-07 uses local player sounds outside CombatCue. Its twenty files total 157,432 bytes.
    // Keep a separate ceiling so these files cannot consume the combat cue sets' remaining headroom.
    private static final long MAX_AX_SOUND_BYTES = 160 * 1024;
    private static final int TICKS_PER_SECOND = 20;

    private static final Class<?>[] ID_CLASSES = {
        dev.voidcraft.adapter.fabric.assembly.AssemblyIds.class,
        RepairIds.class,
        BridgeIds.class,
        EwarIds.class,
        PropulsionIds.class,
        ShieldIds.class,
        SensorIds.class,
        PowerIds.class,
        AtmosphereIds.class,
        WeaponIds.class,
        LauncherIds.class,
        HullIds.class,
        PointDefenseIds.class,
        HangarIds.class,
        TractorIds.class,
        TurboliftIds.class,
        GravityIds.class,
        ComputerIds.class,
        AppearanceIds.class,
        DefenseIds.class,
        dev.voidcraft.adapter.fabric.transporter.TransporterIds.class,
        PersonalCombatIds.class,
        dev.voidcraft.adapter.fabric.warp.WarpIds.class,
        dev.voidcraft.adapter.fabric.drone.RepairDroneIds.class,
    };
    private static final Class<?>[] REGISTRATION_CLASSES = {
        dev.voidcraft.adapter.fabric.assembly.AssemblyRegistrations.class,
        RepairRegistrations.class,
        BridgeRegistrations.class,
        EwarRegistrations.class,
        PropulsionRegistrations.class,
        ShieldRegistrations.class,
        SensorRegistrations.class,
        dev.voidcraft.adapter.fabric.sensor.SurveyInstrumentRegistrations.class,
        PowerRegistrations.class,
        AtmosphereRegistrations.class,
        WeaponRegistrations.class,
        LauncherRegistrations.class,
        HullRegistrations.class,
        PointDefenseRegistrations.class,
        HangarRegistrations.class,
        TractorRegistrations.class,
        TurboliftRegistrations.class,
        GravityRegistrations.class,
        ComputerRegistrations.class,
        AppearanceRegistrations.class,
        DefenseRegistrations.class,
        PersonalCombatRegistrations.class,
        dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations.class,
        dev.voidcraft.adapter.fabric.warp.WarpRegistrations.class,
        dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations.class,
    };

    @Test
    void everyVoidcraftBlockAndItemHasCompleteClientAssets() {
        List<String> failures = new ArrayList<>();
        JsonObject lang = loadLang(failures);
        Map<String, ResourceLocation> ids = collectIds(failures);
        Set<String> blockFieldNames = collectBlockFieldNames(failures);

        for (Map.Entry<String, ResourceLocation> entry : ids.entrySet()) {
            String path = entry.getValue().getPath();
            boolean isBlock = blockFieldNames.contains(entry.getKey());

            requireResource(failures, "models/item/" + path + ".json", "item model for voidcraft:" + path);
            int itemTextures = requireModelTextures(failures, "models/item/" + path + ".json");

            if (isBlock) {
                requireResource(failures, "blockstates/" + path + ".json", "blockstate for voidcraft:" + path);
                requireResource(failures, "models/block/" + path + ".json", "block model for voidcraft:" + path);
                requireModelTextures(failures, "models/block/" + path + ".json");
                if (lang != null) {
                    requireLangKey(failures, lang, "block.voidcraft." + path, "lang key for voidcraft:" + path);
                }
            } else {
                // A generated item has no block model behind it. A parent-only item model (the
                // BlockItem case, handled above) borrows its block's textures; a standalone item
                // that names none renders as the missing-texture icon and this used to pass.
                if (itemTextures == 0) {
                    failures.add("Item model for voidcraft:" + path + " names no voidcraft texture");
                }
                if (lang != null) {
                    // A BlockItem's description id delegates to its block (net.minecraft.world.item.
                    // BlockItem#getDescriptionId), so only a standalone item needs its own key here.
                    requireLangKey(failures, lang, "item.voidcraft." + path, "lang key for voidcraft:" + path);
                }
            }
        }

        if (!failures.isEmpty()) {
            fail("Missing client assets:\n" + String.join("\n", failures));
        }
    }

    /**
     * Issue #168: every {@link CombatCue} is a registered {@code voidcraft:} sound event with a
     * {@code sounds.json} entry, a subtitle, and real mono Ogg Vorbis files that fit the rate-limit
     * budget it was sized for, and nothing in {@code sounds/} is unreferenced.
     */
    @Test
    void everyCombatCueHasRegisteredCompleteSoundAssets() {
        List<String> failures = new ArrayList<>();
        JsonObject lang = loadLang(failures);
        JsonObject sounds = loadSoundsJson(failures);
        Set<String> referenced = new LinkedHashSet<>();
        long totalBytes = 0;
        if (sounds != null) {
            Set<String> eventPaths = new LinkedHashSet<>();
            for (CombatCue cue : CombatCue.values()) {
                ResourceLocation id = CombatSounds.id(cue);
                if (!NAMESPACE.equals(id.getNamespace())) {
                    failures.add("Sound event " + id + " for " + cue + " is not in the voidcraft namespace");
                }
                eventPaths.add(id.getPath());
                totalBytes += requireCueAssets(failures, sounds, lang, cue, id, referenced, SoundSet.RECORDED);
            }
            // A cue whose sample was replaced keeps its old one under a second key, which the viewer's "use old
            // sounds" setting plays. It is held to everything the cue's own entry is: caption, reach, mono, length.
            for (CombatCue cue : SoundSet.classicSamples()) {
                ResourceLocation classic = new ResourceLocation(NAMESPACE, SoundSet.classicPath(cue));
                eventPaths.add(classic.getPath());
                totalBytes += requireCueAssets(failures, sounds, lang, cue, classic, referenced, SoundSet.CLASSIC);
            }
            // Seat-local feedback is never sent on the combat channel. Keep its own 80 KiB cap
            // so adding UI samples cannot increase the allowance for any combat cue.
            long seatBytes = 0;
            for (String key : List.of("pickblock", "picksys", "pickzone", "picknet", "pickship", "scanned",
                    "lock", "fire", "hold", "beam", "torp", "partdead", "partoff", "shieldhit", "shielddown",
                    "hullhit", "cut", "disabled")) {
                String event = "tactical." + key;
                eventPaths.add(event);
                String resource = "sounds/tactical/" + key + ".ogg";
                referenced.add(resource);
                JsonObject definition = sounds.getAsJsonObject(event);
                String subtitle = "subtitles.voidcraft." + event;
                if (definition == null || !definition.has("subtitle") || !definition.has("sounds")
                        || !subtitle.equals(definition.get("subtitle").getAsString()) || !lang.has(subtitle)
                        || definition.getAsJsonArray("sounds").size() != 1
                        || !(NAMESPACE + ":tactical/" + key).equals(
                                soundName(definition.getAsJsonArray("sounds").get(0)))) {
                    failures.add("Invalid Tactical cue or missing subtitle " + event);
                }
                try (InputStream in = ClientAssetCompletenessTest.class.getClassLoader()
                        .getResourceAsStream("assets/" + NAMESPACE + "/" + resource)) {
                    byte[] bytes = in == null ? new byte[0] : in.readAllBytes();
                    OggInfo sound = OggInfo.parse(bytes);
                    // The demo's one-shot completion cue has a three-second release. Give only that
                    // cue its own allowance and keep the existing UI and combat limits unchanged.
                    boolean completion = key.equals("disabled");
                    if (sound == null || sound.channels() != 1 || sound.sampleRate() <= 0 || sound.totalSamples() <= 0
                            || sound.totalSamples() > sound.sampleRate() * (completion ? 3.0 : 1.2)) {
                        failures.add("Expected a short mono Tactical cue at " + resource);
                    }
                    if (!completion) {
                        seatBytes += bytes.length;
                    } else if (bytes.length > 13 * 1024) {
                        failures.add("Tactical completion cue exceeds 13 KiB");
                    }
                } catch (IOException error) {
                    failures.add(resource + " " + error);
                }
            }
            if (seatBytes > 80 * 1024) {
                failures.add("Tactical cues exceed 80 KiB");
            }
            requireAxSounds(failures, sounds, eventPaths, referenced);
            for (String key : sounds.keySet()) {
                if (!eventPaths.contains(key)) {
                    failures.add("sounds.json declares \"" + key + "\", which no sound registration covers");
                }
            }
        }
        requireNoUnreferencedSoundFiles(failures, referenced);
        if (totalBytes > MAX_TOTAL_SOUND_BYTES) {
            failures.add("Sound files total " + totalBytes + " bytes, over the " + MAX_TOTAL_SOUND_BYTES
                    + " byte budget; re-encode at a lower quality or drop a variant");
        }
        if (!failures.isEmpty()) {
            fail("Missing or invalid sound assets:\n" + String.join("\n", failures));
        }
    }

    /** Checks one cue's {@code sounds.json} entry and every file it names; returns their total size. */
    private static long requireCueAssets(
            List<String> failures,
            JsonObject sounds,
            JsonObject lang,
            CombatCue cue,
            ResourceLocation id,
            Set<String> referenced,
            SoundSet set) {
        JsonElement entry = sounds.get(id.getPath());
        if (entry == null || !entry.isJsonObject()) {
            failures.add("Missing sounds.json entry for " + id);
            return 0;
        }
        JsonObject event = entry.getAsJsonObject();
        JsonElement subtitle = event.get("subtitle");
        if (subtitle == null || !subtitle.isJsonPrimitive()) {
            failures.add("Missing subtitle in the sounds.json entry for " + id
                    + "; a sound with no caption is inaudible to a deaf player");
        } else if (lang != null && !lang.has(subtitle.getAsString())) {
            failures.add("Missing lang key \"" + subtitle.getAsString() + "\" for the subtitle of " + id);
        }
        JsonElement files = event.get("sounds");
        if (files == null || !files.isJsonArray() || files.getAsJsonArray().isEmpty()) {
            failures.add("The sounds.json entry for " + id + " names no sound files");
            return 0;
        }
        long bytes = 0;
        JsonArray array = files.getAsJsonArray();
        for (JsonElement file : array) {
            String name = soundName(file);
            if (name == null) {
                failures.add("The sounds.json entry for " + id
                        + " has an entry that is not a plain file name: " + file);
                continue;
            }
            requireAttenuationDistance(failures, id, cue, name, file);
            String namespace = name.contains(":") ? name.substring(0, name.indexOf(':')) : NAMESPACE;
            String path = name.contains(":") ? name.substring(name.indexOf(':') + 1) : name;
            if (!NAMESPACE.equals(namespace)) {
                failures.add("The sounds.json entry for " + id + " borrows " + name
                        + "; Issue #168's cues are Voidcraft's own samples, not another namespace's");
                continue;
            }
            String resource = "sounds/" + path + ".ogg";
            if (path.startsWith("classic/") != (set == SoundSet.CLASSIC)) {
                failures.add("The sounds.json entry for " + id + " names " + name + "; a classic entry plays only "
                        + "files under sounds/classic/, and no other entry may");
            }
            referenced.add(resource);
            bytes += requireValidOgg(failures, id, resource,
                    seconds -> requireCueDuration(failures, resource, cue, set, seconds));
        }
        return bytes;
    }

    /**
     * PersonalCombatRegistrations registers five player sounds per mode. AxEffects builds the event
     * name from the mode and kind and plays the sample at unit pitch with Minecraft's default reach.
     * ModInitializerRegistrationTest checks this inventory against the real sound registry.
     */
    private static void requireAxSounds(List<String> failures, JsonObject sounds, Set<String> eventPaths,
            Set<String> referenced) {
        long bytes = 0;
        for (AxMode mode : AxMode.values()) {
            for (AxEvent.Kind kind : List.of(AxEvent.Kind.CHARGE, AxEvent.Kind.FIRE, AxEvent.Kind.IMPACT,
                    AxEvent.Kind.SWITCH, AxEvent.Kind.COOL)) {
                String cue = kind.name().toLowerCase(Locale.ROOT);
                ResourceLocation id = PersonalCombatIds.id("ax07." + mode.key() + "." + cue);
                if (!NAMESPACE.equals(id.getNamespace()) || !eventPaths.add(id.getPath())) {
                    failures.add("Duplicate or foreign AX-07 sound event " + id);
                }
                String path = "ax07/" + mode.key() + "_" + cue;
                String expected = NAMESPACE + ":" + path;
                JsonElement event = sounds.get(id.getPath());
                JsonElement files = event != null && event.isJsonObject()
                        ? event.getAsJsonObject().get("sounds") : null;
                if (files == null || !files.isJsonArray() || files.getAsJsonArray().size() != 1
                        || !files.getAsJsonArray().get(0).isJsonPrimitive()
                        || !expected.equals(files.getAsJsonArray().get(0).getAsString())) {
                    failures.add("The sounds.json entry for " + id + " must name exactly " + expected);
                    continue;
                }
                String resource = "sounds/" + path + ".ogg";
                referenced.add(resource);
                bytes += requireValidOgg(failures, id, resource, seconds -> {
                    // The longest one-shot is the super torpedo impact at 2.35 seconds.
                    if (seconds > 2.5) {
                        failures.add("AX-07 sound " + resource + " exceeds 2.5 seconds at unit pitch");
                    }
                });
            }
        }
        if (bytes > MAX_AX_SOUND_BYTES) {
            failures.add("AX-07 sounds total " + bytes + " bytes, over the " + MAX_AX_SOUND_BYTES + " byte budget");
        }
    }

    /**
     * Every sample must carry {@code attenuation_distance} equal to its cue's audible range.
     *
     * <p>The sound engine's reach is {@code max(volume, 1) * attenuation_distance}, and every
     * combat cue plays at volume 1 or less, so this one field <i>is</i> how far a cue is heard; the
     * {@code SoundEvent}'s own range is not consulted. Without it every cue silently carries the
     * 16-block default, which a ship-scale engagement outruns. The client also skips a play beyond
     * {@link CombatCueProfile#audibleBlocks} before it spends any rate-limit budget, so the two must
     * agree, and this is the check that they do.
     */
    private static void requireAttenuationDistance(
            List<String> failures, ResourceLocation id, CombatCue cue, String name, JsonElement file) {
        int expected = CombatCueProfile.audibleBlocks(cue);
        JsonElement declared = file.isJsonObject() ? file.getAsJsonObject().get("attenuation_distance") : null;
        if (declared == null || !declared.isJsonPrimitive() || declared.getAsInt() != expected) {
            failures.add("The sounds.json sample " + name + " of " + id + " must declare \"attenuation_distance\": "
                    + expected + " to match CombatCueProfile.audibleBlocks (found "
                    + (declared == null ? "none" : declared) + ")");
        }
    }

    /** A {@code sounds.json} sound is either a bare name or an object whose {@code name} is a file. */
    private static String soundName(JsonElement file) {
        if (file.isJsonPrimitive()) {
            return file.getAsString();
        }
        if (file.isJsonObject() && file.getAsJsonObject().has("name")) {
            JsonElement type = file.getAsJsonObject().get("type");
            if (type == null || "file".equals(type.getAsString())) {
                return file.getAsJsonObject().get("name").getAsString();
            }
        }
        return null;
    }

    /**
     * Reads the Ogg container and Vorbis identification header by hand and checks what Minecraft
     * needs and the rate limiter assumes: Vorbis, mono, and a length inside the cue's budget.
     *
     * <p>Mono because the sound engine only attenuates and pans a mono sample in 3D; a stereo file
     * plays at full volume from everywhere, which is wrong for a sound at a world position. The
     * length is the last page's granule position over the sample rate — the decoded length, which is
     * what {@code CombatCueProfile}'s duration was sized against.
     *
     * @return the file size in bytes
     */
    private static long requireValidOgg(
            List<String> failures, ResourceLocation id, String resource, DoubleConsumer checkDuration) {
        URL url = ClientAssetCompletenessTest.class.getClassLoader()
                .getResource("assets/" + NAMESPACE + "/" + resource);
        if (url == null) {
            failures.add("Missing sound file assets/" + NAMESPACE + "/" + resource + " named by " + id);
            return 0;
        }
        byte[] bytes;
        try (InputStream in = url.openStream()) {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            failures.add("Unreadable sound file " + resource + ": " + e);
            return 0;
        }
        OggInfo info = OggInfo.parse(bytes);
        if (info == null) {
            failures.add("Sound file " + resource + " is not an Ogg Vorbis stream");
            return bytes.length;
        }
        if (info.channels() != 1) {
            failures.add("Sound file " + resource + " has " + info.channels() + " channels; it must be mono "
                    + "or Minecraft will not attenuate it with distance");
        }
        if (info.sampleRate() <= 0 || info.totalSamples() <= 0) {
            failures.add("Sound file " + resource + " decodes to no audio");
            return bytes.length;
        }
        checkDuration.accept((double) info.totalSamples() / info.sampleRate());
        return bytes.length;
    }

    private static void requireCueDuration(
            List<String> failures, String resource, CombatCue cue, SoundSet set, double seconds) {
        if (!cue.looping()) {
            CombatCueProfile profile = CombatCueProfile.oneShot(cue, set);
            long ticks = (long) Math.ceil(seconds / profile.minPitch() * TICKS_PER_SECOND);
            if (ticks > profile.maxDurationTicks()) {
                failures.add("Sound file " + resource + " lasts " + ticks + " ticks at its lowest pitch, over the "
                        + profile.maxDurationTicks() + " its rate-limit budget was sized for; shorten it or raise "
                        + "CombatCueProfile's maxDurationTicks for " + cue + " and re-check maxConcurrent");
            }
        }
    }

    /** A {@code .ogg} in {@code sounds/} that no {@code sounds.json} entry plays is dead weight in the jar. */
    private static void requireNoUnreferencedSoundFiles(List<String> failures, Set<String> referenced) {
        URL root = ClientAssetCompletenessTest.class.getClassLoader()
                .getResource("assets/" + NAMESPACE + "/sounds");
        if (root == null) {
            return; // Every named file is already reported missing.
        }
        if (!"file".equals(root.getProtocol())) {
            failures.add("assets/" + NAMESPACE + "/sounds is not a plain directory on the test classpath, so "
                    + "unreferenced sound files cannot be found");
            return;
        }
        try (Stream<Path> walk = Files.walk(Path.of(root.toURI()))) {
            Path base = Path.of(root.toURI());
            walk.filter(Files::isRegularFile).forEach(file -> {
                String relative = "sounds/" + base.relativize(file).toString().replace('\\', '/');
                if (!referenced.contains(relative)) {
                    failures.add("Unreferenced sound file assets/" + NAMESPACE + "/" + relative
                            + "; no sounds.json entry plays it");
                }
            });
        } catch (IOException | URISyntaxException e) {
            failures.add("Could not list assets/" + NAMESPACE + "/sounds: " + e);
        }
    }

    private static JsonObject loadSoundsJson(List<String> failures) {
        String resourcePath = "assets/" + NAMESPACE + "/sounds.json";
        try (InputStream in = ClientAssetCompletenessTest.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                failures.add("Missing " + resourcePath + " itself");
                return null;
            }
            return JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            failures.add("Could not read " + resourcePath + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * The registration leg of "every cue is a registered SoundEvent" holds by construction inside
     * {@code CombatSounds}, but only if something calls it. Forgetting the call in the composition
     * root fails nowhere at build time and throws on the first combat sound at runtime, and the
     * smoke scripts never play one. A unit test cannot bootstrap the registries to look, so it checks
     * the one thing it can: that the compiled composition root references the registration class.
     */
    @Test
    void theCompositionRootRegistersTheCombatSounds() throws IOException {
        String resource = "dev/voidcraft/bootstrap/VoidcraftBootstrap.class";
        try (InputStream in = ClientAssetCompletenessTest.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                fail("Cannot read " + resource + " to check it registers the combat sounds");
            }
            String constants = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            if (!constants.contains("dev/voidcraft/adapter/fabric/audio/CombatSounds")) {
                fail("VoidcraftBootstrap never references CombatSounds, so no combat sound event is registered");
            }
        }
    }

    /** Every public static ResourceLocation constant across {@link #ID_CLASSES}, keyed by field name. */
    private static Map<String, ResourceLocation> collectIds(List<String> failures) {
        Map<String, ResourceLocation> ids = new LinkedHashMap<>();
        for (Class<?> idClass : ID_CLASSES) {
            for (Field field : idClass.getFields()) {
                if (field.getType() != ResourceLocation.class || !Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    ResourceLocation id = (ResourceLocation) field.get(null);
                    if (ids.put(field.getName(), id) != null) {
                        failures.add("Duplicate id field name \"" + field.getName() + "\" across " + "ID_CLASSES; "
                                + "the block/item classification below assumes field names are unique");
                    }
                } catch (IllegalAccessException e) {
                    failures.add("Could not read " + idClass.getSimpleName() + "." + field.getName() + ": " + e);
                }
            }
        }
        return ids;
    }

    /**
     * The {@code *Ids} field names (with a trailing {@value #BLOCK_FIELD_SUFFIX} stripped) that a
     * {@code *Registrations} class declares as a {@link Block}-typed field. Reflection metadata
     * only — never {@link Field#get} — so this never triggers a registration class's {@code
     * <clinit>} and never constructs a real {@link Block}.
     */
    private static Set<String> collectBlockFieldNames(List<String> failures) {
        Set<String> names = new LinkedHashSet<>();
        for (Class<?> registrationsClass : REGISTRATION_CLASSES) {
            for (Field field : registrationsClass.getFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || !Block.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                String name = field.getName();
                if (!name.endsWith(BLOCK_FIELD_SUFFIX)) {
                    failures.add(registrationsClass.getSimpleName() + "." + name + " is Block-typed but its name "
                            + "doesn't end in \"" + BLOCK_FIELD_SUFFIX + "\"; ClientAssetCompletenessTest's naming "
                            + "convention can't pair it with its *Ids constant");
                    continue;
                }
                names.add(name.substring(0, name.length() - BLOCK_FIELD_SUFFIX.length()));
            }
        }
        return names;
    }

    /**
     * Every {@code voidcraft:} texture a model names must actually exist.
     *
     * <p>Without this the gate passed on a block whose texture had been deleted, and the block
     * shipped as the purple-and-black missing-texture checkerboard. {@code scripts/client-smoke.sh}
     * does catch it, and that script is in no CI workflow, so the only thing standing between a
     * missing PNG and a release was somebody running it by hand. The same hole was open for
     * standalone items: their texture lives on the item model, which this check used to skip.
     *
     * <p>Only the {@code textures} object counts. A {@code parent} of {@code voidcraft:block/foo}
     * is a model reference, not a texture, and treating it as one false-fails every BlockItem
     * whose parent model uses {@code foo_side} rather than {@code foo}. A texture in another
     * namespace belongs to Minecraft or to Valkyrien Skies and is not this repository's to
     * guarantee. A {@code #variable} reference is resolved by the parent model.
     *
     * @return how many {@code voidcraft:} textures this model itself names
     */
    private static int requireModelTextures(List<String> failures, String modelPath) {
        URL model = ClientAssetCompletenessTest.class.getClassLoader()
                .getResource("assets/" + NAMESPACE + "/" + modelPath);
        if (model == null) {
            // The missing model itself is already a failure; nothing further to say.
            return 0;
        }
        String json;
        try (InputStream in = model.openStream()) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            failures.add("Unreadable model " + modelPath + ": " + e);
            return 0;
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            failures.add("Unreadable model " + modelPath + ": " + e.getMessage());
            return 0;
        }
        if (!root.isJsonObject()) {
            failures.add("Model " + modelPath + " is not a JSON object");
            return 0;
        }
        JsonElement textures = root.getAsJsonObject().get("textures");
        if (textures == null) {
            return 0;
        }
        if (!textures.isJsonObject()) {
            failures.add("Model " + modelPath + " has a textures entry that is not an object");
            return 0;
        }
        int named = 0;
        for (Map.Entry<String, JsonElement> texture : textures.getAsJsonObject().entrySet()) {
            if (!texture.getValue().isJsonPrimitive()) {
                continue;
            }
            String value = texture.getValue().getAsString();
            if (value.startsWith("#") || !value.startsWith(NAMESPACE + ":")) {
                continue;
            }
            String texturePath = value.substring(NAMESPACE.length() + 1);
            if (texturePath.startsWith("block/") || texturePath.startsWith("item/")) {
                named++;
                requireResource(failures, "textures/" + texturePath + ".png",
                        "texture " + NAMESPACE + ":" + texturePath + " named by " + modelPath);
            }
        }
        return named;
    }

    private static void requireResource(List<String> failures, String resourcePath, String description) {
        String classpathPath = "assets/" + NAMESPACE + "/" + resourcePath;
        if (ClientAssetCompletenessTest.class.getClassLoader().getResource(classpathPath) == null) {
            failures.add("Missing " + description + " at " + classpathPath);
        }
    }

    private static void requireLangKey(List<String> failures, JsonObject lang, String key, String description) {
        if (!lang.has(key)) {
            failures.add("Missing " + description + " (lang key \"" + key + "\" in en_us.json)");
        }
    }

    private static JsonObject loadLang(List<String> failures) {
        String resourcePath = "assets/" + NAMESPACE + "/lang/en_us.json";
        try (InputStream in = ClientAssetCompletenessTest.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                failures.add("Missing " + resourcePath + " itself");
                return null;
            }
            return JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            failures.add("Could not read " + resourcePath + ": " + e.getMessage());
            return null;
        }
    }
}
