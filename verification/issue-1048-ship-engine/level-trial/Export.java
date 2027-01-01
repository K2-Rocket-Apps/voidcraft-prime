package dev.voidcraft.trial;

import dev.voidcraft.bootstrap.scenario.LabShips;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Export {
    private Export() {
    }

    public static void main(String[] args) throws IOException {
        var hull = new LabShips().get("endeavour").withoutPlate();
        Path file = Path.of(args[0]);
        Files.createDirectories(file.getParent());
        try (var writer = Files.newBufferedWriter(file)) {
            for (int i = 0; i < hull.count(); i++) {
                var cell = hull.cell(i);
                writer.write(cell.x() + " " + cell.y() + " " + cell.z() + " " + hull.block(i) + "\n");
            }
        }
    }
}
