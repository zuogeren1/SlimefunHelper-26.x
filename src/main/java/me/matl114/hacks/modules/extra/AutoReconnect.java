package me.matl114.hacks.modules.extra;

import me.matl114.hacks.utils.ClientUtils;

import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.*;
import me.matl114.gui.elements.ButtonElement;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

public class AutoReconnect extends BaseModule {
    public final ModulePath autoReconnect = makePath(Configs.EXTRA_CONFIG, "other.auto-reconnect");

    public final FlagRef enable = flagBuilder(autoReconnect.add("enable")).build();

    public final FlagRef enableB =
            flagBuilder(autoReconnect.add("enable-buttons")).build();

    public final IntRef delay = intBuilder(autoReconnect.add("delay"))
            .defaultValue(5)
            .validator(Configs.INT_POSITIVE)
            .build();

    public AutoReconnect() {
        super("AutoReconnect");
        bindFlag(enable);
    }

    int counter = 0;
    // id of the latest reconnect task; older tasks stop when it changes
    int taskGeneration = 0;

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPostInitializeScreen().getChannel(DisconnectedScreen.class), this::onScreenInitialize);
        registerListener(
                Listener.getMidSetScreen().getChannel(DisconnectedScreen.class), this::onServerDisconnectScreenSetup);
        registerListener(Listener.getServerPreConnectPoint(), this::onServerConnect);
    }

    public void onServerConnect(Event<ServerAddress> event) {
        lastServer = event.getArgs(0);
        // stop all reconnect tasks
        ++taskGeneration;
        counter = 0;
    }

    ServerData lastServer;

    public void onScreenInitialize(Event<DisconnectedScreen> event) {
        if (enableB.get()) {
            var disconnected = event.context;
            SubScreenWidget widget = new SubScreenWidget(0, 0, 200, 50);
            widget.addDrawableChild(ExecutableWidget.instance(0, 25, 200, 20)
                    .setElementHandler(new ButtonElement(
                            (el -> enable.get()
                                    ? Component.translatable(
                                            "widget.module.auto-reconnect.toggle-off", Math.max(counter, 0) / 20)
                                    : Component.translatable("widget.module.auto-reconnect.toggle-on")),
                            ButtonAction.run(enable::toggle))));
            widget.addDrawableChild(ExecutableWidget.instance(0, 0, 200, 20)
                    .setElementHandler(new ButtonElement(
                            TextProvider.of(Component.translatable("widget.module.auto-reconnect.reconnect")),
                            ButtonAction.run(() -> {
                                if (enable.get() && counter > 0) {
                                    counter = 0;
                                } else {
                                    Tasks.scheduleDelayed(() -> this.reconect((disconnected.parent)), 0);
                                }
                            }))));
            disconnected.layout.addChild(widget);
            widget.addTo(disconnected);
            disconnected.layout.arrangeElements();
        }
    }

    public void onServerDisconnectScreenSetup(Event<DisconnectedScreen> event) {
        if (enable.get()) {
            var disconnected = event.context;
            int generation = ++taskGeneration;
            counter = delay.get() * 20;
            Tasks.scheduleRepeated(
                    () -> {
                        if (generation != taskGeneration) {
                            // replaced by a newer task, or a connection has started
                            return true;
                        }
                        if (counter > 0) {
                            counter--;
                            return false;
                        }
                        if (enable.get() && ClientUtils.getScreen(mc) instanceof DisconnectedScreen) {
                            reconect(disconnected.parent);
                        }
                        return true;
                    },
                    1,
                    1);
        }
    }

    public void reconect(Screen screen) {
        if (lastServer != null) {
            ConnectScreen.startConnecting(
                    screen, mc, ServerAddress.parseString(lastServer.ip), lastServer, false, null);
        }
    }
}
