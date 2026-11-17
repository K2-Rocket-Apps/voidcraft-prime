package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #272 (ADR-0071): the weapon bank index is kept by commit events, never by walking a ship. */
class WeaponBankIndexTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final ShipKey OTHER = new ShipKey(2);
    private static final ModelVector BOW = new ModelVector(0, 0, 1);
    private static final ModelVector PORT = new ModelVector(1, 0, 0);
    private static final WeaponBank BOW_PHASERS = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
    private static final WeaponBank PORT_PHASERS = new WeaponBank(BankFamily.PHASER, BankSector.PORT);

    private long tick = 1L;

    @Test
    @DisplayName("register, rotate, remove and transfer move one mount between banks without a rebuild")
    void eventsKeepTheBanks() {
        ComponentRegistry registry = registry();
        WeaponBankIndex index = new WeaponBankIndex(registry);
        registry.addCommitListener(index);
        ComponentRecord first = weapon(registry, SHIP, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 0, BOW);
        ComponentRecord second = weapon(registry, SHIP, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 2, BOW);
        assertEquals(List.of(first.key(), second.key()), index.mountsOf(SHIP, BOW_PHASERS));
        assertEquals(1, index.rebuilds(), "built once, on the first question");

        ComponentRecord turned = registry.relocate(second.key(), SHIP, second.revision(),
                new ComponentPlacement(second.placement().cell(), PORT), ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
        assertEquals(List.of(first.key()), index.mountsOf(SHIP, BOW_PHASERS));
        assertEquals(List.of(turned.key()), index.mountsOf(SHIP, PORT_PHASERS), "a rotation moves it to its new face");

        ComponentRecord beam = weapon(registry, SHIP, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 4, BOW);
        ComponentRecord tube = launcher(registry, SHIP, 6, BOW);
        weapon(registry, SHIP, PowerTypes.GENERATOR, null, 8, BOW);
        assertEquals(List.of(beam.key()), index.mountsOf(SHIP, new WeaponBank(BankFamily.BEAM, BankSector.BOW)));
        assertEquals(List.of(tube.key()), index.mountsOf(SHIP, BankFamily.LAUNCHER));
        assertEquals(List.of(first.key(), turned.key(), beam.key()), index.energyMountsOf(SHIP),
                "every energy mount, in slot order, and no launcher");
        assertEquals(Map.of(BOW_PHASERS, 1, PORT_PHASERS, 1, new WeaponBank(BankFamily.BEAM, BankSector.BOW), 1,
                new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW), 1), index.counts(SHIP));

        registry.remove(first.key(), SHIP, first.revision(), ComponentCause.FIXTURE, stamp()).orElseThrow();
        assertTrue(index.mountsOf(SHIP, BOW_PHASERS).isEmpty());

        registry.transferOwnership(beam.key(), SHIP, beam.revision(), OTHER, ComponentCause.FIXTURE, stamp())
                .orElseThrow();
        assertTrue(index.mountsOf(SHIP, BankFamily.BEAM).isEmpty());
        assertEquals(List.of(beam.key()), index.mountsOf(OTHER, BankFamily.BEAM));
        assertEquals(2, index.rebuilds(), "the other ship is built once, on its first question; this one never again");
    }

    @Test
    @DisplayName("a ship indexed before a silent restore is rebuilt from what the registry really holds")
    void aCountMismatchRebuilds() {
        ComponentRegistry registry = registry();
        WeaponBankIndex index = new WeaponBankIndex(registry);
        // Deliberately not subscribed: every change after the first question is silent to the index.
        ComponentRecord first = weapon(registry, SHIP, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 0, BOW);
        assertEquals(List.of(first.key()), index.mountsOf(SHIP, BOW_PHASERS));
        ComponentRecord second = weapon(registry, SHIP, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 2, BOW);
        assertEquals(List.of(first.key(), second.key()), index.mountsOf(SHIP, BOW_PHASERS));
        assertEquals(2, index.rebuilds());
    }

    @Test
    @DisplayName("a record's bank is its family and its forward's dominant axis; anything else has none")
    void bankOfRecord() {
        ComponentRegistry registry = registry();
        assertEquals(Optional.of(PORT_PHASERS), WeaponBankIndex.bankOf(
                weapon(registry, SHIP, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 0, PORT)));
        assertEquals(Optional.of(new WeaponBank(BankFamily.SPINAL, BankSector.BOW)), WeaponBankIndex.bankOf(
                weapon(registry, SHIP, WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, 2, BOW)));
        assertEquals(Optional.empty(), WeaponBankIndex.bankOf(
                weapon(registry, SHIP, PowerTypes.GENERATOR, null, 4, BOW)));
    }


    @Test
    @DisplayName("Issue #716: a flak cannon is in no bank, but FIRE ALL's list names it, and it is planned as a beam")
    void aFlakCannonIsInNoBankButIsListed() {
        ComponentRegistry registry = registry();
        WeaponBankIndex index = new WeaponBankIndex(registry);
        registry.addCommitListener(index);
        ComponentRecord beam = weapon(registry, SHIP, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 0, BOW);
        ComponentRecord flak = weapon(registry, SHIP, WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 2, BOW);
        ComponentRecord second = weapon(registry, SHIP, WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 4, PORT);

        assertEquals(List.of(flak.key(), second.key()), index.flakMountsOf(SHIP));
        assertEquals(List.of(beam.key()), index.energyMountsOf(SHIP), "no bank fire ever names a cannon");
        assertEquals(Map.of(new WeaponBank(BankFamily.BEAM, BankSector.BOW), 1), index.counts(SHIP));
        assertEquals(Optional.empty(), WeaponBankIndex.bankOf(flak));
        assertEquals(Optional.of(new WeaponBank(BankFamily.BEAM, BankSector.BOW)), WeaponBankIndex.firingBankOf(flak));
        assertEquals(Optional.of(new WeaponBank(BankFamily.BEAM, BankSector.PORT)),
                WeaponBankIndex.firingBankOf(second));

        registry.remove(flak.key(), SHIP, flak.revision(), ComponentCause.FIXTURE, stamp()).orElseThrow();
        assertEquals(List.of(second.key()), index.flakMountsOf(SHIP));
        registry.transferOwnership(second.key(), SHIP, second.revision(), OTHER, ComponentCause.FIXTURE, stamp())
                .orElseThrow();
        assertTrue(index.flakMountsOf(SHIP).isEmpty());
        assertEquals(List.of(second.key()), index.flakMountsOf(OTHER));
    }

    @Test
    void nullstarMountsFollowComponentChangesWithoutJoiningBanks() {
        ComponentRegistry registry = registry();
        WeaponBankIndex index = new WeaponBankIndex(registry);
        registry.addCommitListener(index);
        ComponentRecord mount = weapon(registry, SHIP, WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, 0, BOW);
        assertEquals(List.of(mount.key()), index.nullstarMountsOf(SHIP));
        assertTrue(index.counts(SHIP).isEmpty());
        registry.transferOwnership(mount.key(), SHIP, mount.revision(), OTHER, ComponentCause.FIXTURE, stamp())
                .orElseThrow();
        assertTrue(index.nullstarMountsOf(SHIP).isEmpty());
        assertEquals(List.of(mount.key()), index.nullstarMountsOf(OTHER));
    }

    private static ComponentRegistry registry() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WeaponTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        PowerTypes.registerInto(catalog);
        return new ComponentRegistry(catalog);
    }

    private ComponentRecord weapon(
            ComponentRegistry registry, ShipKey ship, ComponentTypeId type, WeaponKind kind, int x,
            ModelVector facing) {
        Optional<dev.voidcraft.model.component.ComponentExtension> extension = kind == null
                ? Optional.of(new PowerLinkExtension(type, 100, 4, true))
                : Optional.of(new WeaponExtension(type, kind, 500, WeaponState.initial()));
        return registry.register(ship, type, new ComponentPlacement(new BlockCell(x, 0, 0), facing),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL, extension, ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord launcher(ComponentRegistry registry, ShipKey ship, int x, ModelVector facing) {
        return registry.register(ship, LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(new BlockCell(x, 0, 0), facing), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        LauncherState.initial())),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
