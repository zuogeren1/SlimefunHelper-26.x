package me.matl114.hacks.modules.move;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import javax.annotation.Nullable;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.MainTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.ElytraLandingController;
import me.matl114.hacks.utils.move.travel.TravelInfo;
import me.matl114.hacks.utils.move.travel.TravelTask;
import me.matl114.hacks.utils.survival.ElytraReplenishManager;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.ConfigEnum;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Runs travels: holds the current {@link TravelTask} and {@link TravelInfo}, ticks the task, pauses it while the
 * player is gone, checks arrival, and lands the player to replenish when the elytra or fireworks run low.
 */
public class TravelManager extends BaseModule implements LegalMovementManager.MovementModifier {
    public static TravelManager INSTANCE;

    // keys of the travel parameters this manager reads, see TravelInfo#getParams()
    public static final String CLEAR_TARGET_WHEN_EXIT = "clear-target-when-exit";
    public static final String SAFE_KICK = "flight-enter-reconfiguration-kick";
    public static final String REPLENISH_TOTEM_THRESHOLD = "replenish-totem-threshold";
    public static final String REPLENISH_ELYTRA_DURABILITY = "replenish-elytra-durability";

    @Nullable
    private TravelInfo currentInfo;
    // kept after the travel stops, like the persistent mode delegate it replaces, until the next submit
    @Nullable
    private TravelTask currentTask;
    // whether currentTask is started: onStart called and its listeners registered, until stopTask
    private boolean taskStarted = false;
    // between entering reconfiguration and the player being back: the task is not called, and keeps its state
    private boolean reconfiguring = false;

    // Created lazily: its PathingSchedular needs SchedularSettings, which is registered after this module.
    private ElytraReplenishManager replenishManager;
    private final ElytraLandingController landingController = new ElytraLandingController();
    private ReplenishFlow replenishFlow = ReplenishFlow.IDLE;
    private TravelInfo replenishInfo;

    public TravelManager() {
        super("TravelManager");
        INSTANCE = this;
    }

    private enum ReplenishFlow {
        IDLE,
        LANDING,
        REPLENISHING
    }

    /** What a gliding travel does when its elytras or fireworks run low (the replenish trigger). */
    public enum ReplenishAction implements ConfigEnum {
        /** Keep travelling. */
        NONE,
        /** Land, replenish, then resume the travel. */
        REPLENISH,
        /** End the travel and disconnect. */
        LOGOUT;

        @Override
        public String getConfigEnumType() {
            return "travel_replenish_action";
        }
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
        registerListener(Listener.getPreTick(), this::onTick);
        registerListener(Listener.getPostTick(), this::onPostTick);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
    }

    @Override
    public void onRemove() {
        if (currentInfo != null) {
            stop(currentInfo);
        }
        stopTask();
        super.onRemove();
    }

    // ---------------------------------------------------------------- queries

    @Nullable
    public TravelInfo getCurrentInfo() {
        return currentInfo;
    }

    @Nullable
    public TravelTask getCurrentTask() {
        return currentTask;
    }

    public boolean isTravelling() {
        return currentInfo != null;
    }

    // ---------------------------------------------------------------- task lifecycle

    /** Starts the current task for {@code info}: onStart, then its listeners. */
    private void startTask(TravelInfo info) {
        if (currentTask == null || taskStarted) return;
        taskStarted = true;
        currentTask.onStart(info);
        currentTask.registerAll();
    }

    /** Stops the current task if started, paused or not: its listeners, then onStop. */
    private void stopTask() {
        if (currentTask == null || !taskStarted) return;
        taskStarted = false;
        currentTask.unregisterAll();
        currentTask.onStop();
    }

    /** Suspends the started task; it keeps its listeners and stays the current task. */
    private void pauseTask() {
        if (currentTask == null || !taskStarted || currentTask.isPause()) return;
        currentTask.onPause();
    }

    /** Continues the paused task. */
    private void resumeTask() {
        if (currentTask == null || !taskStarted || !currentTask.isPause()) return;
        currentTask.onResume();
    }

    private boolean isTaskPaused() {
        return currentTask != null && taskStarted && currentTask.isPause();
    }

    // ---------------------------------------------------------------- control

    /** Starts {@code info} with a new task from {@link TravelInfo#createTask()}. */
    public void submit(TravelInfo info) {
        info.onStart(this, mc.player.position());

        TravelInfo previous = currentInfo;
        currentInfo = info;
        stopTask();
        if (previous != null && previous != info) {
            previous.stop = true;
            completeCancel(previous);
        }
        currentTask = info.createTask();
        startTask(info);
    }

    /** Drops the current travel if it was not started by this manager. */
    public void checkOwner() {
        if (currentInfo != null && currentInfo.owner != this) {
            TravelInfo info = currentInfo;
            info.stop = true;
            currentInfo = null;
            stopTask();
            completeCancel(info);
        }
    }

    /** Cancels the replenish flow and the current travel, printing the travel stats if it asks for them. */
    public void cancel() {
        cancelReplenishFlow();
        TravelInfo lastInfo = currentInfo;
        if (lastInfo != null && lastInfo.isOutputStats()) {
            outputTravelStats(lastInfo);
        }
        stop(lastInfo);
    }

    /** Ends the current travel without arriving: onStop only, then completes the cancel future of {@code info}. */
    public void stop(TravelInfo info) {
        if (info != null) info.stop = true;
        currentInfo = null;
        stopTask();
        completeCancel(info);
    }

    /**
     * Ends the travel {@code info} as arrived: prints the stats if it asks for them, then calls onFinish, its
     * listeners' removal and onStop on the task, and completes the finish future. Does nothing if {@code info} is not
     * current.
     */
    public void finish(TravelInfo info) {
        if (info == null || info != currentInfo) return;
        info.stop = true;
        if (info.isOutputStats()) {
            outputTravelStats(info);
        }
        if (currentTask != null && taskStarted) {
            taskStarted = false;
            currentTask.onFinish();
            currentTask.unregisterAll();
            currentTask.onStop();
        }
        currentInfo = null;
        info.getFinishFuture().complete(info);
    }

    private static void completeCancel(TravelInfo info) {
        if (info != null && !info.getFinishFuture().isDone()) {
            info.getCancelFuture().complete(info);
        }
    }

    // ---------------------------------------------------------------- tick

    /**
     * Leaving the server.
     *
     * <p>Entering reconfiguration only holds the task: it is not called until the player is back, and is not paused,
     * so its state is kept. With {@link #SAFE_KICK}, also disconnects once back in the game.
     *
     * <p>A disconnect pauses the task until the player is back, or ends the travel with {@link
     * #CLEAR_TARGET_WHEN_EXIT}.
     */
    private void onServerLeave(Event<Void> event) {
        // first arg: true when disconnecting, false when entering reconfiguration
        boolean disconnect = Boolean.TRUE.equals(event.getArgs(0));
        if (!disconnect) {
            reconfiguring = true;
            TravelInfo info = currentInfo;
            if (info != null && info.getBoolean(SAFE_KICK, false)) {
                Tasks.scheduleRepeated(
                        () -> {
                            if (mc.player == null) return false;
                            MainTasks.scheduleDisconnect();
                            return true;
                        },
                        1,
                        1);
            }
            return;
        }
        reconfiguring = false;
        TravelInfo info = currentInfo;
        if (info == null) return;
        if (info.getBoolean(CLEAR_TARGET_WHEN_EXIT, false)) {
            stop(info);
        } else {
            pauseTask();
        }
    }

    private void onTick(Event<Void> event) {
        if (reconfiguring && mc.player != null) {
            reconfiguring = false;
        }
        if (tickReplenishFlow()) return;
        TravelInfo info = currentInfo;
        if (info == null || mc.player == null || currentTask == null) return;
        if (checkState(info)) return;
        if (isTaskPaused()) {
            // back in the game after leaving the server; a replenish resumes the task itself
            logI18NSub("Travel", "message.module.travelling-control.reloading-last-task");
            info.onStart(this, mc.player.position());
            resumeTask();
            logI18NSub("Travel", "message.module.travelling-control.reloading-last-task.success");
        }
        if (info.shouldNotRun()) return;
        if (currentTask.onPreTick(event)) {
            stop(info);
        }
    }

    private void onPostTick(Event<Void> event) {
        if (isRunning()) {
            currentTask.onPostTick(event);
        }
    }

    /** Ends {@code ti} if it was stopped or taken over; true if so. */
    private boolean checkState(TravelInfo ti) {
        if (ti.stop || ti.owner != this) {
            stop(ti);
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- stats

    private void outputTravelStats(TravelInfo ti) {
        if (ti == null || ti.startingTime == 0) return;
        logI18NSub("Travel", "message.module.travelling-control.finish-task");
        long usedSec = (System.currentTimeMillis() - ti.startingTime) / 1000L;
        if (mc.player != null) {
            double len = mc.player.position().distanceTo(ti.startPos);
            double avgSpeed = usedSec > 0 ? len / usedSec : 0;
            logI18NSub(
                    "Travel",
                    "message.module.travelling-control.finish-task.info",
                    String.valueOf(usedSec),
                    String.format("%.2f", len),
                    String.format("%.2f", avgSpeed));
        }
    }

    // ---------------------------------------------------------------- replenish

    private void onPreInput(Event<Void> event) {
        if (checkNull()) return;
        if (replenishManager != null) replenishManager.tick();
    }

    private ElytraReplenishManager replenishManager() {
        if (replenishManager == null) {
            replenishManager = new ElytraReplenishManager();
        }
        return replenishManager;
    }

    /**
     * Common replenish check for gliding tasks, to call from {@link TravelTask#onPostTick}: true when {@code info}
     * has a replenish action other than {@link ReplenishAction#NONE}, the player is gliding and the elytras, or the
     * fireworks if {@code checkFireworks}, run low.
     */
    public boolean needsReplenish(TravelInfo info, boolean checkFireworks) {
        return info == currentInfo
                && replenishFlow == ReplenishFlow.IDLE
                && info.getReplenishAction() != ReplenishAction.NONE
                && !info.shouldNotRun()
                && mc.player != null
                && mc.player.isFallFlying()
                && (!hasElytraBudget(info) || (checkFireworks && ElytraExtra.INSTANCE.findRocket() == null));
    }

    /**
     * Runs the replenish action of the running travel {@code info} once {@link #needsReplenish} is true: {@link
     * ReplenishAction#REPLENISH} starts the replenish flow, {@link ReplenishAction#LOGOUT} ends the travel and
     * disconnects. Does nothing if {@code info} is not running or a replenish is already running.
     */
    public void onReplenishTriggered(TravelInfo info) {
        if (info != currentInfo || !isRunning() || replenishFlow != ReplenishFlow.IDLE) return;
        switch (info.getReplenishAction()) {
            case NONE -> {}
            case REPLENISH -> startReplenish(info);
            case LOGOUT -> {
                logI18NSub("Travel", "message.module.travelling-control.replenish.logout");
                cancel();
                MainTasks.scheduleDisconnect();
            }
        }
    }

    /**
     * Starts the replenish flow for the running travel {@code info}: pauses the current task, lands and replenishes,
     * then resumes the task. Does nothing if {@code info} is not running or a replenish is already running.
     */
    public void startReplenish(TravelInfo info) {
        if (info != currentInfo || !isRunning() || replenishFlow != ReplenishFlow.IDLE) return;
        logI18NSub("Travel", "message.module.travelling-control.replenish.start");
        pauseTask();
        replenishInfo = info;
        replenishFlow = ReplenishFlow.LANDING;
        landingController.start();
    }

    // Durability triggers when summed remaining glide durability across carried elytras drops below the budget
    // (about one durability per second of gliding).
    private boolean hasElytraBudget(TravelInfo info) {
        if (mc.player == null) return false;
        int remainingGlideDurability = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.is(Items.ELYTRA)) continue;
            if (stack.get(DataComponents.UNBREAKABLE) != null || !stack.isDamageableItem()) return true;
            remainingGlideDurability += Math.max(0, stack.getMaxDamage() - stack.getDamageValue() - 1);
        }
        ItemStack offhand = mc.player.getInventory().getItem(40);
        if (!offhand.isEmpty() && offhand.is(Items.ELYTRA)) {
            if (offhand.get(DataComponents.UNBREAKABLE) != null || !offhand.isDamageableItem()) return true;
            remainingGlideDurability += Math.max(0, offhand.getMaxDamage() - offhand.getDamageValue() - 1);
        }
        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (!chest.isEmpty() && chest.is(Items.ELYTRA)) {
            if (chest.get(DataComponents.UNBREAKABLE) != null || !chest.isDamageableItem()) return true;
            remainingGlideDurability += Math.max(0, chest.getMaxDamage() - chest.getDamageValue() - 1);
        }
        return remainingGlideDurability >= info.getInt(REPLENISH_ELYTRA_DURABILITY, 10);
    }

    private boolean tickReplenishFlow() {
        switch (replenishFlow) {
            case IDLE:
                return false;
            case LANDING:
                if (mc.player == null) return true;
                ElytraLandingController.Status status = landingController.tick();
                if (status == ElytraLandingController.Status.LANDED) {
                    logI18NSub("Travel", "message.module.travelling-control.replenish.landed");
                    replenishFlow = ReplenishFlow.REPLENISHING;
                    replenishManager()
                            .start(
                                    () -> true,
                                    replenishInfo.getInt(
                                            REPLENISH_TOTEM_THRESHOLD, ElytraReplenishManager.DEFAULT_TOTEM_THRESHOLD))
                            .whenComplete((v, error) -> onReplenishDone(error));
                } else if (status == ElytraLandingController.Status.FAILED) {
                    logI18NSub("Travel", "message.module.travelling-control.replenish.landing-failed");
                    replenishFlow = ReplenishFlow.IDLE;
                    endReplenishedTravel();
                }
                return true;
            case REPLENISHING:
                return true;
            default:
                return false;
        }
    }

    private void onReplenishDone(@Nullable Throwable error) {
        if (error instanceof CompletionException completionException) {
            error = completionException.getCause();
        }
        if (error instanceof CancellationException) {
            replenishFlow = ReplenishFlow.IDLE;
            return;
        }
        replenishFlow = ReplenishFlow.IDLE;
        if (error != null) {
            logI18NSub("Travel", "message.module.travelling-control.replenish.failed");
            endReplenishedTravel();
            return;
        }
        logI18NSub("Travel", "message.module.travelling-control.replenish.complete");
        if (replenishInfo == currentInfo && currentInfo != null) {
            resumeTask();
        }
        replenishInfo = null;
    }

    /** Ends the travel the failed replenish paused, as it cannot continue without supplies. */
    private void endReplenishedTravel() {
        TravelInfo info = replenishInfo;
        replenishInfo = null;
        if (info != null && info == currentInfo) {
            cancel();
        }
    }

    /** Cancels a running replenish flow; true if one was running. */
    public boolean cancelReplenishFlow() {
        if (replenishFlow == ReplenishFlow.IDLE) return false;
        landingController.cancel();
        replenishManager().cancel(new CancellationException("travel replenish cancelled"));
        replenishFlow = ReplenishFlow.IDLE;
        replenishInfo = null;
        logI18NSub("Travel", "message.module.travelling-control.replenish.cancelled");
        return true;
    }

    // ---------------------------------------------------------------- movement modifier forwarding

    private boolean isRunning() {
        return !reconfiguring
                && currentInfo != null
                && !currentInfo.shouldNotRun()
                && currentTask != null
                && !currentTask.isPause();
    }

    @Override
    public void preTick(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.preTick(movementManagerEvent);
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.applyPreTickModify(movementManagerEvent);
    }

    @Override
    public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.applyAfterInputTick(movementManagerEvent);
    }

    @Override
    public void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
        if (isRunning()) currentTask.applyBeforeTravelTick(movementManagerEvent, moveEvent);
    }

    @Override
    public void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
        if (isRunning()) currentTask.applyAfterTravelTick(movementManagerEvent, moveEvent);
    }

    @Override
    public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.applyBeforeInputPacketModify(movementManagerEvent);
    }

    @Override
    public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.applyBeforeMovementPacketModify(movementManagerEvent);
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.postModify(movementManagerEvent);
    }

    @Override
    public void postTick(Event<LegalMovementManager> movementManagerEvent) {
        if (isRunning()) currentTask.postTick(movementManagerEvent);
    }
}
