package me.matl114.hacks.modules.combat;

import me.matl114.accessors.access.PlayerMoveC2SPacketAccess;
import me.matl114.accessors.interfaces.MetadataHolder;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.PosUpdate;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.task.PostManager;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.versioned.SupportVersion;
import me.matl114.versioned.api.VDataFlag;
import me.matl114.versioned.api.VItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class CombatExtra extends BaseModule {
    public static CombatExtra INSTANCE;

    public CombatExtra() {
        super("CombatExtra");
        INSTANCE = this;
    }

    public final ModulePath combat = makePath(Configs.COMBAT_CONFIG, "attack");

    public final DoubleRef range = doubleBuilder(combat.add("att-range"))
            .defaultValue(0.0D)
            .validator(Configs.doubleRange(0.0D, 64.0D))
            .build();

    public final DoubleRef boatAttackRange = doubleBuilder(combat.add("boat-reach-range"))
            .defaultValue(0.0D)
            .validator(Configs.doubleRange(0.0D, 64.0D))
            .build();

    public final DoubleRef realMaxExtraDistance = doubleBuilder(combat.add("max-extra-distance-ignore-expanding"))
            .defaultValue(3.0D)
            .validator(Configs.doubleRange(1.0D, 10.0D))
            .build();

    public final FlagRef spearReach =
            flagBuilder(combat.add("grim-spear-reach")).build();

    public final FlagRef shieldPredict =
            flagBuilder(combat.add("shielding-setback-log")).build();

    public final FlagRef useAttack = flagBuilder(combat.add("shielding-attack")).build();

    public final FlagRef rideAttack = flagBuilder(combat.add("riding-attack")).build();

    public final FlagRef noCooldown = flagBuilder(combat.add("cancel-interval")).build();

    private boolean ridingBypass(Entity entity) {
        return entity.isPassenger();
    }

    public double getAttackAtTargetRange(Entity entity) {
        double d = ridingBypass(mc.player) || ridingBypass(entity) ? boatAttackRange.get() : range.get();
        return getAttackRangeAttribute() + d;
    }

    public double getAttackRange() {
        double d = ridingBypass(mc.player) ? boatAttackRange.get() : range.get();
        return getAttackRangeAttribute() + d;
    }

    public double getAttackRangeAttribute() {
        double reachValue = mc.player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        if (spearReach.get()
                && ViaFabricPlusHooks.getInstance().getCurrentVersion().isHigherOrEqualTo(21, 11)) {
            ItemStack lastStack = PlayerStateManager.INSTANCE
                    .getOrCreatePlayerStatus(mc.player)
                    .getMainHandSnapshot();
            if (lastStack.has(DataComponents.ATTACK_RANGE)) {
                AttackRange range1 = lastStack.get(DataComponents.ATTACK_RANGE);
                double reach1 = range1.effectiveMaxRange(mc.player);
                reachValue = Math.max(reach1, reachValue);
            }
            ItemStack handStack = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
            if (handStack.has(DataComponents.ATTACK_RANGE)) {
                AttackRange range1 = handStack.get(DataComponents.ATTACK_RANGE);
                double reach1 = range1.effectiveMaxRange(mc.player);
                reachValue = Math.max(reach1, reachValue);
            }
        }
        return reachValue;
    }

    public double getMaxedServerAttackRange() {
        return mc.player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE) + realMaxExtraDistance.get();
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundSetEntityDataPacket.class), this::onShieldSetback);
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundCooldownPacket.class), this::asyncUpdateShieldCooldown);
        registerListener(Listener.getAttackAction(), this::onUseAttackNoSlow);
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onModulePreset);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundMovePlayerPacket.class), this::onMovementPacket);
        registerListener(Listener.getPostGameTick(), this::onClientTickEndPacket);
        // before every other handler of the phase, Tasks included
        registerListener(Listener.getPreTick(), () -> recordEntityBoxes(false), Integer.MIN_VALUE);
        registerListener(Listener.getClientPlayerPostUpdatePoint(), () -> recordEntityBoxes(true), Integer.MIN_VALUE);
        registerListener(Listener.getEntityTrackedPositionUpdate(), this::onTrackedPosition);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundMoveEntityPacket.class), this::onEntityPacket);
    }

    public int shieldExceptionspam = 0;

    public void onUseAttackNoSlow() {
        //        if (shieldAttack.get() && mc.player.isUsingItem()) {
        //            MovTasks.getNoSlowDown().setPreAttackUseTick();
        //        }
    }

    public void onPreInputTick() {
        if (checkNull()) return;
    }

    public void onShieldSetback(Event<ClientboundSetEntityDataPacket> trackerUpdateS2CPacketEvent) {
        if (trackerUpdateS2CPacketEvent.isCancelled()) {
            return;
        }
        var trackerUpdateS2CPacket = trackerUpdateS2CPacketEvent.context();
        if (shieldPredict.get()
                && mc.player != null
                && trackerUpdateS2CPacket.id() == mc.player.getId()
                && mc.player.isUsingItem()
                && VItem.getInstance().isShield(mc.player.getUseItem())
                && !mc.player.getCooldowns().isOnCooldown(mc.player.getUseItem())) {
            // shield not in cooldown
            // block shield from
            for (var trackerUpdate : trackerUpdateS2CPacket.packedItems()) {
                // the ordinal  of LIVING FLAGS in LivingEntity, may vary with versionsl pls check
                if (trackerUpdate.id() == VDataFlag.ID_LIVING_FLAGS) {
                    byte byteValue = ((Number) trackerUpdate.value()).byteValue();
                    boolean bl = (byteValue & (1 << VDataFlag.USING_ITEM_FLAG_INDEX)) > 0;
                    InteractionHand hand = (byteValue & (1 << VDataFlag.OFFHAND_ACTIVE_FLAG_INDEX)) > 0
                            ? InteractionHand.OFF_HAND
                            : InteractionHand.MAIN_HAND;
                    // cooldown should be ok,
                    // the only position the server disable shield correctly should be cooldown
                    // so we kick it back
                    if (!bl && hand == mc.player.getUsedItemHand()) {
                        // using shield , but banned
                        if (shieldExceptionspam + 4 < Tasks.getTick()) {
                            shieldExceptionspam = Tasks.getTick();
                            logI18NSub("AC", "message.module.combat-extra.block-invalid-shield");
                        }
                        // trackerUpdateS2CPacketEvent.cancel();
                    }
                }
            }
        }
    }

    public void asyncUpdateShieldCooldown(Event<ClientboundCooldownPacket> packetEvent) {
        if (packetEvent.isCancelled()) {
            return;
        }
        ClientboundCooldownPacket packet = packetEvent.context();
        if (packet.duration() > 0) {
            try {
                synchronized (CombatExtra.class) {
                    // async update, synchronize to protect concurrent cooldown update,
                    mc.player.getCooldowns().addCooldown(packet.cooldownGroup(), packet.duration());
                    //                if(mc.player.isUsingItem() && mc.player.getActiveItem().getItem() == shield){
                    //
                    //                }
                    // consume packet
                    packetEvent.cancel();
                }

            } catch (Throwable e) {
                // any exception

            }
        }
    }

    public void onModulePreset(Event<EventContainer<ModulePreset>> event) {
        switch (event.context.getValue()) {
            case HACKING -> {
                range.set(3.0);
                boatAttackRange.set(3.0);
            }
            case AC_GRIM, AC_GRIM_LEGACY -> {
                range.set(0.0);
                boatAttackRange.set(3.0);
            }
            default -> {
                range.set(0.0);
                boatAttackRange.set(0.0);
            }
        }
    }

    public void onMovementPacket(Event<ServerboundMovePlayerPacket> packetEvent) {
        if (packetEvent.isCancelled()) {
            return;
        }
        var access = PlayerMoveC2SPacketAccess.of(packetEvent.context);
        if (access.getCause() != PlayerMoveC2SPacketAccess.Cause.SET_BACK
                && access.getCause() != PlayerMoveC2SPacketAccess.Cause.LEGACY_SNAP) {
            mc.level.entitiesForRendering().forEach(this::tickEntity);
        }
    }

    private void tickEntity(Entity entity) {
        LivingPositionTracker tracker = getTracker(entity);
        if (entity instanceof LivingEntity) {
            tracker.onMovement(maySkipInterpolationTick());
        }
        tracker.advanceRecord(entity);
    }

    public boolean maySkipInterpolationTick() {
        boolean tickReliable = !DisablerManager.INSTANCE.isGrimSelfCheckDisabled()
                && (ViaFabricPlusHooks.isSupportEndTick() || mc.player.isPassenger());
        return !tickReliable;
    }

    public void onClientTickEndPacket() {
        if (ViaFabricPlusHooks.isSupportEndTick() && !PlayerStateManager.INSTANCE.lastTickHasMovement) {
            mc.level.entitiesForRendering().forEach(this::tickEntity);
        }
    }

    public void onTrackedPosition(Event<PosUpdate> event) {
        if (event.context.entity() instanceof LivingEntity living) {
            getTracker(living)
                    .onEntityPos(
                            living,
                            event.context.newPos(),
                            !living.isPassenger() && !ViaFabricPlusHooks.isSupportEndTick());
        }
    }

    public void onEntityPacket(Event<ClientboundMoveEntityPacket> event) {
        ClientboundMoveEntityPacket packet = event.context;
        if (packet.hasPosition() || !packet.hasRotation() || mc.level == null) return;
        if (!(packet.getEntity(mc.level) instanceof LivingEntity living) || living.isLocalInstanceAuthoritative())
            return;
        getTracker(living).onRotationOnly(living, !living.isPassenger() && !ViaFabricPlusHooks.isSupportEndTick());
    }

    /**
     * Records the box of every entity. Entities move one after another in tickEntities, so a box read during the tick
     * depends on when it is read; queries for the current tick use the record instead. It is always read again from the
     * entity in the pre tick (a packet may have teleported it) and right after tickEntities. In between
     * {@link #tickEntity} advances it together with Grim's interpolation.
     *
     * @param ticked whether the entities have already ticked in this client tick
     */
    private void recordEntityBoxes(boolean ticked) {
        if (mc.level == null) return;
        mc.level.entitiesForRendering().forEach(entity -> getTracker(entity).record(entity, ticked));
    }

    private static final String KEY_TRACKER = "slimefunhelper:combat_extra/position_tracker";

    public LivingPositionTracker getTracker(Entity entity) {
        return ((MetadataHolder) entity).getMetadata().getOrPut(this, KEY_TRACKER, LivingPositionTracker::new);
    }

    public static class LivingPositionTracker {
        private InterpolationData oldPacketLocation;
        private InterpolationData newPacketLocation;
        private Vec3 trackedPosition;

        @Nullable
        private EntityRecord record;

        private void record(Entity entity, boolean ticked) {
            record = EntityRecord.of(entity, ticked);
        }

        /**
         * Moves the record on to where the entity will be after its own tick, for the time between the movement packet
         * and the next record. An entity ticks once per client tick, no matter how many movement packets are sent.
         */
        private void advanceRecord(Entity entity) {
            EntityRecord current = record;
            if (current == null || current.tick() != Tasks.getTick() || current.ticked()) return;
            // passengers are placed by their vehicle
            record = (entity.isPassenger() ? current : current.next(entity)).asTicked();
        }

        /** The state recorded in this tick; the live one for an entity that appeared after the record was taken. */
        private EntityRecord current(Entity entity) {
            EntityRecord current = record;
            return current != null && current.tick() == Tasks.getTick() ? current : EntityRecord.of(entity, false);
        }

        /** The entity's box of the current tick, no matter whether the entity has already ticked. */
        public AABB getCurrentBox(Entity entity) {
            return current(entity).box();
        }

        /** The box after {@code ticksLater} more steps of the vanilla client interpolation. */
        public AABB getVanillaInterpolatedBox(Entity entity, int ticksLater) {
            EntityRecord current = current(entity);
            for (int i = 0; i < ticksLater; i++) {
                current = current.next(entity);
            }
            return current.box();
        }

        private static boolean hasNoInterpolator(LivingEntity entity) {
            //#if MC >= 260300
            //$$ return entity.getInterpolation() == InterpolationHandler.NO_OP;
            //#else
            return entity.getInterpolation() == null;
            //#endif
        }

        public void onEntityPos(LivingEntity entity, Vec3 pos, boolean maySkipTick) {
            boolean instant = hasNoInterpolator(entity);
            int interpolationSteps = instant ? 1 : 3;
            if (instant) {
                trackedPosition = pos;
                oldPacketLocation = null;
                newPacketLocation = new InterpolationData(pos, interpolationSteps, false);
                return;
            }
            if (trackedPosition == null || newPacketLocation == null) {
                trackedPosition = pos;
                oldPacketLocation = null;
                newPacketLocation = new InterpolationData(this.trackedPosition, interpolationSteps, maySkipTick);
            } else {
                trackedPosition = pos;
                oldPacketLocation = newPacketLocation;
                newPacketLocation = new InterpolationData(
                        oldPacketLocation.possiblePositions(), trackedPosition, interpolationSteps, maySkipTick);
                PostManager.INSTANCE.addNextTransactionAction((ch) -> oldPacketLocation = null);
            }
        }

        public void onRotationOnly(LivingEntity entity, boolean maySkipTick) {
            if (hasNoInterpolator(entity) || trackedPosition == null || newPacketLocation == null) return;
            SupportVersion protocol = ViaFabricPlusHooks.getInstance().getCurrentVersion();
            oldPacketLocation = newPacketLocation;
            AABB possible = oldPacketLocation.possiblePositions();
            boolean freeze = (protocol.isHigherOrEqualTo(21, 5) && protocol.isLowerOrEqualTo(21, 8))
                    || (protocol.isHigherOrEqualTo(15, 1) && protocol.isLowerOrEqualTo(20, 1));
            newPacketLocation = freeze
                    ? InterpolationData.frozen(possible)
                    : new InterpolationData(possible, trackedPosition, 3, maySkipTick);
            PostManager.INSTANCE.addNextTransactionAction((ch) -> oldPacketLocation = null);
        }

        // 傻逼grim又发力了。依旧跳刻大法
        public void onMovement(boolean maySkipTick) {
            if (newPacketLocation == null) return;
            step(oldPacketLocation, newPacketLocation, maySkipTick);
        }

        private static void step(
                @Nullable InterpolationData oldLocation, InterpolationData newLocation, boolean maySkipTick) {
            if (!maySkipTick) {
                // every tick is known: exactly one step
                newLocation.step(true, false);
                return;
            }
            newLocation.step(oldLocation == null, true);
            if (oldLocation != null) {
                oldLocation.step(true, true);
                newLocation.includePossibleStartingRange(oldLocation.possiblePositions());
            }
        }

        public AABB getInteractBox(Entity entity) {
            return getInteractBox(entity, 0, CombatExtra.INSTANCE.maySkipInterpolationTick());
        }

        /**
         * With reliable ticks (1.21.2+, stepped by movement packets and CLIENT_TICK_END) the box of a single moment.
         * Otherwise (stepped by movement packets only) everything from the current step to the end of the interpolation,
         * united with the client's box so that the entity is always covered, even when the range is wrong.
         */
        private AABB getInteractBox(Entity entity, int ticksLater, boolean maySkipTick) {
            // 傻逼grim为什么会想到能用这种纯比操作来检测reach。不检测interpolate反而将所有可行box直接取轴线交集吗
            AABB positions = getPossiblePositions(ticksLater, maySkipTick);
            if (positions == null) return getVanillaInterpolatedBox(entity, ticksLater);
            AABB box = expand(positions, entity);
            return maySkipTick ? box.minmax(getVanillaInterpolatedBox(entity, ticksLater)) : box;
        }

        // 交互盒与插值盒是同一份计算，保留两个名字以兼容既有调用点。
        public AABB getNextInteractBox(Entity entity, int ticksLater, boolean maySkipTick) {
            return getNextInterpolatedBox(entity, ticksLater, maySkipTick);
        }

        public AABB getNextInterpolatedBox(Entity entity, int ticksLater, boolean maySkipTick) {
            return getInteractBox(entity, Math.max(ticksLater, 0), maySkipTick);
        }

        public Vec3 getNextInterpolatedPosition(Entity entity, int ticksLater, boolean maySkipTick) {
            if (ticksLater <= 0) return current(entity).pos();
            if (newPacketLocation == null) {
                Vec3 tracked = entity.trackingPosition();
                return tracked.equals(Vec3.ZERO) ? current(entity).pos() : tracked;
            }
            return getNextInterpolatedBox(entity, ticksLater, maySkipTick)
                    .getCenter()
                    .subtract(0.0, entity.dimensions.height() / 2.0, 0.0);
        }

        /**
         * The positions Grim considers possible after {@code ticksLater} more movement packets (0 for now), without the
         * client's own box. Null before the first position update.
         */
        @Nullable
        public AABB getPossiblePositions(int ticksLater, boolean maySkipTick) {
            if (newPacketLocation == null) return null;
            InterpolationData predictedOld = oldPacketLocation == null ? null : oldPacketLocation.copy();
            InterpolationData predictedNew = newPacketLocation.copy();
            for (int i = 0; i < ticksLater; i++) {
                step(predictedOld, predictedNew, maySkipTick);
            }

            AABB positions = predictedNew.possiblePositions();
            return predictedOld == null || !maySkipTick ? positions : positions.minmax(predictedOld.possiblePositions());
        }

        private AABB expand(AABB box, Entity entity) {
            return box.inflate(entity.dimensions.width() / 2, 0, entity.dimensions.width() / 2)
                    .expandTowards(0, entity.dimensions.height(), 0);
        }
    }

    /**
     * An entity's position, box and pending vanilla interpolation (lerpTarget is null when there is none).
     *
     * @param ticked whether this is the state after the entity's own tick
     */
    private record EntityRecord(
            int tick,
            boolean ticked,
            Vec3 pos,
            AABB box,
            int lerpSteps,
            @Nullable Vec3 lerpTarget,
            @Nullable Vec3 lerpLastPos) {
        private static EntityRecord of(Entity entity, boolean ticked) {
            InterpolationHandler interpolator = entity.getInterpolation();
            boolean lerping = interpolator != null && interpolator.hasActiveInterpolation();
            //#if MC >= 260300
            //$$ int lerpSteps = 0;
            //$$ Vec3 lerpTarget = null;
            //$$ Vec3 lerpLastPos = null;
            //$$ if (lerping) {
            //$$     lerpTarget = interpolator.target() == null ? null : interpolator.target().position();
            //$$     if (interpolator instanceof net.minecraft.world.entity.LinearInterpolationHandler linear) {
            //$$         lerpSteps = linear.interpolationData.remainingSteps;
            //$$         lerpLastPos = linear.lastPositionAndRotation.position();
            //$$     } else if (interpolator instanceof net.minecraft.world.entity.SteppedInterpolationHandler stepped) {
            //$$         lerpSteps = Math.max(1, (int) Math.ceil(stepped.interpolationData.remainingTicks));
            //$$         lerpLastPos = stepped.lastPositionAndRotation.position();
            //$$     }
            //$$ }
            //#else
            int lerpSteps = lerping ? interpolator.interpolationData.steps : 0;
            Vec3 lerpTarget = lerping ? interpolator.position() : null;
            Vec3 lerpLastPos = lerping ? interpolator.previousTickPosition : null;
            //#endif
            return new EntityRecord(
                    Tasks.getTick(),
                    ticked,
                    entity.position(),
                    entity.getBoundingBox(),
                    lerpSteps,
                    lerpTarget,
                    lerpLastPos);
        }

        /** The position part of {@link InterpolationHandler#tick}. */
        private EntityRecord next(Entity entity) {
            if (lerpTarget == null || lerpSteps <= 0) return this;
            Vec3 target = lerpTarget;
            if (lerpLastPos != null) {
                Vec3 delta = pos.subtract(lerpLastPos);
                if (!delta.equals(Vec3.ZERO)
                        && entity.level()
                                .noCollision(entity, entity.dimensions.makeBoundingBox(target.add(delta)))) {
                    target = target.add(delta);
                }
            }
            Vec3 next = pos.lerp(target, 1.0 / lerpSteps);
            return new EntityRecord(tick, ticked, next, box.move(next.subtract(pos)), lerpSteps - 1, target, next);
        }

        private EntityRecord asTicked() {
            return new EntityRecord(tick, true, pos, box, lerpSteps, lerpTarget, lerpLastPos);
        }
    }

    public static final class InterpolationData {
        private final int steps;
        private final Vec3 target;
        private AABB startRange;
        private boolean frozen;
        private int lowStep;
        private int highStep;

        public InterpolationData(Vec3 stable, int steps, boolean maySkipTicks) {
            this.steps = steps;
            this.target = stable;
            this.startRange = new AABB(stable, stable);
            this.lowStep = 0;
            this.highStep = maySkipTicks ? steps : 0;
        }

        public InterpolationData(AABB startRange, Vec3 target, int steps, boolean maySkipTicks) {
            this.startRange = startRange;
            this.target = target;
            this.steps = steps;
            this.lowStep = 0;
            this.highStep = maySkipTicks ? steps : 0;
        }

        public static InterpolationData frozen(AABB location) {
            InterpolationData data = new InterpolationData(location, location.getCenter(), 1, false);
            data.frozen = true;
            return data;
        }

        public AABB possiblePositions() {
            return interpolate(lowStep).minmax(interpolate(highStep));
        }

        private AABB interpolate(int step) {
            double t = (double) step / steps;
            return new AABB(
                    lerp(startRange.minX, target.x, t),
                    lerp(startRange.minY, target.y, t),
                    lerp(startRange.minZ, target.z, t),
                    lerp(startRange.maxX, target.x, t),
                    lerp(startRange.maxY, target.y, t),
                    lerp(startRange.maxZ, target.z, t));
        }

        public void step(boolean increase, boolean maySkipTick) {
            if (frozen) return;
            if (maySkipTick) this.highStep = steps;
            if (increase) {
                lowStep = Math.min(lowStep + 1, steps);
            }
            this.highStep = Math.min(highStep + 1, steps);
        }

        public void includePossibleStartingRange(AABB previousRange) {
            startRange = startRange.minmax(previousRange);
        }

        private InterpolationData copy() {
            InterpolationData copy = new InterpolationData(startRange, target, steps, false);
            copy.frozen = frozen;
            copy.lowStep = lowStep;
            copy.highStep = highStep;
            return copy;
        }

        private static double lerp(double from, double to, double t) {
            return from + (to - from) * t;
        }
    }
}
