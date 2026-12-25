package me.matl114.hacks.utils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.annotation.Nullable;
import me.matl114.hacks.modules.move.PlayerStateManager;
//#if MC >= 260200
import net.minecraft.advancements.predicates.*;
import net.minecraft.advancements.predicates.DamageSourcePredicate;
import net.minecraft.advancements.predicates.entity.EntityPredicate;
import net.minecraft.advancements.predicates.entity.EntityTypePredicate;
//#else
//$$ import net.minecraft.advancements.criterion.*;
//$$ import net.minecraft.advancements.criterion.DamageSourcePredicate;
//$$ import net.minecraft.advancements.criterion.EntityPredicate;
//#endif
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.ConditionalEffect;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.enchantment.effects.EnchantmentValueEffect;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.SingleThreadedRandomSource;
import net.minecraft.world.level.storage.loot.predicates.DamageSourceCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemEntityPropertyCondition;
import me.matl114.utils.RegistryUtils;

/** Attack-damage and incoming-damage calculations based on the client world's current data. */
public class DamageUtils {
    /** The Minecraft client used to resolve damage-type registries and default damage contexts. */
    public static final Minecraft mc = Minecraft.getInstance();

    /** Returns whether a damage-type key has the requested identifier path. */
    public static boolean isType(ResourceKey<DamageType> key, String type) {
        return key != null && Objects.equals(key.identifier().getPath(), type);
    }

    /**
     * Calculates attack damage at full cooldown progress, including applicable weapon enchantments,
     * critical damage, and mace smash bonus. {@code attributeSwap} selects the cached player
     * attribute snapshot instead of recalculating attributes with {@code stack} in the main hand.
     */
    public static float getMaxRealAttackDamage(
            Player player, Entity livingEntity, ItemStack stack, double fallDistance, boolean attributeSwap) {
        return getAttackDamage(
                player,
                livingEntity,
                stack,
                fallDistance,
                getAttackDamageAttribute(player, stack, attributeSwap),
                1.0F);
    }

    /** Returns attack damage using either the attribute snapshot or the supplied main-hand stack. */
    public static float getAttackDamageAttribute(Player player, ItemStack stack, boolean attributeSwap) {
        var attribute = attributeSwap
                ? PlayerStateManager.INSTANCE.getOrCreatePlayerStatus(player).getAttribute()
                : AttributeUtils.getAttributeWith(player, Map.of(EquipmentSlot.MAINHAND, stack));
        return (float) attribute.getValue(Attributes.ATTACK_DAMAGE);
    }

    /**
     * Returns cooldown progress clamped to {@code [0, 1]}, computed from {@code cooldownTicks} and
     * attack speed with the game's half-tick adjustment.
     */
    public static float getAttackProgress(
            Player player, ItemStack stack, int cooldownTicks, boolean attributeSwap) {
        var attribute = attributeSwap
                ? PlayerStateManager.INSTANCE.getOrCreatePlayerStatus(player).getAttribute()
                : AttributeUtils.getAttributeWith(player, Map.of(EquipmentSlot.MAINHAND, stack));
        return (float) Math.clamp(
                ((float) cooldownTicks + 0.5)
                        / (float) (1.0 / attribute.getValue(Attributes.ATTACK_SPEED) * 20.0),
                0.0F,
                1.0F);
    }

    /** Calculates attack damage using cooldown progress derived from {@code cooldownTicks}. */
    public static float getRealAttackDamage(
            Player player,
            Entity livingEntity,
            ItemStack stack,
            double fallDistance,
            int cooldownTicks,
            boolean attributeSwap) {
        return getAttackDamage(
                player,
                livingEntity,
                stack,
                fallDistance,
                getAttackDamageAttribute(player, stack, attributeSwap),
                getAttackProgress(player, stack, cooldownTicks, attributeSwap));
    }

    private static float getAttackDamage(
            Player player,
            Entity entity,
            ItemStack stack,
            double fallDistance,
            float attackDamage,
            float cooldownProgress) {
        float f = player.isAutoSpinAttack() ? 8.0F : attackDamage;
        DamageSource damageSource = createDamageSource(player, player, stack);
        float g = cooldownProgress;
        float h = g * (getDamageAgainst(stack, f, damageSource, entity) - f);
        f *= (0.2F + g * g * 0.8F);
        if (stack.getItem() instanceof MaceItem mace) {
            f += (float) getSmashDamageBonus(stack, entity, damageSource, fallDistance);
        }
        if (canDealCriticalProgress(g) && canDealCritical(player, fallDistance)) {
            f *= 1.5F;
        }
        return f + h;
    }

    private static float getDamageAgainst(
            ItemStack weapon, float baseDamage, DamageSource damageSource, Entity target) {
        return getConditionalMultiplierByWeaponEnchantment(
                weapon, EnchantmentEffectComponents.DAMAGE, damageSource, target, baseDamage);
    }

    /** Returns difficulty-scaled damage using Minecraft's outgoing damage multipliers. */
    public static float getMultipliedDamageByDifficulty(Level world, float amount) {
        if (world.getDifficulty() == Difficulty.PEACEFUL) {
            amount = 0.0F;
        }

        if (world.getDifficulty() == Difficulty.EASY) {
            amount = Math.min(amount / 2.0F + 1.0F, amount);
        }

        if (world.getDifficulty() == Difficulty.HARD) {
            amount = amount * 3.0F / 2.0F;
        }
        return amount;
    }

    /** Applies the inverse difficulty adjustment used to recover raw damage from scaled damage. */
    public static float getRawDamageByDifficulty(Level world, float amount) {
        if (world.getDifficulty() == Difficulty.PEACEFUL) {
            amount = 0.0F;
        }
        if (world.getDifficulty() == Difficulty.EASY) {
            amount = amount >= 2.0F ? (amount - 1.0F) * 2.0F : amount;
        }

        if (world.getDifficulty() == Difficulty.HARD) {
            amount = amount * 2.0F / 3.0F;
        }
        return amount;
    }

    /**
     * Creates a damage source with the given direct source and attacker. If {@code type} is not
     * present in the client's registry, falls back to {@link DamageTypes#PLAYER_ATTACK}.
     */
    public static DamageSource createDamageSource(
            ResourceKey<DamageType> type, @Nullable Entity source, @Nullable Entity attacker) {
        Holder<DamageType> re =
                RegistryUtils.getRegistryEntry(mc.getConnection().registryAccess(), type);
        re = re == null
                ? RegistryUtils.getRegistryEntry(mc.getConnection().registryAccess(), DamageTypes.PLAYER_ATTACK)
                : re;
        return new DamageSource(re, source, attacker);
    }

    /** Creates a damage source whose direct source entity and attacker are both {@code attacker}. */
    public static DamageSource createDirectDamageSource(ResourceKey<DamageType> type, @Nullable Entity attacker) {
        return createDamageSource(type, attacker, attacker);
    }

    /** Creates the attack damage source supplied by the player's API for {@code weapon}. */
    public static DamageSource createDirectDamageSource(Player attacker, ItemStack weapon) {
        return createDamageSource(attacker, attacker, weapon);
    }

    /**
     * Creates the player's weapon damage source. If the player's API throws, falls back to a
     * {@code PLAYER_ATTACK} source using the supplied {@code source} and {@code attacker} entities.
     */
    public static DamageSource createDamageSource(Entity source, Player attacker, ItemStack weapon) {
        DamageSource newSource;
        try {
            newSource = attacker.createAttackSource(weapon);
        } catch (Throwable e) {
            newSource = createDamageSource(DamageTypes.PLAYER_ATTACK, source, attacker);
        }
        return newSource;
    }

    /** Returns whether all ground, environment, and non-sprinting critical-hit conditions pass. */
    public static boolean canDealCritical(LivingEntity attacker, double fallDistance) {
        return canDealCriticalGround(attacker, fallDistance)
                && canDealCriticalEnvironment(attacker)
                && !attacker.isSprinting();
    }

    /** A ground-critical condition passes only while airborne with positive fall distance. */
    public static boolean canDealCriticalGround(LivingEntity attacker, double fallDistance) {
        return fallDistance > 0.0 && !attacker.onGround();
    }

    /** Checks the local player's environment and movement-state flags for a critical hit. */
    public static boolean canDealCriticalEnvironmentSelf() {
        return !PlayerStateManager.INSTANCE.lastInWeb
                && !PlayerStateManager.INSTANCE.lastSlowByBlock
                && canDealCriticalEnvironment(mc.player);
    }

    /**
     * Returns false while climbing, touching water, blinded, or riding a vehicle; true otherwise.
     */
    public static boolean canDealCriticalEnvironment(LivingEntity attacker) {
        return !attacker.onClimbable()
                && !attacker.isInWater()
                && !attacker.hasEffect(MobEffects.BLINDNESS)
                && !attacker.isPassenger();
    }

    /** Returns whether attack cooldown progress is strictly greater than {@code 0.9}. */
    public static boolean canDealCriticalProgress(float g) {
        return g > 0.9;
    }

    /**
     * Returns the mace smash bonus for a living target: zero at fall distances up to 1.5, otherwise
     * the piecewise fall-distance bonus plus applicable fallen-block enchantment effects. Non-living
     * targets receive zero.
     */
    public static double getSmashDamageBonus(ItemStack stack, Entity target, DamageSource source, double f) {
        if (target instanceof LivingEntity lv) {
            if (f <= 1.5) {
                return 0.0D;
            }
            double g;
            if (f <= 3.0) {
                g = 4.0 * f;
            } else if (f <= 8.0) {
                g = 12.0 + 2.0 * (f - 3.0);
            } else {
                g = 22.0 + f - 8.0;
            }
            return g
                    + EnchantmentUtils.calculate(
                                    stack,
                                    ((current, enchantment, level) -> {
                                        for (var re : enchantment
                                                .value()
                                                .getEffects(
                                                        EnchantmentEffectComponents
                                                                .SMASH_DAMAGE_PER_FALLEN_BLOCK)) {
                                            current = re.effect().process(level, randomSource, current);
                                        }
                                        return current;
                                    }),
                                    0.0F)
                            * f;
        } else {
            return 0.0D;
        }
    }

    /** Stage identifier for the invulnerability check. */
    public static final int STAGE_IS_INVULNERABLE = 0;
    /** Stage identifier for difficulty scaling. */
    public static final int STAGE_MULTIPLY_DIFFICULTY = 1;
    /** Stage identifier for hurt-time reduction. */
    public static final int STAGE_CALCULATE_HURT_TIME = 2;
    /** Stage identifier for armor reduction. */
    public static final int STAGE_APPLY_ARMOR = 3;
    /** Stage identifier for resistance and protection reduction. */
    public static final int STAGE_APPLY_PROTECTION = 4;
    /** Stage identifier for applying damage to health and absorption. */
    public static final int STAGE_APPLY_DAMAGE_AND_ABSORPTION = 5;

    /** Always returns false; player invulnerability is not modeled by this helper yet. */
    public static boolean isPlayerInvulnerableTo(DamageSource source) {
        return false;
    }

    /**
     * Applies difficulty, hurt-time, armor, resistance, and protection stages to raw damage using a
     * context captured from {@code player}. Returns zero as soon as a stage reduces damage to zero
     * or less.
     */
    public static float getFinalDamage(Player player, float rawDamage, DamageSource damageSource) {
        DamageContext context = fromPlayer(player).build();
        rawDamage = getDamageAfterDifficulty(rawDamage, damageSource, context);
        if (rawDamage <= 0.0F) {
            return 0.0F;
        }
        rawDamage = getDamageAfterHurtTime(rawDamage, damageSource, context);
        if (rawDamage <= 0.0F) {
            return 0.0F;
        }
        rawDamage = DamageUtils.getDamageAfterArmorReduce(rawDamage, null, damageSource, context);
        if (rawDamage <= 0.0F) {
            return 0.0F;
        }
        rawDamage = DamageUtils.getDamageAfterEffectAndProtection(rawDamage, damageSource, context);
        if (rawDamage <= 0.0F) {
            return 0.0F;
        }
        return rawDamage;
    }

    /**
     * Applies the incoming-damage stages using the supplied context and an attack source created
     * from {@code attacker} and {@code weapon}. Returns zero when an intermediate stage removes all
     * damage.
     */
    public static float getFinalAttackDamageAgainst(
            Player attacker, ItemStack weapon, float rawDamage, DamageContext context) {
        DamageSource damageSource = createDamageSource(attacker, attacker, weapon);
        rawDamage = getDamageAfterDifficulty(rawDamage, damageSource, context);
        if (rawDamage <= 0.0F) return 0.0F;
        rawDamage = getDamageAfterHurtTime(rawDamage, damageSource, context);
        if (rawDamage <= 0.0F) return 0.0F;
        rawDamage = getDamageAfterArmorReduce(rawDamage, weapon, damageSource, context);
        if (rawDamage <= 0.0F) return 0.0F;
        return getDamageAfterEffectAndProtection(rawDamage, damageSource, context);
    }

    /** Applies world difficulty only when the damage source is tagged as difficulty-scaled. */
    public static float getDamageAfterDifficulty(float currentVal, DamageSource source, DamageContext context) {
        if (source.scalesWithDifficulty()) {
            return getMultipliedDamageByDifficulty(context.world, currentVal);
        }
        return currentVal;
    }

    /** Currently returns {@code currentVal} unchanged; hurt-time reduction is not implemented. */
    public static float getDamageAfterHurtTime(float currentVal, DamageSource source, DamageContext context) {
        return currentVal;
    }

    /**
     * Applies armor reduction unless the source bypasses armor. {@code weaponOverride} is used only
     * for a direct source whose source entity is also its attacker; otherwise the weapon recorded on
     * the damage source is used. Armor and toughness come from {@code context}.
     */
    public static float getDamageAfterArmorReduce(
            float currentVal, @Nullable ItemStack weaponOverride, DamageSource source, DamageContext context) {
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            currentVal = getDamageLeftAfterArmor(
                    (weaponOverride != null && source.getDirectEntity() == source.getEntity())
                            ? weaponOverride
                            : source.getWeaponItem(),
                    currentVal,
                    source,
                    context.armor,
                    context.armorToughness);
        }

        return currentVal;
    }

    /**
     * Applies resistance and protection enchantments according to source bypass tags and context.
     * Damage sources bypassing effects skip both; sources bypassing enchantments skip protection.
     * A context configured to assume Protection IV uses a fixed protection amount of 16.
     */
    public static float getDamageAfterEffectAndProtection(
            float currentVal, DamageSource source, DamageContext context) {
        if (source.is(DamageTypeTags.BYPASSES_EFFECTS)) {
            return currentVal;
        } else {
            if (context.statusEffects.containsKey(MobEffects.RESISTANCE)
                    && !source.is(DamageTypeTags.BYPASSES_RESISTANCE)) {
                int i = (context.statusEffects.get(MobEffects.RESISTANCE) + 1) * 5;
                int j = 25 - i;
                float f = currentVal * (float) j;
                float g = currentVal;
                currentVal = Math.max(f / 25.0F, 0.0F);
            }

            if (currentVal <= 0.0F) {
                return 0.0F;
            } else if (source.is(DamageTypeTags.BYPASSES_ENCHANTMENTS)) {
                return currentVal;
            } else {
                float k = context.assumeProtectionFour
                        ? 16.0F
                        : getProtectionAmount(
                                context.armorSlots, EnchantmentEffectComponents.DAMAGE_PROTECTION, source);

                if (k > 0.0F) {
                    currentVal = CombatRules.getDamageAfterMagicAbsorb(currentVal, k);
                }

                return currentVal;
            }
        }
    }

    /**
     * Consumes absorption before reducing health, records the remaining damage in the damage
     * tracker, and updates the entity's absorption and health values.
     */
    public static void damageOrAbsorption(LivingEntity livingEntity, DamageSource source, float amount) {
        float f = amount;
        amount = Math.max(amount - livingEntity.getAbsorptionAmount(), 0.0F);
        livingEntity.setAbsorptionAmount(livingEntity.getAbsorptionAmount() - (f - amount));

        if (amount != 0.0F) {
            livingEntity.getCombatTracker().recordDamage(source, amount);
            livingEntity.setHealth(livingEntity.getHealth() - amount);
            livingEntity.setAbsorptionAmount(livingEntity.getAbsorptionAmount() - amount);
        }
    }

    private static float getDamageLeftAfterArmor(
            @Nullable ItemStack sourceWeapon,
            float damageAmount,
            DamageSource damageSource,
            float armor,
            float armorToughness) {
        float i;
        label12:
        {
            float f = 2.0F + armorToughness / 4.0F;
            float g = Math.clamp(armor - damageAmount / f, armor * 0.2F, 20.0F);
            float h = g / 25.0F;
            ItemStack itemStack = sourceWeapon;
            if (itemStack != null) {

                i = Math.clamp(
                        getConditionalMultiplierByWeaponEnchantment(
                                itemStack, EnchantmentEffectComponents.ARMOR_EFFECTIVENESS, damageSource, null, h),
                        0.0F,
                        1.0F);
                break label12;
            }

            i = h;
        }

        float j = 1.0F - i;
        return damageAmount * j;
    }

    private static final RandomSource randomSource = new SingleThreadedRandomSource(1145141919);

    private static float getConditionalMultiplierByWeaponEnchantment(
            ItemStack stack,
            DataComponentType<List<ConditionalEffect<EnchantmentValueEffect>>> listComponentType,
            DamageSource source,
            @Nullable Entity target,
            float h) {
        return EnchantmentUtils.calculate(
                stack,
                (v, en, i) -> {
                    Enchantment ench = en.value();
                    for (var re : ench.getEffects(listComponentType)) {
                        if (EnchantmentUtils.matchPartialCondition(re, (loot) -> {
                            if (loot instanceof DamageSourceCondition damage) {
                                return damage.predicate().isEmpty()
                                        || matchDamageSource(
                                                source, damage.predicate().get());
                            } else if (target != null && loot instanceof LootItemEntityPropertyCondition predicate) {
                                return predicate.predicate().isEmpty()
                                        || matchEntityTypes(
                                                target, predicate.predicate().get());
                            } else {
                                return true;
                            }
                        })) {
                            v = re.effect().process(i, randomSource, v);
                        }
                    }
                    return v;
                },
                h);
    }

    private static float getProtectionAmount(
            Map<EquipmentSlot, ItemStack> equipments,
            DataComponentType<List<ConditionalEffect<EnchantmentValueEffect>>> listComponentType,
            DamageSource source) {
        return EnchantmentUtils.calculate(
                equipments,
                (current, enchantment, level, stack, slot) -> {
                    for (var re : enchantment.value().getEffects(listComponentType)) {
                        if (EnchantmentUtils.matchPartialCondition(re, (loot -> {
                            if (loot instanceof DamageSourceCondition damage) {
                                return damage.predicate().isEmpty()
                                        || matchDamageSource(
                                                source, damage.predicate().get());
                            } else {
                                return true;
                            }
                        }))) {
                            current = re.effect().process(level, randomSource, current);
                        }
                    }
                    return current;
                },
                0.0F);
    }

    /** Matches damage-type tags, optional direct/source entity type predicates, and directness. */
    public static boolean matchDamageSource(DamageSource source, DamageSourcePredicate predicate) {
        for (var re : predicate.tags()) {
            if (!re.matches(source.typeHolder())) {
                return false;
            }
        }
        if (predicate.directEntity().isPresent()
                && !matchEntityTypes(
                        source.getDirectEntity(), predicate.directEntity().get())) {
            return false;
        }
        if (predicate.sourceEntity().isPresent()
                && !matchEntityTypes(
                        source.getEntity(), predicate.sourceEntity().get())) {
            return false;
        }
        if (predicate.isDirect().isPresent() && predicate.isDirect().get() != source.isDirect()) {
            return false;
        }
        return true;
    }

    private static boolean matchEntityTypes(Entity entity, EntityPredicate predicate) {
        if (entity == null) {
            return false;
        }
        //#if MC >= 260200
        // 26.2: EntityPredicate 不再暴露 entityType() getter，
        // 改为遍历 parts 取出 EntityTypePredicate 进行判断。
        for (var part : predicate.parts.values()) {
            if (part instanceof EntityTypePredicate typePredicate
                    && !typePredicate.matches(entity.getType().builtInRegistryHolder())) {
                return false;
            }
        }
        //#else
        //$$ // 26.1.2: EntityPredicate 是 record，直接暴露 entityType()。
        //$$ if (predicate.entityType().isPresent()
        //$$         && !predicate.entityType().get().matches(entity.getType().builtInRegistryHolder())) {
        //$$     return false;
        //$$ }
        //#endif
        return true;
    }

    /** Returns a builder populated from the player's current armor, equipment, effects, and world. */
    public static DamageContext.Builder fromPlayer(Player player) {
        return fromLivingEntity(player);
    }

    /**
     * Returns a builder populated from the entity's calculated armor attributes, equipped stacks,
     * active status effects, and current client world.
     */
    public static DamageContext.Builder fromLivingEntity(LivingEntity entity) {
        DamageContext.Builder builder = new DamageContext.Builder();
        AttributeMap container = AttributeUtils.getAttributeWith(entity, Map.of());
        builder.withArmor((float) container.getValue(Attributes.ARMOR));
        builder.withArmorToughness((float) container.getValue(Attributes.ARMOR_TOUGHNESS));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = entity.getItemBySlot(slot);
            builder.withArmorSlot(slot, stack);
        }
        for (var re : entity.getActiveEffects()) {
            builder.withStatusEffect(re);
        }
        return builder;
    }

    /** Captures the entity's current damage-relevant state in an immutable context. */
    public static DamageContext createContext(LivingEntity entity) {
        return fromLivingEntity(entity).build();
    }

    /** Captures the entity's state and treats its armor as if Protection IV were present. */
    public static DamageContext createAssumeProtectionFourContext(LivingEntity entity) {
        return fromLivingEntity(entity).assumeProtectionFour(true).build();
    }

    /**
     * Damage calculation context containing a world reference, armor values, armor-slot stacks, and
     * status-effect amplifiers. Its maps are copied when built; referenced stacks and world are not
     * deep-copied.
     */
    public static final class DamageContext {
        private final Level world;
        private final float armor;
        private final float armorToughness;
        private final boolean assumeProtectionFour;
        private final Map<EquipmentSlot, ItemStack> armorSlots;
        private final Map<Holder<net.minecraft.world.effect.MobEffect>, Integer> statusEffects;

        private DamageContext(DamageContext.Builder builder) {
            this.world = builder.world;
            this.armor = builder.armor;
            this.armorToughness = builder.armorToughness;
            this.assumeProtectionFour = builder.assumeProtectionFour;
            this.armorSlots = Map.copyOf(builder.armorSlots);
            this.statusEffects = Map.copyOf(builder.statusEffects);
        }

        /** Mutable builder for a {@link DamageContext}; builder methods return this instance. */
        public static final class Builder {
            private Level world;
            private float armor;
            private float armorToughness;
            private boolean assumeProtectionFour;
            private final Map<EquipmentSlot, ItemStack> armorSlots = new HashMap<>();
            private final Map<Holder<net.minecraft.world.effect.MobEffect>, Integer> statusEffects = new HashMap<>();

            private Builder() {
                this.world = Minecraft.getInstance().level;
            }

            private Builder(DamageContext context) {
                this.world = context.world;
                this.armor = context.armor;
                this.armorToughness = context.armorToughness;
                this.assumeProtectionFour = context.assumeProtectionFour;
                this.armorSlots.putAll(context.armorSlots);
                this.statusEffects.putAll(context.statusEffects);
            }

            /** Replaces the world used for difficulty-based calculations. */
            public Builder withWorld(Level world) {
                this.world = world;
                return this;
            }

            /** Sets the armor value used by armor reduction. */
            public Builder withArmor(float armor) {
                this.armor = armor;
                return this;
            }

            /** Sets the armor toughness used by armor reduction. */
            public Builder withArmorToughness(float armorToughness) {
                this.armorToughness = armorToughness;
                return this;
            }

            /** Enables or disables the fixed Protection IV assumption. */
            public Builder assumeProtectionFour(boolean assumeProtectionFour) {
                this.assumeProtectionFour = assumeProtectionFour;
                return this;
            }

            /** Adds or replaces armor-slot stacks from the supplied map. */
            public Builder withArmorSlots(Map<EquipmentSlot, ItemStack> armorSlots) {
                this.armorSlots.putAll(armorSlots);
                return this;
            }

            /** Adds or replaces the stack used for one armor slot. */
            public Builder withArmorSlot(EquipmentSlot slot, ItemStack stack) {
                this.armorSlots.put(slot, stack);
                return this;
            }

            /** Stores a non-negative amplifier; repeated effects keep the greatest amplifier. */
            public Builder withStatusEffect(
                    Holder<net.minecraft.world.effect.MobEffect> effect, int amplifier) {
                if (effect != null && amplifier >= 0) {
                    this.statusEffects.merge(effect, amplifier, Math::max);
                }
                return this;
            }

            /** Alias for {@link #withStatusEffect(Holder, int)}. */
            public Builder withPotionEffect(
                    Holder<net.minecraft.world.effect.MobEffect> effect, int amplifier) {
                return withStatusEffect(effect, amplifier);
            }

            /** Adds the status effect instance's type and amplifier to the context. */
            public Builder withStatusEffect(MobEffectInstance statusEffect) {
                return withStatusEffect(statusEffect.getEffect(), statusEffect.getAmplifier());
            }

            /** Builds a context containing copies of the builder's maps. */
            public DamageContext build() {
                return new DamageContext(this);
            }
        }
    }
}
