package me.matl114.hacks.modules.combat;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Runnables;
import com.mojang.blaze3d.vertex.PoseStack;
import java.awt.*;
import java.util.List;
import java.util.OptionalInt;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.events.impl.Render3D;
import me.matl114.events.packets.PacketQueue;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.entity.EntityMovementStatus;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.matl114.utils.MathUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableBoolean;

public class Blink extends BaseModule {
    public final ModulePath lagUtils = makePath(Configs.COMBAT_CONFIG, "lag-utils");
    public final ModulePath blink = lagUtils.add("blink");

    public Blink() {
        super("Blink");
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(blink.add("enable")).build();

    public final KeyBindRef hotkey = moduleEntry(blink.add("hotkey"), new MultiKeyBind(), blink.add("enable"))
            .build();

    public final KeyBindRef revert = hotkey(blink.add("revert"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::revertMoves))
            .build();

    public final FlagRef render = flagBuilder(blink.add("render")).build();

    public final FlagRef autoClose = flagBuilder(blink.add("close-on-delay")).build();

    public final IntRef closeDelay = intBuilder(blink.add("close-delay"))
            .defaultValue(50)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final FlagRef autoFlush = flagBuilder(blink.add("auto-flush")).build();

    public final IntRef autoFlushDelay = intBuilder(blink.add("auto-flush-period"))
            .defaultValue(20)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final EnumRef<Action> attackBehaviour = builder(blink.add("attack-behaviour"), Action.class)
            .defaultValue(Action.FLUSH)
            .build();

    public final EnumRef<Action> onHurtBehaviour = builder(blink.add("on-hurt-behaviour"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final EnumRef<Action> onVelocityBehaviour = builder(blink.add("on-velocity-behaviour"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final EnumRef<Action> onInventoryBehaviour = builder(blink.add("on-inventory-behaviour"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final EnumRef<Action> onTotemBehaviour = builder(blink.add("on-totem-behaviour"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final EnumRef<Action> onEnermyNearBehaviour = builder(blink.add("on-enermy-near"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final DoubleRef nearRange = builder(blink.add("enermy-near-range"), DoubleRef.TYPE)
            .defaultValue(3.5D)
            .validator(Configs.doubleRange(0.0D, 20.0D))
            .build();

    public final EnumRef<Action> nearTargetAction = builder(blink.add("on-near-target"), Action.class)
            .defaultValue(Action.NONE)
            .build();

    public final FlagRef elytraSupport =
            flagBuilder(blink.add("elytra-support")).build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(PacketManager.getPacketQueueOutEvent(), this::onPacketQueue);
        registerListener(PacketManager.getWorldShutdownEvent(), this::onShutdown);
        registerListener(PacketManager.getQueuePostFlushEvent(PacketQueue.FALLBACK_PRIORITY), this::onLayerFlush);
        registerListener(Listener.getPostTick(), this::onTick);
        registerListener(Listener.getServerLeavePoint(), this::onDisconnect);
        registerListener(Listener.getPacketPoint().getChannel(ClientboundDamageEventPacket.class), this::onPacketHurt);
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundSetEntityMotionPacket.class), this::onPacketVelocity);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(
                Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.FIREWORK_ROCKET), this::onFireworkOwner);
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundEntityEventPacket.class), this::onEntityStatus);
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        startTick = Tasks.getTick();
        PacketManager.schedule(() -> startPlayerPos = null);
    }

    // 回溯起点：只在 event loop 上写入（主线程创建后经 PacketManager.schedule 写入），主线程读取时先取到局部变量
    public volatile EntityMovementStatus<LocalPlayer> startPlayerPos;

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        flush();
        PacketManager.schedule(() -> startPlayerPos = null);
        if (checkNull()) return;
        Debug.chat("[Blink] Disable and flush");
    }

    public void onShutdown() {
        if (enable.get()) {
            enable.set(false);
        }
    }

    // Blink 所在的兜底层被 flush（无论是谁触发）：扣下的包已经放行，旧的回溯起点和攻击后跳过挥手的标识都作废。在 event loop
    // 上不读玩家状态，只清空起点，由 flush 的发起者或下一个 tick 的 onTick 重新记录
    public void onLayerFlush() {
        startPlayerPos = null;
        escapeSwing = false;
    }

    public void flush() {
        lastAutoDumpTick = Tasks.getTick();
        // 只在主线程上读玩家状态；在 event loop 上触发的 flush 不记录，留给下一个 tick 的 onTick
        EntityMovementStatus<LocalPlayer> start =
                mc.isSameThread() && mc.player != null ? new EntityMovementStatus<>(mc.player) : null;
        // flush 后事件先清空起点，再在这里写入新的起点
        PacketManager.flushOutBound(() -> startPlayerPos = start);
    }

    public void onRender(Event<Render3D> eve) {
        if (enable.get() && render.get()) {
            PoseStack stack = eve.context().stack();
            var start = startPlayerPos;
            if (start != null) {
                RenderUtils.startDrawVirtual(stack);
                try {
                    AABB box = start.entity.dimensions.makeBoundingBox(start.pos);
                    RenderUtils.drawOutlinedBox(stack, box.getMinPosition(), box.getMaxPosition(), Color.MAGENTA);
                } finally {
                    RenderUtils.stopDrawVirtual(stack);
                }
            }
        }
    }

    int startTick = 0;
    int lastAutoDumpTick = 0;

    public void revertMoves() {
        if (checkNull()) return;
        var start = startPlayerPos;
        if (enable.get() && start != null) {
            Debug.chat("[Blink] Start revert");
            try {
                MutableBoolean afterTeleportExcept = new MutableBoolean(false);
                lastAutoDumpTick = Tasks.getTick();
                PacketQueue layer = PacketManager.getFallbackQueue();
                // 先把内层的包收拢到 Blink 所在的层，再 peek 标记 DROP，最后 flush；三步在同一个 event loop 任务里依次执行
                PacketManager.flushLower(layer, () -> {
                    // 传送确认之前的移动包和全部输入包丢弃，其余放行
                    PacketManager.peekOutbound(layer, packets -> {
                        var packet = packets.packetType();
                        if (packet == GamePacketTypes.SERVERBOUND_MOVE_PLAYER_POS
                                || packet == GamePacketTypes.SERVERBOUND_MOVE_PLAYER_ROT
                                || packet == GamePacketTypes.SERVERBOUND_MOVE_PLAYER_POS_ROT
                                || packet == GamePacketTypes.SERVERBOUND_MOVE_PLAYER_STATUS_ONLY) {
                            if (!afterTeleportExcept.booleanValue()) {
                                packets.setStatus(PacketQueueStatus.DROP);
                            }
                        } else if (packet == GamePacketTypes.SERVERBOUND_PLAYER_INPUT) {
                            packets.setStatus(PacketQueueStatus.DROP);
                        } else if (packet == GamePacketTypes.SERVERBOUND_ACCEPT_TELEPORTATION) {
                            afterTeleportExcept.setTrue();
                        }
                    });
                    PacketManager.flush(layer, Runnables.doNothing());
                });
            } finally {
                ClientPlayerEntityAccess.of(mc.player).resyncInput();
                start.restore();
            }
        }
    }

    public void onTick() {
        if (enable.get()) {
            if (mc.player != null && startPlayerPos == null) {
                var start = new EntityMovementStatus<>(mc.player);
                // 写入前又被记录过（例如 flush 的发起者）就不覆盖
                PacketManager.schedule(() -> {
                    if (startPlayerPos == null) startPlayerPos = start;
                });
            }
            if (mc.player != null && autoFlush.get() && lastAutoDumpTick + autoFlushDelay.get() < Tasks.getTick()) {
                Debug.chat("[Blink] Auto flush");
                flush();
            }
            if (autoClose.get() && Tasks.getTick() > startTick + closeDelay.get()) {
                enable.set(false);
            }

            var start = startPlayerPos;
            if (onEnermyNearBehaviour.get() != Action.NONE && start != null) {
                // check if any enermy
                boolean find = false;
                List<Entity> et = ImmutableList.copyOf(mc.level.entitiesForRendering());
                Vec3 oldPos = start.pos;
                Vec3 predictionPos = oldPos.add(0, mc.player.getEyeHeight(mc.player.getPose()), 0);
                for (var e : et) {
                    if (e.getBoundingBox().distanceToSqr(predictionPos) < MathUtils.s2(nearRange.get())
                            && TargetSelector.INSTANCE.canAttack(e)) {
                        find = true;
                        break;
                    }
                }
                if (find) {
                    handleAction(onEnermyNearBehaviour.get());
                }
            }
            if (nearTargetAction.get() != Action.NONE) {
                Entity target =
                        TargetSelector.INSTANCE.searchAttackEntity(CombatExtra.INSTANCE.getAttackRange(), true, 1);
                if (target != null) {
                    handleAction(nearTargetAction.get());
                }
            }
        }
    }

    public void onDisconnect() {
        enable.set(false);
    }

    boolean escapeSwing = false;
    boolean elytraSupportFuckStartFly = false;

    public void onPacketQueue(Event<PacketStorage.Send> packet) {
        if (enable.get()) {
            var pkt = packet.context;
            PacketType<?> pktType = pkt.packetType();
            if (PacketManager.isAsyncOrNotTransactionC2SPacket(pktType)) return;
            if ((!(onInventoryBehaviour.get() == Action.NONE || (elytraSupport.get() && mc.player.isFallFlying())))
                    && PacketManager.isInventoryPacket(pktType)) return;
            // support elytra armorFly mace attack
            //            if(elytraSupport.get() && mc.player.isFallFlying() && pkt instanceof ClientCommandC2SPacket
            // cmd && cmd.getAction() == ClientCommandC2SPacket.Mode.START_FALL_FLYING) {
            //                if(elytraSupportFuckStartFly){
            //                    flush();
            //                    elytraSupportFuckStartFly = false;
            //                    return;
            //                }
            //            }
            if (pktType == GamePacketTypes.SERVERBOUND_USE_ITEM && mc.player.isFallFlying()) {
                if (onFireworkUse()) {
                    return;
                }
            }
            if (pktType == GamePacketTypes.SERVERBOUND_INTERACT) {
                handleQueueAction(packet, attackBehaviour.get());
                escapeSwing = true;
            //#if MC >= 260300
            //$$ } else if (pktType == GamePacketTypes.SERVERBOUND_PUNCH && escapeSwing) {
            //#else
            } else if (pktType == GamePacketTypes.SERVERBOUND_SWING && escapeSwing) {
            //#endif
                escapeSwing = false;
                handleQueueAction(packet, attackBehaviour.get());
            } else if (pktType == GamePacketTypes.SERVERBOUND_ACCEPT_TELEPORTATION) {
                flush();
            } else {
                packet.cancel();
            }
        }
    }

    public void handleQueueAction(Event<?> packet, Action action) {
        switch (action) {
            case FLUSH -> flush();
            case CLOSE -> enable.set(false);
            default -> packet.cancel();
        }
    }

    public void handleAction(Action action) {
        switch (action) {
            case FLUSH -> flush();
            case CLOSE -> enable.set(false);
        }
    }

    public void onFireworkOwner(Event<MetadataUpdate> firework) {
        if (enable.get()
                && elytraSupport.get()
                && firework.context().metadata().id() == VDataFlag.ID_FIREWORK_SHOOTER_ID
                && firework.context().entity() instanceof FireworkRocketEntity fireworkEntity
                && mc.player != null
                && mc.player.isFallFlying()
                && firework.context().metadata().value() instanceof OptionalInt opint
                && opint.isPresent()
                && opint.getAsInt() == mc.player.getId()) {
            flush();
        }
    }

    public void onPacketHurt(Event<ClientboundDamageEventPacket> damage) {
        if (enable.get() && mc.player != null && damage.context.entityId() == mc.player.getId()) {
            handleAction(onHurtBehaviour.get());
        }
    }

    public void onPacketVelocity(Event<ClientboundSetEntityMotionPacket> event) {
        if (enable.get() && mc.player != null && event.context.id() == mc.player.getId() && !event.isCancelled()) {
            handleAction(onVelocityBehaviour.get());
        }
    }

    public void onEntityStatus(Event<ClientboundEntityEventPacket> eventTotem) {
        if (checkNull()) return;
        if (enable.get()
                && eventTotem.context.getEntity(mc.level) == mc.player
                && eventTotem.context.getEventId() == EntityEvent.PROTECTED_FROM_DEATH) {
            handleAction(onTotemBehaviour.get());
        }
    }

    public boolean onFireworkUse() {
        if (enable.get() && elytraSupport.get()) {
            flush();
            return true;
        }
        return false;
    }

    public static enum Action implements ConfigEnum {
        NONE,
        FLUSH,
        CLOSE;

        @Override
        public String getConfigEnumType() {
            return "blink_event_action";
        }
    }
}
