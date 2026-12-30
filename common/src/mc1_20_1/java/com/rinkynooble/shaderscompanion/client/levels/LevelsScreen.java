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

/** Shows the levels and switches between them. */
public final class LevelsScreen extends Screen {
    // Fixed places, so that FancyMenu can press a single level's button
    private static final int BUTTON_WIDTH = 154;
    private static final int FIRST_ROW = 58;
    private static final int ROW = 24;

    private final Screen parent;
    private LevelManager.Status status;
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
            if (message == null) {
                message = firstMessage(manager);
            }
            status = manager.status();
            List<Level> levels = manager.file().levels();
            for (int i = 0; i < levels.size(); i++) {
                addLevel(manager, levels.get(i), i);
            }
            addMySettings(manager);
        }
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(width / 2 + 2, height - 28, BUTTON_WIDTH, 20).build());
    }

    private void addLevel(LevelManager manager, Level level, int place) {
        boolean inUse = level.equals(status.level());
        boolean newSettings = inUse && status.newSettings();
        MutableComponent label = Texts.name(level).copy();
        if (newSettings) {
            label = Component.translatable("shaderscompanion.levels.new_settings", label);
        } else if (level.equals(manager.recommendation().level())) {
            label = Component.translatable("shaderscompanion.levels.recommended.mark", label);
        }
        if (inUse) {
            label = label.withStyle(ChatFormatting.GREEN);
        }
        Button button = Button.builder(label, pressed -> change(() -> manager.choose(level)))
                .bounds(place % 2 == 0 ? width / 2 - BUTTON_WIDTH - 2 : width / 2 + 2, FIRST_ROW + place / 2 * ROW, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Texts.about(manager, level, newSettings)))
                .build();
        button.active = !switching && manager.blockOf(level) == LevelManager.Block.NONE;
        addRenderableWidget(button);
    }

    private void addMySettings(LevelManager manager) {
        boolean inUse = status.kind() == LevelManager.Kind.OWN;
        MutableComponent label = Component.translatable("shaderscompanion.levels.my_settings");
        String about = inUse ? "shaderscompanion.levels.my_settings.in_use"
                : manager.hasMySettings() ? "shaderscompanion.levels.my_settings.back" : "shaderscompanion.levels.my_settings.none";
        Button button = Button.builder(inUse ? label.withStyle(ChatFormatting.GREEN) : label, pressed -> change(manager::chooseMySettings))
                .bounds(width / 2 - BUTTON_WIDTH - 2, height - 28, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Component.translatable(about)))
                .build();
        button.active = !switching && !inUse && manager.hasMySettings();
        addRenderableWidget(button);
    }

    private static Component firstMessage(LevelManager manager) {
        if (manager.fellBack()) {
            return Component.translatable("shaderscompanion.levels.crash");
        }
        return manager.newCard() ? Component.translatable("shaderscompanion.levels.new_card") : Component.empty();
    }

    private void change(Supplier<LevelManager.Result> how) {
        boolean waiting = LevelsMenu.soon(() -> {
            LevelManager.Result result = how.get();
            show(switch (result) {
                case DONE -> Component.empty();
                case PACK_MISSING -> Component.translatable("shaderscompanion.levels.failed.pack_missing");
                case NOT_COPIED -> Component.translatable("shaderscompanion.levels.failed.not_copied");
                case FAILED -> Component.translatable("shaderscompanion.levels.failed");
            }, false);
        });
        if (waiting) {
            show(Component.translatable("shaderscompanion.levels.switching"), true);
        }
    }

    private void show(Component message, boolean switching) {
        this.message = message;
        this.switching = switching;
        if (minecraft != null) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.drawCenteredString(font, title, width / 2, 10, 0xFFFFFF);
        LevelManager manager = Levels.manager();
        if (manager == null) {
            graphics.drawCenteredString(font, Component.translatable("shaderscompanion.levels.off"), width / 2, FIRST_ROW, 0xA0A0A0);
        } else {
            graphics.drawCenteredString(font, Component.translatable("shaderscompanion.levels.card", manager.hardware().card()), width / 2, 26, 0xA0A0A0);
            graphics.drawCenteredString(font, Component.translatable("shaderscompanion.levels.in_use", Texts.inUse(status)), width / 2, 38, 0xA0A0A0);
        }
        if (message != null) {
            int y = height - 52;
            for (FormattedCharSequence line : font.split(message, 310)) {
                graphics.drawCenteredString(font, line, width / 2, y, 0xFFD060);
                y += 10;
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        if (!switching) {
            minecraft.setScreen(parent);
        }
    }
}
