package me.matl114.hacks.modules.interact;

import java.util.concurrent.atomic.AtomicReference;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.events.impl.UseItem;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.transaction.PacketGateOut;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.versioned.api.VDataFlag;
import me.matl114.versioned.api.VItem;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;

/**
 * Holds the outgoing packets while the server eats: once the client started to eat, everything after the use packet is
 * queued, beginning with the release of the item, so the client moves freely while the server keeps eating. The packets
 * are flushed when the server reports that it stopped using the item.
 *
 * <p>Items used meanwhile are queued like everything else and are not released by this module. The client may be
 * interrupted halfway through such a use when the server finishes the first one. {@link #blockEat} can keep the client
 * from eating again for a while.
 */
public class BlinkEat extends BaseModule {
    public static BlinkEat INSTANCE;

    public final ModulePath blinkEat = makePath(Configs.INTERACT_CONFIG, "interaction-tweaks.blink-eat");

    public BlinkEat() {
        super("BlinkEat");
        INSTANCE = this;
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(blinkEat.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(blinkEat.addHotkey(), new MultiKeyBind(), blinkEat.addEnable())
            .build();

    public final IntRef startDelay = intBuilder(blinkEat.add("start-delay"))
            .defaultValue(0)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    // the server may never eat, e.g. when a plugin cancels the use: nothing would end the blink then
    public final IntRef maxTicks = intBuilder(blinkEat.add("max-ticks"))
            .defaultValue(60)
            .validator(Configs.INT_POSITIVE)
            .build();

    // cancels eating again after the queue started
    public final FlagRef blockEat = flagBuilder(blinkEat.add("block-eat")).build();

    // ticks since the queue started, 0 for the whole blink
    public final IntRef blockEatTicks = intBuilder(blinkEat.add("block-eat-ticks"))
            .defaultValue(0)
            .validator(Configs.INT_NONNEGATIVE)
            .show(blockEat::get)
            .build();

    private static final int PACKET_QUEUE_PRIORITY =
            PacketManager.pseudoRandom("BlinkEat", PacketManager.MODULE_LEVEL_QUEUE, PacketManager.GLOBAL_LEVEL_QUEUE);

    private final PacketGateOut packetGate =
            new PacketGateOut(PacketManager.getPacketQueue(PACKET_QUEUE_PRIORITY)).onForceClose(this::onGateClose);

    // the running blink, null when there is none; cleared on the event loop when the gate is closed from outside
    private final AtomicReference<Object> session = new AtomicReference<>();
    // event loop only: the blink the gate queues for, so that a late close never ends a newer blink
    private Object queuedSession;
    private int startTick;
    // the server reported the current use; a stop reported before that belongs to an earlier use
    private boolean serverUsing;

    /** Whether the server is eating while the client already released the item. */
    private boolean isRunning() {
        return session.get() != null;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        packetGate.registerAll();
        registerListener(PacketManager.getWorldShutdownEvent(), this::onWorldShutdown);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundUseItemPacket.class), this::onSendUse);
        registerListener(Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.PLAYER), this::onMetadataUpdate);
        registerListener(Listener.getPacketPostHandlePoint().getChannel(ClientboundEntityEventPacket.class), this::onConsume);
        registerListener(Listener.getPrePlayerUseItem(), this::onPreUse, Integer.MIN_VALUE);
    }

    @Override
    public void unregisterAll() {
        stopBlink();
        super.unregisterAll();
        packetGate.unregisterAll();
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        stopBlink();
    }

    private void onPreInput() {
        if (checkNull()) return;
        if (isRunning()) {
            int elapsed = Tasks.getTick() - startTick;
            if (!mc.player.isAlive() || elapsed < 0 || elapsed >= maxTicks.get()) {
                stopBlink();
            }
            return;
        }
        if (enable.get()
                && checkUse()
                && mc.player.isUsingItem()
                // 1 in the tick after the use started
                && mc.player.getTicksUsingItem() > startDelay.get()
                && VItem.getInstance().isEatable(mc.player.getActiveItem())) {
            startBlink();
        }
    }

    private void startBlink() {
        Object current = new Object();
        session.set(current);
        startTick = Tasks.getTick();
        packetGate.startQueue();
        PacketManager.schedule(() -> queuedSession = current);
        // the release packet is queued behind the gate, the server gets it after it finished eating
        mc.gameMode.releaseUsingItem(mc.player);
    }

    private void stopBlink() {
        if (session.getAndSet(null) != null) {
            packetGate.flush();
        }
    }

    // event loop: the layer was flushed, by this module or from outside
    private void onGateClose() {
        Object closed = queuedSession;
        queuedSession = null;
        if (closed != null) {
            session.compareAndSet(closed, null);
        }
    }

    // event loop: also drops a blink whose queue has not started yet
    private void onWorldShutdown() {
        session.set(null);
    }

    private void onPreUse(Event<UseItem> event) {
        if (checkNull() || !isRunning() || !blockEat.get()) return;
        int ticks = blockEatTicks.get();
        if ((ticks == 0 || Tasks.getTick() - startTick < ticks)
                && VItem.getInstance().isEatable(event.context().handItem())) {
            event.cancel();
        }
    }

    private void onSendUse(Event<ServerboundUseItemPacket> event) {
        if (checkNull() || isRunning()) return;
        // fireworks and the like do not replace the item in use
        //#if MC >= 260300
        //$$ if (InteractUtils.canHoldUse(mc.player.getItemInHand(event.context().hand()))) {
        //#else
        if (InteractUtils.canHoldUse(mc.player.getItemInHand(event.context().getHand()))) {
        //#endif
            serverUsing = false;
        }
    }

    private void onMetadataUpdate(Event<MetadataUpdate> event) {
        MetadataUpdate update = event.context();
        if (event.isCancelled()
                || mc.player == null
                || update.entity() != mc.player
                || update.metadata() == null
                || update.metadata().id() != VDataFlag.ID_LIVING_FLAGS
                || !(update.metadata().value() instanceof Byte flags)) {
            return;
        }
        int usingFlag = 1 << VDataFlag.USING_ITEM_FLAG_INDEX;
        if ((flags & usingFlag) != 0) {
            serverUsing = true;
            if (isRunning() && !mc.player.isUsingItem()) {
                // the client would start using the released item again
                SynchedEntityData.DataValue<?> entry = update.metadata();
                update.metadata(
                        new SynchedEntityData.DataValue(entry.id(), entry.serializer(), (byte) (flags & ~usingFlag)));
            }
        } else if (serverUsing) {
            serverUsing = false;
            stopBlink();
        }
    }

    // sent by the server right when it consumed the item, before the metadata: covers a missing metadata update
    private void onConsume(Event<ClientboundEntityEventPacket> event) {
        if (checkNull()) return;
        if (event.context().getEventId() == EntityEvent.USE_ITEM_COMPLETE
                && event.context().getEntity(mc.level) == mc.player) {
            // the metadata that follows belongs to this use, it must not end the blink of the next one
            serverUsing = false;
            stopBlink();
        }
    }
}
