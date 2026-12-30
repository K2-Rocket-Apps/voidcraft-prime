package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.AxProfile;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalShotProfile;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import net.minecraft.world.item.ItemStack;

/** Developer and player versions share colors. The field model pays for every ray in its burst. */
public enum AxMode {
    // Setting, color, rays per pulse, pulses, EU per ray, cycle ticks, heat per burst.
    PENETRATOR(PersonalFireSetting.MAXIMUM, 0x248eff, 1, 1, 30, 24, 36),
    SCATTER(PersonalFireSetting.STANDARD, 0xff690d, 5, 1, 6, 18, 30),
    HEAVY_BEAM(PersonalFireSetting.LOW, 0xb04aff, 1, 3, 8, 14, 26),
    SUPER_TORPEDO(PersonalFireSetting.MAXIMUM, 0x23ff74, 1, 1, 44, 40, 60);

    private static final AxMode[] ORDER = values();
    static final String TAG = "ax07_mode";
    private final PersonalFireSetting setting;
    private final int color;
    private final List<PersonalShotProfile> fieldRays;
    private final PersonalWeaponTuning fieldPower;
    private final int pulses;

    AxMode(PersonalFireSetting setting, int color, int rays, int pulses, int energy, int cycle, int heat) {
        this.setting = setting;
        this.color = color;
        this.pulses = pulses;
        var rifle = PersonalWeaponTuning.rifle();
        var family = rays == 1 ? rifle : PersonalWeaponTuning.pistol();
        double range = family.shot(setting).orElseThrow().rangeMetres();
        fieldRays = Collections.nCopies(rays, new PersonalShotProfile(energy, cycle, heat, range));
        var cost = new PersonalShotProfile(energy * rays * pulses, cycle, heat, range);
        fieldPower = new PersonalWeaponTuning(rifle.family(), rifle.cellCapacityEu(), rifle.capacitorCapacityEu(),
                1000, rifle.coolingPerTick(), rifle.warningHeat(), rifle.tripHeat(), rifle.recoverHeat(),
                java.util.Map.of(setting, cost));
    }

    public PersonalWeaponTuning playerTuning() {
        return fieldPower;
    }

    List<PersonalShotProfile> playerRays() {
        return fieldRays;
    }

    boolean playerPulse(int tick) {
        return tick >= 0 && tick % 4 == 0 && tick / 4 < pulses;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public AxMode step(int step) {
        return ORDER[Math.floorMod(ordinal() + step, ORDER.length)];
    }

    /** The field weapon never reads the operator profile or schedules free damage sweeps. */
    public AxProfile playerProfile() {
        int duration = pulses > 1 ? pulses * 4 : 1;
        return new AxProfile(ordinal(), 1, 10, 96, 11, this == SUPER_TORPEDO ? 3 : 2,
                0, duration, 100, 48, 96, 30);
    }

    PersonalEnergyMath.Fire firePlayer(PersonalWeaponState state, long now) {
        return PersonalEnergyMath.fire(state.withSetting(setting), fieldPower, now);
    }

    /** Only heat is integrated. No capacitor, pack, trip lockout, or cycle time, even on legacy stacks. */
    public PersonalWeaponState discharge(PersonalWeaponState previous, long now) {
        var rifle = PersonalWeaponTuning.rifle();
        var cooled = PersonalEnergyMath.advance(previous, rifle, now);
        int heat = Math.min(rifle.tripHeat(), cooled.heat()) + rifle.shot(setting).orElseThrow().heatPerShot();
        return new PersonalWeaponState(false, 0, 0, Math.min(heat, rifle.tripHeat()), false, 0, now, setting);
    }

    public int rgb() {
        return color;
    }

    public PersonalFireSetting setting() {
        return setting;
    }

    public static AxMode of(ItemStack stack) {
        return stack.getTag() == null ? PENETRATOR : PENETRATOR.step(stack.getTag().getInt(TAG));
    }

    public List<PersonalShotProfile> rays() {
        var profile = PersonalWeaponTuning.rifle().shot(setting).orElseThrow();
        if (this != SCATTER) {
            return List.of(profile);
        }
        var pellet = PersonalWeaponTuning.pistol().shot(PersonalFireSetting.LOW).orElseThrow();
        return Collections.nCopies(profile.energyEu() / pellet.energyEu(), pellet);
    }
}
