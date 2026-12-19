package me.matl114.hacks.modules.move;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.Getter;
import me.matl114.accessors.access.PlayerInteractItemC2SPacketAccess;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.events.EntityAccess;
import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.channels.EventChannel;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.hacks.CombatTasks;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.modules.combat.SpearEnhance;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.modules.task.PacketOrderManager;
import me.matl114.hacks.modules.task.PostManager;
import me.matl114.hacks.utils.*;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.move.ElytraMotion;
import me.matl114.hacks.utils.move.ElytraOptimizeUtils;
import me.matl114.hacks.utils.move.elytra.ArmorGlideHandler;
import me.matl114.hacks.utils.move.elytra.AutoSwitchElytraHandler;
import me.matl114.hacks.utils.move.elytra.ElytraGlideBlinkPostHandler;
import me.matl114.hacks.utils.move.elytra.ElytraGlideBlinkPreHandler;
import me.matl114.hacks.utils.move.elytra.ElytraHandler;
import me.matl114.hacks.utils.move.elytra.QueueResetHandler;
import me.matl114.hacks.utils.move.elytra.UnbreakableElytraHandler;
import me.matl114.hacks.utils.tasks.StateExecutor;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.versioned.api.VDataFlag;
import me.matl114.versioned.api.VItem;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.util.Mth;
import net.minecraft.core.*;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableInt;
import org.jetbrains.annotations.Nullable;

public class ElytraExtra extends BaseModule implements LegalMovementManager.MovementModifier {
    public static ElytraExtra INSTANCE;

    @Getter
    private static final EventChannel<ElytraMotion> fireworkMotion = new EventChannel<>();

    private static LegalMovementManager.DelegateMovementModifier instance;

    public final ModulePath elytra = makePath(Configs.MOV_CONFIG, "elytra");
    public final ModulePath elytraTweaks = elytra.add("elytra-tweaks");
    public final ModulePath unbreakableElytra = elytra.add("unbreakable-elytra");
    public final ModulePath armorFlyPath = elytra.add("armor-fly");
    public final ModulePath elytraBlink = elytra.add("elytra-blink");
    public final ModulePath fallFlyingResetDelay = elytra.add("fall-flying-reset-delay");

    private final List<Function<ElytraExtra, ElytraHandler>> HANDLER_FACTORIES = new ArrayList<>();

    /** Adds a handler factory; every handler is recreated from the factories on each player init and world switch. */
    public void registerHandlerFactory(Function<ElytraExtra, ElytraHandler> factory) {
        HANDLER_FACTORIES.add(factory);
        handlers.add(factory.apply(this));
        handlers.sort(Comparator.comparingInt(ElytraHandler::priority));
    }

    // set by each handler when it is created
    public QueueResetHandler queueResetHandler;
    public UnbreakableElytraHandler unbreakableElytraHandler;
    public ArmorGlideHandler armorGlideHandler;
    // lowest priority first: every handler event is handled in this order
    private ArrayList<ElytraHandler> handlers = new ArrayList<>();

    /** Recreates every handler from the factories, dropping all their state. */
    public void rebuildHandlers() {
        ArrayList<ElytraHandler> created = new ArrayList<>();
        for (Function<ElytraExtra, ElytraHandler> factory : HANDLER_FACTORIES) {
            created.add(factory.apply(this));
        }
        created.sort(Comparator.comparingInt(ElytraHandler::priority));
        handlers = created;
    }

    public List<ElytraHandler> getHandlers() {
        return handlers;
    }

    public ElytraExtra() {
        super("ElytraExtra");
        INSTANCE = this;
    }

    public final NBTRef<OptionalPrimitive<WrapEnum<NoKineticMode>>> noKineticMode = builder(
                    elytraTweaks.add("no-kinetic-mode"), OptionalPrimitive.configEnum(NoKineticMode.class))
            .defaultValue(new OptionalPrimitive<>(
                    false, NBTTypes.CONFIG_ENUM_TYPE.cast(), new WrapEnum<>(NoKineticMode.SILENT)))
            .build();

    // todo: remove this shit,

    public final FlagRef noFallLanding =
            flagBuilder(elytraTweaks.add("no-fall-when-landing")).build();

    public final FlagRef autoSwitch =
            flagBuilder(elytraTweaks.add("auto-switch")).build();

    public final KeyBindRef switchElytra = hotkey(elytraTweaks.add("manually-switch"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::switchElytra))
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> autoMaintain = builder(
                    elytraTweaks.add("auto-maintain"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 10))
            .build();

    public final KeyBindRef autoTakeOff = hotkey(elytraTweaks.add("auto-take-off"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::autoTakeoff))
            .build();

    public final FlagRef autoTakeOffFireworksFromGround =
            flagBuilder(elytraTweaks.add("auto-take-off-fireworks-from-ground")).build();

    public final IntRef autoTakeOffRetryGt = intBuilder(elytraTweaks.add("auto-take-off-retry-ticks"))
            .defaultValue(3)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final FlagRef autoTakeOffWhenJoinServer =
            flagBuilder(elytraTweaks.add("auto-start-fly-join-server")).build();

    public final NBTRef<OptionalPrimitive<Integer>> timeoutReflight = builder(
                    elytraTweaks.add("timeout-reflight"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 40))
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> takeOffForceCooldown = builder(
                    elytraTweaks.add("take-off-force-cooldown"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 7))
            .build();

    public final FlagRef antiKick = builder(elytraTweaks.add("anti-kick"), Boolean.class)
            .defaultValue(true)
            .build();

    //    public final FlagRef elytraResyncBadPacketFix =
    //            flagBuilder(elytraTweaks.add("fix-duplicate-elytra-state-sync")).build();

    // public final FlagRef elytraAntiKB = flagBuilder(Configs.MOV_CONFIG, ELYTRA_ANTI_KB).build();

    public final FlagRef enableUnbreakableElytra =
            flagBuilder(unbreakableElytra.add("enable")).build();

    public final KeyBindRef unbreakableHotkey = toggleHotkey(
                    unbreakableElytra.addHotkey(), new MultiKeyBind(), unbreakableElytra.addEnable())
            .build();

    public final IntRef period = intBuilder(unbreakableElytra.add("period"))
            .defaultValue(16)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef resetVanilla =
            flagBuilder(unbreakableElytra.add("reset-vanilla")).build();

    public final FlagRef armorFly = flagBuilder(armorFlyPath.add("enable"))
            .updateListener(this::onToggleArmorFly)
            .build();

    public final KeyBindRef keyBind = moduleEntry(
                    armorFlyPath.add("enable-hotkey"), new MultiKeyBind(), armorFlyPath.add("enable"))
            .build();

    public final EnumRef<ArmorFlyMode> armorMode = builder(armorFlyPath.add("armor-mode"), ArmorFlyMode.class)
            .defaultValue(ArmorFlyMode.TICK)
            .build();

    public final FlagRef enableLiquidFly =
            flagBuilder(armorFlyPath.add("enable-liquid-fly")).build();

    public final FlagRef enableLiquidFlyOnlyFireworks =
            flagBuilder(armorFlyPath.add("liquid-fly-only-fireworks")).build();

    public final FlagRef enableOnGroundFly =
            flagBuilder(armorFlyPath.add("on-ground-fly-only-fireworks")).build();

    public final FlagRef landAutoClose =
            flagBuilder(armorFlyPath.add("land-auto-close")).build();

    public final FlagRef landAutoSneak =
            flagBuilder(armorFlyPath.add("land-auto-sneak")).build();

    public final NBTRef<OptionalPrimitive<Integer>> closeContinueFly = builder(
                    armorFlyPath.add("close-continue-fly"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(true, NBTTypes.INT_TYPE, 20))
            .validator((v) -> v.getValue() >= 5)
            .build();

    public final FlagRef poseFix = flagBuilder(armorFlyPath.add("pose-fix")).build();

    public final FlagRef renderFix = flagBuilder(armorFlyPath.add("render-fix")).build();

    public final FlagRef handControl = builder(armorFlyPath.add("enable-manually-swap"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef fallFlyingResetDelayEnable =
            flagBuilder(fallFlyingResetDelay.addEnable()).build();

    public final KeyBindRef fallflyingResetHotkey = toggleHotkey(
                    fallFlyingResetDelay.addHotkey(), new MultiKeyBind(), fallFlyingResetDelay.addEnable())
            .build();
    public final IntRef fallFlyingResetMaxDelayTicks = intBuilder(fallFlyingResetDelay.add("max-delay-ticks"))
            .defaultValue(5)
            .validator(Configs.intHigher(0))
            .build();

    public final IntRef armorGlideStopFlyingDelayTicks = intBuilder(armorFlyPath.add("delay-ticks"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 1000))
            .show(() -> this.armorMode.get() == ArmorFlyMode.TICK_3C3U)
            .build();

    public final IntRef armorGlideTakeoffIntervalTicks = intBuilder(armorFlyPath.add("takeoff-interval-ticks"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 1000))
            .show(() -> this.armorMode.get() == ArmorFlyMode.TICK_3C3U)
            .build();

    public final FlagRef elytraBlinkEnable =
            flagBuilder(elytraBlink.addEnable()).build();

    public final KeyBindRef hotkeyElytraBlink = toggleHotkey(
                    elytraBlink.addHotkey(), new MultiKeyBind(), elytraBlink.addEnable())
            .build();

    public final IntRef minBlinkTicks =
            intBuilder(elytraBlink.add("min-blink-ticks")).defaultValue(1).build();

    public final IntRef maxBlinkTicks =
            intBuilder(elytraBlink.add("max-blink-ticks")).defaultValue(12).build();

    public final FlagRef blinkDelayInBound =
            flagBuilder(elytraBlink.add("blink-delay-in-bound")).build();

    public final FlagRef blinkAutoSneakResync =
            flagBuilder(elytraBlink.add("blink-sneak-auto-resync"), true).build();

    public final FlagRef blinkFreezeWhenWait =
            flagBuilder(elytraBlink.add("blink-freeze-when-wait")).build();
    // public final FlagRef useFireworks =
    //        flagBuilder(Configs.MOV_CONFIG, ELYTRA_FLIGHT_CONTROL_FIREWORKS).build();

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerHandlerFactory(QueueResetHandler::new);
        registerHandlerFactory(UnbreakableElytraHandler::new);
        registerHandlerFactory(ArmorGlideHandler::new);
        // the blink wraps every other handler on a takeoff and a reset: pre runs first, post last
        registerHandlerFactory(ElytraGlideBlinkPreHandler::new);
        registerHandlerFactory(AutoSwitchElytraHandler::new);
        registerHandlerFactory(ElytraGlideBlinkPostHandler::new);
        registerListener(Listener.getPlayerInitConfiguration(), this::onPlayerInit);
        registerListener(Listener.getPreTick(), this::onPreTick);
        registerListener(
                Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.PLAYER), this::handleEntityDataUpdate);
        registerListener(Listener.getPlayerSwitchFallFlying(), this::onLimitStartFallFlyingSpeed, Integer.MIN_VALUE);
        registerListener(Listener.getPlayerSwitchFallFlying(), this::onStartFallFlying);
        // after the elytra handlers (onStartFallFlying), before the monitors that read the result
        registerListener(
                Listener.getPlayerSwitchFallFlying(), this::onCheckStartAutoSwitch, CHECK_START_AUTO_SWITCH_PRIORITY);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundPlayerPositionPacket.class), this::onSetBack);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundUseItemPacket.class), this::onUseFireworks);
        registerListener(
                Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.FIREWORK_ROCKET), this::onFireworkOwner);
        registerListener(
                Listener.getEntityRemoveListener().getChannel(EntityTypes.FIREWORK_ROCKET), this::onFireworkRemove);
        registerListener(Listener.getPlayerRespawnPoint(), this::onWorldSwitch);
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onPresetLoad);

        registerListener(Listener.getGameJoinPoint(), this::onGameJoinAutoStartFallFlying);
        registerListener(Listener.getPlayerSwitchFallFlying(), this::onMonitorFallFlying, Integer.MAX_VALUE - 1);
        registerListener(Listener.getPlayerSwitchFallFlying(), this::onElytraFlightStart, Integer.MAX_VALUE - 1);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerCommandPacket.class), this::onElytraFlightRocket);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerCommandPacket.class),
                this::onStartFallFlyingPacket,
                Integer.MAX_VALUE);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundAcceptTeleportationPacket.class), this::onAcceptTeleportation);
        registerListener(Listener.getPostTick(), this::onFallFlyingSyncTimeout);
        registerListener(PacketManager.getPacketQueueInEvent(), this::onFireworkRemoval);
        registerListener(PacketManager.getPacketQueueInEvent(), this::onFallFlyingResetDelay);
        registerListener(PacketManager.getQueueShutdownEvent(), this::onPacketQueueFlush);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundPingPacket.class),
                this::onPacketPing,
                Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPongPacket.class), this::onPacketPong, Integer.MIN_VALUE);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvents);
        registerListener(PacketManager.getPacketQueueOutEvent(), this::onPacketOutQueue);
        registerListener(PacketManager.getQueueShutdownEvent(), this::onPacketOutShutdown);
        registerListener(PacketManager.getPacketQueueInEvent(), this::onArmorGlidePost, Integer.MAX_VALUE);
    }

    boolean autoTakeOffFlag = false;

    public boolean autoTakeoff() {
        if (checkNull()) return false;
        if (hasGlidingItem()) {
            autoTakeOffFlag = true;
            return true;
        }
        return false;
    }

    public boolean switchElytra() {
        if (checkNull()) return false;
        if (hasGlidingItem()) {
            ItemStack currentChest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
            boolean switchArmor = isValidElytra(currentChest);
            int slotForUse;
            if (switchArmor) {
                slotForUse = findEmptySlotForElytra();
            } else {
                slotForUse = findElytra();
            }
            if (slotForUse == -1) {
                logI18N("Elytra", "message.module.elytra-extra.no-elytra-place");
                return true;
            }
            if (isCurrentArmorGlidingEnable()) {
                if (switchArmor) {
                    armorGlideHandler.armorGlideTransactionSlot = -1;
                    startArmorFlyTransaction(slotForUse);
                } else {
                    switchSlotToArmor(slotForUse);
                    armorGlideHandler.armorGlideTransactionAbort = true;
                }
            } else {
                switchSlotToArmor(slotForUse);
                if (!switchArmor) {
                    armorGlideHandler.broadcastSwapBackSlot(slotForUse);
                }
            }
            return true;
        }
        return false;
    }

    /** {@link #checkStartFallFlying(boolean)} keeping the auto switch transaction. */
    public boolean checkStartFallFlying() {
        return checkStartFallFlying(true);
    }

    /**
     * Takes off like the vanilla jump: {@link LocalPlayer#tryToStartFallFlying()} first, which starts the gliding
     * client side and fires {@link Listener#getPlayerSwitchFallFlying()} (auto switch, armor fly, the takeoff
     * cooldown), then the {@code START_FALL_FLYING} packet.
     *
     * <p>For a takeoff only, from not gliding: it does nothing while the client glides (also through a kept reset).
     * Continuing a glide through a server reset (armor glide, unbreakable elytra, queued resets, the glide blink)
     * calls {@link #tryStartFallFlying(boolean, int, Runnable)} directly instead.
     *
     * <p>Returns at once when the player cannot take off whatever the chest holds (already gliding, on the ground, in
     * water, flying ability, vehicle, levitation), so {@code checkGliding} is not called for nothing: a takeoff never
     * starts on the ground or in water, only a continued glide may go on there.
     *
     * <p>{@code tryToStartFallFlying} is called once, with {@link #CHECK_START_AUTO_SWITCH} true while it runs: when no elytra
     * handler made the takeoff possible and it fails only for want of an elytra on the chest, {@link
     * #onCheckStartAutoSwitch} swaps one in from the inventory, whatever the auto switch setting.
     *
     * @param keepSwitchTransaction true: a successful takeoff keeps {@link #autoSwitchTransaction}, so the chest item
     *     goes back once the player stops gliding. False: a successful takeoff clears it, whoever swapped the elytra in
     *     (this method or the auto switch setting), so the elytra stays on the chest
     * @return true when the packet was sent
     */
    public boolean checkStartFallFlying(boolean keepSwitchTransaction) {
        if (checkNull()) return false;
        LocalPlayer player = mc.player;
        // early stop: these rule the takeoff out whatever the chest holds
        if (player.isFallFlying() || !canContinueGliding()) return false;
        boolean previous = CHECK_START_AUTO_SWITCH.get();
        CHECK_START_AUTO_SWITCH.set(true);
        boolean gliding;
        try {
            gliding = player.tryToStartFallFlying();
        } finally {
            CHECK_START_AUTO_SWITCH.set(previous);
        }
        if (!gliding) return false;
        boolean sent = tryStartFallFlying();
        if (!keepSwitchTransaction) {
            autoSwitchTransaction = false;
        }
        return sent;
    }

    // between onStartFallFlying (0, the elytra handlers) and the monitors (Integer.MAX_VALUE - 1)
    private static final int CHECK_START_AUTO_SWITCH_PRIORITY = 1;

    /**
     * True while {@link #checkStartFallFlying(boolean)} calls {@code checkGliding}, so {@link
     * #onCheckStartAutoSwitch} swaps an elytra in; false otherwise.
     */
    private static final ThreadLocal<Boolean> CHECK_START_AUTO_SWITCH = ThreadLocal.withInitial(() -> false);

    /**
     * The auto switch of {@link #checkStartFallFlying(boolean)}, like {@link AutoSwitchElytraHandler} but whatever the
     * auto switch setting: runs after the elytra handlers, and when none made the takeoff possible (and it was not
     * cancelled, as by the takeoff cooldown) swaps an elytra onto the chest, marking {@link #autoSwitchTransaction}.
     */
    private void onCheckStartAutoSwitch(Event<Boolean> event) {
        if (!CHECK_START_AUTO_SWITCH.get()) return;
        if ((Boolean) event.getArgs(0) || event.isCancelled() || event.context()) return;
        if (checkNull() || !canContinueGliding()) return;
        // an elytra on the chest means the takeoff failed for another reason
        if (isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) return;
        int slot = findElytra();
        if (slot == -1) return;
        switchSlotToArmor(slot);
        // the swap does nothing while another screen is open
        if (!isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) return;
        autoSwitchTransaction = true;
        event.context(Boolean.TRUE);
    }

    public boolean tryStartFallFlying() {
        return tryStartFallFlying(false, -1, null);
    }

    public boolean tryStartFallFlying(boolean autoSwapElytra) {
        return tryStartFallFlying(autoSwapElytra, -1, null);
    }

    public boolean tryStartFallFlying(int swapSlot) {
        return tryStartFallFlying(false, swapSlot, null);
    }

    public boolean tryStartFallFlying(boolean autoSwapElytra, int swapSlot, Runnable afterStart) {
        if (checkNull()) return false;
        if (autoSwapElytra && !isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
            swapSlot = findElytra();
            if (swapSlot == -1) return false;
        }
        if (swapSlot != -1) {
            switchSlotToArmor(swapSlot);
        }

        MovTasks.getMovExtra().sendPacketsForPreStartFallFlying();
        mc.getConnection()
                .send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        if (afterStart != null) {
            afterStart.run();
        }
        MovTasks.getMovExtra().sendPacketsForPostStartFallFlying();
        return true;
    }

    public void onGameJoinAutoStartFallFlying(Event<LocalPlayer> joinServer) {
        if (autoTakeOffWhenJoinServer.get()) {
            MutableInt loadTicks = new MutableInt(0);
            Tasks.scheduleRepeated(
                    () -> {
                        if (mc.player == joinServer.context) {
                            if (mc.player.connection.hasClientLoaded()
                                    && WorldUtils.isChunkLoaded(mc.player.blockPosition())
                                    && loadTicks.incrementAndGet() > 2) {
                                if (!mc.player.onGround() && !mc.player.isFallFlying()) {
                                    autoTakeoff();
                                }
                                return true;
                            } else {
                                return false;
                            }
                        } else {
                            return true;
                        }
                    },
                    20,
                    1);
        }
    }

    public boolean clickRocket() {
        if (mc.player.isFallFlying()) {
            sendCustomUseFireworkPacket(mc.player.getXRot(), mc.player.getYRot());
            return true;
        }
        return false;
    }

    // elytra unbreakable?

    private boolean pendingStartFallFlyingTransaction = false;

    public boolean isPendingStartFallFlyingTransaction() {
        return pendingStartFallFlyingTransaction;
    }

    public void setPendingStartFallFlyingTransaction(boolean pendingStartFallFlyingTransaction) {
        this.pendingStartFallFlyingTransaction = pendingStartFallFlyingTransaction;
    }

    public boolean isCurrentArmorGlidingEnable() {
        return armorGlideHandler.isCurrentArmorGlidingEnable();
    }

    public boolean isCurrentArmorGliding() {
        return armorGlideHandler.isCurrentArmorGliding();
    }

    public boolean isCurrentArmorGlidingAbortState() {
        return armorGlideHandler.isCurrentArmorGlidingAbortState();
    }

    public boolean shouldElytraUnbreakable() {
        return unbreakableElytraHandler.shouldElytraUnbreakable();
    }

    public boolean hasPendingBlinkStartFallFlying() {
        return elytraBlinkEnable.get() && duringElytraGlideBlinkTransaction;
    }

    public int findElytraUnbreakableSwitchSlot() {
        return unbreakableElytraHandler.findElytraUnbreakableSwitchSlot();
    }

    private void onPlayerInit(Event<LocalPlayer> playerEvent) {
        rebuildHandlers();
    }

    private void onPreTick(Event<Void> playerEvent) {
        if (checkNull()) return;
        // lowest priority first
        for (ElytraHandler handler : handlers) {
            handler.onPreTick(playerEvent);
        }
    }

    public static boolean isUsable(ItemStack stack) {
        return stack.getDamageValue() < stack.getMaxDamage() - 1;
    }

    // may cause fake gliding !!! must be careful
    public void handleEntityDataUpdate(Event<MetadataUpdate> event) {
        // only when elytra unbreakable do
        var serializedEntryUpdateEvent = event.context;
        if (serializedEntryUpdateEvent.entity() instanceof LocalPlayer player
                && player == mc.player
                && serializedEntryUpdateEvent.metadata().id() == VDataFlag.ID_FLAGS) {
            var entry = serializedEntryUpdateEvent.metadata();
            byte data = (byte) entry.value();
            fallFlyingSyncStartTick = -1;
            if (event.isCancelled() || !player.isFallFlying()) {
                return;
            }
            boolean fallFlying = (data & (1 << VDataFlag.FALL_FLYING_FLAG_INDEX)) != 0;
            // the raw flag; every handler is polled whatever its value, a handler cancels it to keep the client
            // gliding through the server reset, which only applies when the flag is false
            Event<Boolean> fallFlyingFlag = new Event<>(fallFlying, true, false);
            for (ElytraHandler handler : handlers) {
                handler.onDataUpdate(event, fallFlyingFlag);
            }
            if (!fallFlying) {
                pendingStartFallFlyingTransaction = fallFlyingFlag.isCancelled() || hasPendingBlinkStartFallFlying();
                if (pendingStartFallFlyingTransaction) {
                    data = (byte) (data | (1 << VDataFlag.FALL_FLYING_FLAG_INDEX));
                    serializedEntryUpdateEvent.metadata(
                            new SynchedEntityData.DataValue(entry.id(), entry.serializer(), data));
                }
            } else {
                // reset delay mode
                pendingStartFallFlyingTransaction = false;
            }
        }
    }

    /**
     * Requests one manual chest-slot swap and keeps the next server-side fall-flying reset
     * from leaving the player grounded.
     */
    public boolean requestManualArmorSwapAndResetFallFlying(int effectiveTicks) {
        if (checkNull() || !mc.player.isFallFlying() || hasPendingFallFlyingReset()) {
            return false;
        }
        int elytraSlot = findEmptySlotForElytra();
        if (elytraSlot == -1) {
            return false;
        }
        switchSlotToArmor(elytraSlot);
        return requestManualResetFallFlying(effectiveTicks);
    }

    public boolean requestManualResetFallFlying(int effectiveTicks) {
        return queueResetHandler.requestManualResetFallFlying(effectiveTicks);
    }

    public boolean hasPendingFallFlyingReset() {
        for (ElytraHandler handler : handlers) {
            if (handler.hasPendingFallFlyingReset()) {
                return true;
            }
        }
        return hasPendingBlinkStartFallFlying();
    }

    public boolean hasResetFallFlyingQueue() {
        return queueResetHandler.hasResetFallFlyingQueue();
    }

    /** Whether any handler allows delaying inbound packets through a fall-flying reset. */
    public boolean shouldDelayOnFallFlyingReset() {
        for (ElytraHandler handler : handlers) {
            if (handler.shouldDelayOnFallFlyingReset()) {
                return true;
            }
        }
        return false;
    }

    //    public void attackPost(Event<ServerboundAttackPacket> packet) {
    //        if (packet.drawContext() == lastHandledPacket) {
    //
    //        }
    //        lastHandledPacket = null;
    //    }

    @Override
    public int priority() {
        return PRIORITY_COMMON;
    }

    public static boolean isValidElytra(ItemStack item) {
        return VItem.getInstance().canGlide(item)
                && mc.player.isEquippableInSlot(item, EquipmentSlot.CHEST)
                && !item.nextDamageWillBreak();
    }

    public static int findElytra() {
        // only backpack can operate
        if (InvTasks.getCurrentHandler() == mc.player.inventoryMenu) {
            // check hotbar first
            var re = InventoryUtils.findPlayerItem(ElytraExtra::isValidElytra, true, false, false);
            if (re != null) {
                return mc.player
                        .inventoryMenu
                        .findSlot(mc.player.getInventory(), re.index())
                        .orElse(-1);
            }
        }
        return -1;
    }

    public static int findElytraWithDurability(int dur) {
        if (InvTasks.getCurrentHandler() == mc.player.inventoryMenu) {
            // check hotbar first
            var re = InventoryUtils.findBestPlayerItem(
                    (it) -> {
                        if (isValidElytra(it)) {
                            if (it.has(DataComponents.UNBREAKABLE)) {
                                return Double.MAX_VALUE;
                            }
                            if (it.getMaxDamage() == 0) {
                                return Double.MAX_VALUE;
                            }
                            int dura = it.getMaxDamage() - it.getDamageValue();
                            return dura >= dur
                                    ? (Double) (double) dura
                                            * (1 + ItemStackUtils.getEnchantmentLevel(
                                                    ItemStackUtils.getItemEnchant(it), Enchantments.UNBREAKING))
                                    : null;
                        }
                        return null;
                    },
                    GhostHandMode.INV_SWAP.getSearchSize(false),
                    true,
                    false);
            if (re != null) {
                return mc.player
                        .inventoryMenu
                        .findSlot(mc.player.getInventory(), re.index())
                        .orElse(-1);
            }
        }
        return -1;
    }

    public boolean canStopFallFlying(ItemStack item) {
        return item.isEmpty() || (!isValidElytra(item) && mc.player.isEquippableInSlot(item, EquipmentSlot.CHEST));
    }

    public int findEmptySlotForElytra() {
        if (InvTasks.getCurrentHandler() == mc.player.inventoryMenu) {
            // use cached autoSwitch slot
            var re = InventoryUtils.findBestPlayerInventory(
                    (entry) -> {
                        if (entry.index() >= 36 && entry.index() != 40) return null;
                        // do not use chest item
                        var item = entry.val();
                        if (item.isEmpty()) return -3.0D;
                        if (canStopFallFlying(item)) {
                            AttributeMap container =
                                    AttributeUtils.getAttributeWith(mc.player, Map.of(EquipmentSlot.CHEST, item));
                            return container.getValue(Attributes.ARMOR)
                                            * container.getValue(Attributes.ARMOR_TOUGHNESS)
                                    + 16
                                            * (ItemStackUtils.getEnchantmentLevel(
                                                            ItemStackUtils.getItemEnchant(item), Enchantments.PROTECTION)
                                                    + ItemStackUtils.getEnchantmentLevel(
                                                            ItemStackUtils.getItemEnchant(item),
                                                            Enchantments.BLAST_PROTECTION));
                        }
                        return null;
                    },
                    InventoryUtils.getPlayerInvSize(),
                    true,
                    true);
            if (re != null) {
                return mc.player
                        .inventoryMenu
                        .findSlot(mc.player.getInventory(), re.index())
                        .orElse(-1);
            }
        }
        return -1;
    }

    public Deque<ItemStack> delayQueue = new ConcurrentLinkedDeque<>();

    public void submitDelay(ItemStack stack) {
        FireworkExtra.INSTANCE.timerVanilla.fire();
        if (stack.isEmpty() || stack.is(Items.FIREWORK_ROCKET)) {
            delayQueue.removeIf(s -> s.isEmpty() || s.is(Items.FIREWORK_ROCKET));
            delayQueue.add(stack);
        } else {
            delayQueue.add(stack);
        }
    }

    public boolean canBeUsedAsFireworks(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        } else if (stack.is(Items.FIREWORK_ROCKET)) {
            return true;
        } else {
            return false;
        }
    }
    // do not catch flushing packets
    boolean flushing = false;

    // todo rewrite this shit
    public void onUseFireworks(Event<ServerboundUseItemPacket> packet) {
        if (!flushing && hasPendingFallFlyingReset()) {
            ItemStack stack =
                    PlayerInteractItemC2SPacketAccess.of(packet.context).getItemStack();
            if (!stack.isEmpty()) {
                // make a stackCopy of origin item with 1 count
                if (canBeUsedAsFireworks(stack)) {
                    // 40-> offhand
                    submitDelay(stack.copyWithCount(1));
                    packet.cancel();
                    //#if MC >= 260300
                    //$$ NetworkUtils.restoreSequence(packet.context.sequence());
                    //#else
                    NetworkUtils.restoreSequence(packet.context.getSequence());
                    //#endif
                }
            }
        }
    }

    public void sendCustomUseFireworkPacket() {
        sendCustomUseFireworkPacket(PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
    }

    public void sendCustomUseFireworkPacket(float pitch, float yaw) {
        if (hasPendingFallFlyingReset()) {
            submitDelay(ItemStack.EMPTY);
        } else {
            sendUsePacket(pitch, yaw, this::canBeUsedAsFireworks);
        }
        CombatTasks.getBlink().onFireworkUse();
    }

    public ItemStack findRocket() {
        var re = InventoryUtils.findPlayerBackpackItem(this::canBeUsedAsFireworks, false, true);
        return re != null ? re.val().getItem() : null;
    }

    public int getRocketLevel(ItemStack stack) {
        if (stack.is(Items.FIREWORK_ROCKET)) {
            Fireworks component = stack.get(DataComponents.FIREWORKS);
            if (component != null) {
                return 1 + component.flightDuration();
            }
        }
        return 1;
    }

    private void sendUsePacket(float pitch, float yaw, Predicate<ItemStack> predicate) {
        ItemStack stack = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
        if (predicate.test(stack)) {
            FireworkExtra.INSTANCE.timerVanilla.fire();
            sendFirework(InteractionHand.MAIN_HAND, yaw, pitch);
            onHasFirework();
        } else {
            stack = mc.player.getItemInHand(InteractionHand.OFF_HAND);
            if (predicate.test(stack)) {
                FireworkExtra.INSTANCE.timerVanilla.fire();
                sendFirework(InteractionHand.OFF_HAND, yaw, pitch);
                onHasFirework();
            } else {
                // check hotbars
                var findResult = InventoryUtils.findPlayerBackpackItem(predicate, false, true);
                if (findResult != null) {
                    Runnable callback = FireworkExtra.INSTANCE.offHand.get()
                            ? InvExtra.INSTANCE.swapInventorySlotToOffhand(findResult.index())
                            : InvExtra.INSTANCE.swapInventorySlotToHand(findResult.index());
                    if (callback != null) {
                        FireworkExtra.INSTANCE.timerVanilla.fire();
                        sendFirework(FireworkExtra.INSTANCE.offHand.get() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, yaw, pitch);
                        callback.run();
                    }
                    onHasFirework();
                } else {
                    onNoFireworks();
                }
            }
        }
    }

    public void switchSlotToArmor(int idx) {
        int armorSlot = 6;
        int targetSlot = idx;
        if (mc.player.inventoryMenu == InvTasks.getCurrentHandler()) {
            InvExtra.INSTANCE.swapScreenSlots(armorSlot, targetSlot);
        }
    }

    public static boolean canContinueGliding() {
        return !mc.player.isInWater()
                && !mc.player.getAbilities().flying
                && !mc.player.onGround()
                && !mc.player.isPassenger()
                && !mc.player.hasEffect(MobEffects.LEVITATION);
    }

    public boolean canContinueArmorGliding() {
        boolean liquidFlyFlag;
        if (enableLiquidFly.get()) {
            liquidFlyFlag =
                    !mc.player.isInWater() || !enableLiquidFlyOnlyFireworks.get() || canFireworkControlMotion(0);
        } else {
            liquidFlyFlag = !mc.player.isInWater();
        }
        boolean onGroundFlag;
        if (enableOnGroundFly.get()) {
            onGroundFlag = !PlayerStateManager.INSTANCE.lastHasGroundSupport
                    || canFireworkControlMotion(0)
                    || !mc.player.onGround();
        } else {
            onGroundFlag = !mc.player.onGround();
        }
        return liquidFlyFlag
                && !mc.player.getAbilities().flying
                && onGroundFlag
                && !mc.player.isPassenger()
                && !mc.player.hasEffect(MobEffects.LEVITATION);
    }

    public static boolean hasGlidingEquipments() {
        EquipmentSlot equipmentSlot = EquipmentSlot.CHEST;
        return mc.player.canGlideUsing(mc.player.getItemBySlot(equipmentSlot), equipmentSlot);
    }

    public static boolean hasGlidingItem() {
        return findElytra() != -1;
        // InventoryUtils.findPlayerItem((vv) -> mc.player.canGlideWith(vv, EquipmentSlot.CHEST), false, false)
        // != null;
    }

    public static boolean hasFireworks() {
        return InventoryUtils.findPlayerBackpackItem(ElytraExtra.INSTANCE::canBeUsedAsFireworks, false, true) != null;
    }

    int manuallySwitchTick = 0;

    public void onLimitStartFallFlyingSpeed(Event<Boolean> eventBoolean) {
        if (takeOffForceCooldown.get().isPresent()
                && takeOffForceCooldown.get().getValue() + PlayerStateManager.INSTANCE.lastStartGlidingTick
                        > Tasks.getTick()) {
            eventBoolean.cancel();
        }
    }

    public void onStartFallFlying(Event<Boolean> booleanEvent) {
        // not fallFlying, and not suitable for gliding
        // check armor fly
        // reset fly transaction
        // this is a check during the flying
        if ((Boolean) booleanEvent.getArgs(0) || booleanEvent.isCancelled()) {
            return;
        }

        // lowest priority first: the blink pre handler, armor glide, auto switch, then the blink post handler
        for (ElytraHandler handler : handlers) {
            handler.onTakeOff(booleanEvent);
        }
    }

    public void onMonitorFallFlying(Event<Boolean> booleanEvent) {
        if (booleanEvent.isCancelled()) return;
        if (booleanEvent.context) {
            manuallySwitchTick = Tasks.getTick();
            if (!(Boolean) booleanEvent.getArgs(0)) {
                fallFlyingSyncStartTick = Tasks.getTick();
            }
        }
    }

    private int fallFlyingSyncStartTick = -1;

    public void onFallFlyingSyncTimeout() {
        if (checkNull()) return;
        if (fallFlyingSyncStartTick == -1) {
            return;
        }
        if (checkNull() || !mc.player.isFallFlying()) {
            fallFlyingSyncStartTick = -1;
            return;
        }
        if (timeoutReflight.get().isPresent()) {
            if (Tasks.getTick() - fallFlyingSyncStartTick
                    > timeoutReflight.get().getValue()) {
                PlayerInputManager.INSTANCE.addSneakModifier(Integer.MAX_VALUE, !mc.player.isShiftKeyDown(), 2);
                fallFlyingSyncStartTick = Tasks.getTick();
            }
        }
    }

    public void endArmorFlyTransaction(boolean continueFly) {
        armorGlideHandler.endArmorFlyTransaction(continueFly);
    }

    public void onEndArmorFlyTransaction(boolean willContinueGliding) {
        armorGlideHandler.onEndArmorFlyTransaction(willContinueGliding);
    }

    public void startArmorFlyTransaction(int value) {
        armorGlideHandler.startArmorFlyTransaction(value);
    }

    public void onToggleArmorFly(boolean armorFly) {
        // in-game toggle only: the config listener also runs once on build, before the handlers and the player exist
        if (armorGlideHandler != null && mc.player != null) {
            armorGlideHandler.onToggleArmorFly(armorFly);
        }
    }

    public int postTickSwapWithChestSlot = -1;
    public boolean autoSwitchTransaction = false;
    boolean currentTickStartGlideTransaction = false;

    public void setAutoSwitchTransaction(boolean autoSwitchTransaction) {
        this.autoSwitchTransaction = autoSwitchTransaction;
    }

    /** Whether a {@code START_FALL_FLYING} packet was sent this tick. */
    public boolean isCurrentTickStartGlideTransaction() {
        return currentTickStartGlideTransaction;
    }

    /** Takes off again on the next movement tick, see {@link #autoTakeoff()}. */
    public void requestAutoTakeoff() {
        autoTakeOffFlag = true;
    }

    public boolean isThisTickGlideMovementServerSideGlide() {
        return pendingStartFallFlyingTransaction || currentTickStartGlideTransaction;
    }

    StateExecutor rocketFlush = new StateExecutor();

    /** Flushes the delayed rockets in this tick's post modify stage. */
    public void requestRocketFlush() {
        rocketFlush.state(true);
    }

    boolean setback = false;

    public void onSetBack() {
        setback = true;
    }

    private void sendFirework(InteractionHand hand, float lastYaw, float lastPitch) {
        var packet = new ServerboundUseItemPacket(hand, NetworkUtils.generateNextSequence(), lastYaw, lastPitch);
        PlayerInteractionAccess.of(mc.gameMode).simulateInteractItem(hand);
        mc.getConnection().send(packet);
    }

    public void flushRockets() {
        flushing = true;
        int selected = InventoryUtils.getSelectedSlot();
        try {
            float lastYaw = PlayerStateManager.INSTANCE.lastYaw;
            float lastPitch = PlayerStateManager.INSTANCE.lastPitch;
            while (!delayQueue.isEmpty()) {
                var packetEntry = delayQueue.poll();
                if (!packetEntry.isEmpty()) {
                    sendUsePacket(
                            lastYaw, lastPitch, (stack) -> ItemStack.isSameItemSameComponents(stack, packetEntry));
                } else {
                    sendUsePacket(lastYaw, lastPitch, this::canBeUsedAsFireworks);
                }
            }
        } finally {
            flushing = false;
            PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(selected);
        }
    }

    public void clearRockets() {
        delayQueue.clear();
    }

    public void onPreInputEvents() {
        if (checkNull()) {
            return;
        }
        if (!hasPendingFallFlyingReset()) {
            if (anyAliveRocket()) {
                clearRockets();
            } else {
                flushRockets();
            }
        }
    }
    // ArmorFly works
    // tested in 3c3u.uno, 20260311
    // tested in mc.loyisa.cn 1.21.1 20260311

    int nextFlyFireworksTicks = 0;

    public void onElytraFlightStart(Event<Boolean> takeOff) {
        if (takeOff.isCancelled()) return;
        if (takeOff.context
                && (FireworkExtra.INSTANCE.flyRocketOnFirstOff.get()
                        ||
                        // faster takeoff
                        (MovTasks.getElytraFlight().shouldFlyRocketOnFirstOff())
                        || (autoTakeOffFireworksFromGround.get() && lastOnGroundOrInWaterAutoTakeOff))) {
            nextFlyFireworksTicks = Tasks.getTick();
        }
    }

    private void onStartFallFlyingPacket(Event<ServerboundPlayerCommandPacket> event) {
        if (event.context.getAction() == ServerboundPlayerCommandPacket.Action.START_FALL_FLYING) {
            currentTickStartGlideTransaction = true;
        }
    }

    public void onElytraFlightRocket(Event<ServerboundPlayerCommandPacket> event) {
        if (checkNull()) return;
        if (nextFlyFireworksTicks == Tasks.getTick()
                && mc.player.isFallFlying()
                && event.context.getAction() == ServerboundPlayerCommandPacket.Action.START_FALL_FLYING
                && checkFireworkUseCondition(false)) {
            rocketFlush.state(true);
            submitDelay(ItemStack.EMPTY);
            // fix sprint issues
            PlayerInputUtils.of(mc.player).sprint(false).applyInput(mc.player);
        }
    }

    public boolean shouldApplyOnGroundFly() {
        return armorGlideHandler.shouldApplyOnGroundFly();
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        tickElytraSimulation();
        //        // queue packets, so that fallflying and movement can be sent together
        //        if (compressPackets.get() && isThisTickGlideMovementServerSideGlide()) {
        //            RotationManager.INSTANCE.startQueuePacket();
        //        }
        // resetFallFly
        if (autoTakeOffFlag) {
            if (player.isFallFlying()) {
                if (PlayerStateManager.INSTANCE.glidingTicks > autoTakeOffRetryGt.get()
                        && !mc.player.isInWater()) {
                    lastOnGroundOrInWaterAutoTakeOff = false;
                    autoTakeOffFlag = false;
                } else {
                    if (autoTakeOffFlag) {
                        lastOnGroundOrInWaterAutoTakeOff = true;
                    } else {
                        lastOnGroundOrInWaterAutoTakeOff = false;
                    }
                }
            } else {
                boolean hasGliding = hasGlidingItem();
                if (hasGliding && mc.player.onGround()) {
                    lastOnGroundOrInWaterAutoTakeOff = true;
                    PlayerInputManager.INSTANCE.addJumpModifier(0, true, 0);
                } else {
                    if (hasGliding && checkStartFallFlying()) {
                        // do not update lastOnGround..., so they will use the last tick status
                        // optimize water fly
                    } else if (!mc.player.isInWater()) {
                        autoTakeOffFlag = false;
                        lastOnGroundOrInWaterAutoTakeOff = false;
                    } else {
                        lastOnGroundOrInWaterAutoTakeOff = true;
                    }
                }
            }
        } else {
            lastOnGroundOrInWaterAutoTakeOff = false;
        }

        if (!elytraBlinkEnable.get()) {
            duringElytraGlideBlinkTransaction = false;
            this.elytraGlideWaitUntilStateResync = false;
            flushLazy();
        }
        if (pendingStartFallFlyingTransaction) {
            pendingStartFallFlyingTransaction = false;
            // lowest priority first; every handler is called, a handler cancels the event when it handled the reset
            // and checks isCancelled() itself before handling it. The blink pre and post handlers wrap the others.
            Event<Void> delayReset = new Event<>(null, true, false);
            for (ElytraHandler handler : handlers) {
                handler.onHandleDelayReset(delayReset);
            }
            if (!delayReset.isCancelled()) {
                // no handler kept the glide through the reset: end it
                clearRockets();
                EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
            }
        }
        if (mc.player.isFallFlying() && duringElytraGlideBlinkTransaction) {
            if (blinkDelayInBound.get()) {
                PlayerInputManager.INSTANCE.addSneakModifier(Integer.MAX_VALUE, Tasks.getTick() % 4 < 2, 1);
            }
            if (blinkFreezeWhenWait.get() && elytraBlinkEnable.get() && this.elytraGlideWaitUntilStateResync) {
                FloatingUtils.INSTANCE.setGrimFloatingTick(true);
            }
        } else {
            flushLazy();
        }
        // lowest priority first
        for (ElytraHandler handler : handlers) {
            handler.onPreMove(movementManagerEvent);
        }
        if (shouldApplyOnGroundFly()) {
            // on Ground Fly
            if (PlayerStateManager.INSTANCE.lastHasGroundSupport && mc.player.getXRot() > 0) {
                mc.player.setXRot(0);
                movementManagerEvent.context.pushImportantRotation(true, false);
                movementManagerEvent.context.markForResetRot();
            }
        }
        if (autoMaintain.get().isPresent() && isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
            ItemStack elytra = mc.player.getItemBySlot(EquipmentSlot.CHEST);
            if (!elytra.has(DataComponents.UNBREAKABLE)
                    && elytra.getMaxDamage() > 0
                    && elytra.getMaxDamage()
                            < elytra.getDamageValue() + autoMaintain.get().getValue()) {
                int slot = findElytraWithDurability(autoMaintain.get().getValue());
                if (slot != -1) {
                    switchSlotToArmor(slot);
                }
            }
        }

        rocket_boost:
        if (player.isFallFlying() && canFireworkControlMotion() && hasFireworkMotionOverride()) {
            Event<ElytraMotion> motionEvent;
            if (overrideElytraMotion != null) {
                motionEvent = new Event<>(overrideElytraMotion, true, false);
            } else {
                motionEvent = new Event<>(
                        new ElytraMotion(Al.VANILLA, mc.player.getXRot(), mc.player.getYRot(), 1.7, 1.7), true, false);
                motionEvent.cancel();
            }
            fireworkMotion.handleValue(motionEvent);
            if (motionEvent.isCancelled()) {
                break rocket_boost;
            }
            ElytraMotion motion = motionEvent.context;
            var requestedMotion = motion.movement();
            var requestedAlgorithm = motion.algorithm();
            pushAxisLimitRequest(
                    new me.matl114.hacks.utils.move.Rotation(
                            motion.pitch() == mc.player.getXRot() ? null : motion.pitch(),
                            motion.yaw() == mc.player.getYRot() ? null : motion.yaw()),
                    requestedAlgorithm,
                    requestedMotion,
                    !mc.player.isNoGravity(),
                    0);
        }
        overrideElytraMotion = null;
        // slow falling with no crash
        if (false && player.isFallFlying()) {
            if (!movementManagerEvent.context().hasImportantRotation()) {
                movementManagerEvent.context.markForResetRot();
                player.setXRot(0.0F);
                if (Tasks.getTick() % 2 == 0) {
                    PlayerStateManager.setPlayerYawSafe(player, player.getYRot() + 180);
                }
                movementManagerEvent.context.pushImportantRotation(true, true);
            }
        }
    }

    EntityDimensions pose = null;
    public Pose serverSidePose = Pose.STANDING;
    boolean tempStopFlying = false;
    boolean postRotateWillHitWall = false;

    @Nullable
    private NoKineticMode getActiveNoKineticMode() {
        return noKineticMode.get().isPresent() ? noKineticMode.get().getValue().get() : null;
    }

    private boolean willHitWallOnNextGlidingTick(LocalPlayer player) {
        Vec3 rotation = player.getLookAngle();
        Vec3 velocity = player.getDeltaMovement();
        Vec3 position = player.position();
        for (var i = 0; i < 8; ++i) {
            if (anyAliveRocket()) {
                velocity = velocity.add(
                        rotation.x * 0.1 + (rotation.x * 1.5 - velocity.x) * 0.5,
                        rotation.y * 0.1 + (rotation.y * 1.5 - velocity.y) * 0.5,
                        rotation.z * 0.1 + (rotation.z * 1.5 - velocity.z) * 0.5);
            }
            Vec3 nextVelocity =
                    EntityUtils.calculateGlidingVelocity(player, velocity, rotation, !player.isNoGravity());
            Vec3 simulatedMovement = MovTasks.simulateMovement(player, position, nextVelocity, false);
            if (!Mth.equal(simulatedMovement.x, nextVelocity.x)) {
                return Math.abs(nextVelocity.x) > 0.1;
            }
            if (!Mth.equal(simulatedMovement.z, nextVelocity.z)) {
                return Math.abs(nextVelocity.z) > 0.1;
            }
            position = position.add(simulatedMovement);
            velocity = nextVelocity;
        }
        return false;
    }

    private boolean canChangeIntoPose(LocalPlayer player, Pose pose) {
        return mc.level.noCollision(
                player, player.getDimensions(pose).makeBoundingBox(player.position()).deflate(1.0E-7));
    }

    @Override
    public void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;

        if (hasPendingFallFlyingReset()) {
            if (canChangeIntoPose(player, Pose.SWIMMING)) {
                Pose expectedPose;
                if (player.isSleeping()) {
                    expectedPose = Pose.SLEEPING;
                } else if (player.isSwimming()) {
                    expectedPose = Pose.SWIMMING;
                } else if (player.isAutoSpinAttack()) {
                    expectedPose = Pose.SPIN_ATTACK;
                } else {
                    expectedPose = player.isShiftKeyDown() && !player.getAbilities().flying
                            ? Pose.CROUCHING
                            : Pose.STANDING;
                }

                if (!player.isSpectator() && !player.isPassenger() && !canChangeIntoPose(player, expectedPose)) {
                    serverSidePose = canChangeIntoPose(player, Pose.CROUCHING)
                            ? Pose.CROUCHING
                            : Pose.SWIMMING;
                } else {
                    serverSidePose = expectedPose;
                }
            }
        } else {
            serverSidePose = player.getPose();
        }
        if (isCurrentArmorGliding()) {
            // fix boundingbox error
            if (poseFix.get()) {
                player.setPose(serverSidePose);
            } else {
                pose = player.dimensions;
                player.dimensions = player.getDimensions(serverSidePose);
                player.setBoundingBox(player.dimensions.makeBoundingBox(player.position()));
            }
        } else if (hasPendingFallFlyingReset()) {
            pose = player.dimensions;
            player.dimensions = player.getDimensions(serverSidePose);
            player.setBoundingBox(player.dimensions.makeBoundingBox(player.position()));
        }

        if (movementManagerEvent.isCancelled()) {
            return;
        }

        NoKineticMode mode = getActiveNoKineticMode();
        if (mc.player.isFallFlying() && mode == NoKineticMode.ROTATE_FIX && !hasPendingFallFlyingReset()) {
            boolean canControl = anyAliveRocket();
            Vec3 movement = player.getDeltaMovement().scale(4);
            Vec3 simulatedMovement = MovTasks.simulateMovement(player, player.position(), movement, false);
            boolean triggerKinetic = movement.horizontalDistance() > 0.15
                    && (!Mth.equal(simulatedMovement.x, movement.x)
                            || !Mth.equal(simulatedMovement.z, movement.z));
            if (triggerKinetic) {
                movementManagerEvent.context.markForResetRot();
                if (canControl) {
                    EntityUtils.setEntityPitchSafe(player, 0.0F);
                }
                PlayerStateManager.setPlayerYawSafe(player, player.getYRot() + 180);
            }
        }
        if (isCurrentArmorGliding()
                && armorMode.get().isIn(ArmorFlyMode.TICK_3C3U)
                && (PlayerStateManager.INSTANCE.lastStartGlidingTick + armorGlideStopFlyingDelayTicks.get()
                                <= Tasks.getTick()
                        || armorGlideHandler.pendingDelay3C3UCancel)) {
            tempStopFlying = true;
            EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
            // restore firework boosts
            setOverridingFireworkVelocity(null);
            movementManagerEvent.context.playerStatus.restoreVelocity();
        }
        // movementManagerEvent.cancel();
    }

    @Override
    public void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        // the override belongs to this tick's travel only: drop it if travel did not consume it (cancelled travel,
        // e.g. a frozen tick), so it can never be replayed with a later tick's rotation
        nextRequestVelocity = null;
        if (pose != null) {
            player.dimensions = pose;
        }
        pose = null;
    }

    //    FireworkRocketEntity lastRecordedWorldFireworkRocket;
    final Set<FireworkRocketEntity> recordedWorldFireworkRockets = ConcurrentHashMap.newKeySet();
    int lastOneFireworkRemovalTime = 0;
    int lastFireworkSpawnTime = 0;
    // boolean lastFireworkIsDeadSignal = false;

    public void onFireworkOwner(Event<MetadataUpdate> firework) {
        if (firework.context().metadata().id() == VDataFlag.ID_FIREWORK_SHOOTER_ID
                && firework.context().entity() instanceof FireworkRocketEntity fireworkEntity
                && mc.player != null
                && mc.player.isFallFlying()
                && firework.context().metadata().value() instanceof OptionalInt opint
                && opint.isPresent()
                && opint.getAsInt() == mc.player.getId()) {
            recordedWorldFireworkRockets.add(fireworkEntity);
            lastFireworkSpawnTime = Tasks.getTick();
        }
    }

    public void onFireworkRemove(Event<Entity> entityRemoveEvent) {
        if (entityRemoveEvent.context() instanceof FireworkRocketEntity fire) {
            onRemoveFirework(fire);
        }
    }

    public void onWorldSwitch() {
        autoTakeOffFlag = false;
        pendingStartFallFlyingTransaction = false;
        // armor glide, unbreakable elytra and queued resets start over
        rebuildHandlers();
        manuallySwitchTick = 0;
        fallFlyingSyncStartTick = -1;
        postTickSwapWithChestSlot = -1;
        autoSwitchTransaction = false;
        currentTickStartGlideTransaction = false;
        rocketFlush.state(false);
        setback = false;
        nextFlyFireworksTicks = 0;
        pose = null;
        serverSidePose = Pose.STANDING;
        tempStopFlying = false;

        recordedWorldFireworkRockets.clear();
        lastOneFireworkRemovalTime = 0;
        lastFireworkSpawnTime = 0;
        lastLaunchFindNoFireworks = -1;
        delayQueue.clear();
        flushing = false;
        FireworkExtra.INSTANCE.timerVanilla.lastTimeFire = 0;
        FireworkExtra.INSTANCE.timerVanilla.lastTimeWasAuto = false;
        overrideElytraMotion = null;
        nextRequestVelocity = null;

        currentDelayingArmorGlide = false;
        lastTransactionRecv = Integer.MIN_VALUE;
        currentDelayingLastTransaction = null;
        acceptFireworkRemovalDuringDelay = false;
        delayQueuedStopGlidingCount = 0;
        currentDelayingLock = null;
        lastStartDelayOrReleaseMs = 0L;
        elytraGlideBlinkQueueStartTick = -1;
        elytraGlideWaitUntilStateResync = false;
        duringElytraGlideBlinkTransaction = false;
        nextLandingSneak = 0;
        lastOnGroundOrInWaterAutoTakeOff = false;
        nextTickIsOnGroundTick = 0;
        noGroundPeriod = new TimerExecutor();
        lastLagBackTick = 0;
    }

    private void onRemoveFirework(FireworkRocketEntity rocket) {
        if (recordedWorldFireworkRockets.remove(rocket)) {
            if (!anyAliveRocket()) {
                lastOneFireworkRemovalTime = Tasks.getTick();
            }
        }
    }

    public boolean canFireworkControlMotion() {
        return canFireworkControlMotion(1);
    }

    /**
     * Number of attached firework rockets that new Grim can already boost with this tick. Grim builds this tick's boost
     * candidates when the previous movement finishes, from the rockets it knew then. Living ticks count from the
     * LAST_TICK_POST stage, so a rocket that arrived after the last tick ({@code getLivingTicks() <= 1}) only boosts
     * from the next tick.
     */
    public int getAttachedFireworkCount() {
        return getAttachedFireworkCount(1);
    }

    /** Fireworks attached to the player that lived more than {@code minLivingTicks} ticks. */
    public int getAttachedFireworkCount(int minLivingTicks) {
        int count = 0;
        for (FireworkRocketEntity rocket : recordedWorldFireworkRockets) {
            if (EntityAccess.of(rocket).getLivingTicks() > minLivingTicks) {
                count++;
            }
        }
        return count;
    }

    public boolean canFireworkControlMotion(int extraTicks) {
        extraTicks = Math.max(1, extraTicks);
        if (anyAliveRocket()) {
            return true;

        } else if (getTickSinceLastFirework() <= extraTicks) {
            return true;
        }
        return false;
    }

    public int getTickSinceLastFirework() {
        return anyAliveRocket() ? 0 : (Tasks.getTick() - lastOneFireworkRemovalTime);
    }

    public int getTicksSinceLastFireworkSpawn() {
        return anyAliveRocket() ? (Tasks.getTick() - lastFireworkSpawnTime) : -1;
    }

    private boolean anyAliveRocket() {
        return (recordedWorldFireworkRockets.stream().anyMatch(EntityUtils::isEntityValid));
    }

    int lastLaunchFindNoFireworks = -1;

    public void onNoFireworks() {
        // 10 s one mention
        if (lastLaunchFindNoFireworks < Tasks.getTick() - 10 * 20) {
            lastLaunchFindNoFireworks = Tasks.getTick();
            if (FireworkExtra.INSTANCE.noEnoughFireworksNotify.get()) {
                logI18NSub("Firework", "message.module.elytra-extra.firework-not-found");
            }
        }
    }

    public void onHasFirework() {
        lastLaunchFindNoFireworks = -1;
    }

    public boolean isCurrentWaitingFireworkLaunch() {
        return SequencedActionManager.INSTANCE.isWaitingItemResponse(this::canBeUsedAsFireworks)
                || !FireworkExtra.INSTANCE.timerVanilla.canFire()
                || (!delayQueue.isEmpty());
    }

    public boolean checkFireworkUseCondition(boolean vanillaCd) {
        var rocket = findRocket();
        if (rocket != null) {
            onHasFirework();
            int level = getRocketLevel(rocket);
            FireworkExtra.FireworkTimer timer = FireworkExtra.INSTANCE.timerVanilla;
            boolean onFireworkDelay = currentDelayingLock != null;
            boolean onEndFireworkDelay = lastStartDelayOrReleaseMs > 0
                    && (lastStartDelayOrReleaseMs + FireworkExtra.INSTANCE.fireworksDelayMS.get() - 50L)
                            < System.currentTimeMillis();
            boolean delayingRemovalPacketScheduleLaunchAhead = (onFireworkDelay && onEndFireworkDelay)
                    || (currentDelayingArmorGlide && acceptFireworkRemovalDuringDelay);
            if (!isCurrentWaitingFireworkLaunch()) {
                if (!anyAliveRocket() && getTickSinceLastFirework() >= 1) {
                    // time limit, do not double
                    return true;
                    // use = true;
                }
                if (delayingRemovalPacketScheduleLaunchAhead) {
                    return true;
                }
                // timer use
                if (vanillaCd && timer.tryFire(level)) {
                    return true;
                }
                return false;
            }
        } else {
            onNoFireworks();
        }
        return false;
    }

    public void launchFirework(float pitch, float yaw) {
        if (checkFireworkUseCondition(true)) {
            FireworkExtra.INSTANCE.timerVanilla.fire();
            Tasks.scheduleDelayedPre(
                    () -> {
                        if (checkNull()) return;
                        sendCustomUseFireworkPacket(pitch, yaw);
                    },
                    0);
        }
    }

    boolean currentDelayingArmorGlide;
    Integer lastTransactionRecv = Integer.MIN_VALUE;
    volatile Integer currentDelayingLastTransaction = null;
    boolean acceptFireworkRemovalDuringDelay = false;

    public void onFallFlyingResetDelay(Event<PacketStorage.Recv> event) {
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(event.context.packetType())) {
            return;
        }
        if (event.context instanceof PacketStorageRecvImpl impl
                && impl.packet() instanceof ClientboundPingPacket pingPacket) {
            lastTransactionRecv = pingPacket.getId();
        }
        boolean elytraBlink = blinkDelayInBound.get() && elytraBlinkEnable.get() && duringElytraGlideBlinkTransaction;
        boolean notWorking =
                checkNull() || !((shouldDelayOnFallFlyingReset() && fallFlyingResetDelayEnable.get()) || elytraBlink);
        if (currentDelayingArmorGlide) {
            event.cancel();

            if (event.context instanceof PacketStorageRecvImpl impl
                    && event.<Boolean>getArgs(1)
                    && containsFireworkRemoval(impl.packet())) {
                acceptFireworkRemovalDuringDelay = true;
            }
            boolean continue1 = shouldDelayOnFallFlyingReset()
                    && fallFlyingResetDelayEnable.get()
                    && Tasks.getTick() - PlayerStateManager.INSTANCE.lastStartGlidingTick
                            < fallFlyingResetMaxDelayTicks.get();
            boolean continue2 = elytraBlink && (!elytraGlideWaitUntilStateResync || delayQueuedStopGlidingCount <= 0);
            if (notWorking
                    || PacketManager.isDisconnectOrRespawn(event.context.packetType())
                    || (!continue1 && !continue2)
                    || ((event.context instanceof PacketStorageRecvImpl impl
                            && impl.packet() instanceof ClientboundEntityEventPacket status
                            && status.getEntity(mc.level) == mc.player
                            && status.getEventId() == EntityEvent.PROTECTED_FROM_DEATH))) {
                currentDelayingArmorGlide = false;
                currentDelayingLastTransaction = null;
                acceptFireworkRemovalDuringDelay = false;
                PacketManager.scheduleImmediateFlush();
            }
            return;
        }
        if (notWorking) {
            return;
        }

        // give enough time to peek the transaction packet before metadata update comes, and 10ms isn't a big deal
        if (event.context.timestampMS() > System.currentTimeMillis() - 10) {
            event.cancel();
        }
        if (event.context instanceof PacketStorageRecvImpl impl) {
            int playerId = getLocalPlayerId();
            if (playerId == 0) return;
            Iterable<ClientboundSetEntityDataPacket> list;
            if (impl.packet() instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
                list = List.of(update);
            } else if (impl.packet() instanceof ClientboundBundlePacket bundle) {
                List<ClientboundSetEntityDataPacket> list0 = new ArrayList<>();
                for (var re : bundle.subPackets()) {
                    if (re instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
                        list0.add(update);
                    }
                }
                if (list0.isEmpty()) return;
                list = list0;
            } else {
                return;
            }
            Boolean finalGlidingOverrideState = null;
            for (var update : list) {
                for (var re : update.packedItems()) {
                    if (re.id() == VDataFlag.ID_FLAGS) {
                        byte data = (byte) re.value();
                        finalGlidingOverrideState = ((data & (1 << VDataFlag.FALL_FLYING_FLAG_INDEX)) != 0);
                    }
                }
            }
            if (finalGlidingOverrideState == Boolean.FALSE) {
                boolean queue1 = shouldDelayOnFallFlyingReset()
                        && fallFlyingResetDelayEnable.get()
                        && Tasks.getTick() - PlayerStateManager.INSTANCE.lastStartGlidingTick
                                < fallFlyingResetMaxDelayTicks.get();
                boolean queue2 = elytraBlink && (delayQueuedStopGlidingCount <= 0);
                if (queue1 || queue2) {
                    currentDelayingArmorGlide = true;
                    if (lastTransactionRecv != null) {
                        PacketManager.handleQueueIn(new PacketStorageRecvImpl(
                                new ClientboundPingPacket(lastTransactionRecv),
                                event.context.timestampMS(),
                                impl.connection()));
                        currentDelayingLastTransaction = lastTransactionRecv;
                    }
                    event.cancel();
                }
            }
        }
    }

    int delayQueuedStopGlidingCount = 0;

    // 26.2 起 Entity#getId() 在 handleLogin 尚未调用 setId 时会抛 IllegalStateException；
    // Netty 收包线程可能正好落在 mc.player 已赋值但 id 仍为 0 的窗口内。
    private int getLocalPlayerId() {
        var player = mc.player;
        if (player == null) return 0;
        try {
            return player.getId();
        } catch (IllegalStateException ignored) {
            return 0;
        }
    }

    public void onArmorGlidePost(Event<PacketStorage.Recv> eventPost) {
        if (checkNull()) return;
        if (eventPost.context instanceof PacketStorageRecvImpl impl) {
            int playerId = getLocalPlayerId();
            if (playerId == 0) return;
            Iterable<ClientboundSetEntityDataPacket> list;
            if (impl.packet() instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
                list = List.of(update);
            } else if (impl.packet() instanceof ClientboundBundlePacket bundle) {
                List<ClientboundSetEntityDataPacket> list0 = new ArrayList<>();
                for (var re : bundle.subPackets()) {
                    if (re instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
                        list0.add(update);
                    }
                }
                if (list0.isEmpty()) return;
                list = list0;
            } else {
                return;
            }
            Boolean finalGlidingOverrideState = null;
            for (var update : list) {
                for (var re : update.packedItems()) {
                    if (re.id() == VDataFlag.ID_FLAGS) {
                        byte data = (byte) re.value();
                        finalGlidingOverrideState = ((data & (1 << VDataFlag.FALL_FLYING_FLAG_INDEX)) != 0);
                    }
                }
            }
            if (finalGlidingOverrideState == Boolean.FALSE) {
                if (eventPost.<Boolean>getArgs(1)) {
                    delayQueuedStopGlidingCount += 1;
                }
                if (!eventPost.isCancelled()) {
                    delayQueuedStopGlidingCount -= 1;
                    delayQueuedStopGlidingCount = Math.max(0, delayQueuedStopGlidingCount);
                }
            }
        }
    }

    public void onPacketPing(Event<ClientboundPingPacket> event) {
        if (checkNull()) return;
        if (event.isCancelled()) return;
        Integer sendTrans = currentDelayingLastTransaction;
        if (sendTrans != null && event.context.getId() == sendTrans) {
            currentDelayingLastTransaction = null;
            event.cancel();
        }
    }

    public void onPacketPong(Event<ServerboundPongPacket> event) {
        if (checkNull()) return;
        if (event.isCancelled()) return;
        if (lastTransactionRecv != null && lastTransactionRecv == event.context.getId()) {
            lastTransactionRecv = null;
        }
        Integer sendTrans = currentDelayingLastTransaction;
        if (sendTrans != null && sendTrans == event.context.getId()) {
            currentDelayingLastTransaction = null;
            event.cancel();
        }
    }

    Object currentDelayingLock = null;
    Long lastStartDelayOrReleaseMs = 0L;

    private boolean containsFireworkRemoval(Packet<?> packet) {
        FireworkRocketEntity lastEntity = recordedWorldFireworkRockets.stream()
                .filter(EntityUtils::isEntityValid)
                .findFirst()
                .orElse(null);
        if (lastEntity == null) {
            return false;
        }
        int id = lastEntity.getId();
        ClientboundRemoveEntitiesPacket destroyS2C = null;
        if (packet instanceof ClientboundRemoveEntitiesPacket removeEntity) {
            //#if MC >= 260300
            //$$ var intList = removeEntity.entityIds();
            //#else
            var intList = removeEntity.getEntityIds();
            //#endif
            if (intList.contains(id)) {
                destroyS2C = removeEntity;
            } else {
                return false;
            }
        } else if (packet instanceof ClientboundBundlePacket bundlePacket) {
            for (var bundle : bundlePacket.subPackets()) {
                if (bundle instanceof ClientboundRemoveEntitiesPacket removeEntity) {
                    //#if MC >= 260300
                    //$$ var intList = removeEntity.entityIds();
                    //#else
                    var intList = removeEntity.getEntityIds();
                    //#endif
                    if (intList.contains(id)) {
                        destroyS2C = removeEntity;
                        break;
                    } else {
                        continue;
                    }
                }
            }
        } else {
            return false;
        }
        return destroyS2C != null;
    }

    public void onFireworkRemoval(Event<PacketStorage.Recv> eventRemoval) {
        if (eventRemoval.isCancelled()) return;
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(eventRemoval.context.packetType())) {
            return;
        }
        boolean notWork = checkNull() || !FireworkExtra.INSTANCE.fireworksLagDelay.get() || !mc.player.isFallFlying();

        if (currentDelayingLock != null) {
            eventRemoval.cancel();
            if (notWork
                    || PacketManager.isDisconnectOrRespawn(eventRemoval.context.packetType())
                    || eventRemoval.context.packetType() == GamePacketTypes.CLIENTBOUND_PLAYER_POSITION
                    || eventRemoval.context.timestampMS()
                            > lastStartDelayOrReleaseMs + FireworkExtra.INSTANCE.fireworksDelayMS.get()) {
                currentDelayingLock = null;
                PacketManager.scheduleImmediateFlush();
            }
            return;
        }
        if (notWork) {
            return;
        }

        // restart a lock
        if (eventRemoval.context.timestampMS()
                        > lastStartDelayOrReleaseMs + FireworkExtra.INSTANCE.fireworksDelayMS.get() + 50
                && eventRemoval.context instanceof PacketStorageRecvImpl impl
                && recordedWorldFireworkRockets.stream()
                                .filter(EntityUtils::isEntityValid)
                                .count()
                        == 1) {

            if (containsFireworkRemoval(impl.packet())) {
                eventRemoval.cancel();
                currentDelayingLock = new byte[0];
                lastStartDelayOrReleaseMs = System.currentTimeMillis();
            }
        }
    }

    public void onPacketQueueFlush() {
        currentDelayingLock = null;
        lastStartDelayOrReleaseMs = 0L;
    }

    int elytraGlideBlinkQueueStartTick = -1;
    boolean elytraGlideWaitUntilStateResync = false;
    boolean duringElytraGlideBlinkTransaction = false;

    public void setElytraGlideWaitUntilStateResync(boolean elytraGlideWaitUntilStateResync) {
        this.elytraGlideWaitUntilStateResync = elytraGlideWaitUntilStateResync;
    }

    public void setDuringElytraGlideBlinkTransaction(boolean duringElytraGlideBlinkTransaction) {
        this.duringElytraGlideBlinkTransaction = duringElytraGlideBlinkTransaction;
    }

    // set by ElytraGlideBlinkPreHandler on each takeoff / reset, read by ElytraGlideBlinkPostHandler after the others:
    // whether the current takeoff started the blink queue
    public boolean blinkTakeOffQueued = false;
    // whether the current reset runs inside a blink transaction, so the queue was restarted for it
    public boolean blinkResetQueued = false;

    public void flushImmediately() {
        if (checkNull()) return;
        PacketManager.schedule(() -> {
            if (elytraGlideBlinkQueueStartTick > 0) {
                // check for fallflying
                PacketManager.flushOutBound(() -> {
                    elytraGlideBlinkQueueStartTick = -1;
                });
            }
        });
    }

    private void flushLazy() {
        if (elytraGlideBlinkQueueStartTick > 0) {
            flushImmediately();
        }
    }

    public void shutdownTemp() {
        PacketManager.schedule(() -> {
            elytraGlideBlinkQueueStartTick = -1;
        });
    }

    public void startOutboundQueue() {
        if (checkNull()) return;
        int tick = Tasks.getTick();
        PacketManager.schedule(() -> {
            elytraGlideBlinkQueueStartTick = tick;
        });
    }

    public void onPacketOutQueue(Event<PacketStorage.Send> eventIn) {
        if (elytraGlideBlinkQueueStartTick > 0) {
            PacketType<?> packetType = eventIn.context.packetType();
            if (PacketManager.isAsyncOrNotTransactionC2SPacket(packetType)) {
                return;
            }
            eventIn.cancel();
        }
    }

    public void onPacketOutShutdown() {
        elytraGlideBlinkQueueStartTick = -1;
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        if (player.isFallFlying()
                && getActiveNoKineticMode() == NoKineticMode.POST_ROTATE
                && (!hasPendingFallFlyingReset() || isThisTickGlideMovementServerSideGlide())
                && willHitWallOnNextGlidingTick(player)) {
            if (!player.isUsingItem() && !SpearEnhance.isHoldingSpear(player)) {
                if (anyAliveRocket()) {
                    LegacySnapRotManager.INSTANCE.requestPostRotateYaw(PlayerStateManager.INSTANCE.lastYaw + 180);
                } else {
                    LegacySnapRotManager.INSTANCE.requestPostRotate(0.0F, PlayerStateManager.INSTANCE.lastYaw + 180);
                }
            }
        }

        // avoid packet Order conflict
        rocketFlush.state(false, () -> {
            if (ViaFabricPlusHooks.isSupportEndTick() && PacketOrderManager.INSTANCE.sprinting) {
                PostManager.INSTANCE.addNextTransactionAction((v) -> {
                    flushRockets();
                });
            } else {
                flushRockets();
            }
        });

        if (this.postTickSwapWithChestSlot != -1) {
            final int idx = this.postTickSwapWithChestSlot;
            switchSlotToArmor(idx);
            this.postTickSwapWithChestSlot = -1;
        }
        // using elytra glide
        if (this.manuallySwitchTick == Tasks.getTick()
                && armorFly.get()
                && !handControl.get()
                && armorGlideHandler.armorGlideTransactionSlot == -1) {
            startArmorFlyTransaction(-1);
        }
        if (isCurrentArmorGliding() && poseFix.get()) {
            mc.player.setPose(Pose.STANDING);
        }

        //        if(canContinueArmorGliding()){
        //            flushRockets();
        //        }
        if (elytraBlinkEnable.get() && mc.player.isFallFlying()) {
            if (canContinueArmorGliding()) {
                if (duringElytraGlideBlinkTransaction && this.elytraGlideBlinkQueueStartTick > 0) {
                    if (!elytraGlideWaitUntilStateResync
                            && Tasks.getTick() > this.elytraGlideBlinkQueueStartTick + this.maxBlinkTicks.get()) {
                        flushImmediately();
                        boolean hasOtherArmorSwitchModule = hasResetFallFlyingQueue()
                                || unbreakableElytraHandler.hasPendingUnbreakableStartFallFlying()
                                || armorGlideHandler.hasPendingArmorStartFallFlying();
                        if (hasOtherArmorSwitchModule
                                && !isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
                            elytraGlideWaitUntilStateResync = true;
                            return;
                        }
                        // current may face server resync, item may be resync to not elytra(the state before the
                        // startQueue)
                        int slot = findEmptySlotForElytra();
                        if (slot == -1) {
                            duringElytraGlideBlinkTransaction = false;
                            elytraGlideWaitUntilStateResync = false;
                            return;
                        }
                        switchSlotToArmor(slot);
                        elytraGlideWaitUntilStateResync = true;
                    }
                }
            } else {
                flushImmediately();
            }
        } else {
            flushLazy();
        }
    }

    @Override
    public boolean postTick(Event<LegalMovementManager> movementManagerEvent, boolean enabledThisTick) {
        if (tempStopFlying) {
            tempStopFlying = false;
            EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, true);
        }

        currentTickStartGlideTransaction = false;
        return true;
    }

    // written by ArmorGlideHandler when an armor glide ends
    public int nextLandingSneak;
    boolean lastOnGroundOrInWaterAutoTakeOff;

    @Override
    public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        if (isCurrentArmorGliding() && isThisTickGlideMovementServerSideGlide()) {
            // fix grimac multiaction c, fix grimac elytra c,
            // ??
            if (DisablerManager.INSTANCE.isInventorySprintFix()) {
                PlayerInputUtils.of(player).sprint(false).applyInput(player);
            }
            PlayerInputUtils.of(player).sneak(false).applyInput(player);
        }

        if (!player.isFallFlying() && nextLandingSneak > 0) {
            nextLandingSneak -= 1;
            if (nextLandingSneak <= 1) {
                if (!player.isShiftKeyDown()) {
                    PlayerInputUtils.of(player).sneak(true).applyInput(player);
                }
            }
        }
    }

    @Override
    public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {}

    int nextTickIsOnGroundTick = 0;
    boolean nextTickIsOnGroundWaitResyncTick = false;
    TimerExecutor noGroundPeriod = new TimerExecutor();
    int lastLagBackTick = 0;

    public void onAcceptTeleportation() {
        lastLagBackTick = Tasks.getTick();
        nextTickIsOnGroundTick = 0;
    }

    @Override
    public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        if (player.isFallFlying() && getActiveNoKineticMode() == NoKineticMode.SILENT && !hasPendingFallFlyingReset()) {
            boolean triggerKinetic = willHitWallOnNextGlidingTick(player);
            if (triggerKinetic) {
                movementManagerEvent.context.markForResetRot();
                if (anyAliveRocket()) {
                    EntityUtils.setEntityPitchSafe(player, 0.0F);
                }
                PlayerStateManager.setPlayerYawSafe(player, player.getYRot() + 180);
            }
        }
        if (player.isFallFlying()) {
            player.horizontalCollision = false;
            if (DisablerManager.INSTANCE.isInventoryWalkFix() && currentTickStartGlideTransaction) {
                var input = PlayerInputUtils.of(player);
                input.forward(false).backward(false).left(false).right(false).jump(true);
                input.applyInput(player);
            }
        }
        if (player.isFallFlying()) {
            if (isThisTickGlideMovementServerSideGlide() && antiKick.get()) {
                // must send packet to reset flight, which is a common case when player is not freezing or player is
                // freezing using FUtils
                ClientPlayerEntityAccess.of(player).setForceSendPacketUpdate(true);
                FloatingUtils.INSTANCE.setSendPacketIgnoreRotation(true);
                FloatingUtils.INSTANCE.setForceSilent(false);
            } else if (isCurrentArmorGliding()) {
                ClientPlayerEntityAccess.of(player).setResyncMovementPacketTicks(0);
            }
        }

        NoFall noFallModule = MovTasks.getNoFall();
        // the firework landing trick (lift 0.01 instead of landing while a rocket is alive) belongs to the firework
        // box;
        // without it the landing takes the plain no-fall path below
        boolean fireworkNoFall = FireworkExtra.INSTANCE.fireworkBoxEnabled.get() && anyAliveRocket();
        // handle nofall
        noFall:
        if (player.isFallFlying()
                && noFallLanding.get()
                && nextTickIsOnGroundTick == 0
                && !nextTickIsOnGroundWaitResyncTick
                && noFallModule.entityStage == 1
                && (player.getY() <= noFallModule.lastOnGroundHeight - noFallModule.safeDistance)) {
            if (MovTasks.getElytraJump().enable.get()) {
                break noFall;
            }
            if (noGroundPeriod.canRun(5)) {
                boolean shouldHandle = player.onGround() && !movementManagerEvent.context.playerStatus.onGround;
                if (shouldHandle) {
                    // use direct judgement, do not use rocketBuffer
                    if (fireworkNoFall) {
                        mc.player.setPos(mc.player
                                .position()
                                .with(Direction.Axis.Y, movementManagerEvent.context.playerStatus.pos.y + 0.01));
                        noFallModule.lastOnGroundHeight = mc.player.getY();
                        player.setOnGround(false);
                        noGroundPeriod.mark();
                    } else {
                        if (hasPendingFallFlyingReset()) {
                            nextTickIsOnGroundWaitResyncTick = true;
                        } else {
                            nextTickIsOnGroundTick = 3;
                        }
                    }
                }
            }
        }
        if (fireworkNoFall && (nextTickIsOnGroundTick != 0 || nextTickIsOnGroundWaitResyncTick)) {
            nextTickIsOnGroundTick = 0;
            nextTickIsOnGroundWaitResyncTick = false;
            mc.player.setPos(mc.player
                    .position()
                    .with(Direction.Axis.Y, movementManagerEvent.context.playerStatus.pos.y + 0.01));
            noFallModule.lastOnGroundHeight = mc.player.getY();
            player.setOnGround(false);
            noGroundPeriod.mark();
        }
        nextTickIsOnGroundTick = Math.max(0, nextTickIsOnGroundTick - 1);

        if (nextTickIsOnGroundTick > 0) {
            noGroundPeriod.mark();
            var playerStatus = movementManagerEvent.context.playerStatus;
            float bestPitch = -90.0F;
            double maxVerticalVelocity = Double.NEGATIVE_INFINITY;
            for (int pitch = -90; pitch <= 0; pitch++) {
                Vec3 velocity = EntityUtils.calculateGlidingVelocity(
                        player,
                        playerStatus.vec,
                        EntityUtils.pitchYawToRotation(pitch, player.getYRot()),
                        !player.isNoGravity());
                if (velocity.y > maxVerticalVelocity) {
                    maxVerticalVelocity = velocity.y;
                    bestPitch = pitch;
                }
            }
            player.setXRot(bestPitch);
            player.setOnGround(false);
            movementManagerEvent.context.resetPos();
            movementManagerEvent.context.markForResetRot();
            FloatingUtils.INSTANCE.setGrimFloatingTick(true);
        }
        if (nextTickIsOnGroundWaitResyncTick) {
            noGroundPeriod.mark();
            if (player.onGround()) {
                player.setOnGround(false);
                movementManagerEvent.context.resetPos();
            }
            if (!tryRescheduleElytraMove(movementManagerEvent)) {
                FloatingUtils.INSTANCE.setGrimFloatingTick(true);
            }
            if (player.getY() > movementManagerEvent.context.playerStatus.pos.y + 1E-7) {
                nextTickIsOnGroundWaitResyncTick = false;
            } else if (!hasPendingFallFlyingReset()) {
                nextTickIsOnGroundWaitResyncTick = false;
            } else if (isThisTickGlideMovementServerSideGlide()) {
                nextTickIsOnGroundWaitResyncTick = false;
            }
        }
    }

    private boolean tryRescheduleElytraMove(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = mc.player;
        var playerStatus = movementManagerEvent.context.playerStatus;
        Vec3 previousPos = player.position();
        boolean previousOnGround = player.onGround();
        float yaw = player.getYRot();
        float pitch = Math.max(-90.0F, player.getXRot());

        // Recreate the starting collision state before checking each candidate movement.
        player.setPos(playerStatus.pos);
        player.setOnGround(playerStatus.onGround);

        while (true) {
            Vec3 velocity = EntityUtils.calculateGlidingVelocity(
                    player, playerStatus.vec, EntityUtils.pitchYawToRotation(pitch, yaw), !player.isNoGravity());
            Vec3 adjustedMovement = MovTasks.simulateMovement(player, playerStatus.pos, velocity, false);
            boolean wouldBeOnGround = velocity.y < 0.0 && adjustedMovement.y != velocity.y;

            if (!wouldBeOnGround) {
                EntityUtils.setEntityPitchSafe(player, pitch);
                player.setDeltaMovement(velocity);
                player.setPos(playerStatus.pos.add(adjustedMovement));
                player.setOnGround(false);
                movementManagerEvent.context.markForResetRot();
                return true;
            }

            if (pitch <= -90.0F) {
                break;
            }
            pitch = Math.max(-90.0F, pitch - 1.0F);
        }

        player.setPos(previousPos);
        player.setOnGround(previousOnGround);
        return false;
    }

    public void tickElytraSimulation() {}

    private ElytraMotion overrideElytraMotion;

    public void submitFireworkMotion(ElytraMotion motion) {
        overrideElytraMotion = motion;
    }

    public boolean hasFireworkMotionOverride() {
        return overrideElytraMotion != null;
    }

    Vec3 nextRequestVelocity = null;

    public void setOverridingFireworkVelocity(Vec3 vec3d) {
        nextRequestVelocity = vec3d;
    }

    public boolean hasFireworkVelocityOverrides() {
        return nextRequestVelocity != null;
    }

    public Vec3 requestNextOverrideVelocity() {
        if (nextRequestVelocity != null) {
            var re = nextRequestVelocity;
            nextRequestVelocity = null;
            return re;
        }
        return null;
    }

    public Vec3 applyAxisLimit(Al al, Vec3 currentMotion, float pitch, float yaw, boolean applyGravity) {
        return ElytraOptimizeUtils.applyAxisLimit(al, currentMotion, pitch, yaw, applyGravity);
    }

    public void pushAxisLimitRequest(
            me.matl114.hacks.utils.move.Rotation requestedRotation,
            Al algorithm,
            @Nullable Vec3 motion,
            boolean applyGravity,
            int priority) {
        if (requestedRotation.hasRotate()) {
            RotationManager.INSTANCE.push(
                    RotationManager.ofDirection(requestedRotation).priority(priority));
        }
        pushAxisLimitTask(algorithm, motion, applyGravity);
    }

    /**
     * The 0.01 pitch offset an axis limit task gives at {@code tick} when the rotation would repeat the last sent one,
     * so every tick sends a new look: away from the +-90 bound, else alternating by tick parity.
     */
    public static float jitterPitch(float pitch, int tick) {
        if (pitch > 89.9) {
            return pitch - 0.01F;
        } else if (pitch < -89.9) {
            return pitch + 0.01F;
        }
        return pitch + (tick % 2 == 0 ? 0.01F : -0.01F);
    }

    public void pushAxisLimitTask(Al algorithm, @Nullable Vec3 motion, boolean applyGravity) {
        RotationManager.INSTANCE.push(RotationManager.ofDirection(me.matl114.hacks.utils.move.Rotation.EMPTY)
                .priority(Integer.MAX_VALUE)
                .preTick((rotation, player, matchRaycast) -> {
                    if (motion != null
                            && motion.length() > 1E-4
                            && player.getXRot() == PlayerStateManager.INSTANCE.lastPitch
                            && player.getYRot() == PlayerStateManager.INSTANCE.lastYaw) {
                        player.setXRot(jitterPitch(player.getXRot(), Tasks.getTick()));
                    }
                    if (motion != null) {
                        player.setDeltaMovement(
                                applyAxisLimit(algorithm, motion, player.getXRot(), player.getYRot(), applyGravity));
                    }
                }));
    }

    public static enum MotionMode implements ConfigEnum {
        VOID,
        FIRE_WORKS;

        @Override
        public String getConfigEnumType() {
            return "motionmode";
        }
    }

    public void onPresetLoad(Event<EventContainer<ModulePreset>> presetEvent) {
        if (presetEvent.context().getValue().isOptionPreset()) return;
        switch (presetEvent.context.getValue()) {
            case AC_GRIM, AC_GRIM_LEGACY -> noKineticMode.set(
                    noKineticMode.get().withValue(new WrapEnum<>(NoKineticMode.POST_ROTATE)));
            default -> noKineticMode.set(noKineticMode.get().withValue(new WrapEnum<>(NoKineticMode.SILENT)));
        }

        switch (presetEvent.context.getValue()) {
            case AC_GRIM_LEGACY, AC_GRIM -> {
                DisablerManager.INSTANCE.grimBadPacketsFix.set(true);
            }
            default -> {
                DisablerManager.INSTANCE.grimBadPacketsFix.set(false);
            }
        }
    }

    public static enum ArmorFlyMode implements ConfigEnum {
        TICK_LEGACY,
        TICK,
        TICK_3C3U;

        @Override
        public String getConfigEnumType() {
            return "armorflymode";
        }
    }

    public static enum NoKineticMode implements ConfigEnum {
        SILENT,
        POST_ROTATE,
        ROTATE_FIX;

        @Override
        public String getConfigEnumType() {
            return "no_kinetic_mode";
        }
    }

    public static enum Al implements ConfigEnum {
        /** Leave the boost to the fireworks and RotationManager: no velocity change, no override. */
        VANILLA,
        MOTION,
        V1,
        V2,
        V3,
        V3_PULLUP_ONLY,
        V4,
        V5,
        V5_PULLUP_ONLY,
        NEW_GRIM_V1;

        @Override
        public String getConfigEnumType() {
            return "elytra_extra_fireworks_al_type";
        }

        public boolean isPullupOnly() {
            return this == V3_PULLUP_ONLY || this == V5_PULLUP_ONLY;
        }

        /**
         * Whether calculateBestPullupSpeed / calculateBestDownForwardSpeed can optimise the rotation for this
         * algorithm; false means keep the requested rotation.
         */
        public boolean hasBestPullupAngle() {
            return this != VANILLA && this != MOTION && this != NEW_GRIM_V1;
        }
    }
}
