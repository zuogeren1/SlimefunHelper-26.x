package me.matl114.gui.presets.single;

import com.mojang.datafixers.util.Pair;
import java.util.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import me.matl114.gui.Constants;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.*;
import me.matl114.gui.elements.IconElement;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.managers.input.SimpleInputManager;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.CommonColors;

public class KeyBindConfigurateWidget extends SubScreenWidget {
    AttrKeyValue<MultiKeyBind> multiKeyBind;
    // todo: can not sync with attributeKeyValue
    MultiKeyBind keyBind;
    ElementFactory factory;
    SimpleHotKey optionalBindingKey;

    public KeyBindConfigurateWidget(
            ElementFactory factory, int x, int y, int dx, int dy, AttrKeyValue<MultiKeyBind> config) {
        super(x, y, dx, dy);
        this.factory = factory;
        multiKeyBind = config;
        keyBind = multiKeyBind.get();
        this.optionalBindingKey = null;
        init();
    }

    public KeyBindConfigurateWidget(
            ElementFactory factory,
            int x,
            int y,
            int dx,
            int dy,
            AttrKeyValue<MultiKeyBind> config,
            SimpleHotKey optionalBindingKey) {
        super(x, y, dx, dy);
        this.factory = factory;
        multiKeyBind = config;
        keyBind = multiKeyBind.get();
        this.optionalBindingKey = optionalBindingKey;
        init();
    }

    ExecutableWidget keyInputWidget;

    private void init() {
        int width = optionalBindingKey != null ? 2 * dy : dy;
        ExecutableWidget.instance(0, 0, dx - width, dy)
                .setElementHandler(new AbstractElement()
                        .withElement(factory.createExecuteButton(
                                (TextProvider) this::createKeyDisplay,
                                TooltipHandler.of(ChatUtils.parseTooltipsTranslation(
                                        "widget.gui.key-bind-configurate-widget.keycode-configure.tooltips", "")),
                                (ButtonAction) ((element, widget, mouseButton) -> {
                                    // select the widget for the first press, and set code for the second
                                    if (this.isSelected() && widget == this.selected) {
                                        onAnyKeyPressed(KeyCode.getKeyCodeFromMouseAction(KeyCode.toSdlMouseButton(mouseButton)));
                                    }
                                    return true;
                                })))
                        .withInputHandler(InputHandler.keyboard((widget, keyCode, scanCode, modifiers, isPress) -> {
                            if (this.isSelected() && widget == this.selected && isPress) {
                                onAnyKeyPressed(keyCode);
                                return true;
                            }
                            return false;
                        })))
                .addToSub(this);
        factory.createElement(
                        IconElement.fixedGui(Constants.EDITOR_SPRITE, ButtonAction.isLeft(left -> {
                            if (left) {
                                clear();
                            } else {
                                openEditor();
                            }
                        })),
                        TooltipHandler.of(ChatUtils.parseTooltipsTranslation(
                                "widget.gui.key-bind-configurate-widget.keycode-d.tooltips", "")),
                        null,
                        dx - width,
                        0,
                        dy,
                        dy)
                .addToSub(this);
        if (optionalBindingKey != null) {
            IconElement runSprite = IconElement.fixedGui(Constants.RUN_SPRITE, ButtonAction.run(() -> runHotkey(false)))
                    .setGuiTextureInset(2);
            runSprite.withInputHandler(InputHandler.advanced((element, mouseX, mouseY, button, type) -> {
                if (type == InputHandler.Type.MOUSE_RELEASE) {
                    return runHotkey(true);
                }
                return false;
            }));
            factory.createElement(
                            runSprite,
                            TooltipHandler.of(ChatUtils.parseTooltipsTranslation(
                                    "widget.gui.key-bind-configurate-widget.keycode-run.tooltips", "")),
                            null,
                            dx - dy,
                            0,
                            dy,
                            dy)
                    .addToSub(this);
        }
    }

    private boolean runHotkey(boolean onRelease) {
        if (!onRelease || multiKeyBind.get().isToggleOnRelease()) {
            var input = optionalBindingKey.getInputHandler();
            if (input != null) {
                Screen screen1 = ClientUtils.getScreen(Minecraft.getInstance());
                ClientUtils.setScreen(Minecraft.getInstance(), null);
                try {
                    input.handle(optionalBindingKey, SimpleInputManager.getInstance());
                } finally {
                    if (ClientUtils.getScreen(Minecraft.getInstance()) == null) {
                        ClientUtils.setScreen(Minecraft.getInstance(), screen1);
                    }
                }
            }
        }
        return true;
    }

    private void openEditor() {
        List<Pair<String, ValueAccessor<?>>> accessors = List.of(
                Pair.of(
                        "widget.gui.key-bind-configurate-widget.keycode-t",
                        ValueAccessor.of(
                                () -> multiKeyBind.get().isToggleOnRelease(), value -> onSwitchToggleOnRelease())),
                Pair.of(
                        "widget.gui.key-bind-configurate-widget.keycode-v",
                        ValueAccessor.of(() -> multiKeyBind.get().isAllowVanilla(), value -> onSwitchAllowVanilla())));
        DrawableWidget editor = WidgetUtils.createValueAccessorsEditScreen(
                Component.translatable("widget.gui.key-bind-configurate-widget.editor"),
                List::of,
                accessors,
                WidgetUtils.DEFAULT_CONFIG_SCREEN_LAYOUT,
                factory);
        new CenterScreen(editor).access().openFromCurrent();
    }

    @Override
    public boolean onMouseClicked(double mouseX, double mouseY, int button) {
        super.onMouseClicked(mouseX, mouseY, button);
        return isOver(mouseX, mouseY);
    }

    private List<String> getKeys() {
        var re = multiKeyBind.get().getKeys();
        return new ArrayList<>(Arrays.asList(re));
    }

    private Component createKeyDisplay(DrawableWidget el) {
        List<String> keyCodes = getKeys();
        String context = keyCodes.isEmpty() ? "None" : String.join(",", keyCodes);

        return (this.isSelected() && el == selected)
                ? Component.literal("> " + context + " <").withStyle(ChatFormatting.GOLD)
                : Component.literal(context);
    }

    private void onAnyKeyPressed(int keyCode) {
        String keyName = KeyCode.getNameForKey(keyCode);
        List<String> keyCodes = getKeys();
        if (keyCodes.isEmpty() || !Objects.equals(keyCodes.get(keyCodes.size() - 1), keyName)) {
            keyCodes.add(keyName);
            ackChange(
                    keyCodes,
                    multiKeyBind.get().isToggleOnRelease(),
                    multiKeyBind.get().isAllowVanilla());
        }
    }

    private void onSwitchToggleOnRelease() {
        var multi = multiKeyBind.get();
        multiKeyBind.accept(multi.withToggleOnRelease(!multi.isToggleOnRelease()));
    }

    private void onSwitchAllowVanilla() {
        var multi = multiKeyBind.get();
        multiKeyBind.accept(multi.withAllowVanilla(!multi.isAllowVanilla()));
    }

    private void clear() {
        List<String> keyCodes = getKeys();
        if (keyCodes.isEmpty()) {
            return;
        }
        keyCodes.remove(keyCodes.size() - 1);
        ackChange(
                keyCodes,
                multiKeyBind.get().isToggleOnRelease(),
                multiKeyBind.get().isAllowVanilla());
    }

    private void undo() {
        List<String> keyCodes;
        keyCodes = new ArrayList<>();
        keyCodes.addAll(Arrays.asList(keyBind.getKeys()));
        ackChange(keyCodes, keyBind.isToggleOnRelease(), keyBind.isAllowVanilla());
    }

    private void ackChange(List<String> keyCodes, boolean toggleOnBindRelease, boolean vanilla) {
        multiKeyBind.accept(new MultiKeyBind(keyCodes, toggleOnBindRelease, vanilla));
    }
}
