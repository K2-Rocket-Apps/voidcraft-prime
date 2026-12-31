package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.HoloTextField;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.appearance.AppearanceSelection.Extents;
import dev.voidcraft.model.appearance.AppearanceSelection.Shape;
import dev.voidcraft.model.appearance.AppearanceSelection.Side;
import dev.voidcraft.model.space.BlockCell;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The appearance tool's panel: choose a look on the left, choose which placed blocks wear it on the right, see the
 * count and, if asked, the result in the world behind the panel before anything is sent.
 *
 * <p>The panel only asks. Apply and Restore send one request; the server re-reads every block, applies what the
 * player may change, and reports above the hotbar. The panel never pauses the game and leaves the middle of the
 * screen clear, so the selection outline and the preview can be watched while it is open.
 */
public final class AppearanceScreen extends Screen {

    /** How the selection is chosen. */
    enum Mode {
        BLOCK, BOX, RADIUS, CORNERS
    }

    private static final int ACCENT = HoloChrome.CYAN;
    private static final int AMBER = 0xFFB640;
    private static final int MARGIN = 8;
    private static final int ROW = 14;
    private static final int RECOMPUTE_DELAY_TICKS = 3;

    // Remembered between openings, so a builder restyling a hull section by section keeps their settings.
    private static Mode lastMode = Mode.BLOCK;
    private static Extents lastExtents = new Extents(2, 2, 2, 2, 2, 2);
    private static int lastRadius = 3;
    private static Set<Side> lastSides = EnumSet.allOf(Side.class);
    private static Shape lastShape = Shape.BOX;
    private static AppearanceFilter lastFilter = AppearanceFilter.ANY;
    private static int lastLimit;
    private static Block lastAppearance;
    private static AppearanceCatalog.Tab lastTab = AppearanceCatalog.Tab.ALL;

    private final Level storage;
    private final long visit;
    private final BlockCell clicked;
    private final boolean onShip;
    private Mode mode;
    private Extents extents;
    private int radius;
    private final EnumSet<Side> sides;
    private Shape shape;
    private AppearanceFilter filter;
    private int limit;
    private Block appearance;
    private AppearanceCatalog.Tab tab;
    private boolean preview;

    private HoloTextField search;
    private BlockPaletteGrid grid;
    private AppearancePreview.Estimate estimate;
    private boolean estimateDirty = true;
    private int dirtyTicks;
    private String overLimitReason;

    private int leftX;
    private int leftW;
    private int rightX;
    private int rightW;
    private int panelY;
    private int panelH;
    private int bodyY;

    private AppearanceScreen(ClientBlock target, Mode mode) {
        super(Component.translatable("screen.voidcraft.appearance.title"));
        this.storage = target.level();
        this.visit = AppearanceClientNetworking.visit();
        BlockPos pos = target.pos();
        this.clicked = new BlockCell(pos.getX(), pos.getY(), pos.getZ());
        this.onShip = target.owner().isPresent();
        this.mode = mode;
        this.extents = lastExtents;
        this.radius = lastRadius;
        this.sides = EnumSet.copyOf(lastSides);
        this.shape = lastShape;
        this.filter = lastFilter;
        this.limit = lastLimit;
        this.appearance = lastAppearance;
        this.tab = lastTab;
    }

    /**
     * The panel for a block the player right-clicked.
     *
     * @param block the clicked block and its level
     * @return the screen
     */
    public static AppearanceScreen forBlock(ClientBlock block) {
        return new AppearanceScreen(block, lastMode == Mode.CORNERS ? Mode.BLOCK : lastMode);
    }

    /**
     * The panel for the box between the marked corners.
     *
     * @param level the level containing both corners
     * @param first the first corner
     * @return the screen
     */
    public static AppearanceScreen forCorners(Level level, BlockCell first) {
        BlockPos pos = new BlockPos(first.x(), first.y(), first.z());
        return new AppearanceScreen(new ClientBlock(level, pos), Mode.CORNERS);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        int available = width - 3 * MARGIN;
        // Narrow enough to leave the middle of the view clear for the outline and the preview.
        leftW = Math.max(150, Math.min(214, (int) (width * 0.33)));
        rightW = Math.max(170, Math.min(222, (int) (width * 0.34)));
        if (leftW + rightW > available) {
            double scale = available / (double) (leftW + rightW);
            leftW = (int) (leftW * scale);
            rightW = available - leftW;
        }
        leftX = MARGIN;
        rightX = width - MARGIN - rightW;
        panelY = MARGIN;
        panelH = height - 2 * MARGIN;
        buildPalette();
        buildSelection();
        estimateDirty = true;
    }

    private void buildPalette() {
        int x = leftX + 8;
        int inner = leftW - 16;
        String query = search == null ? "" : search.getValue();
        search = new HoloTextField(font, x, panelY + 26, inner, 14,
                Component.translatable("voidcraft.appearance.search"));
        search.setHint(Component.translatable("voidcraft.appearance.search.hint"));
        search.setValue(query);
        search.setResponder(text -> refreshPalette());
        addRenderableWidget(search);
        AppearanceCatalog.Tab[] tabs = AppearanceCatalog.Tab.values();
        // Each tab as wide as its label, the spare width shared out, so no label is cut short.
        int[] widths = new int[tabs.length];
        int used = 0;
        for (int i = 0; i < tabs.length; i++) {
            widths[i] = font.width(Component.translatable("voidcraft.appearance.tab."
                    + tabs[i].name().toLowerCase(java.util.Locale.ROOT))) + 6;
            used += widths[i] + 2;
        }
        int spare = Math.max(0, inner - used) / tabs.length;
        int tabX = x;
        for (int i = 0; i < tabs.length; i++) {
            AppearanceCatalog.Tab each = tabs[i];
            int tabW = widths[i] + spare;
            HoloButton key = HoloButton.holo(Component.translatable("voidcraft.appearance.tab." + each.name()
                            .toLowerCase(java.util.Locale.ROOT)), button -> {
                        tab = each;
                        lastTab = each;
                        rebuild();
                    })
                    .bounds(tabX, panelY + 44, tabW, 13)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.tab."
                            + each.name().toLowerCase(java.util.Locale.ROOT) + ".tooltip")))
                    .build();
            key.selected(each == tab);
            addRenderableWidget(key);
            tabX += tabW + 2;
        }
        int gridTop = panelY + 62;
        int gridBottom = panelY + panelH - 34;
        grid = new BlockPaletteGrid(x, gridTop, inner, Math.max(BlockPaletteGrid.SLOT, gridBottom - gridTop),
                block -> {
                    appearance = block;
                    lastAppearance = block;
                    estimateDirty = true;
                    rebuild();
                });
        grid.setChosen(appearance);
        addRenderableWidget(grid);
        refreshPalette();
    }

    private void refreshPalette() {
        if (grid != null && minecraft != null && minecraft.player != null) {
            grid.setBlocks(AppearanceCatalog.filtered(tab, search.getValue(), minecraft.player.getInventory()));
        }
    }

    private void buildSelection() {
        int x = rightX + 8;
        int inner = rightW - 16;
        int y = panelY + 46;
        Mode[] modes = Mode.values();
        int modeW = inner / modes.length;
        for (int i = 0; i < modes.length; i++) {
            Mode each = modes[i];
            HoloButton key = HoloButton.holo(Component.translatable("voidcraft.appearance.mode."
                            + each.name().toLowerCase(java.util.Locale.ROOT)), button -> {
                        if (each == Mode.CORNERS && corner(true) == null) {
                            AppearanceCorners.setFirst(storage, clicked);
                        }
                        mode = each;
                        lastMode = each;
                        estimateDirty = true;
                        rebuild();
                    })
                    .bounds(x + i * modeW, y, modeW - 2, 13)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.mode."
                            + each.name().toLowerCase(java.util.Locale.ROOT) + ".tooltip")))
                    .build();
            key.selected(each == mode);
            addRenderableWidget(key);
        }
        y += 18;
        bodyY = y;
        y = switch (mode) {
            case BLOCK -> y + 20;
            case BOX -> buildBox(x, y, inner);
            case RADIUS -> buildRadius(x, y, inner);
            case CORNERS -> buildCorners(x, y, inner);
        };
        if (mode != Mode.BLOCK) {
            Block targetBlock = targetState().getBlock();
            Component filterLabel = filter == AppearanceFilter.ANY
                    ? Component.translatable("voidcraft.appearance.filter.any")
                    : Component.translatable("voidcraft.appearance.filter.matching", targetBlock.getName());
            addRenderableWidget(HoloButton.holo(filterLabel, button -> {
                        filter = filter == AppearanceFilter.ANY ? AppearanceFilter.MATCHING_TARGET
                                : AppearanceFilter.ANY;
                        lastFilter = filter;
                        estimateDirty = true;
                        rebuild();
                    })
                    .bounds(x, y, inner, 13)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.filter.tooltip")))
                    .build()
                    .selected(filter == AppearanceFilter.MATCHING_TARGET));
            y += 16;
            HoloStepper limitStepper = new HoloStepper(x, y, inner, 13,
                    Component.translatable("voidcraft.appearance.limit"), inner / 2, 0, AppearanceSelection.MAX_VOLUME,
                    limit, value -> {
                        limit = value;
                        lastLimit = value;
                        estimateDirty = true;
                    }).zeroText(Component.translatable("voidcraft.appearance.limit.none"));
            limitStepper.setTooltip(Tooltip.create(Component.translatable("voidcraft.appearance.limit.tooltip")));
            addRenderableWidget(limitStepper);
        }
        int bottom = panelY + panelH - 8;
        int half = (inner - 2) / 2;
        addRenderableWidget(HoloButton.holo(Component.translatable(preview
                        ? "voidcraft.appearance.preview.on" : "voidcraft.appearance.preview.off"), button -> {
                    preview = !preview;
                    estimateDirty = true;
                    if (!preview) {
                        ClientAppearances.showPreview(null);
                    }
                    rebuild();
                })
                .bounds(x, bottom - 30, half, 14)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.preview.tooltip")))
                .build()
                .selected(preview));
        HoloButton restore = HoloButton.holo(Component.translatable("voidcraft.appearance.restore"),
                        button -> send(AppearanceOperation.RESTORE))
                .bounds(x + half + 2, bottom - 30, half, 14)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.restore.tooltip")))
                .accent(AMBER)
                .build();
        addRenderableWidget(restore);
        HoloButton apply = HoloButton.holo(Component.translatable("voidcraft.appearance.apply"),
                        button -> send(AppearanceOperation.APPLY))
                .bounds(x, bottom - 14, half, 14)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.apply.tooltip")))
                .build();
        apply.active = appearance != null;
        addRenderableWidget(apply);
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.appearance.close"),
                        button -> onClose())
                .bounds(x + half + 2, bottom - 14, half, 14)
                .build());
    }

    private int buildBox(int x, int y, int inner) {
        int half = (inner - 4) / 2;
        Side[][] pairs = {{Side.UP, Side.DOWN}, {Side.NORTH, Side.SOUTH}, {Side.EAST, Side.WEST}};
        for (Side[] pair : pairs) {
            for (int i = 0; i < 2; i++) {
                Side side = pair[i];
                HoloStepper stepper = new HoloStepper(x + i * (half + 4), y, half, 13, sideName(side), 40, 0,
                        AppearanceSelection.MAX_EXTENT, extents.toward(side), value -> {
                            extents = extents.with(side, value);
                            lastExtents = extents;
                            estimateDirty = true;
                        });
                stepper.setTooltip(Tooltip.create(Component.translatable("voidcraft.appearance.extent.tooltip",
                        sideName(side))));
                addRenderableWidget(stepper);
            }
            y += 16;
        }
        return buildShape(x, y, inner);
    }

    private int buildRadius(int x, int y, int inner) {
        HoloStepper stepper = new HoloStepper(x, y, inner, 13, Component.translatable("voidcraft.appearance.radius"),
                inner / 2, 1, AppearanceSelection.MAX_EXTENT, radius, value -> {
                    radius = value;
                    lastRadius = value;
                    estimateDirty = true;
                });
        addRenderableWidget(stepper);
        y += 16;
        int third = (inner - 4) / 3;
        Side[] order = {Side.UP, Side.NORTH, Side.EAST, Side.DOWN, Side.SOUTH, Side.WEST};
        for (int i = 0; i < order.length; i++) {
            Side side = order[i];
            addRenderableWidget(HoloButton.holo(sideName(side), button -> {
                        if (!sides.remove(side)) {
                            sides.add(side);
                        }
                        lastSides = EnumSet.copyOf(sides.isEmpty() ? EnumSet.noneOf(Side.class) : sides);
                        estimateDirty = true;
                        rebuild();
                    })
                    .bounds(x + (i % 3) * (third + 2), y + (i / 3) * 15, third, 13)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.side.tooltip",
                            sideName(side))))
                    .build()
                    .selected(sides.contains(side)));
        }
        y += 31;
        return buildShape(x, y, inner);
    }

    private int buildShape(int x, int y, int inner) {
        int half = (inner - 2) / 2;
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.appearance.shape.box"), button -> {
                    shape = Shape.BOX;
                    lastShape = shape;
                    estimateDirty = true;
                    rebuild();
                })
                .bounds(x, y, half, 13)
                .build()
                .selected(shape == Shape.BOX));
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.appearance.shape.ellipsoid"),
                        button -> {
                            shape = Shape.ELLIPSOID;
                            lastShape = shape;
                            estimateDirty = true;
                            rebuild();
                        })
                .bounds(x + half + 2, y, half, 13)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.shape.ellipsoid.tooltip")))
                .build()
                .selected(shape == Shape.ELLIPSOID));
        return y + 17;
    }

    private int buildCorners(int x, int y, int inner) {
        int keyW = Math.min(64, inner / 3);
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.appearance.corner.set_a"), button -> {
                    AppearanceCorners.setFirst(storage, clicked);
                    estimateDirty = true;
                })
                .bounds(x + inner - keyW, y, keyW, 13)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.corner.set_a.tooltip")))
                .build());
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.appearance.corner.set_b"), button -> {
                    AppearanceCorners.setSecond(storage, clicked);
                    estimateDirty = true;
                })
                .bounds(x + inner - keyW, y + 15, keyW, 13)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.appearance.corner.set_b.tooltip")))
                .accent(AMBER)
                .build());
        return y + 44;
    }

    private Component sideName(Side side) {
        return Component.translatable("voidcraft.appearance.side." + (onShip ? "ship." : "ground.")
                + side.name().toLowerCase(java.util.Locale.ROOT));
    }

    private void rebuild() {
        clearWidgets();
        init();
    }

    private BlockCell corner(boolean first) {
        if (storage != AppearanceCorners.level()) {
            return null;
        }
        return first ? AppearanceCorners.first() : AppearanceCorners.second();
    }

    /** @return the block the selection is measured from: the clicked block, or the first corner */
    private BlockCell anchor() {
        BlockCell first = corner(true);
        return mode == Mode.CORNERS && first != null ? first : clicked;
    }

    /** @return the anchor's block, which the filter compares against */
    private BlockState targetState() {
        if (minecraft == null || minecraft.level == null) {
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }
        BlockCell anchor = anchor();
        return storage.getBlockState(new BlockPos(anchor.x(), anchor.y(), anchor.z()));
    }

    /** @return the selection the panel describes now, or null when it cannot be made (corners too far apart) */
    AppearanceSelection selection() {
        overLimitReason = null;
        AppearanceSelection selection = switch (mode) {
            case BLOCK -> AppearanceSelection.single(clicked);
            case BOX -> new AppearanceSelection(clicked, extents, shape);
            case RADIUS -> new AppearanceSelection(clicked, Extents.radius(radius, sides), shape);
            case CORNERS -> {
                BlockCell first = corner(true);
                BlockCell second = corner(false);
                if (first == null || second == null) {
                    overLimitReason = "voidcraft.appearance.corner.missing";
                    yield null;
                }
                if (!AppearanceSelection.cornersFit(first, second)) {
                    overLimitReason = "voidcraft.appearance.corner.too_far";
                    yield null;
                }
                yield AppearanceSelection.corners(first, second);
            }
        };
        if (selection != null && !selection.withinLimits()) {
            overLimitReason = "voidcraft.appearance.too_large";
            return null;
        }
        return selection;
    }

    private void send(AppearanceOperation operation) {
        if (minecraft == null || storage != minecraft.level || !AppearanceClientNetworking.current(visit)) {
            onClose();
            return;
        }
        AppearanceSelection selection = selection();
        if (selection == null) {
            return;
        }
        if (operation == AppearanceOperation.APPLY && appearance == null) {
            return;
        }
        String id = operation == AppearanceOperation.APPLY ? BuiltInRegistries.BLOCK.getKey(appearance).toString() : "";
        AppearanceFilter sentFilter = mode == Mode.BLOCK ? AppearanceFilter.ANY : filter;
        int sentLimit = mode == Mode.BLOCK ? 0 : limit;
        if (AppearanceClientNetworking.send(visit, new AppearanceRequest(operation, id, selection, sentFilter,
                sentLimit))) {
            onClose();
        } else if (minecraft != null && minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable("voidcraft.appearance.no_server"), true);
        }
    }

    @Override
    public void tick() {
        if (minecraft == null || storage != minecraft.level || !AppearanceClientNetworking.current(visit)) {
            onClose();
            return;
        }
        if (search != null) {
            search.tick();
        }
        if (estimateDirty) {
            dirtyTicks++;
            if (dirtyTicks >= RECOMPUTE_DELAY_TICKS || estimate == null) {
                recompute();
            }
        }
    }

    private void recompute() {
        estimateDirty = false;
        dirtyTicks = 0;
        AppearanceSelection selection = selection();
        AppearanceOutline.showPanelSelection(storage, selection);
        if (selection == null || minecraft == null || minecraft.level == null) {
            estimate = null;
            ClientAppearances.showPreview(null);
            return;
        }
        AppearanceOperation operation = appearance == null ? AppearanceOperation.RESTORE : AppearanceOperation.APPLY;
        AppearanceFilter usedFilter = mode == Mode.BLOCK ? AppearanceFilter.ANY : filter;
        estimate = AppearancePreview.estimate(storage, selection, operation, usedFilter,
                targetState().getBlock(), appearance, mode == Mode.BLOCK ? 0 : limit);
        ClientAppearances.showPreview(preview && appearance != null ? estimate.overlay() : null);
    }

    @Override
    public void removed() {
        ClientAppearances.showPreview(null);
        AppearanceOutline.showPanelSelection(null, null);
        super.removed();
    }

    @Override
    public void renderBackground(GuiGraphics graphics) {
        // The world behind the panel stays visible: that is where the outline and the preview are.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        HoloChrome.panel(graphics, leftX, panelY, leftW, panelH, HoloChrome.argb(0xFF, ACCENT));
        HoloChrome.panel(graphics, rightX, panelY, rightW, panelH, HoloChrome.argb(0xFF, ACCENT));
        HoloChrome.glowText(graphics, font, Component.translatable("voidcraft.appearance.heading.look"), leftX + 8,
                panelY + 7, HoloChrome.argb(0xFF, HoloChrome.hot(ACCENT, 0.6)));
        HoloChrome.glowText(graphics, font, Component.translatable("voidcraft.appearance.heading.where"), rightX + 8,
                panelY + 7, HoloChrome.argb(0xFF, HoloChrome.hot(ACCENT, 0.6)));
        renderChosen(graphics);
        renderTarget(graphics);
        renderBody(graphics);
        renderEstimate(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        Block hovered = grid == null ? null : grid.blockAt(mouseX, mouseY);
        if (hovered != null) {
            graphics.renderTooltip(font, List.of(hovered.getName(),
                    Component.literal(BuiltInRegistries.BLOCK.getKey(hovered).toString())
                            .withStyle(net.minecraft.ChatFormatting.DARK_GRAY)), java.util.Optional.empty(),
                    mouseX, mouseY);
        }
    }

    private void renderChosen(GuiGraphics graphics) {
        int x = leftX + 8;
        int y = panelY + panelH - 28;
        HoloChrome.rule(graphics, x, y - 3, leftW - 16, ACCENT);
        if (appearance == null) {
            graphics.drawString(font, Component.translatable("voidcraft.appearance.chosen.none"), x, y + 6,
                    0xFF9FDCEB, false);
            return;
        }
        graphics.renderItem(new ItemStack(appearance.asItem()), x, y + 2);
        graphics.drawString(font, ConsoleChrome.fit(font, appearance.getName(), leftW - 40), x + 20, y + 2,
                0xFFEAF6FF, false);
        graphics.drawString(font, ConsoleChrome.fit(font,
                Component.literal(BuiltInRegistries.BLOCK.getKey(appearance).toString()), leftW - 40),
                x + 20, y + 12, 0xFF6F8C99, false);
    }

    private void renderTarget(GuiGraphics graphics) {
        int x = rightX + 8;
        int y = panelY + 24;
        BlockCell anchor = anchor();
        BlockState state = targetState();
        graphics.renderItem(new ItemStack(state.getBlock().asItem()), x, y);
        graphics.drawString(font, ConsoleChrome.fit(font, state.getBlock().getName(), rightW - 40), x + 20, y,
                0xFFEAF6FF, false);
        Component where = Component.translatable(onShip ? "voidcraft.appearance.target.ship"
                : "voidcraft.appearance.target.ground", anchor.x(), anchor.y(), anchor.z());
        graphics.drawString(font, ConsoleChrome.fit(font, where, rightW - 40), x + 20, y + 10, 0xFF6F8C99, false);
    }

    private void renderBody(GuiGraphics graphics) {
        int x = rightX + 8;
        int inner = rightW - 16;
        if (mode == Mode.BLOCK) {
            graphics.drawWordWrap(font, Component.translatable("voidcraft.appearance.mode.block.body"), x, bodyY + 2,
                    inner, 0xFF9FDCEB);
        } else if (mode == Mode.CORNERS) {
            int keyW = Math.min(64, inner / 3);
            BlockCell first = corner(true);
            BlockCell second = corner(false);
            graphics.drawString(font, ConsoleChrome.fit(font, cornerLine("a", first), inner - keyW - 4), x,
                    bodyY + 3, HoloChrome.argb(0xFF, ACCENT), false);
            graphics.drawString(font, ConsoleChrome.fit(font, cornerLine("b", second), inner - keyW - 4), x,
                    bodyY + 18, HoloChrome.argb(0xFF, AMBER), false);
            graphics.drawString(font, ConsoleChrome.fit(font,
                    Component.translatable("voidcraft.appearance.corner.hint"), inner), x, bodyY + 32, 0xFF6F8C99,
                    false);
        }
    }

    private static Component cornerLine(String which, BlockCell cell) {
        return cell == null
                ? Component.translatable("voidcraft.appearance.corner." + which + ".unset")
                : Component.translatable("voidcraft.appearance.corner." + which, cell.x(), cell.y(), cell.z());
    }

    private void renderEstimate(GuiGraphics graphics) {
        int x = rightX + 8;
        int y = panelY + panelH - 8 - 30 - 24;
        int inner = rightW - 16;
        HoloChrome.rule(graphics, x, y - 3, inner, ACCENT);
        if (overLimitReason != null) {
            graphics.drawString(font, ConsoleChrome.fit(font, Component.translatable(overLimitReason,
                    AppearanceSelection.MAX_VOLUME, AppearanceSelection.MAX_EXTENT), inner), x, y + 2, 0xFFFF7A6B,
                    false);
            return;
        }
        if (estimate == null) {
            graphics.drawString(font, Component.translatable("voidcraft.appearance.estimate.pending"), x, y + 2,
                    0xFF6F8C99, false);
            return;
        }
        graphics.drawString(font, ConsoleChrome.fit(font, Component.translatable("voidcraft.appearance.estimate.cells",
                estimate.cells()), inner), x, y + 2, 0xFF9FDCEB, false);
        Component changes = appearance == null
                ? Component.translatable("voidcraft.appearance.estimate.restores", estimate.changes())
                : Component.translatable("voidcraft.appearance.estimate.changes", estimate.changes());
        graphics.drawString(font, ConsoleChrome.fit(font, changes, inner), x, y + 12, 0xFFEAF6FF, false);
    }
}
