package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.schematic.CaptainFootKeys;
import dev.voidcraft.client.schematic.CaptainHoloLayout;
import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import dev.voidcraft.client.schematic.CaptainLayoutMode;
import dev.voidcraft.client.schematic.CaptainPage;
import dev.voidcraft.client.schematic.CaptainStationReport;
import dev.voidcraft.client.schematic.SensorFitReport;
import dev.voidcraft.client.schematic.SystemsDisplayChips;
import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Captain's second console: the Master Systems Display's pages, server data, keys and commands, laid out by
 * {@link CaptainHoloLayout} over the whole window in the holo consoles' look, with a row of the display's own keys
 * along its foot.
 *
 * <p>It is the first console with other places and another drawing, and nothing else: every page, chip, card, tab,
 * click and key the first console answers, this one answers through the same code, because the layout it hands that
 * code is the same type in the same GUI pixels. What it adds is the foot row (Q and E step through all ten pages, O
 * goes back to the whole ship, I, ] and [ work the cutaway, F gives the ship the whole body, H goes back to the first
 * console) and two readouts that follow the ship's real equipment: {@link #sensorReport()}, what she can really see
 * with, and {@link #stationReport()}, what each station is doing as far as this seat is told.
 *
 * <p>While a name is being typed into the crew page's field, every key but Escape and Tab is the field's: the foot
 * row's letters are typed, and E, which is also the game's inventory key, does not close the console under them.
 */
class CaptainHoloScreen extends CaptainConsoleScreen {

    /** Whether the full view is on, kept for as long as the client runs, as the page is. */
    private static boolean full;

    private CaptainHoloLayout holo = CaptainHoloLayout.of(640, 360, 1.0, false);
    /** How many transporter statuses had arrived when this console opened: older ones may be another console's. */
    private final long transporterBaseline = TransporterStatusClient.received();

    private ShipSystemsProjection sensorsOf;
    private BridgeReadoutProjection sensorsReadout;
    private ScienceProjection sensorsReport;
    private SensorFitReport sensors = SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty());
    private boolean sensorsMade;
    private List<SystemsDisplayChips.Chip> chipsOf;
    private SensorFitReport chipsSensors;
    private List<SystemsDisplayChips.Chip> honestChips = List.of();

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    CaptainHoloScreen(CaptainConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    CaptainLayoutMode layoutMode() {
        return CaptainLayoutMode.HOLO;
    }

    /**
     * The layout for the window, not the GUI size: the holo consoles lay out in whole framebuffer pixels. The full
     * view applies to the pages that show the ship; the Viewer and crew pages keep the card's room.
     */
    @Override
    SystemsDisplayLayout arrange(int guiWidth, int guiHeight) {
        boolean wide = full && page().hologram();
        if (minecraft == null) {
            holo = CaptainHoloLayout.of(Math.max(1, guiWidth), Math.max(1, guiHeight), 1.0, wide);
        } else {
            Window window = minecraft.getWindow();
            holo = CaptainHoloLayout.of(window.getWidth(), window.getHeight(), window.getGuiScale(), wide);
        }
        return holo.display();
    }

    @Override
    Rect authorizeChip() {
        return holo.gui(holo.authorize());
    }

    @Override
    Rect droneChip() {
        return holo.gui(holo.drones());
    }

    /** The key answers the mouse and the gamepad, but this console's look draws it. */
    @Override
    void placeDroneKey(HoloButton key) {
        addWidget(key);
    }

    /** @return where everything goes, in the holo consoles' units */
    CaptainHoloLayout holo() {
        return holo;
    }

    /** @return whether the full view is on; it shows only on the pages with the ship */
    boolean fullView() {
        return full;
    }

    // ------------------------------------------------------------------------------------------ the foot row

    /**
     * @param key a foot key
     * @return where it is, in GUI pixels
     */
    Rect footKey(Key key) {
        return holo.gui(holo.key(key));
    }

    /**
     * @param key a foot key
     * @return whether pressing it would change anything now
     */
    boolean live(Key key) {
        return CaptainFootKeys.live(key, footState());
    }

    /**
     * @param key a foot key
     * @return whether what it switches on is on
     */
    boolean lit(Key key) {
        return CaptainFootKeys.lit(key, footState());
    }

    private CaptainFootKeys.State footState() {
        return new CaptainFootKeys.State(page(), schematic().decks().count(), cutDeck(), full);
    }

    /**
     * Presses a foot key, as a click or its keyboard key does. A key that is not live does nothing.
     *
     * @param key the key
     */
    void press(Key key) {
        if (!live(key)) {
            return;
        }
        switch (key) {
            case PREVIOUS -> show(page().step(-1));
            case NEXT -> show(page().step(1));
            case OVERVIEW -> {
                closeCutaway();
                show(CaptainPage.OVERVIEW);
            }
            case CUTAWAY -> toggleCutaway();
            case DECK_UP -> moveDeck(1);
            case DECK_DOWN -> moveDeck(-1);
            case FULL_VIEW -> full = !full;
            case CLASSIC -> swapConsoles();
        }
        settle();
    }

    /** Lays the console out again when the full view has been turned on or off, or a page came or went with it. */
    private void settle() {
        if (minecraft != null && minecraft.screen == this && holo.full() != (full && page().hologram())) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        settle();
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (Key key : Key.values()) {
                if (footKey(key).contains(mouseX, mouseY)) {
                    press(key);
                    return true;
                }
            }
        }
        boolean used = super.mouseClicked(mouseX, mouseY, button);
        settle();
        return used;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (typing()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_TAB) {
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
            // The field first, as the screen would ask it. A letter it leaves is still being typed (it arrives as a
            // character), so nothing else may have the key: not a foot key, and not the inventory key's close.
            GuiEventListener field = getFocused();
            if (field != null) {
                field.keyPressed(keyCode, scanCode, modifiers);
            }
            return true;
        }
        Optional<Key> foot = switch (keyCode) {
            case GLFW.GLFW_KEY_Q -> Optional.of(Key.PREVIOUS);
            case GLFW.GLFW_KEY_E -> Optional.of(Key.NEXT);
            case GLFW.GLFW_KEY_O -> Optional.of(Key.OVERVIEW);
            case GLFW.GLFW_KEY_F -> Optional.of(Key.FULL_VIEW);
            default -> Optional.empty();
        };
        if (foot.isPresent()) {
            press(foot.get());
            return true;
        }
        // I, ] and [ are the first console's own cutaway keys, and H its swap; they answer as they do there.
        boolean used = super.keyPressed(keyCode, scanCode, modifiers);
        settle();
        return used;
    }

    @Override
    public void controls(List<Focus> targets) {
        super.controls(targets);
        for (Key key : Key.values()) {
            if (live(key)) {
                Rect rect = footKey(key);
                targets.add(new Focus(rect.x(), rect.y(), rect.width(), rect.height()));
            }
        }
    }

    // ------------------------------------------------------------------------------------------ the readouts

    /** @return what the ship can really see with, from this seat's own feeds */
    SensorFitReport sensorReport() {
        Optional<Long> ship = currentShip();
        ShipSystemsProjection systems = ship.flatMap(ShipSystemsClientState::projection).orElse(null);
        BridgeReadoutProjection readout = ship.flatMap(BridgeReadoutClientState::readout).orElse(null);
        ScienceProjection report = ScienceClientState.current().orElse(null);
        if (!sensorsMade || systems != sensorsOf || readout != sensorsReadout || report != sensorsReport) {
            sensorsMade = true;
            sensorsOf = systems;
            sensorsReadout = readout;
            sensorsReport = report;
            Optional<ScienceStationProjection> science = Optional.ofNullable(readout)
                    .filter(BridgeReadoutProjection::available).map(BridgeReadoutProjection::science);
            sensors = SensorFitReport.of(Optional.ofNullable(systems), science, Optional.ofNullable(report));
        }
        return sensors;
    }

    /** @return one line for each station, from this seat's own feeds */
    CaptainStationReport stationReport() {
        Optional<Long> ship = currentShip();
        return CaptainStationReport.of(ship.flatMap(BridgeReadoutClientState::readout),
                ship.flatMap(ShipSystemsClientState::projection), sensorReport(), transporter());
    }

    /** The transporters' status, only when the server sent it to this seat while this console was open. */
    private Optional<TransporterShipStatus> transporter() {
        return TransporterStatusClient.received() > transporterBaseline ? TransporterStatusClient.status()
                : Optional.empty();
    }

    /**
     * The chips, with the Sensors chip read from {@link #sensorReport()}: a ship with no working array shows what is
     * wrong with them, never a contact count that reads as an empty sky.
     */
    @Override
    List<SystemsDisplayChips.Chip> chips() {
        List<SystemsDisplayChips.Chip> chips = super.chips();
        SensorFitReport report = sensorReport();
        if (chips != chipsOf || report != chipsSensors) {
            chipsOf = chips;
            chipsSensors = report;
            List<SystemsDisplayChips.Chip> honest = new ArrayList<>(chips.size());
            for (SystemsDisplayChips.Chip chip : chips) {
                honest.add(chip.mode() == SystemsDisplayMode.SENSORS ? report.chip() : chip);
            }
            honestChips = List.copyOf(honest);
        }
        return honestChips;
    }
}
