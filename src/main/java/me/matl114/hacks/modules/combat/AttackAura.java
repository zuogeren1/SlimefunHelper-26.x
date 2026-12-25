package me.matl114.hacks.modules.combat;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.CombatTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.ServerFeature;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.AttributeUtils;
import me.matl114.hacks.utils.DamageUtils;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.managers.config.NBTRef;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.versioned.api.VItem;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class AttackAura extends BaseModule {
    public final ModulePath attBot = makePath(Configs.COMBAT_CONFIG, "att-bot");

    public final ModulePath triggerBot = makePath(Configs.COMBAT_CONFIG, "trigger-bot");

    public AttackAura() {
        super("AttackAura");
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(attBot.add("auto-att")).build();

    public final KeyBindRef hotkey = moduleEntry(
                    attBot.add("auto-att-hotkey"), new MultiKeyBind(), attBot.add("auto-att"))
            .build();

    public final IntRef maxTargetPerTick = intBuilder(attBot.add("max-at-once"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef customRate = intBuilder(attBot.add("auto-att-rate"))
            .defaultValue(0)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final NBTRef<OptionalPrimitive<Double>> onlyFront = builder(
                    attBot.add("only-front"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 90.0D))
            .validator(value -> value.getValue() >= 0.0D && value.getValue() <= 180.0D)
            .build();

    public final FlagRef enable2 = flagBuilder(triggerBot.addEnable()).build();

    public final KeyBindRef triggerBotHotkey = moduleEntry(
                    triggerBot.addHotkey(), new MultiKeyBind(), triggerBot.addEnable())
            .build();

    public final DoubleRef minRayCastLength = doubleBuilder(triggerBot.add("min-raycast-length"))
            .defaultValue(3.0D)
            .validator(Configs.doubleRange(0.0D, 200.0D))
            .build();

    public final FlagRef raycastIgnoreBlock =
            flagBuilder(triggerBot.add("raycast-ignore-block")).build();

    public final ModulePath multitask = attBot.add("multi-task");

    public final EnumRef<MultiTaskMode> eatMultiTask = builder(
                    multitask.add("stop-attack-when-eat"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final EnumRef<MultiTaskMode> spearMultiTask = builder(
                    multitask.add("stop-attack-when-spear"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final EnumRef<MultiTaskMode> useItemMultiTask = builder(
                    multitask.add("stop-attack-when-use-item"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final ModulePath respectCooldown = attBot.add("respect-cooldown");

    public final FlagRef cooldownWeapon = builder(respectCooldown.add("weapon"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef cooldownHand = builder(respectCooldown.add("hand"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef deathPredict =
            flagBuilder(respectCooldown.add("death-predict")).build();

    public final FlagRef cooldownUsePacketTime = builder(respectCooldown.add("packet-time"), Boolean.class)
            .defaultValue(true)
            .build();

    public final DoubleRef cooldownProgress = doubleBuilder(respectCooldown.add("progress-threshold"))
            .defaultValue(0.98)
            .validator(Configs.doubleRange(0.0D, 1.0D))
            .build();

    public final IntRef maxAttackInterval = intBuilder(respectCooldown.add("max-attack-interval"))
            .defaultValue(50)
            .validator(Configs.INT_NONNEGATIVE)
            .show(this.cooldownUsePacketTime::get)
            .build();

    public final ModulePath critical = attBot.add("critical-settings");

    public final FlagRef considerJump =
            flagBuilder(critical.add("consider-jump")).build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreGameTick(), this::onTick);
        registerListener(Listener.getPlayerNotFlyJumpPoint(), this::onJumpEvent);
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.attack.attack.use-argument", 0, dblank, dx, dy));
    }

    private int interval;
    private int lastArua;

    private int lastStartGroundJump = 0;

    /** 正在进食时按 {@link #eatMultiTask} 处理；返回 true 表示本次不攻击。 */
    public boolean checkEating() {
        return mc.player.isUsingItem()
                && VItem.getInstance().isEatable(mc.player.getActiveItem())
                && eatMultiTask.get().isMultiTask(mc.player);
    }

    /** 正在使用长矛时按 {@link #spearMultiTask} 处理；返回 true 表示本次不攻击。 */
    public boolean checkSpear() {
        return mc.player.isUsingItem()
                && VItem.getInstance().isSpear(mc.player.getActiveItem())
                && spearMultiTask.get().isMultiTask(mc.player);
    }

    /** 正在使用其他物品（非食物、非长矛）时按 {@link #useItemMultiTask} 处理；返回 true 表示本次不攻击。 */
    public boolean checkUseItem() {
        if (!mc.player.isUsingItem()) return false;
        var activeItem = mc.player.getActiveItem();
        return !VItem.getInstance().isEatable(activeItem)
                && !VItem.getInstance().isSpear(activeItem)
                && useItemMultiTask.get().isMultiTask(mc.player);
    }

    public boolean checkUsing() {
        return checkEating() || checkSpear() || checkUseItem();
    }

    public void onJumpEvent() {
        if (mc.player.onGround()) {
            lastStartGroundJump = Tasks.getTick();
        }
    }

    private boolean isCooldown(Attack.AttackSettings settings, Entity entity) {
        IndexEntry<ItemStack> currentWeapon = Attack.selectBestWeapon(settings, entity);
        AttributeMap swapContainer = AttributeUtils.getAttributeWith(
                mc.player,
                ServerFeature.INSTANCE.attributeSwap.get()
                        ? Map.of()
                        : Map.of(EquipmentSlot.MAINHAND, currentWeapon.val()));
        double rawAttackDamage = swapContainer.getValue(Attributes.ATTACK_DAMAGE);
        if (entity instanceof LivingEntity livingEntity
                && livingEntity.isUsingItem()
                && livingEntity.getActiveItem().getItem() instanceof ShieldItem
                && settings.fastBreakShieldSwap().isPresent()
                && !VItem.getInstance().isAxe(currentWeapon.val())
                && rawAttackDamage > 10.0D
                && DamageUtils.getRealAttackDamage(
                                mc.player,
                                entity,
                                currentWeapon.val(),
                                PlayerStateManager.INSTANCE.fallDistance,
                                PlayerStateManager.INSTANCE.getTicksSinceLastAttack(),
                                ServerFeature.INSTANCE.attributeSwap.get())
                        > 3.1F) {
            return true;
        }
        int lastTime = cooldownUsePacketTime.get() ? PlayerStateManager.INSTANCE.lastAttackStrengthResetTick : lastArua;
        int strength = Tasks.getTick() - lastTime;
        if (settings.maceSwap()
                && currentWeapon.val().is(Items.MACE)
                && PlayerStateManager.INSTANCE.fallDistance > 1.5) {
            if (entity instanceof Player pl) {
                var re = CombatManager.INSTANCE.getDamageTracker(pl);
                if (!(re != null && re.getInvulnerabilityTicks() > 0)) {
                    return true;
                }
            } else {
                if (Tasks.getTick() >= lastArua + 10) {
                    return true;
                }
            }
        }
        if (considerJump.get() && DamageUtils.canDealCriticalEnvironmentSelf() && !mc.player.isFallFlying()) {
            if (((Tasks.getTick() < lastStartGroundJump + 8) && (PlayerStateManager.INSTANCE.fallDistance == 0))) {
                return false;
            }
        }
        if (cooldownUsePacketTime.get() && Tasks.getTick() - lastArua >= maxAttackInterval.get()) {
            return true;
        }

        if (deathPredict.get()
                && entity instanceof LivingEntity target
                && canPredictLethalAttack(target)
                && DamageUtils.getFinalAttackDamageAgainst(
                                mc.player,
                                currentWeapon.val(),
                                DamageUtils.getRealAttackDamage(
                                        mc.player,
                                        target,
                                        currentWeapon.val(),
                                        PlayerStateManager.INSTANCE.fallDistance,
                                        PlayerStateManager.INSTANCE.getTicksSinceLastAttack(),
                                        ServerFeature.INSTANCE.attributeSwap.get()),
                                DamageUtils.createContext(target))
                        > target.getHealth() + target.getAbsorptionAmount()) {
            return true;
        }
        double attackSpeed = swapContainer.getValue(Attributes.ATTACK_SPEED);
        float perTick = (float) (1.0 / attackSpeed * 20.0);
        float progress = (float) Math.clamp(((float) strength + 0.5) / perTick, 0.0F, 1.0F);
        return progress >= cooldownProgress.get();
    }

    private boolean canPredictLethalAttack(LivingEntity target) {
        if (!(target instanceof Player playerTarget)) {
            return true;
        }
        PlayerStateManager.PlayerStatus status = PlayerStateManager.INSTANCE.getPlayerStatus(playerTarget);
        return status != null && status.visibleStatusEffects.isEmpty();
    }

    private boolean isWithinAttackAngle(Entity target) {
        OptionalPrimitive<Double> angleRange = onlyFront.get();
        if (!angleRange.isPresent()) return true;
        Entity camera = mc.getCameraEntity();
        if (camera == null) return false;
        Vec3 cameraToTarget = target.getBoundingBox().getCenter().subtract(camera.getEyePosition(1.0F));
        if (cameraToTarget.lengthSqr() == 0.0D) return true;
        double dot = camera.getViewVector(1.0F).dot(cameraToTarget.normalize());
        double angle = Math.toDegrees(Math.acos(Math.clamp(dot, -1.0D, 1.0D)));
        return angle <= angleRange.getValue();
    }

    public void onTick() {
        if (!checkAttack()) return;
        if (enable.get()) {
            Attack attack = CombatTasks.getAttack();
            boolean holdingWeapon = CombatTasks.isHoldingWeapon(mc.player);
            // force consider attack interval legal mode
            interval += 1;
            int custom = customRate.get();
            if (custom <= interval) {
                if (attack.legalTargetingMode.get().isLegal()
                        || ((holdingWeapon && cooldownWeapon.get()) || (!holdingWeapon && cooldownHand.get()))) {
                    int predictionTicks = Math.max(1, attack.getModePredictTicks());
                    Entity entity = onlyFront.get().isPresent()
                            ? CombatTasks.getTargetSelector()
                                    .searchAttackEntity(
                                            attack.getTpSelectRange(), true, predictionTicks, this::isWithinAttackAngle)
                            : attack.getCurrentSelectTarget(true, predictionTicks);
                    if (entity == null) return;
                    attack.submitCurrentTickAttackTarget(entity);
                    tickAttack(entity);
                    return;
                } else {
                    // attack! attack! attack!
                    if (checkUsing()) return;
                    List<Entity> targets = attack.getCurrentRangeEntities();
                    if (onlyFront.get().isPresent()) {
                        targets = targets.stream()
                                .filter(this::isWithinAttackAngle)
                                .toList();
                    }
                    int max = maxTargetPerTick.get();
                    if (!targets.isEmpty()) {
                        attack.submitCurrentTickAttackTarget(targets.get(0));
                        // attack this kick
                        interval = 0;
                        lastArua = Tasks.getTick();
                        for (Entity target : targets) {
                            if (attack.attackEntity(target, attack.createAttackSettings())
                                    .isDelayedFinish()) break;
                            if (--max <= 0) {
                                return;
                            }
                        }
                        return;
                    }
                }
            }
        }
        if (enable2.get()) {
            Entity camera = mc.getCameraEntity();
            if (mc.level == null || camera == null) return;
            double length = Math.min(minRayCastLength.get(), CombatExtra.INSTANCE.getAttackRange());
            HitResult hitResult = raycastIgnoreBlock.get()
                    ? RaycastUtils.createEntityOnlyCrossHairResult(camera, length, 1.0F, null)
                    : RaycastUtils.createCrossHairHitResult(camera, length, length, 1.0F);
            if (hitResult instanceof EntityHitResult entityHit) {
                Entity target = entityHit.getEntity();
                if (EntityUtils.isEntityValid(target)
                        && CombatTasks.getTargetSelector().canAttack(target)) {
                    Attack.INSTANCE.submitCurrentTickAttackTarget(target);
                    tickAttack(target);
                }
            }
        }
    }

    public void tickAttack(Entity entity) {
        Attack attack = Attack.INSTANCE;
        attack.submitCurrentTickAttackTarget(entity);
        // do not attack because of legal mode
        if (checkUsing()) return;
        Attack.AttackSettings settings = attack.createAttackSettings();
        if (isCooldown(settings, entity)) {
            // ready for attack
            // force attack
            // 十分之七的概率当前攻击， 以此制作概率性的攻击时延
            interval = 0;
            attack.attackEntity(entity, settings);
            lastArua = Tasks.getTick();
            // 移除随机数,史
            //                        if (timeRandom.nextInt(10) > 6) {
            //
            //                        }
        }
    }
}
