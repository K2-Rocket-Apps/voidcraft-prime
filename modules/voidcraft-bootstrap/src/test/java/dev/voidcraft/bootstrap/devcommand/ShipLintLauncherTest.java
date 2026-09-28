package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #271: the shipyard lint warns when a magazine and the launcher it should feed differ in class. */
class ShipLintLauncherTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final ComponentKey LAUNCHER = new ComponentKey(10);
    private static final ComponentKey MAGAZINE = new ComponentKey(20);
    private static final BlockCell MAGAZINE_CELL = new BlockCell(2, 0, -3);

    @Test
    @DisplayName("matching classes, and every standard-only hull, report nothing at all")
    void matchingClassesAreSilent() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(List.of(), ShipLintLauncher.check(List.of(
                    launcher(grade), magazine(grade, Optional.of(LAUNCHER)))), grade.name());
        }
        assertEquals(List.of(), ShipLintLauncher.check(List.of(
                launcher(ComponentGrade.STANDARD), magazine(ComponentGrade.STANDARD, Optional.empty()))),
                "an unassociated standard magazine beside a standard launcher is the association system's to wire");
        assertEquals(List.of(), ShipLintLauncher.check(List.of(magazine(ComponentGrade.LIGHT, Optional.empty()))),
                "a ship with no launcher at all is not a class mismatch");
    }

    @Test
    @DisplayName("a magazine wired to a launcher of another class warns at the magazine's cell")
    void wiredAcrossClassesWarns() {
        List<ShipLintFinding> findings = ShipLintLauncher.check(List.of(
                launcher(ComponentGrade.CAPITAL), magazine(ComponentGrade.STANDARD, Optional.of(LAUNCHER))));
        assertEquals(1, findings.size());
        ShipLintFinding finding = findings.get(0);
        assertEquals(ShipLintSeverity.WARN, finding.severity());
        assertEquals("launcher.magazine_class_mismatch", finding.code());
        assertEquals(Optional.of(MAGAZINE_CELL), finding.cell());
        assertTrue(finding.humanLine().contains("STANDARD magazine component#20 is wired to CAPITAL launcher"
                + " component#10"), finding.humanLine());
    }

    @Test
    @DisplayName("a magazine with no launcher of its class aboard warns, naming the classes that are")
    void noLauncherOfItsClassWarns() {
        List<ShipLintFinding> findings = ShipLintLauncher.check(List.of(
                launcher(ComponentGrade.STANDARD), magazine(ComponentGrade.LIGHT, Optional.empty())));
        assertEquals(1, findings.size());
        assertEquals("launcher.magazine_class_unmatched", findings.get(0).code());
        assertEquals(ShipLintSeverity.WARN, findings.get(0).severity());
        assertEquals(Optional.of(MAGAZINE_CELL), findings.get(0).cell());
        assertTrue(findings.get(0).message().contains("launchers aboard: {STANDARD=1}"), findings.get(0).message());
    }

    private static ComponentRecord launcher(ComponentGrade grade) {
        return record(LAUNCHER, LauncherTypes.LAUNCHER_MOUNT, new BlockCell(0, 0, -4), grade, Optional.empty());
    }

    private static ComponentRecord magazine(ComponentGrade grade, Optional<ComponentKey> feeds) {
        MunitionKind kind = grade == ComponentGrade.LIGHT ? MunitionKind.MISSILE : MunitionKind.TORPEDO;
        MagazineExtension extension = new MagazineExtension(LauncherTypes.MAGAZINE, feeds, kind,
                MagazineState.initial(MagazineTuning.forKind(kind, grade), kind));
        return record(MAGAZINE, LauncherTypes.MAGAZINE, MAGAZINE_CELL, grade, Optional.of(extension));
    }

    private static ComponentRecord record(ComponentKey key, ComponentTypeId type, BlockCell cell,
            ComponentGrade grade, Optional<ComponentExtension> extension) {
        return new ComponentRecord(key, SHIP, type, ComponentOrigin.PHYSICAL,
                new ComponentPlacement(cell, new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, new ComponentRevision(1), extension, new TickStamp(1),
                ComponentCause.DISCOVERY, grade);
    }
}
