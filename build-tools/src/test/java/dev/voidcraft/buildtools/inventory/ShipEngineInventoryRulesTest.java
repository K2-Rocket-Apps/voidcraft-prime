package dev.voidcraft.buildtools.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What counts as a mixin or a collision source, and which rows are refused, on a small tree built for each test. */
final class ShipEngineInventoryRulesTest {

    private static final String JAVA = "modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/";
    private static final String SOLVER = JAVA + "collision/Solver.java";
    private static final String MIXIN_ROW = "dev.voidcraft.mixin.ShipMixin\tserver\tLevel\tyes\tdrop\t-\tVS only";
    private static final String SOLVER_ROW = SOLVER + "\t10\t-\tcrash\tscrap\tThe solver replaces it";

    @TempDir
    private Path repository;

    @BeforeEach
    void aTreeWhereEverythingIsListed() throws IOException {
        write("modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json",
                "{\"package\": \"dev.voidcraft.mixin\", \"mixins\": [\"ShipMixin\"]}");
        write(SOLVER, "package dev.voidcraft.domain.collision;\nfinal class Solver { }\n");
        write(JAVA + "power/Reactor.java", "package dev.voidcraft.domain.power;\nfinal class Reactor { }\n");
        mixinRows(MIXIN_ROW);
        collisionRows(SOLVER_ROW);
        patchRows("common:entity.MixinEntity\tboth\tEntity\tkeep\t3\tCrew stand on a moving deck");
    }

    @Test
    void acceptsATreeWhereEverythingIsListed() throws IOException {
        assertEquals(List.of(), ShipEngineInventory.problems(repository));
    }

    @Test
    void namesAMixinNobodyListed() throws IOException {
        write("modules/voidcraft-client/src/main/resources/voidcraft.client.mixins.json",
                "{\"package\": \"dev.voidcraft.client\", \"client\": [\"CameraMixin\"],"
                        + " \"server\": [\"a.TickMixin\"]}");

        assertEquals(List.of("voidcraft-mixins.tsv: no row for dev.voidcraft.client.CameraMixin",
                "voidcraft-mixins.tsv: no row for dev.voidcraft.client.a.TickMixin"),
                ShipEngineInventory.problems(repository));
    }

    @Test
    void namesACollisionSourceNobodyListedByPackageByNameAndByImport() throws IOException {
        write(JAVA + "collision/Probe.java", "package dev.voidcraft.domain.collision;\n");
        write("modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/contact/Patch.java", "");
        write(JAVA + "bridge/CollisionAlarm.java", "package dev.voidcraft.domain.bridge;\n");
        write(JAVA + "bridge/Helm.java",
                "package dev.voidcraft.domain.bridge;\n\nimport dev.voidcraft.domain.collision.Solver;\n");
        write("modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/collision/SolverTest.java", "");

        assertEquals(List.of(
                "collision-sources.tsv: no row for "
                        + "modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/contact/Patch.java",
                "collision-sources.tsv: no row for " + JAVA + "bridge/CollisionAlarm.java",
                "collision-sources.tsv: no row for " + JAVA + "bridge/Helm.java",
                "collision-sources.tsv: no row for " + JAVA + "collision/Probe.java"),
                ShipEngineInventory.problems(repository));
    }

    @Test
    void namesARowWhoseMixinOrSourceIsGone() throws IOException {
        mixinRows(MIXIN_ROW, "dev.voidcraft.mixin.OldMixin\tclient\tGui\tno\tkeep\t-\tDraws the HUD");
        Files.delete(repository.resolve(SOLVER));

        assertEquals(List.of("collision-sources.tsv: " + SOLVER + " is not in the tree",
                "voidcraft-mixins.tsv: dev.voidcraft.mixin.OldMixin is in no mixin config"),
                ShipEngineInventory.problems(repository));
    }

    @Test
    void doesNotExpectASourceThatOnlyThePullRequestHas() throws IOException {
        collisionRows(SOLVER_ROW, JAVA + "collision/Envelope.java\t-\t313\tcrash\trework\tThe crush law");

        assertEquals(List.of(), ShipEngineInventory.problems(repository));
    }

    @Test
    void refusesARowThatDecidesNothing() throws IOException {
        mixinRows(MIXIN_ROW.replace("\tdrop\t", "\tmaybe\t"));
        collisionRows(SOLVER_ROW, SOLVER_ROW);
        patchRows("common:entity.MixinEntity\tboth\tEntity\tkeep\t3\t ", "common:Two\tboth\tEntity\tkeep\t3");

        assertEquals(List.of("collision-sources.tsv: line 3 repeats " + SOLVER,
                "voidcraft-mixins.tsv: line 2 decides 'maybe', which is none of [keep, drop]",
                "vs-patches.tsv: line 2 gives no reason",
                "vs-patches.tsv: line 3 has 5 columns, not 6"),
                ShipEngineInventory.problems(repository));
    }

    @Test
    void refusesAListWithAnotherHeader() throws IOException {
        write("docs/ship-engine-inventory/vs-patches.tsv", "mixin\tverdict\n");

        assertEquals(List.of("vs-patches.tsv: the first line must be [mixin, side, target, decision, phase, reason]"),
                ShipEngineInventory.problems(repository));
    }

    private void mixinRows(String... rows) throws IOException {
        table("voidcraft-mixins.tsv", "mixin\tside\ttarget\tbecause_of_vs\tdecision\tphase\treason", rows);
    }

    private void collisionRows(String... rows) throws IOException {
        table("collision-sources.tsv", "file\tdevelop_lines\tpr996_lines\trole\tdecision\treason", rows);
    }

    private void patchRows(String... rows) throws IOException {
        table("vs-patches.tsv", "mixin\tside\ttarget\tdecision\tphase\treason", rows);
    }

    private void table(String name, String header, String... rows) throws IOException {
        write("docs/ship-engine-inventory/" + name, header + "\n" + String.join("\n", rows) + "\n");
    }

    private void write(String path, String content) throws IOException {
        Path file = repository.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
