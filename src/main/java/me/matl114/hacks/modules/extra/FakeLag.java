package me.matl114.hacks.modules.extra;

import me.matl114.events.Event;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import net.minecraft.network.chat.Component;

public class FakeLag extends BaseModule {
    public FakeLag() {
        super("FakeLag");
        bindFlag(enable);
    }

    final ModulePath root = makePath(Configs.EXTRA_CONFIG, "other.fake-lag");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(
                    root.addHotkey(),
                    new MultiKeyBind(),
                    root.addEnable(),
                    () -> Component.literal("%dMS".formatted(this.delayMs.get())))
            .build();

    public final IntRef delayMs = intBuilder(root.add("delay-ms"))
            .defaultValue(25)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(PacketManager.getPacketQueueInEvent(), this::onPacketInBound, Integer.MIN_VALUE);
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        // release the held packets before the next packet arrives, so that it cannot overtake them
        PacketManager.scheduleImmediateFlush();
    }

    int joinServerTick;

    public void onPacketInBound(Event<PacketStorage.Recv> event) {
        if (checkNull()) {
            joinServerTick = Tasks.getTick();
            return;
        }
        if (enable.get()) {
            var storage = event.context;
            var type = storage.packetType();
            if (PacketManager.isAsyncOrNotTransactionS2CPacket(type)) {
                return;
            }
            if (PacketManager.isDisconnectOrRespawn(type)) {
                return;
            }
            if (PacketManager.getFlushInBoundNanos() - storage.timestampNanos() >= delayMs.get() * 1_000_000L) {
                return;
            }
            event.cancel();
        }
    }
}
