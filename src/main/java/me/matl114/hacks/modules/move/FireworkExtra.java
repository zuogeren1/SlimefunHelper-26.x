package me.matl114.hacks.modules.move;

import java.util.function.DoubleSupplier;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.move.ElytraMotion;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.input.MultiKeyBind;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;

public class FireworkExtra extends BaseModule {
    public static FireworkExtra INSTANCE;

    public FireworkExtra() {
        super("FireworkExtra");
        INSTANCE = this;
    }

    public final ModulePath fireworkBox = makePath(Configs.MOV_CONFIG, "elytra").add("firework-box");

    public final FlagRef fireworkBoxEnabled =
            flagBuilder(fireworkBox.addEnable(), true).build();

    public final ModulePath fireworkVelocity =
            makePath(Configs.MOV_CONFIG, "elytra").add("firework-velocity");

    public final FlagRef fireworkVelocityEnable =
            flagBuilder(fireworkVelocity.addEnable()).build();

    public final DoubleRef autoRescaleAmount = doubleBuilder(fireworkBox.add("auto-rescale-firework-amount"))
            .defaultValue(1.69D)
            .validator(Configs.doubleRange(0.0D, Double.MAX_VALUE))
            .show(fireworkBoxEnabled::get)
            .build();

    public final DoubleRef autoRescaleThreshold = doubleBuilder(
                    fireworkBox.add("auto-rescale-firework-anti-lag-threshold"))
            .defaultValue(0.002)
            .show(fireworkBoxEnabled::get)
            .build();

    public final FlagRef fireworkSpeedLimitWeb = flagBuilder(fireworkBox.add("firwork-speed-limit-web"), true)
            .show(fireworkBoxEnabled::get)
            .build();

    public final NBTRef<OptionalPrimitive<Double>> fireworkSpeedLimitUp = builder(
                    fireworkBox.add("firework-speed-limit-up"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 5.0D))
            .show(fireworkBoxEnabled::get)
            .build();

    public final NBTRef<OptionalPrimitive<Double>> fireworkSpeedLimitDown = builder(
                    fireworkBox.add("firework-speed-limit-down"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 5.0D))
            .show(fireworkBoxEnabled::get)
            .build();

    /** Rescale cap of the V3-V5 algorithms; without the firework box there is no cap. */
    public double getAutoRescaleAmount() {
        return fireworkBoxEnabled.get() ? autoRescaleAmount.get() : Double.MAX_VALUE;
    }

    /** Anti-lag margin of the rescale algorithms; without the firework box there is no margin. */
    public double getAutoRescaleThreshold() {
        return fireworkBoxEnabled.get() ? autoRescaleThreshold.get() : 0.0D;
    }

    /** Total speed limit while rising ({@code up}) or falling; none without the firework box. */
    public boolean hasFireworkSpeedLimit(boolean up) {
        return fireworkBoxEnabled.get() && (up ? fireworkSpeedLimitUp.get() : fireworkSpeedLimitDown.get()).isPresent();
    }

    public final ModulePath rocketBoostGroup =
            makePath(Configs.MOV_CONFIG, "elytra").add("custom-fireworks");

    public final FlagRef rocketBoost =
            flagBuilder(rocketBoostGroup.add("firework-boost-enable")).build();

    public final KeyBindRef rocketBoostHotkey = toggleHotkey(
                    rocketBoostGroup.add("firework-boost-hotkey"),
                    new MultiKeyBind(),
                    rocketBoostGroup.add("firework-boost-enable"))
            .build();

    public final DoubleRef rocketBoostSpeed = doubleBuilder(rocketBoostGroup.add("firework-boost-speed"))
            .defaultValue(1.7D)
            .validator(Configs.doubleRange(0.0d, 10000.0D))
            .build();

    public final EnumRef<ElytraExtra.Al> fireworkBoostAl = builder(
                    rocketBoostGroup.add("firework-boost-al"), ElytraExtra.Al.class)
            .defaultValue(ElytraExtra.Al.VANILLA)
            .build();

    public final FlagRef flyRocketOnFirstOff =
            flagBuilder(rocketBoostGroup.add("fly-rocket-on-first-off")).build();

    public final KeyBindRef flyRocketOnFirstOffHotkey = toggleHotkey(
                    rocketBoostGroup.add("fly-rocket-on-first-off-hotkey"),
                    new MultiKeyBind(),
                    rocketBoostGroup.add("fly-rocket-on-first-off"))
            .build();

    public final KeyBindRef clickRocket = hotkey(rocketBoostGroup.add("click-firework-use"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(() -> ElytraExtra.INSTANCE.clickRocket()))
            .build();

    public final FlagRef noEnoughFireworksNotify =
            flagBuilder(rocketBoostGroup.add("log-no-fireworks")).build();

    public final ModulePath fireworkLaunch =
            makePath(Configs.MOV_CONFIG, "elytra").add("firework-launch");

    public final DoubleRef fireworkMaxTicks = doubleBuilder(fireworkLaunch.add("firework-max-delay-multiply-vanilla"))
            .defaultValue(20.0D)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .build();

    public final FlagRef offHand = builder(fireworkLaunch.add("firework-offhand"), Boolean.class)
            .defaultValue(true)
            .build();

    /** Cooldown of the vanilla firework launches, scaled by {@link #fireworkMaxTicks}. */
    public final FireworkTimer timerVanilla = new FireworkTimer(() -> fireworkMaxTicks.get());

    public final ModulePath fireworkLag = makePath(Configs.MOV_CONFIG, "elytra").add("firework-lag-delay");

    public final FlagRef fireworksLagDelay =
            flagBuilder(fireworkLag.addEnable()).build();

    public final KeyBindRef fireworkLagHotkey = toggleHotkey(
                    fireworkLag.addHotkey(), new MultiKeyBind(), fireworkLag.addEnable())
            .build();

    public final IntRef fireworksDelayMS = builder(fireworkLag.add("delay-ms"), Integer.class)
            .defaultValue(500)
            .validator(Configs.intRange(0, 3600))
            .build();

    public boolean canFireworkCancelVelocity() {
        return fireworkVelocityEnable.get();
    }

    public Vec3 clampFireworkSpeedInWeb(Vec3 oldVelocity) {
        if (fireworkBoxEnabled.get()
                && fireworkSpeedLimitWeb.get()
                && ElytraExtra.INSTANCE.canFireworkControlMotion()
                && (PlayerStateManager.INSTANCE.lastInWeb || PlayerStateManager.INSTANCE.lastSlowByBlock)) {
            Vec3 simulationVelocity = oldVelocity;
            Vec3 stuckSpeedMultiplier = mc.player.stuckSpeedMultiplier;
            if (stuckSpeedMultiplier != null && stuckSpeedMultiplier.horizontalDistanceSqr() > 1E-7) {
                simulationVelocity = simulationVelocity.multiply(stuckSpeedMultiplier);
            }
            Vec3 slowMovement = new Vec3(0.25, 0.05F, 0.25);
            if (mc.player.hasEffect(MobEffects.WEAVING)) {
                slowMovement = new Vec3(0.5, 0.25, 0.5);
            }
            double multiplier = slowMovement.horizontalDistance() / (new Vec3(1, 0, 1).horizontalDistance());
            double delta = 1 - multiplier;
            double threshold = 0.245;
            double maxLength = threshold / delta;
            double scaling = maxLength / simulationVelocity.horizontalDistance();
            if (scaling < 1.0D) {
                return oldVelocity.scale(scaling);
            }
        }
        return oldVelocity;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreTick(), this::onPreTick, Integer.MAX_VALUE - 1);
    }

    public void onPreTick() {
        if (checkNull()) return;
        if (!rocketBoost.get()) return;
        if (!mc.player.isFallFlying() || !ElytraExtra.INSTANCE.canFireworkControlMotion()) return;
        if (ElytraExtra.INSTANCE.hasFireworkMotionOverride()) return;

        // Submit the firework boost motion only when no other module submitted one this tick.
        ElytraExtra.INSTANCE.submitFireworkMotion(new ElytraMotion(
                fireworkBoostAl.get(),
                mc.player.getXRot(),
                mc.player.getYRot(),
                rocketBoostSpeed.get(),
                rocketBoostSpeed.get()));
    }

    public static class FireworkTimer {
        int lastTimeFire = 0;
        DoubleSupplier fireTicks;
        boolean lastTimeWasAuto = false;

        public FireworkTimer(DoubleSupplier fireTicks) {
            this.fireTicks = fireTicks;
        }

        public boolean canFire() {
            // do not fire too close,
            return Tasks.getTick() > lastTimeFire;
        }

        public boolean tryFire(int level) {
            if (lastTimeFire + (fireTicks.getAsDouble() * level) < Tasks.getTick()) {
                return true;
            } else {
                return false;
            }
        }

        public void fire() {
            lastTimeFire = Tasks.getTick();
        }
    }
}
