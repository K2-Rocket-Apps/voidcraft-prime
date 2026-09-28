package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.launcher.LauncherMagazineAssociationSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.MagazineExtension;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Issue #271's magazine and launcher class check. A magazine feeds only a launcher of its own class
 * ({@link LauncherMagazineAssociationSystem#compatible}), so a light magazine beside a standard
 * launcher is ammunition nobody can fire, and nothing else on a console says why.
 *
 * <p>Two findings, both warnings, both at the magazine's own cell: a magazine wired to a launcher
 * of another class (only the fixture rig can wire one; placed magazines are never associated
 * across classes), and a magazine with no launcher of its class aboard while launchers of another
 * class are. A ship whose magazines all match reports nothing here, so every lint report of a
 * standard-only hull is exactly what it was before classes existed.
 */
final class ShipLintLauncher {

    private ShipLintLauncher() {
    }

    static List<ShipLintFinding> check(List<ComponentRecord> components) {
        Map<ComponentKey, ComponentRecord> launchers = new LinkedHashMap<>();
        Map<ComponentGrade, Integer> launcherClasses = new EnumMap<>(ComponentGrade.class);
        for (ComponentRecord record : components) {
            if (record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
                launchers.put(record.key(), record);
                launcherClasses.merge(record.grade(), 1, Integer::sum);
            }
        }
        List<ShipLintFinding> findings = new ArrayList<>();
        if (launchers.isEmpty()) {
            return findings;
        }
        for (ComponentRecord magazine : components) {
            if (!magazine.typeId().equals(LauncherTypes.MAGAZINE)
                    || !(magazine.extension().orElse(null) instanceof MagazineExtension extension)) {
                continue;
            }
            Optional<ComponentRecord> fed = extension.feedsLauncher().map(launchers::get);
            if (fed.isPresent() && !LauncherMagazineAssociationSystem.compatible(magazine, fed.get())) {
                findings.add(new ShipLintFinding(ShipLintSeverity.WARN, "launcher.magazine_class_mismatch",
                        magazine.grade() + " magazine " + magazine.key() + " is wired to "
                                + fed.get().grade() + " launcher " + fed.get().key()
                                + "; a magazine feeds only a launcher of its own class",
                        Optional.of(magazine.placement().cell())));
            } else if (fed.isEmpty() && !launcherClasses.containsKey(magazine.grade())) {
                findings.add(new ShipLintFinding(ShipLintSeverity.WARN, "launcher.magazine_class_unmatched",
                        magazine.grade() + " magazine " + magazine.key() + " has no " + magazine.grade()
                                + " launcher aboard to feed; launchers aboard: " + launcherClasses,
                        Optional.of(magazine.placement().cell())));
            }
        }
        return findings;
    }
}
