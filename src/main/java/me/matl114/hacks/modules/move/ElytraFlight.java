package me.matl114.hacks.modules.move;

import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.channels.EventChannel;
import me.matl114.events.impl.EventContainer;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.modules.combat.ElytraBot;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.ElytraMotion;
import me.matl114.hacks.utils.move.ElytraOptimizeUtils;
import me.matl114.hacks.utils.tasks.PressExecutor;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.MathUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public class ElytraFlight extends BaseModule implements LegalMovementManager.MovementModifier {
    public static ElytraFlight INSTANCE;

    @Getter
    private static final EventChannel<ElytraMotion> flightMotion = new EventChannel<>();
    public final ModulePath elytra = makePath(Configs.MOV_CONFIG, "elytra");
    public final ModulePath simpleFlightControl = elytra.add("simple-flight-control");
    public final ModulePath customFireworks = elytra.add("custom-fireworks");

    public FlagRef enable =
            flagBuilder(simpleFlightControl.add("enable-control")).build();

    public KeyBindRef hotkey = moduleEntry(
                    simpleFlightControl.add("enable-control-hotkey"),
                    new MultiKeyBind(),
                    simpleFlightControl.add("enable-control"),
                    moduleMeta(() -> this.controlMode))
            .build();

    public final DoubleRef packetMotion = builder(simpleFlightControl.add("motion-amount"), DoubleRef.TYPE)
            .defaultValue(1.7)
            .validator(Configs.doubleRange(0.0, 1000.0))
            .build();

    public final EnumRef<ElytraExtra.MotionMode> motionMode = builder(
                    simpleFlightControl.add("motion-mode"), ElytraExtra.MotionMode.class)
            .defaultValue(ElytraExtra.MotionMode.VOID)
            .build();

    public final IntRef fireworksRotationLastingTicks = builder(
                    simpleFlightControl.add("firework-rotation-last-ticks"), Integer.class)
            .defaultValue(3)
            .validator(Configs.intRange(0, 10))
            .show(() -> motionMode.get().isIn(ElytraExtra.MotionMode.FIRE_WORKS))
            .build();

    public final FlagRef rotateWhenVoid = builder(simpleFlightControl.add("rotate-when-void-motion"), Boolean.class)
            .defaultValue(true)
            .show(() -> motionMode.get().isIn(ElytraExtra.MotionMode.VOID))
            .build();

    public final EnumRef<Mode> controlMode = builder(simpleFlightControl.add("flight-mode"), Mode.class)
            .defaultValue(Mode.CONTROL)
            .build();

    public final KeyBindRef motionToggle = hotkey(simpleFlightControl.add("flight-toggle"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::toggleMode))
            .build();

    public final FlagRef useFloatingUtils =
            flagBuilder(simpleFlightControl.add("use-floating-utils")).build();
    public final FlagRef freezeWhenSetup = flagBuilder(simpleFlightControl.add("floating-when-set-up-fireworks"))
            .build();
    public final FlagRef horizontalFlyNoGravity = builder(
                    simpleFlightControl.add("horizontal-no-gravity"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef pauseWhenAccelerate = builder(simpleFlightControl.add("pause-when-accelerate"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef landAutoClose =
            flagBuilder(simpleFlightControl.add("land-auto-close")).build();

    public final NBTRef<OptionalPrimitive<Integer>> takeOffOptimize = builder(
                    simpleFlightControl.add("hold-jump-takeoff-ticks"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 10))
            .build();

    public final NBTRef<OptionalPrimitive<Double>> overridePullupAngle = builder(
                    simpleFlightControl.add("override-pullup-angle"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 45.0D))
            .validator(s -> s.getValue() > 0 && s.getValue() < 90)
            .show(() -> this.controlMode.get().isIn(Mode.CONTROL))
            .build();

    public final NBTRef<OptionalPrimitive<Double>> overrideDownwardAngle = builder(
                    simpleFlightControl.add("override-downward-angle"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 45.0D))
            .validator(s -> s.getValue() > 0 && s.getValue() < 90)
            .show(() -> this.controlMode.get().isIn(Mode.CONTROL))
            .build();

    public final NBTRef<OptionalPrimitive<Double>> overrideHorizontalFlyAngle = builder(
                    simpleFlightControl.add("override-horizontal-fly-angle"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 0.1))
            .validator(s -> s.getValue() > -90 && s.getValue() < 90)
            .show(() -> this.controlMode.get().isIn(Mode.CONTROL))
            .build();

    public final FlagRef autoRescaleBestClimbingSpeed = flagBuilder(
                    simpleFlightControl.add("use-auto-rescale-best-climbing-speed"))
            .build();

    public final EnumRef<ElytraExtra.Al> fireworkAl = builder(
                    simpleFlightControl.add("firework-al"), ElytraExtra.Al.class)
            .defaultValue(ElytraExtra.Al.VANILLA)
            .build();

    public final FlagRef autoPullupModeWhenPressBlankOnly = flagBuilder(
                    simpleFlightControl.add("auto-pull-up-mode-when-press-blank-only"))
            .build();

    boolean currentTakeOff = false;

    public final ModulePath autoFlyModule = simpleFlightControl.add("auto-fly");
    public final FlagRef autoFly = flagBuilder(autoFlyModule.addEnable()).build();

    public final KeyBindRef autoFlyKey = toggleHotkey(
                    autoFlyModule.addHotkey(), new MultiKeyBind(), autoFlyModule.addEnable())
            .build();

    public final FlagRef autoFlyAutoJumpOff =
            flagBuilder(autoFlyModule.add("auto-fly-auto-jump-off")).build();

    public final FlagRef autoFlyLandAutoClose =
            flagBuilder(autoFlyModule.add("auto-fly-land-auto-close")).build();

    private static LegalMovementManager.DelegateMovementModifier instance;

    public ElytraFlight() {
        super("ElytraFlight");
        MovementManager.registerMovementPipeline(this);
        bindFlag(enable);
        INSTANCE = this;
    }

    @Override
    public int priority() {
        return PRIORITY_COMMON;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onPresetLoad);
        registerListener(Listener.getPreGameTick(), this::onPreGameTick);
    }

    private void onPreGameTick() {
        if (shouldControlFlight() && PlayerInputUtils.of(mc.options).hasMovementControl()) {
            if (motionMode.get().isIn(ElytraExtra.MotionMode.FIRE_WORKS)) {
                if (ElytraExtra.INSTANCE.canFireworkControlMotion(fireworksRotationLastingTicks.get())) {
                    RotationManager.INSTANCE.request(RotationManager.EMPTY);
                }
            } else if (motionMode.get().isIn(ElytraExtra.MotionMode.VOID)) {
                RotationManager.INSTANCE.request(RotationManager.EMPTY);
            }
        }
    }

    public boolean toggleMode() {
        controlMode.next();
        logI18N("message.module.elytra-flight.mode-switch", controlMode.get().getDisplay());
        return false;
    }

    public boolean shouldControlFlight() {
        return enable.get() || (ElytraBot.INSTANCE.canControlFlight());
    }

    public boolean shouldFlyRocketOnFirstOff() {
        if (shouldControlFlight()) {
            if (autoFly.get()) return true;
            if (PlayerInputUtils.of(mc.options).hasMovementControl()) return true;
            return !useFloatingUtils.get();
        } else {
            return false;
        }
    }

    PressExecutor holdJump = new PressExecutor();

    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        if (player.isFallFlying()) {
            currentTakeOff = true;
        }
        if (mc.options.keyJump.isDown()) {
            holdJump.press();
        }
        if (shouldControlFlight()) {
            if (!player.isFallFlying()
                    && takeOffOptimize.get().isPresent()
                    && holdJump.canRun(takeOffOptimize.get().getValue())) {
                if (!mc.player.onGround() && mc.player.tryToStartFallFlying()) {
                    ElytraExtra.INSTANCE.tryStartFallFlying();
                }
            }
            if (player.isFallFlying()) {
                if (pauseWhenAccelerate.get()
                        && MovTasks.getElytraGrimAccelerate().enable.get()) {
                    // GrimAccelerate on
                    // close
                    return;
                }
                ElytraExtra.Al algorithm = fireworkAl.get();
                Vec3 controlMotion;
                boolean shouldControl = false;
                double motionAmount = this.packetMotion.get();
                boolean shouldCheckRocket = false;
                boolean shouldControlRotation = false;
                PlayerInputUtils.Input input = PlayerInputUtils.of(mc.options);
                Vec2 motionRotation;
                switch (controlMode.get()) {
                    case CONTROL -> {
                        boolean packetMotion = true;

                        Vec3 movementInput =
                                new Vec3(input.sidewaysSpeed(), input.upwardSpeed(), input.forwardSpeed());
                        if (movementInput.horizontalDistance() < 1E-2
                                && movementInput.y > 0.5
                                && autoPullupModeWhenPressBlankOnly.get()) {
                            algorithm = ElytraOptimizeUtils.getPullupOnlyAl(algorithm);
                            movementInput = new Vec3(0, movementInput.y, 1);
                        }
                        Vec2 rotation = EntityUtils.movementInputToRotation(movementInput, player.getYRot());
                        motionRotation = rotation;
                        if (autoRescaleBestClimbingSpeed.get()) {
                            if (movementInput.y > 0 && rotation.x < 0 && rotation.x > -60) {
                                Vec2 best =
                                        ElytraOptimizeUtils.calculateBestPullupSpeed(rotation.x, rotation.y, algorithm);
                                motionRotation = best;
                            } else if (movementInput.y < 0 && rotation.x > 0 && rotation.x < 60) {
                                Vec2 best = ElytraOptimizeUtils.calculateBestDownForwardSpeed(
                                        rotation.x, rotation.y, algorithm, false, true);
                                motionRotation = best;
                            }
                        }
                        if (movementInput.horizontalDistanceSqr() > 0.0D) {
                            if (movementInput.y > 0) {
                                if (overridePullupAngle.get().isPresent()) {
                                    double angle = overridePullupAngle.get().getValue();
                                    motionRotation = new Vec2((float) -angle, motionRotation.y);
                                }
                            } else if (movementInput.y < 0) {
                                if (overrideDownwardAngle.get().isPresent()) {
                                    double angle = overrideDownwardAngle.get().getValue();
                                    motionRotation = new Vec2((float) angle, motionRotation.y);
                                }
                            } else {
                                if (overrideHorizontalFlyAngle.get().isPresent()) {
                                    double angle =
                                            overrideHorizontalFlyAngle.get().getValue();
                                    motionRotation = new Vec2((float) angle, motionRotation.y);
                                }
                            }
                        }

                        if (motionMode.get() == ElytraExtra.MotionMode.FIRE_WORKS) {
                            packetMotion = false;
                            shouldCheckRocket = true;
                            if (MovTasks.getElytraExtra().canFireworkControlMotion()) {
                                packetMotion = true;
                            }
                            if (ElytraExtra.INSTANCE.canFireworkControlMotion(fireworksRotationLastingTicks.get())) {
                                shouldControlRotation = true;
                            }
                        } else if (motionMode.get() == ElytraExtra.MotionMode.VOID) {
                            if (rotateWhenVoid.get()) {
                                shouldControlRotation = true;
                            }
                        }
                        controlMotion = EntityUtils.pitchYawToRotation(motionRotation.x, motionRotation.y)
                                .scale(movementInput.length())
                                .normalize();
                        if (packetMotion) {
                            shouldControl = true;
                        }
                    }
                    case ROTATION -> {
                        // todo
                        boolean packetMotion = true;
                        Vec3 velocity = EntityUtils.lookCoordToPos(
                                player.getXRot(), player.getYRot(), input.sidewaysSpeed(), 0, input.forwardSpeed());
                        Vec3 movementInput =
                                new Vec3(input.sidewaysSpeed(), input.upwardSpeed(), input.forwardSpeed());

                        if (movementInput.horizontalDistance() < 1E-2
                                && movementInput.y > 0.5
                                && autoPullupModeWhenPressBlankOnly.get()) {
                            algorithm = ElytraOptimizeUtils.getPullupOnlyAl(algorithm);
                        }
                        Vec3 vertical = new Vec3(0, input.upwardSpeed(), 0);
                        velocity = velocity.add(vertical);
                        if (velocity.horizontalDistance() < 1E-12) {
                            motionRotation =
                                    new Vec2(EntityUtils.rotationToPitch(velocity.normalize()), mc.player.getYRot());
                        } else {
                            motionRotation = EntityUtils.rotationToPitchYaw(velocity.normalize());
                        }
                        if (input.upwardSpeed() > 0 && velocity.y > 0 && autoRescaleBestClimbingSpeed.get()) {
                            Vec2 best = ElytraOptimizeUtils.calculateBestPullupSpeed(
                                    motionRotation.x, motionRotation.y, algorithm);
                            motionRotation = best;
                            velocity = EntityUtils.pitchYawToRotation(best.x, best.y)
                                    .scale(velocity.length());
                        }

                        if (motionMode.get() == ElytraExtra.MotionMode.FIRE_WORKS) {
                            packetMotion = false;
                            shouldCheckRocket = true;
                            if (MovTasks.getElytraExtra().canFireworkControlMotion()) {
                                packetMotion = true;
                            }
                            if (ElytraExtra.INSTANCE.canFireworkControlMotion(fireworksRotationLastingTicks.get())) {
                                shouldControlRotation = true;
                            }
                        } else if (motionMode.get() == ElytraExtra.MotionMode.VOID) {
                            if (rotateWhenVoid.get()) {
                                shouldControlRotation = true;
                            }
                        }
                        controlMotion = velocity;
                        if (packetMotion) {
                            shouldControl = true;
                        }
                    }
                    default -> {
                        controlMotion = new Vec3(0, 0, 0);
                        motionRotation = new Vec2(mc.player.getXRot(), mc.player.getYRot());
                    }
                }
                if (controlMotion.lengthSqr() < 1E-6 && autoFly.get()) {
                    controlMotion = mc.player.getLookAngle();
                }
                Vec3 wayVector = controlMotion.normalize();

                Vec3 realVector0 = wayVector.scale(motionAmount);
                // add custom elytra event for bot to control elytra
                ElytraMotion motion = new ElytraMotion(algorithm, motionRotation, realVector0.length(), motionAmount);
                // VANILLA has no velocity override to cancel gravity: level flight instead tilts the pitch so that the
                // next firework tick (current velocity -> glide -> firework boosts) leaves no vertical velocity
                if (motion.algorithm() == ElytraExtra.Al.VANILLA
                        && horizontalFlyNoGravity.get()
                        && Math.abs(motion.pitch()) <= 1e-1
                        && motion.speed() > 1e-3
                        && !player.onGround()
                        && ElytraExtra.INSTANCE.canFireworkControlMotion()) {
                    // canFireworkControlMotion: at least one firework boosts the next tick
                    int fireworkCount = Math.max(1, ElytraExtra.INSTANCE.getAttachedFireworkCount(-1));
                    motion.pitch(ElytraOptimizeUtils.calculateNoGravityFireworkPitch(
                            player,
                            player.getDeltaMovement(),
                            motion.pitch(),
                            motion.yaw(),
                            fireworkCount,
                            !player.isNoGravity(),
                            Tasks.getTick() + 1));
                }
                float pitchBeforeFlightMotion = motion.pitch();
                float yawBeforeFlightMotion = motion.yaw();
                flightMotion.broadcast(motion);
                boolean flightMotionChangedRotation =
                        motion.pitch() != pitchBeforeFlightMotion || motion.yaw() != yawBeforeFlightMotion;

                // add FloatingUtils
                if (FloatingUtils.INSTANCE.workGrimFloatingThisTick()) {
                    motion.speed(0);
                    shouldControl = true;
                    shouldCheckRocket = false;
                    shouldControlRotation = false;
                } else if (useFloatingUtils.get() && motion.speed() < 1E-4) {
                    // speed == 0: switch to FloatingUtils immediately, even while a firework can still control motion
                    if (ElytraExtra.INSTANCE.shouldApplyOnGroundFly()
                            && PlayerStateManager.INSTANCE.lastHasGroundSupport) {
                        shouldControl = true;
                        shouldCheckRocket = false;
                    } else {
                        motion.speed(0);
                        FloatingUtils.INSTANCE.setGrimFloatingTick(true);
                        shouldControl = true;
                        shouldCheckRocket = false;
                        shouldControlRotation = false;
                    }
                }
                // ground check
                if (ElytraExtra.INSTANCE.shouldApplyOnGroundFly()
                        && PlayerStateManager.INSTANCE.lastHasGroundSupport
                        && motion.pitch() > 0) {
                    motion.pitch(0);
                }
                boolean shouldRotate = shouldControlRotation
                        && motion.speed() > 1e-3
                        && (motionMode.get() != ElytraExtra.MotionMode.VOID || flightMotionChangedRotation);
                var requestedRotation = shouldRotate
                        ? new me.matl114.hacks.utils.move.Rotation(
                                motion.pitch(), Math.abs(motion.pitch()) == 90.0F ? null : motion.yaw())
                        : me.matl114.hacks.utils.move.Rotation.EMPTY;
                if (shouldControl) {
                    boolean noGravity = (Math.abs(motion.pitch()) <= 1e-1
                                    && horizontalFlyNoGravity.get()
                                    && !mc.player.onGround())
                            || motion.speed() <= 1e-3;
                    if (motionMode.get() == ElytraExtra.MotionMode.VOID) {
                        var requestedMotion = motion.movement();
                        RotationManager.INSTANCE.push(RotationManager.ofDirection(
                                        me.matl114.hacks.utils.move.Rotation.EMPTY)
                                .priority(Integer.MAX_VALUE)
                                .preTick((rotation, player2, matchRaycast) -> player2.setDeltaMovement(requestedMotion)));
                    } else {
                        ElytraExtra.INSTANCE.pushAxisLimitTask(motion.algorithm(), motion.movement(), !noGravity);
                    }
                } else if (!shouldRotate
                        && freezeWhenSetup.get()
                        && PlayerStateManager.INSTANCE.lastKnownMovementSpeed.length() < 1E-8
                        && shouldCheckRocket
                        && MathUtils.getOccupiedBlockPositions(
                                        mc.player.getBoundingBox().inflate(5, 5, 5))
                                .stream()
                                .allMatch(s -> {
                                    BlockState nearState = mc.level.getBlockState(s);
                                    return nearState.isAir() || nearState.liquid();
                                })) {
                    FloatingUtils.INSTANCE.setGrimFloatingTick(true);
                }
                if (shouldRotate) {
                    // VOID rotation is optional: only use priority -1 when flightMotion changes its angles.
                    RotationManager.INSTANCE.push(RotationManager.ofDirection(requestedRotation)
                            .priority(motionMode.get() == ElytraExtra.MotionMode.VOID ? -1 : Integer.MIN_VALUE + 1));
                    if (motionMode.get() == ElytraExtra.MotionMode.VOID || !shouldControl) {
                        ElytraExtra.INSTANCE.pushAxisLimitTask(ElytraExtra.Al.MOTION, null, false);
                    }
                }
                if (shouldControl || shouldControlRotation) {
                    PlayerInputManager.INSTANCE.addSneakModifier(0, false, 0);
                }
                if (shouldCheckRocket) {
                    RotationManager.INSTANCE.push(
                            RotationManager.ofDirection(me.matl114.hacks.utils.move.Rotation.EMPTY)
                                    .priority(Integer.MAX_VALUE)
                                    .preTick((rotation, player2, matchRaycast) -> MovTasks.getElytraExtra()
                                            .launchFirework(player2.getXRot(), player2.getYRot())));
                }
            } else {
                if (autoFly.get() && autoFlyAutoJumpOff.get()) {
                    ElytraExtra.INSTANCE.autoTakeoff();
                }
            }
        }
        if (currentTakeOff && !mc.player.isFallFlying() && mc.player.onGround()) {
            if (enable.get() && landAutoClose.get()) {
                HotKeyUtils.wrapFlagAsToggle(
                                simpleFlightControl.add("enable-control").toPath(), enable)
                        .run();
            }
            if (autoFly.get() && autoFlyLandAutoClose.get()) {
                HotKeyUtils.wrapFlagAsToggle(simpleFlightControl.add("auto-fly").toPath(), autoFly)
                        .run();
            }
            currentTakeOff = false;
        }
    }

    public void onPresetLoad(Event<EventContainer<ModulePreset>> presetEvent) {
        if (presetEvent.context().getValue().isOptionPreset()) return;
        switch (presetEvent.context.getValue()) {
            case HACKING, VANILLA, AC_COMMON -> {
                motionMode.set(ElytraExtra.MotionMode.VOID);
            }
            case AC_VULCAN -> {
                motionMode.set(ElytraExtra.MotionMode.VOID);
                if (packetMotion.get() > 2.5F) {
                    packetMotion.set(2.5F);
                }
            }
            case AC_GRIM_LEGACY, AC_GRIM, AC_MATRIX -> {
                motionMode.set(ElytraExtra.MotionMode.FIRE_WORKS);
            }
        }
    }

    public enum Mode implements ConfigEnum {
        CONTROL,
        ROTATION;

        @Override
        public String getConfigEnumType() {
            return "elytramode";
        }
    }
}
