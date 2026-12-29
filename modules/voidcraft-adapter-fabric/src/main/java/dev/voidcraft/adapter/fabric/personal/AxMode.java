package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalFireSetting;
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

    public int chargeTicks() {
        return switch (this) {
            case PENETRATOR -> 3;
            case SCATTER -> 5;
            case HEAVY_BEAM -> 16;
            case SUPER_TORPEDO -> 9;
        };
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
        var paid = PersonalWeaponTuning.rifle().shot(setting).orElseThrow();
        if (this != SCATTER) {
            return List.of(paid);
        }
        var pellet = PersonalWeaponTuning.pistol().shot(PersonalFireSetting.LOW).orElseThrow();
        return Collections.nCopies(paid.energyEu() / pellet.energyEu(), pellet);
    }
}
