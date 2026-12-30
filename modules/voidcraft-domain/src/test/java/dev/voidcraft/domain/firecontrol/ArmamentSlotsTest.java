package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ArmamentSlotsTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final ShipKey OTHER = new ShipKey(2);
    private static final TickStamp T = new TickStamp(1);

    @Test
    @DisplayName("every slot answers as the slot-ordered list does, slot 1 included, after mounts are added, "
            + "removed and passed between hulls so the registry's own order is not the key order")
    void everySlotAnswersAsTheOrderedList() {
        for (long seed = 1; seed <= 5; seed++) {
            Random random = new Random(seed);
            ComponentRegistry registry = registry();
            for (int step = 0; step < 400; step++) {
                List<ComponentRecord> live = registry.recordsOf(SHIP);
                int choice = random.nextInt(10);
                if (live.isEmpty() || choice < 5) {
                    register(registry, random.nextBoolean() ? SHIP : OTHER, random);
                } else if (choice < 7) {
                    ComponentRecord record = live.get(random.nextInt(live.size()));
                    registry.remove(record.key(), SHIP, record.revision(), ComponentCause.FIXTURE, T);
                } else {
                    List<ComponentRecord> away = registry.recordsOf(OTHER);
                    ComponentRecord record = away.isEmpty() || random.nextBoolean()
                            ? live.get(random.nextInt(live.size())) : away.get(random.nextInt(away.size()));
                    registry.transferOwnership(record.key(), record.ship(), record.revision(),
                            record.ship().equals(SHIP) ? OTHER : SHIP, ComponentCause.FIXTURE, T);
                }
                for (FireMount mount : FireMount.values()) {
                    List<ComponentRecord> ordered = mount == FireMount.WEAPON
                            ? ArmamentSlots.weapons(registry, SHIP) : ArmamentSlots.launchers(registry, SHIP);
                    for (int slot = 0; slot <= ordered.size() + 1; slot++) {
                        Optional<ComponentKey> expected = slot >= 1 && slot <= ordered.size()
                                ? Optional.of(ordered.get(slot - 1).key()) : Optional.empty();
                        assertEquals(expected, ArmamentSlots.keyOf(registry, SHIP, mount, slot),
                                "seed " + seed + " step " + step + " " + mount + " slot " + slot);
                    }
                }
            }
        }
    }

    private static void register(ComponentRegistry registry, ShipKey ship, Random random) {
        BlockCell cell = new BlockCell(random.nextInt(30), 0, random.nextInt(30));
        ComponentPlacement placement = new ComponentPlacement(cell, new ModelVector(1, 0, 0));
        ComponentHealth health = new ComponentHealth(100, 100);
        if (random.nextBoolean()) {
            registry.register(ship, WeaponTypes.BEAM_MOUNT, placement, health, ComponentOperatingState.OPERATIONAL,
                    Optional.of(new WeaponExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 500,
                            WeaponState.initial())),
                    ComponentCause.FIXTURE, T);
        } else {
            registry.register(ship, LauncherTypes.LAUNCHER_MOUNT, placement, health,
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                            LauncherState.initial())),
                    ComponentCause.FIXTURE, T);
        }
    }

    private static ComponentRegistry registry() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WeaponTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        return new ComponentRegistry(catalog);
    }
}
