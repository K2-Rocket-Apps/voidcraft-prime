package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.personal.PersonalFireSetting;
import java.lang.reflect.Method;
import java.util.HashSet;

/** Run against the development classpath before and after implementing the item. */
public final class AxContract {
    public static void main(String[] args) throws Exception {
        Class<?> mode;
        try {
            mode = Class.forName("dev.voidcraft.adapter.fabric.personal.AxMode");
        } catch (ClassNotFoundException absent) {
            throw new AssertionError("AX-07 has no authoritative four-mode weapon rules", absent);
        }
        var all = mode.getEnumConstants();
        var colors = new HashSet<Integer>();
        if (all.length != 4) throw new AssertionError("modes");
        Method next = mode.getMethod("step", int.class);
        for (int i = 0; i < 4; ++i) {
            Object m = all[i];
            if (next.invoke(m, 1) != all[(i + 1) % 4] || next.invoke(m, -1) != all[(i + 3) % 4]) {
                throw new AssertionError("cycle");
            }
            var setting = (PersonalFireSetting) mode.getMethod("setting").invoke(m);
            var paid = PersonalWeaponTuning.rifle().shot(setting).orElseThrow();
            var rays = (java.util.List<?>) mode.getMethod("rays").invoke(m);
            if ((i == 1) != (rays.size() > 1)) throw new AssertionError("scatter only");
            int total = 0;
            for (Object ray : rays) {
                var profile = (dev.voidcraft.model.personal.PersonalShotProfile) ray;
                if (profile.rangeMetres() > paid.rangeMetres()) throw new AssertionError("extended range");
                if (i == 1 && !profile.equals(PersonalWeaponTuning.pistol().shot(PersonalFireSetting.LOW)
                        .orElseThrow())) throw new AssertionError("pellet rule");
                if (i != 1 && !profile.equals(paid)) throw new AssertionError("shot rule");
                total += profile.energyEu();
            }
            if (total != paid.energyEu()) throw new AssertionError("energy duplicated");
            colors.add((Integer) mode.getMethod("rgb").invoke(m));
        }
        if (colors.size() != 4) throw new AssertionError("indistinguishable modes");
        System.out.println("PASS four modes, cycle, shot energy, profile ranges and palette");
    }
}
