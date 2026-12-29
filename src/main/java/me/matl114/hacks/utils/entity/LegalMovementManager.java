package me.matl114.hacks.utils.entity;

import com.mojang.datafixers.util.Pair;
import java.util.*;
import java.util.function.Supplier;
import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public class LegalMovementManager {
    final List<MovementModifier> hacks = new ArrayList<>();
    List<MovementModifier> currentTickEnableHacks = new ArrayList<>();
    public EntityMovementStatus<LocalPlayer> playerStatus;
    public EntityMovementStatus<LocalPlayer> playerPostHackStatus;
    // 玩家的根载具（player.getRootVehicle()）在本 tick 实体更新之前的状态，和 playerStatus 同时记录；不在载具上时根载具就是
    // 玩家自己，此时 entity == playerStatus.entity
    public EntityMovementStatus<Entity> vehicleStatus;
    public Deque<Pair<Float, Float>> importantRotationStatePreserve;

    @Getter
    boolean moveFix = false;

    @Getter
    boolean resetRot = false;

    public void markForMoveFix() {
        moveFix = true;
    }

    /** 把玩家（在载具上时还有根载具）的位置立刻复原回本 tick 实体更新之前。 */
    public void resetPos() {
        playerStatus.restorePos();
        if (isRidingVehicle()) {
            vehicleStatus.restorePos();
        }
    }

    @Getter
    boolean resetVelocity = false;

    /** 把玩家（在载具上时还有根载具）的动量立刻复原回本 tick 实体更新之前。 */
    public void resetVelocity() {
        playerStatus.restoreVelocity();
        if (isRidingVehicle()) {
            vehicleStatus.restoreVelocity();
        }
    }

    /**
     * 标记在本 tick 所有实体 tick 完之后（{@link #postTickEntities}，各模块 postTick 之后）再复原一次玩家和载具的动量，撤销之后
     * 其他实体 tick 过程中对动量的修改（碰撞、推动等）。
     */
    public void markForResetVelocity() {
        resetVelocity = true;
    }

    // 本 tick 实体更新之前玩家是否在载具上（根载具不是玩家自己）。客户端在 tick 中途不会上下载具：上载具只由服务端的
    // EntityPassengersSet 包触发，下载具（sneak）只在服务端判定，包都在 tick 之间处理
    private boolean isRidingVehicle() {
        return vehicleStatus != null && vehicleStatus.entity != playerStatus.entity;
    }

    /**
     * 本 tick 世界实体更新之前调用：记录玩家和根载具的状态，playerStatus / vehicleStatus 只在这里更新。载具先于乘客 tick，其他实体也可能先于玩家 tick，在这里记录才能
     * 回溯到它们之前。
     */
    public void prePlayerUpdate(LocalPlayer player) {
        this.playerStatus = new EntityMovementStatus<>(player);
        this.vehicleStatus = new EntityMovementStatus<>(player.getRootVehicle());
    }

    public void markForResetRot() {
        resetRot = true;
    }

    public boolean hasImportantRotation() {
        return importantRotationStatePreserve != null && !importantRotationStatePreserve.isEmpty();
    }

    public boolean hasImportantPitch() {
        if (hasImportantRotation()) {
            return importantRotationStatePreserve.stream().anyMatch(pair -> pair.getFirst() != null);
        }
        return false;
    }

    public boolean hasImportantYaw() {
        if (hasImportantRotation()) {
            return importantRotationStatePreserve.stream().anyMatch(pair -> pair.getSecond() != null);
        }
        return false;
    }

    public void pushImportantRotation(boolean hasPitch, boolean hasYaw) {
        if (!hasPitch && !hasYaw) {
            return;
        }
        if (importantRotationStatePreserve == null) {
            importantRotationStatePreserve = new ArrayDeque<>();
        }
        importantRotationStatePreserve.addLast(Pair.of(
                hasPitch ? playerStatus.entity.getXRot() : null, hasYaw ? playerStatus.entity.getYRot() : null));
    }

    public void addMovementModifier(MovementModifier movementModifier) {
        int p = movementModifier.priority();
        int index = 0;
        while (index < hacks.size() && hacks.get(index).priority() <= p) {
            index++;
        }

        hacks.add(index, movementModifier);
    }

    public boolean yawModified() {
        LocalPlayer player = playerStatus.entity;

        // 获取安全的角度（处理NaN等异常情况）
        float currentYaw = EntityUtils.getSafeYaw(player.getYRot(), playerStatus.yaw);
        float previousYaw = EntityUtils.getSafeYaw(player.getYRot(), player.getYRot());

        // 计算两个角度之间的最小差值（处理360度环绕）
        float diff = Math.abs(currentYaw - previousYaw);
        float wrappedDiff = Math.min(diff, 360.0f - diff);

        // 设置一个合理的阈值（例如5度）
        return wrappedDiff > 2.0f;
    }

    public boolean pitchModified() {
        return Math.abs(EntityUtils.getSafePitch(playerStatus.pitch)
                        - EntityUtils.getSafePitch(playerStatus.entity.getXRot()))
                > 2.0F;
    }

    public void preProgress(LocalPlayer args) {
        this.currentTickEnableHacks = new ArrayList<>();
        this.importantRotationStatePreserve = null;
        this.resetRot = false;
        this.resetVelocity = false;
        this.moveFix = false;
        // start new tick, removing contents and replace with new
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, false, false);
        for (var hack : hacks) {
            if (hack.shouldApply(movementManagerEvent)) {
                this.currentTickEnableHacks.add(hack);
            }
        }
        this.playerPostHackStatus = new EntityMovementStatus<>(args);
    }

    public void postInputTick(LocalPlayer player) {
        if (this.playerStatus == null) {
            // illegal status
            return;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, false, false);
        for (var hack : this.currentTickEnableHacks) {
            hack.applyAfterInputTick(movementManagerEvent);
        }
        if (moveFix) {
            var input = PlayerInputUtils.of(player);
            input = PlayerInputUtils.tryCorrectMovementInput(
                    input, movementManagerEvent.context.playerStatus.yaw, player.getYRot());
            // one cannot sprint if forward is not pressed
            if (input.forwardSpeed() < 1E-2 && (input.sprint() || player.isSprinting())) {
                input.sprint(false);
            }
            input.applyInput(player);
        }
    }

    public boolean preTravelTick(LocalPlayer args, Event<Vec3> movementInput) {
        if (this.playerStatus == null) {
            return true;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, true, false);
        for (var hack : this.currentTickEnableHacks) {
            hack.applyBeforeTravelTick(movementManagerEvent, movementInput);
        }
        return !movementManagerEvent.isCancelled();
    }

    public void postTravelTick(LocalPlayer args, Event<Vec3> movementInput) {
        if (this.playerStatus == null) {
            return;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, false, false);
        for (var hack : this.currentTickEnableHacks) {
            hack.applyAfterTravelTick(movementManagerEvent, movementInput);
        }
    }

    // invoke before the boat packets
    public boolean preInputProgress(LocalPlayer args) {
        if (this.playerStatus == null) {
            // illegal status
            return true;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, true, false);
        for (var hack : this.currentTickEnableHacks) {
            hack.applyBeforeInputPacketModify(movementManagerEvent);
        }
        return !movementManagerEvent.isCancelled();
    }
    // invoke before the movement packets
    public boolean preMovementProgress(LocalPlayer args) {
        if (this.playerStatus == null) {
            // illegal status
            return true;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, true, false);
        for (var hack : this.currentTickEnableHacks) {
            hack.applyBeforeMovementPacketModify(movementManagerEvent);
        }
        return !movementManagerEvent.isCancelled();
    }
    // after player tick
    public void postProgress(LocalPlayer args) {
        if (this.playerStatus == null) {
            // illegal status
            return;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, true, false);
        // in case someone add a task during a destroying postModify
        for (var hack : new ArrayList<>(this.hacks)) {
            hack.postModify(movementManagerEvent);
        }
    }

    public void postTickEntities() {
        if (this.playerStatus == null) {
            return;
        }
        Event<LegalMovementManager> movementManagerEvent = new Event<>(this, false, false);
        Iterator<MovementModifier> iter = new ArrayList<>(this.hacks).iterator();
        int goingCurrentTickEnables = 0;
        while (iter.hasNext()) {
            var hack = iter.next();
            // in same seq, so match one by one
            boolean enabled = goingCurrentTickEnables < this.currentTickEnableHacks.size()
                    && this.currentTickEnableHacks.get(goingCurrentTickEnables) == hack;
            if (enabled) {
                goingCurrentTickEnables += 1;
            }
            if (!hack.postTick(movementManagerEvent, enabled)) {
                iter.remove();
                this.hacks.remove(hack);
            }
        }
        if (resetVelocity) {
            resetVelocity();
        }
        if (resetRot) {
            playerStatus.restoreRotation();
            restoreHandRotation();
        }
    }

    /**
     * yBob / xBob 只用于第一人称手部晃动，在 applyInput 中按修改后的角度更新，这里用还原后的角度重新计算。
     * 头部和身体的角度不还原：第三人称下需要看到实际的转向。
     */
    private void restoreHandRotation() {
        LocalPlayer player = playerStatus.entity;
        // 还原后的 yaw 可能与原值相差整圈，手部角度需要同步平移，否则手会偏转整圈的 0.1 倍
        float yawShift = Math.round((player.getYRot() - playerStatus.yaw) / 360.0F) * 360.0F;
        player.yBobO += yawShift;
        player.yBob += yawShift;
        // 不是相机实体时 applyInput 不更新手部角度
        if (Minecraft.getInstance().getCameraEntity() != player) {
            return;
        }
        player.yBob = player.yBobO + (player.getYRot() - player.yBobO) * 0.5F;
        player.xBob = player.xBobO + (player.getXRot() - player.xBobO) * 0.5F;
    }

    // functions:
    public void tryMarkForMoveFix() {
        if (yawModified()) {
            markForMoveFix();
        }
    }

    public static interface MovementModifier extends Comparable<MovementModifier> {
        // tasks, attacks
        public static int PRIORITY_LOW = -100000;
        // movement hacks
        public static int PRIORITY_COMMON = 0;
        public static int PRIORITY_HIGH = 100000;
        public static int PRIORITY_HIGHEST = 10000000;
        public static int PRIORITY_MONITOR = Integer.MAX_VALUE - 1;

        default int priority() {
            return 0;
        }

        // return if available for current tick modify
        default boolean shouldApply(Event<LegalMovementManager> movementManagerEvent) {
            // two modifying hacks may clash with each other, so we
            preTick(movementManagerEvent);
            LegalMovementManager movementManager = movementManagerEvent.context();
            if (false) {
                return false;
            }
            applyPreTickModify(movementManagerEvent);
            return true;
        }

        default void preTick(Event<LegalMovementManager> movementManagerEvent) {}

        default void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {}

        default void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {}

        default void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {}

        default void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {}

        default void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {}

        default void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {}

        default void postModify(Event<LegalMovementManager> movementManagerEvent) {}

        // return false to remove this modifier after the player tick
        default boolean postTick(Event<LegalMovementManager> movementManagerEvent, boolean enabledThisTick) {
            return true;
        }

        default void postTick(Event<LegalMovementManager> movementManagerEvent) {}

        default int compareTo(MovementModifier var1) {
            return this.priority() - var1.priority();
        }
    }

    public static class DelegateMovementModifier implements MovementModifier {
        public Supplier<MovementModifier> getDelegate() {
            return delegate;
        }

        public void setDelegate(Supplier<MovementModifier> movementModifierSupplier) {
            this.delegate = movementModifierSupplier;
        }

        public Supplier<MovementModifier> delegate;

        public DelegateMovementModifier(Supplier<MovementModifier> delegate) {
            this.delegate = delegate;
        }

        @Override
        public int priority() {
            return delegate.get().priority();
        }

        @Override
        public boolean shouldApply(Event<LegalMovementManager> movementManagerEvent) {
            return delegate.get().shouldApply(movementManagerEvent);
        }

        @Override
        public void preTick(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().preTick(movementManagerEvent);
        }

        @Override
        public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().applyPreTickModify(movementManagerEvent);
        }

        @Override
        public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().applyAfterInputTick(movementManagerEvent);
        }

        public void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
            delegate.get().applyBeforeTravelTick(movementManagerEvent, moveEvent);
        }

        public void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
            delegate.get().applyAfterTravelTick(movementManagerEvent, moveEvent);
        }

        @Override
        public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().applyBeforeInputPacketModify(movementManagerEvent);
        }

        @Override
        public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().applyBeforeMovementPacketModify(movementManagerEvent);
        }

        @Override
        public void postModify(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().postModify(movementManagerEvent);
        }

        @Override
        public boolean postTick(Event<LegalMovementManager> movementManagerEvent, boolean enabledThisTick) {
            return delegate.get().postTick(movementManagerEvent, enabledThisTick);
        }

        @Override
        public void postTick(Event<LegalMovementManager> movementManagerEvent) {
            delegate.get().postTick(movementManagerEvent);
        }

        @Override
        public int compareTo(MovementModifier var1) {
            return delegate.get().compareTo(var1);
        }
    }

    public static class ModifierPipeline implements MovementModifier {

        public ModifierPipeline(int p) {
            this.priority = p;
        }

        private LocalPlayer current;
        private final int priority;
        private final List<Supplier<MovementModifier>> factories = new ArrayList<>();
        private final List<MovementModifier> pipeline = new ArrayList<>();

        public void resetForNewPlayer(LocalPlayer currentEntity) {
            pipeline.clear();
            current = currentEntity;
            for (var factory : factories) {
                MovementModifier movementModifier = factory.get();
                addPipelineInternal(movementModifier);
            }
        }

        private void addPipelineInternal(MovementModifier movementModifier) {
            if (movementModifier == null || current == null) {
                return;
            }
            int p = movementModifier.priority();
            int index = 0;
            while (index < pipeline.size() && pipeline.get(index).priority() <= p) {
                index++;
            }

            pipeline.add(index, movementModifier);
        }
        // NOTE: we should assume that pipeline modifiers do not conflict with each other
        // NOTE: the pipeline's checkConflict will NOT be INVOKED
        // NOTE: modifiers are removed only through removeMovementModifierFactory
        // NOTE: the pipeline will not be removed
        public void addMovementModifierFactory(Supplier<MovementModifier> movementModifier) {
            factories.add(movementModifier);
            // be safe to add, because it will be
            addPipelineInternal(movementModifier.get());
        }

        /**
         * Removes a factory added by {@link #addMovementModifierFactory} and the modifier it put into the current
         * pipeline. Do not call it from inside a movement stage: the stages iterate the pipeline.
         *
         * @return whether the factory was registered
         */
        public boolean removeMovementModifierFactory(Supplier<MovementModifier> movementModifier) {
            if (!factories.remove(movementModifier)) {
                return false;
            }
            MovementModifier modifier = movementModifier.get();
            if (modifier != null) {
                pipeline.remove(modifier);
            }
            return true;
        }

        @Override
        public int priority() {
            return priority;
        }

        @Override
        public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
            for (var re : pipeline) {
                re.applyPreTickModify(movementManagerEvent);
            }
        }

        @Override
        public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
            for (var re : pipeline) {
                re.applyAfterInputTick(movementManagerEvent);
            }
        }

        public void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
            for (var re : pipeline) {
                re.applyBeforeTravelTick(movementManagerEvent, moveEvent);
            }
        }

        public void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
            for (var re : pipeline) {
                re.applyAfterTravelTick(movementManagerEvent, moveEvent);
            }
        }

        @Override
        public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
            for (var re : pipeline) {
                re.applyBeforeMovementPacketModify(movementManagerEvent);
            }
        }

        @Override
        public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {
            for (var re : pipeline) {
                re.applyBeforeInputPacketModify(movementManagerEvent);
            }
        }

        @Override
        public void postModify(Event<LegalMovementManager> movementManagerEvent) {
            for (var re : pipeline) {
                re.postModify(movementManagerEvent);
            }
        }

        @Override
        public boolean postTick(Event<LegalMovementManager> movementManagerEvent, boolean enabledThisTick) {
            for (var re : pipeline) {
                re.postTick(movementManagerEvent, enabledThisTick);
            }
            return true;
        }
    }
}
