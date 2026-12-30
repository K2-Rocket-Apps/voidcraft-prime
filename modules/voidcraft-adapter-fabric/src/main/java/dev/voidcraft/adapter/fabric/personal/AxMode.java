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

/** AX-07 selects existing personnel profiles. No independent damage, range or energy table. */
public enum AxMode {
    PENETRATOR(PersonalFireSetting.MAXIMUM, 0x248eff),
    SCATTER(PersonalFireSetting.STANDARD, 0xff690d),
    HEAVY_BEAM(PersonalFireSetting.LOW, 0xb04aff),
    SUPER_TORPEDO(PersonalFireSetting.MAXIMUM, 0x23ff74);

    private static final AxMode[] ORDER = values();
    static final String TAG = "ax07_mode";
    private final PersonalFireSetting setting;
    private final int color;

    AxMode(PersonalFireSetting setting, int color) {
        this.setting = setting;
        this.color = color;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public AxMode step(int step) {
        return ORDER[Math.floorMod(ordinal() + step, ORDER.length)];
    }

    /** The field weapon never reads the operator profile or schedules free damage sweeps. */
    public AxProfile playerProfile() {
        int duration = this == HEAVY_BEAM ? 12 : 1;
        return new AxProfile(ordinal(), 1, 10, 96, 11, 2, 0, duration, 100, 48, 96, 30);
    }

    PersonalEnergyMath.Fire firePlayer(PersonalWeaponState state, long now) {
        return PersonalEnergyMath.fire(state.withSetting(setting), PersonalWeaponTuning.rifle(), now);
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
