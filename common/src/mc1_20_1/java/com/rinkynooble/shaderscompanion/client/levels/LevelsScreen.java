package com.rinkynooble.shaderscompanion.client.levels;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

/** Shows the levels and switches between them. Public, as FancyMenu opens a screen by its class's name. */
public final class LevelsScreen extends Screen {
    // Fixed places, so that FancyMenu can press a single level's button
    private static final int BUTTON_WIDTH = 154;
    private static final int FIRST_ROW = 58;
    private static final int ROW = 24;
    private static final int GREY = 0xA0A0A0;

    private final Screen parent;
    private List<Component> about = List.of();
    private Component message;
    private boolean switching;

    public LevelsScreen(Screen parent) {
        super(Component.translatable("shaderscompanion.levels.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        LevelManager manager = Levels.manager();
        if (manager != null) {
            LevelManager.Status status = manager.status();
            Recommendation recommendation = manager.recommendation();
            if (this.message == null) {
                this.message = manager.fellBack() ? Component.translatable("shaderscompanion.levels.crash")
                        : manager.newCard() ? Component.translatable("shaderscompanion.levels.new_card") : Component.empty();
            }
            this.about = Texts.about(manager.card(), recommendation, status);
            List<Level> levels = manager.file().levels();
            for (int i = 0; i < levels.size(); i++) {
                this.addLevel(manager, status, levels.get(i), levels.get(i).equals(recommendation.level()), i);
            }
            this.addMySettings(manager, status);
        }
        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> this.onClose())
                .bounds(this.width / 2 + 2, this.height - 28, BUTTON_WIDTH, 20).build());
    }

    private void addLevel(LevelManager manager, LevelManager.Status status, Level level, boolean recommended, int place) {
        boolean inUse = level.equals(status.level());
        boolean newSettings = inUse && status.newSettings();
        MutableComponent label = Texts.name(level).copy();
        if (newSettings) {
            label = Component.translatable("shaderscompanion.levels.new_settings", label);
        } else if (recommended) {
            label = Component.translatable("shaderscompanion.levels.recommended.mark", label);
        }
        Button button = Button.builder(inUse ? label.withStyle(ChatFormatting.GREEN) : label, pressed -> this.change(() -> manager.choose(level)))
                .bounds(place % 2 == 0 ? this.width / 2 - BUTTON_WIDTH - 2 : this.width / 2 + 2, FIRST_ROW + place / 2 * ROW, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Texts.about(manager, level, newSettings)))
                .build();
        button.active = !this.switching && manager.blockOf(level) == LevelManager.Block.NONE;
        this.addRenderableWidget(button);
    }

    private void addMySettings(LevelManager manager, LevelManager.Status status) {
        boolean inUse = status.kind() == LevelManager.Kind.OWN;
        MutableComponent label = Component.translatable("shaderscompanion.levels.my_settings");
        String tip = inUse ? "shaderscompanion.levels.my_settings.in_use"
                : manager.hasMySettings() ? "shaderscompanion.levels.my_settings.back" : "shaderscompanion.levels.my_settings.none";
        Button button = Button.builder(inUse ? label.withStyle(ChatFormatting.GREEN) : label, pressed -> this.change(manager::chooseMySettings))
                .bounds(this.width / 2 - BUTTON_WIDTH - 2, this.height - 28, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Component.translatable(tip)))
                .build();
        button.active = !this.switching && !inUse && manager.hasMySettings();
        this.addRenderableWidget(button);
    }

    private void change(Supplier<LevelManager.Result> how) {
        boolean waiting = LevelsMenu.soon(() -> this.show(switch (how.get()) {
            case DONE -> Component.empty();
            case PACK_MISSING -> Component.translatable("shaderscompanion.levels.failed.pack_missing");
            case NOT_COPIED -> Component.translatable("shaderscompanion.levels.failed.not_copied");
            case FAILED -> Component.translatable("shaderscompanion.levels.failed");
        }, false));
        if (waiting) {
            this.show(Component.translatable("shaderscompanion.levels.switching"), true);
        }
    }

    private void show(Component message, boolean switching) {
        this.message = message;
        this.switching = switching;
        if (this.minecraft != null) {
            this.rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 8, 0xFFFFFF);
        int y = 22;
        for (Component line : Levels.manager() == null ? List.of(Component.translatable("shaderscompanion.levels.off")) : this.about) {
            graphics.drawCenteredString(this.font, line, this.width / 2, y, GREY);
            y += 11;
        }
        if (this.message != null) {
            y = this.height - 52;
            for (FormattedCharSequence line : this.font.split(this.message, 310)) {
                graphics.drawCenteredString(this.font, line, this.width / 2, y, 0xFFD060);
                y += 10;
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        if (!this.switching) {
            this.minecraft.setScreen(this.parent);
        }
    }
}
