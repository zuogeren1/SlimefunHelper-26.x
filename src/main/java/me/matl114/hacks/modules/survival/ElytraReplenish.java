package me.matl114.hacks.modules.survival;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.MainTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.survival.ElytraReplenishManager;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.hooks.interfaces.baritone.BaritoneFuture;
import me.matl114.hooks.interfaces.baritone.BaritoneLanding;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;

public class ElytraReplenish extends BaseModule {
    public static ElytraReplenish INSTANCE;

    private final ElytraReplenishManager manager = new ElytraReplenishManager();
    private BlockPos lastDestination;

    public ElytraReplenish() {
        super("ElytraReplenish");
        INSTANCE = this;
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "survival-mine-utils.elytra-replenish");
    public final FlagRef enable = flagBuilder(root.addEnable()).build();
    public final FlagRef logNoReplenish =
            flagBuilder(root.add("log-no-replenish")).build();
    public final IntRef totemThreshold = intBuilder(root.add("totem-threshold"))
            .defaultValue(ElytraReplenishManager.DEFAULT_TOTEM_THRESHOLD)
            .validator(Configs.intRange(0, 9))
            .build();

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-block.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreTick(), this::onPreTick);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
        registerListener(BaritoneHooks.getLandingEvent(), this::onBaritoneLanding, -10);
        registerListener(BaritoneHooks.getElytraPrePathingEvent(), this::onPrePathing, -10);
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        manager.cancel(new CancellationException("Elytra replenish disabled"));
    }

    /** Starts a replenish run at once (no Baritone landing needed); the module must be enabled to tick it. */
    public final KeyBindRef manualReplenish = hotkey(root.add("manual-replenish-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::onManualReplenish))
            .build();

    private boolean onManualReplenish() {
        if (checkNull() || !enable.get() || manager.isReplenishing()) {
            return false;
        }
        manager.start(() -> true, totemThreshold.get()).whenComplete((v, error) -> onManualReplenishDone(error));
        logI18N("message.module.elytra-replenish.manual-start");
        return true;
    }

    private void onManualReplenishDone(@Nullable Throwable error) {
        if (error instanceof CompletionException completionException) {
            error = completionException.getCause();
        }
        if (error instanceof CancellationException) {
            return;
        }
        logI18N(
                error == null
                        ? "message.module.elytra-replenish.manual-complete"
                        : "message.module.elytra-replenish.failed");
    }

    public void onPreTick(Event<Void> event) {
        if (!enable.get()) {
            return;
        }
        BaritoneHooks hooks = BaritoneHooks.getInstance();
        // While landing, ElytraProcess replaces its destination with the landing spot; keep the real one.
        if (!manager.isReplenishing() && hooks.isBaritoneElytraProcessing()) {
            BlockPos destination = hooks.getBaritoneCurrentElytraDestination();
            if (destination != null) {
                lastDestination = destination.immutable();
            }
        }
    }

    public void onPreInput(Event<Void> event) {
        if (checkNull() || !enable.get()) {
            return;
        }
        if (manager.canContinue()) {
            manager.tick();
        }
    }

    public void onPrePathing(Event<BlockPos> event) {
        if (!enable.get()) {
            return;
        }
        if (event.context != null) {
            lastDestination = event.context.immutable();
        }
        if (manager.isReplenishing()) {
            if (manager.canContinue()) {
                event.cancel();
            }
        }
    }

    public void onBaritoneLanding(Event<BaritoneFuture> event) {
        if (!enable.get() || event.getArgs(0) != BaritoneLanding.EMERGENCY) {
            return;
        }
        // ElytraProcess fires the emergency hook every tick while gliding; keep the task already running.
        if (manager.isReplenishing() && manager.canContinue()) {
            event.context().getOnCompleteFutures().add(() -> {});
            return;
        }

        BlockPos destination = lastDestination != null
                ? lastDestination
                : BaritoneHooks.getInstance().getBaritoneCurrentElytraDestination();
        MovTasks.getElytraFlight().enable.set(false);
        BaritoneFix.INSTANCE.changeLandingToFreeze.set(false);
        BaritoneFix.INSTANCE.emergencyFixToLog.set(false);
        event.context().getOnCompleteFutures().add(() -> {});

        lastDestination = destination == null ? null : destination.immutable();
        manager.start(() -> !BaritoneHooks.getInstance().isBaritoneElytraProcessing(), totemThreshold.get())
                .whenComplete((v, error) -> onReplenishDone(destination, error));
        logI18N("message.module.elytra-replenish.landing");
    }

    private void onReplenishDone(@Nullable BlockPos destination, @Nullable Throwable error) {
        if (error instanceof CompletionException completionException) {
            error = completionException.getCause();
        }
        if (error instanceof CancellationException) {
            return;
        }
        if (!canResumeFlight()) {
            logI18N("message.module.elytra-replenish.no-replenish");
            if (logNoReplenish.get() && mc.player != null) MainTasks.scheduleDisconnect();
            return;
        }
        if (destination != null) {
            BaritoneHooks.getInstance().setBaritoneCurrentElytraDestination(destination);
        }
        logI18N(error == null ? "message.module.elytra-replenish.complete" : "message.module.elytra-replenish.failed");
    }

    private boolean canResumeFlight() {
        if (mc.player == null || InventoryUtils.computePlayerInventory(Items.FIREWORK_ROCKET) < 64) return false;
        if (ElytraExtra.isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) return true;
        for (int i = 0; i < 36; i++) {
            if (ElytraExtra.isValidElytra(mc.player.getInventory().getItem(i))) return true;
        }
        return false;
    }

    public CompletableFuture<Void> requestReplenish() {
        if (checkNull()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Minecraft player is not ready"));
        }
        if (!enable.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("ElytraReplenish is disabled"));
        }
        if (manager.isReplenishing()) {
            return manager.getFuture();
        }
        return manager.start(() -> true, totemThreshold.get());
    }
}
