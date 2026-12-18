package me.matl114.hacks.modules.task;

import java.util.Objects;
import me.matl114.accessors.access.PlayerMoveC2SPacketAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.EventContainer;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.NetworkUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class DisablerManager extends BaseModule implements LegalMovementManager.MovementModifier {
    public static DisablerManager INSTANCE;

    public final ModulePath disablers = makePath(Configs.MISC_CONFIG, "disablers");

    public final FlagRef enable = flagBuilder(disablers.addEnable(), true).build();

    public final KeyBindRef hotkey = moduleEntry(
                    disablers.addHotkey(), new MultiKeyBind(), disablers.addEnable(), moduleMeta(() -> this.currentAC))
            .build();

    public final EnumRef<SupportAC> currentAC = builder(disablers.add("current-ac"), SupportAC.class)
            .defaultValue(SupportAC.NONE)
            .build();

    public final ModulePath grimPlaceBreak = disablers.add("grim-place-break");

    {
        portConfigs(disablers.add("grim-self-check"), grimPlaceBreak.add("grim-self-check"));
        portConfigs(disablers.add("grim-multi-place"), grimPlaceBreak.add("grim-multi-place"));
        portConfigs(disablers.add("auto-flush-multi-place-queue"), grimPlaceBreak.add("auto-flush-multi-place-queue"));
        portConfigs(disablers.add("auto-flush-place-break-queue"), grimPlaceBreak.add("auto-flush-place-break-queue"));
    }

    public final FlagRef grimSelfCheck = flagBuilder(grimPlaceBreak.add("grim-self-check"))
            .show(() -> currentAC.get().isIn(SupportAC.GRIM))
            .build();

    public final FlagRef grimMultiplace =
            flagBuilder(grimPlaceBreak.add("grim-multi-place"), true).build();

    public final FlagRef grimMultiplaceFix =
            flagBuilder(grimPlaceBreak.add("grim-multi-place-fix")).build();

    //    public final FlagRef grimMultiBreak = builder(disablers.add("grim-multi-break"), Boolean.class)
    //            .defaultValue(false)
    //            .build();

    public final FlagRef autoFlushPlaceQueue = flagBuilder(grimPlaceBreak.add("auto-flush-multi-place-queue"), true)
            .build();

    public final FlagRef autoFlushPlaceBreakQueue = flagBuilder(
                    grimPlaceBreak.add("auto-flush-place-break-queue"), true)
            .build();

    public final ModulePath movement = disablers.add("movement");

    public final FlagRef inventoryWalkFix =
            flagBuilder(movement.add("inventory-walk-fix"), true).build();

    public final FlagRef inventorySprintFix =
            flagBuilder(movement.add("inventory-sprint-fix"), true).build();

    public final FlagRef duplicatedSprintFix =
            flagBuilder(movement.add("fix-duplicated-sprint-one-tick"), true).build();

    public final ModulePath elytraDisablers = disablers.add("elytra-disablers");

    public final FlagRef elytraInputFix =
            flagBuilder(elytraDisablers.add("elytra-input-fix"), true).build();

    public final FlagRef grimBadPacketsFix = flagBuilder(elytraDisablers.add("grim-bad-packets-fix"), true)
            .show(() -> currentAC.get().isIn(SupportAC.GRIM))
            .build();

    public final ModulePath ghostBlocks = disablers.add("ghost-blocks");

    public final FlagRef needBreakStart =
            flagBuilder(ghostBlocks.add("need-break-start")).build();

    public DisablerManager() {
        super("Disabler");
        INSTANCE = this;
        bindFlag(enable);
    }

    boolean grimSelfCheckDisabler;

    @Override
    public int priority() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerListener(Listener.getServerLeavePoint(), this::onDisconnect);
        registerListener(Listener.getPacketPoint().getChannel(ClientboundRespawnPacket.class), this::onRespawn);
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onPresetReload);
        registerListener(Listener.getPostTick(), this::onTick);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundUseItemOnPacket.class),
                this::onPlace,
                Integer.MAX_VALUE - 1);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerActionPacket.class),
                this::onBreakAction,
                Integer.MAX_VALUE - 1);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundMovePlayerPacket.class), this::onFlying);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundPongPacket.class), this::onPingPong);
        registerListener(Listener.getPreClickSlot(), this::onGhostHandSwapBack, Integer.MAX_VALUE, true);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundSetCarriedItemPacket.class),
                this::onGhostHandSwap,
                Integer.MAX_VALUE - 1,
                true);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerCommandPacket.class),
                this::onPacketSprint,
                Integer.MAX_VALUE);
    }
    // already fixed ,
    public void onRespawn() {
        if (!grimSelfCheckDisabler) {
            grimSelfCheckDisabler = true;
        }
    }

    Direction lastDirection;
    Vec3 lastCursor;
    BlockPos lastPos;
    public boolean hasPlaceThisTick;

    public boolean isGrimSelfCheckDisabled() {
        return enable.get() && currentAC.get() == SupportAC.GRIM && grimSelfCheck.get() && grimSelfCheckDisabler;
    }

    public boolean isMultiPlaceCheckDisabled() {
        if (enable.get()) {
            return switch (currentAC.get()) {
                case GRIM -> isGrimMultiPlaceDisabled();
                case MATRIX -> false;
                default -> true;
            };
        }
        return false;
    }

    public boolean isMultiRotPlaceCheckDisabled(boolean methodCanMultiRot) {
        return isMultiPlaceCheckDisabled() && (methodCanMultiRot || isRotationPlaceCheckDisabled());
    }

    public boolean isRotationPlaceCheckDisabled() {
        if (enable.get()) {
            return switch (currentAC.get()) {
                case GRIM -> isGrimSelfCheckDisabled();
                case MATRIX -> false;
                default -> true;
            };
        }
        return false;
    }

    public boolean isGrimMultiPlaceDisabled() {
        return enable.get() && currentAC.get() == SupportAC.GRIM && (grimMultiplace.get());
    }

    public void onDisconnect() {
        grimSelfCheckDisabler = false;
    }

    public boolean hasAnyPlaceActionGrimQueue = false;
    public boolean hasAnySprintPacketAlreadyOrPending = false;

    public boolean flushACPlaceQueue() {
        if (autoFlushPlaceQueue.get()) {
            return flushACPlaceQueue0();
        }
        return false;
    }

    public void setACPlaceQueue(boolean has) {
        hasAnyPlaceActionGrimQueue = has;
    }

    private boolean flushACPlaceQueue0() {
        switch (currentAC.get()) {
            case GRIM -> {
                // flush ghost blocks
                // see GrimAC handleQueuedPlaces()
                if (hasAnyPlaceActionGrimQueue) {
                    if (ViaFabricPlusHooks.isSupportDupRot()) {
                        LegacySnapRotManager.INSTANCE.snapAt(mc.player.getXRot(), mc.player.getYRot(), true);
                    } else {
                        int selected = PlayerStateManager.INSTANCE.lastSelectedSlot;
                        int next = selected == 8 ? 7 : 8;
                        Listener.sendPacketNoEvents(new ServerboundSetCarriedItemPacket(next));
                        Listener.sendPacketNoEvents(new ServerboundSetCarriedItemPacket(selected));
                    }
                }
                hasAnyPlaceActionGrimQueue = false;
                return true;
            }
        }
        return false;
    }

    public boolean flushACPlaceBreakQueue() {
        if (autoFlushPlaceBreakQueue.get()) {
            return flushACPlaceQueue0();
        }
        return false;
    }
    // flush delayPlaceQueue when use Inv_Swap ghost hand
    public void onGhostHandSwapBack() {
        // do not flush on high version because they need to pass the post-flying rotation check
        if (enable.get()
                && hasAnyPlaceActionGrimQueue
                && autoFlushPlaceQueue.get()
                && ViaFabricPlusHooks.isSupportDupRot()) {
            flushACPlaceQueue0();
        }
    }

    // grim flush its delayPlaceQueue when swap
    public void onGhostHandSwap() {
        hasAnyPlaceActionGrimQueue = false;
    }
    // MultiPlace bypass, fix place before delayQueuePlace flush -> grim flag AirLiquidPlace
    public void onPlace(Event<ServerboundUseItemOnPacket> blockPlace) {
        if (blockPlace.isCancelled()) return;
        //#if MC >= 260300
        //$$ BlockHitResult hitResult = blockPlace.context.hitResult();
        //#else
        BlockHitResult hitResult = blockPlace.context.getHitResult();
        //#endif
        Direction direction = hitResult.getDirection();
        Vec3 cursor = hitResult.getLocation();
        BlockPos blockPos = hitResult.getBlockPos();
        if (enable.get() && hasAnyPlaceActionGrimQueue && autoFlushPlaceQueue.get()) {
            flushACPlaceQueue0();
        }
        hasAnyPlaceActionGrimQueue = true;

        if (grimSelfCheckDisabler) {
            hasPlaceThisTick = false;
        }
        if (grimMultiplaceFix.get()
                && grimMultiplace.get()
                && ViaFabricPlusHooks.isSupportEndTick()
                && hasPlaceThisTick
                && enable.get()
                && currentAC.get() == SupportAC.GRIM) {
            if (direction != lastDirection
                    || !Objects.equals(cursor, lastCursor)
                    || !Objects.equals(blockPos, lastPos)) {
                ServerboundUseItemOnPacket pkt = blockPlace.context;
                PacketManager.schedulePostScheduleCallback(pkt, () -> {
                    Listener.sendPacketNoEvents(new ServerboundUseItemOnPacket(
                            //#if MC >= 260300
                            //$$ pkt.hand(), pkt.hitResult(), NetworkUtils.generateNextSequence()));
                            //#else
                            pkt.getHand(), pkt.getHitResult(), NetworkUtils.generateNextSequence()));
                            //#endif
                });
            }
        }
        hasPlaceThisTick = true;
        lastDirection = direction;
        lastCursor = cursor;
        lastPos = blockPos;
    }
    // fix break before delayQueuePlace flush -> grim flag AirLiquidBreak
    public void onBreakAction(Event<ServerboundPlayerActionPacket> eventBreak) {
        if (eventBreak.isCancelled()) return;
        // 用 if 而不是 enum switch：switch 会生成合成的 $SwitchMap 内部类，
        // 热重载/重新编译期间如果只加载到外层类，就会在发包路径上抛 NoClassDefFoundError。
        var action = eventBreak.context.getAction();
        if (action != ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                && action != ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            return;
        }
        if (enable.get() && hasAnyPlaceActionGrimQueue && autoFlushPlaceBreakQueue.get()) {
            flushACPlaceQueue0();
        }
        hasAnyPlaceActionGrimQueue = false;
    }

    // see GrimAC handleQueuedPlaces
    public void onFlying(Event<ServerboundMovePlayerPacket> playerMoveC2SPacket) {
        hasAnyPlaceActionGrimQueue = false;
        var access = PlayerMoveC2SPacketAccess.of(playerMoveC2SPacket.context).getCause();
        if (access != PlayerMoveC2SPacketAccess.Cause.SET_BACK
                && access != PlayerMoveC2SPacketAccess.Cause.LEGACY_SNAP) {
            hasAnySprintPacketAlreadyOrPending = false;
        }
    }

    public void onPingPong(Event<ServerboundPongPacket> eventTransaction) {
        int id = eventTransaction.context.getId();
        if (id == (short) id) {
            // grimTransaction
            hasAnyPlaceActionGrimQueue = false;
        }
    }

    public void onTick() {
        hasPlaceThisTick = false;
        hasAnySprintPacketAlreadyOrPending = false;
    }

    public void onPacketSprint(Event<ServerboundPlayerCommandPacket> eventSprint) {
        if (eventSprint.isCancelled()) return;
        if (eventSprint.context.getAction() == ServerboundPlayerCommandPacket.Action.START_SPRINTING
                || eventSprint.context.getAction() == ServerboundPlayerCommandPacket.Action.STOP_SPRINTING) {
            hasAnySprintPacketAlreadyOrPending = true;
        }
    }

    public void applyAfterInputTick(Event<LegalMovementManager> event) {
        LegalMovementManager.MovementModifier.super.applyAfterInputTick(event);
        var input = PlayerInputUtils.of(mc.player);
        if (hasAnySprintPacketAlreadyOrPending && duplicatedSprintFix.get()) {
            // better not change the idiot sprint state
            if (!PlayerStateManager.INSTANCE.lastSprint && input.sprint()) {
                input.sprint(false).applyInput(mc.player);
            } else if (PlayerStateManager.INSTANCE.lastSprint && !input.sprint()) {
                input.sprint(true).applyInput(mc.player);
            }
        }
    }

    public boolean isInventoryWalkFix() {
        return currentAC.get().isIn(SupportAC.GRIM) && inventoryWalkFix.get();
    }

    public boolean isInventorySprintFix() {
        return currentAC.get().isNotIn(SupportAC.NONE) && inventorySprintFix.get();
    }

    public boolean isElytraInputFix() {
        return currentAC.get().isIn(SupportAC.GRIM) && elytraInputFix.get();
    }

    public boolean isGrimBadPacketsFix() {
        return currentAC.get().isIn(SupportAC.GRIM) && grimBadPacketsFix.get();
    }

    public void onPresetReload(Event<EventContainer<ModulePreset>> event) {
        if (event.context().getValue().isOptionPreset()) return;
        switch (event.context.getValue()) {
            case AC_GRIM, AC_GRIM_LEGACY -> {
                currentAC.set(SupportAC.GRIM);
            }
            case AC_MATRIX -> {
                currentAC.set(SupportAC.MATRIX);
            }
            default -> {
                currentAC.set(SupportAC.NONE);
            }
        }
        if (event.context.getValue().hasAC()) {
            duplicatedSprintFix.set(true);
        } else {
            duplicatedSprintFix.set(false);
        }
        switch (event.context.getValue()) {
                // check 1.21.2+
            case AC_GRIM, AC_GRIM_LEGACY -> {
                inventoryWalkFix.set(true);
            }
            default -> {
                inventoryWalkFix.set(false);
            }
        }
    }

    public enum SupportAC implements ConfigEnum {
        NONE,
        GRIM,
        MATRIX;

        @Override
        public String getConfigEnumType() {
            return "support_disabler_ac";
        }

        @Override
        public Component getDisplay() {
            return Component.literal(this.name());
        }
    }
}
