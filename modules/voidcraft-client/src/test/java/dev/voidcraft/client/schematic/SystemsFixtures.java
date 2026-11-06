package dev.voidcraft.client.schematic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Projections the Master Systems Display tests share, and the lang file they check keys against. */
final class SystemsFixtures {

    static final List<String> TYPES = List.of("voidcraft:weapon/beam_mount", "voidcraft:launcher/mount",
            "voidcraft:power/generator", "voidcraft:shield/emitter", "voidcraft:power/conduit",
            "voidcraft:atmosphere/life_support", "voidcraft:sensor/search_array");

    private SystemsFixtures() {
    }

    /** A healthy frigate: every face up, full power, every system nominal, every room breathable. */
    static ShipSystemsProjection healthy() {
        return builder().build();
    }

    /** One that has been in a fight: the aft face down, a mount destroyed, the core scrammed, a breach. */
    static ShipSystemsProjection hurt() {
        Builder builder = builder();
        builder.faces.set(1, new SystemsShieldFace(ShieldRegion.AFT, 0, 1_000, true, true, 1));
        builder.components.set(1, new SystemsComponentRow(0, new BlockCell(2, 1, 9), 0,
                ComponentOperatingState.DESTROYED, Optional.empty()));
        builder.reactors.set(0, new SystemsReactorRow(new BlockCell(0, 1, -9), ReactorMode.SCRAMMED, 0, 0, 300,
                ThermalAlarmLevel.values()[0]));
        builder.rooms.set(1, room(2, new BlockCell(-3, 0, -3), new BlockCell(3, 2, 3), 1_000, 0, true));
        builder.breaches.add(new BlockCell(3, 2, 0));
        builder.damage.add(new SystemsHullDamage(new BlockCell(3, 1, 0), 120));
        builder.damage.add(new SystemsHullDamage(new BlockCell(4, 1, 0), 700));
        return builder.build();
    }

    static Builder builder() {
        return new Builder();
    }

    /** A projection under construction, every list mutable. */
    static final class Builder {
        final List<SystemsShieldFace> faces = new ArrayList<>();
        final List<SystemsComponentRow> components = new ArrayList<>();
        final List<SystemsReactorRow> reactors = new ArrayList<>();
        final List<SystemsCompartmentRow> rooms = new ArrayList<>();
        final List<BlockCell> breaches = new ArrayList<>();
        final List<SystemsHullDamage> damage = new ArrayList<>();
        /** Breach cells the server counted past its list. */
        int omittedBreaches;
        /** Hit hull blocks the server counted, at least the list's size; negative means exactly the list. */
        int damagedBlocks = -1;
        /** Blocks destroyed outright and still owed a rebuild (ADR-0068). */
        int destroyedBlocks;
        SystemsPowerSummary power = new SystemsPowerSummary(true, 1, 0, 900_000, 450_000, 400_000, 400_000, 10_000,
                500);

        Builder() {
            for (ShieldRegion region : ShieldRegion.values()) {
                faces.add(new SystemsShieldFace(region, 900, 1_000, true, false, 1));
            }
            components.add(component(0, 0, 1, 9));
            components.add(component(0, 2, 1, 9));
            components.add(component(1, 0, 0, 9));
            components.add(component(2, 0, 1, -9));
            components.add(component(3, 0, 3, 0));
            components.add(component(5, -2, 1, 0));
            components.add(component(6, 0, 4, 6));
            reactors.add(new SystemsReactorRow(new BlockCell(0, 1, -9), ReactorMode.RUNNING, 900_000, 500, 300,
                    ThermalAlarmLevel.values()[0]));
            rooms.add(room(1, new BlockCell(-2, 0, 4), new BlockCell(2, 2, 8), 101_000, 210, false));
            rooms.add(room(2, new BlockCell(-3, 0, -3), new BlockCell(3, 2, 3), 100_000, 210, false));
        }

        /** ADR-0158: the hull's defenses, none by default. */
        Optional<dev.voidcraft.contract.systems.SystemsHullDefense> defense = Optional.empty();

        ShipSystemsProjection build() {
            return new ShipSystemsProjection(TYPES, components, 0, faces, power, reactors, 0, rooms, 0, breaches,
                    omittedBreaches, damage, Math.max(damagedBlocks, damage.size()), ShieldColour.BLUE,
                            destroyedBlocks, defense);
        }
    }

    static SystemsComponentRow component(int type, int x, int y, int z) {
        return new SystemsComponentRow(type, new BlockCell(x, y, z), 1_000, ComponentOperatingState.OPERATIONAL,
                Optional.of(new SystemsPowerFeed(10_000, 1_000, PowerShedReason.NONE)));
    }

    static SystemsCompartmentRow room(long id, BlockCell min, BlockCell max, int pascals, int oxygen,
            boolean breached) {
        return new SystemsCompartmentRow(id, Optional.of(BlockRegion.between(min, max)), 40, pascals, oxygen, breached,
                false);
    }

    static JsonObject lang() throws IOException {
        try (InputStream stream = SystemsFixtures.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            if (stream == null) {
                throw new IOException("en_us.json is not on the client classpath");
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    /** Adds every key a text and its nested arguments use that the lang file lacks. */
    static void collectMissing(ConsoleText text, JsonObject lang, Set<String> missing) {
        if (!lang.has(text.key())) {
            missing.add(text.key());
        }
        for (Object arg : text.args()) {
            if (arg instanceof ConsoleText nested) {
                collectMissing(nested, lang, missing);
            }
        }
    }
}
