package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.model.space.BlockCell;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Writes the blocks of every hull a scenario can cast (ADR-0138), one text file each and "x y z block facing" a line,
 * for {@code scripts/render-ship-pictures.py} to draw the cast picker's pictures from. Run by hand when a hull changes
 * shape, with the folder to write into; it is no test.
 */
public final class HullBlockDump {

    private HullBlockDump() {
    }

    /**
     * @param args the folder to write into
     * @throws IOException when a file cannot be written
     */
    public static void main(String[] args) throws IOException {
        Path out = Files.createDirectories(Path.of(args[0]));
        for (CastHull hull : CastHull.values()) {
            try (PrintWriter lines = new PrintWriter(Files.newBufferedWriter(out.resolve(hull.option().id() + ".txt"),
                    StandardCharsets.UTF_8))) {
                if (hull == CastHull.TEMPEST) {
                    CoscoHull plan = new CoscoHull(HullProfile.TEMPEST.length(), HullProfile.TEMPEST);
                    plan.sections().forEach(section -> plan.fillSection(section, (x, y, z, type, facing) ->
                            lines.println(line(new BlockCell(x, y, z), new Blueprint.Placement(type, facing)))));
                } else {
                    hull.blueprint().blocks().forEach((cell, block) -> lines.println(line(cell, block)));
                }
            }
        }
    }

    private static String line(BlockCell cell, Blueprint.Placement block) {
        return String.format(Locale.ROOT, "%d %d %d %s %s", cell.x(), cell.y(), cell.z(), block.type(),
                block.facing().map(Enum::name).orElse("-"));
    }
}
