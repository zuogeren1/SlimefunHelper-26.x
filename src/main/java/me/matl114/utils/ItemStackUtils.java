package me.matl114.utils;

import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import static net.minecraft.core.component.DataComponents.*;

import com.google.common.collect.ImmutableMap;
import com.google.gson.*;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.Nonnull;
import me.matl114.bukkit.BukkitItemStackUtils;
import me.matl114.versioned.api.VHideFlag;
import me.matl114.versioned.api.VItem;
import me.matl114.versioned.impl.TooltipHideFlag_v1_21_11;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.core.*;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.*;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.ItemLike;
import org.jetbrains.annotations.Nullable;

/** ItemStack component, registry, text, and custom-data helpers. */
public class ItemStackUtils {
    /** Creates a custom item stack builder. */
    public static CustomItemStackBuilder builder() {
        return new CustomItemStackBuilder();
    }

    /** Returns the hide-flag values for the current Minecraft version. */
    public static VHideFlag[] getHideFlags() {
        return TooltipHideFlag_v1_21_11.values();
    }

    /** Creates a predicate that checks whether the stack explicitly overrides the component. */
    public static Predicate<ItemStack> componentPredicate(DataComponentType<?> type) {
        return (stack) -> hasInPatch(stack, type);
    }

    /** Creates a predicate that tests the effective component value, including defaults; absent values use nullDefault. */
    public static <T> Predicate<ItemStack> componentPredicate(
            DataComponentType<T> type, Predicate<T> test, boolean nullDefault) {
        return (stack) -> {
            var val = stack.get(type);
            if (val != null) {
                return test.test(val);
            } else {
                return nullDefault;
            }
        };
    }

    /** Applies a component-backed tooltip visibility change to an item stack. */
    public interface TooltipsToggle {
        /** Applies the requested tooltip visibility change to the stack. */
        public void apply(ItemStack stack, boolean showInTooltip);

        /** Creates a toggle for a Unit component; showing removes its override and hiding sets Unit.INSTANCE. */
        public static TooltipsToggle byComponent(DataComponentType<Unit> type) {
            return ((stack, showInTooltip) -> {
                if (showInTooltip) {
                    stack.remove(type);
                } else {
                    stack.set(type, Unit.INSTANCE);
                }
            });
        }

        /** Creates a toggle for an existing component value; absent components are left unchanged. */
        public static <T> TooltipsToggle onComponent(DataComponentType<T> type, ComponentTooltipsToggle<T> toggle) {
            return ((stack, showInTooltips) -> {
                T val = stack.get(type);
                if (val != null) {
                    stack.set(type, toggle.toggle(val, showInTooltips));
                }
            });
        }
    }

    /** Converts a component value for a requested tooltip visibility state. */
    public interface ComponentTooltipsToggle<T> {
        /** Returns a component value for the requested visibility state. */
        T toggle(T val, boolean showInToolTips);
    }

    /** Returns an explicitly patched component value, or null when absent or removed; it does not read defaults. */
    @SuppressWarnings("all")
    public static <T> T getInPatch(ItemStack stack, DataComponentType<T> type) {
        if (stack != null && !stack.isEmpty()) {
            //#if MC >= 260300
            //$$ var components = stack.components;
            //$$ if (components.patch == null) return null;
            //$$ return (T) (components.hasNonDefault(type) ? components.get(type) : null);
            //#else
            var map = stack.components.patch;
            if (map == null) return null;
            var optional = map.get(type);
            return (T) (optional == null ? null : optional.orElse(null));
            //#endif
        }
        return null;
    }

    /** Applies this utility custom-data compatibility heuristic; this is not a general check for any patched component. */
    public static boolean hasInPatch(ItemStack stack) {
        if (stack != null && !stack.isEmpty()) {
            var map = stack.components.patch;
            // add compat to via item 1.20.4
            if (map == null) return false;
            if (map.isEmpty()) return false;
            if (map.size() >= 2) return true;
            if (map.containsKey(CUSTOM_DATA)) {
                // check protocol item
                //#if MC >= 260300
                //$$ CustomData customData = (CustomData) stack.components.get(CUSTOM_DATA);
                //#else
                CustomData customData = (CustomData) map.get(CUSTOM_DATA).orElse(null);
                //#endif
                if (customData == null || customData.isEmpty()) return false;
                var nbt = customData.tag;
                Set<String> keys = nbt.keySet();
                if (keys.size() > 2) return true;
                // we only support Damage , because most of these are from damage
                int val = nbt.get("Damage") instanceof IntTag nbtInt ? nbtInt.intValue() : 0;
                if (val > 0) return true;
                for (var key : keys) {
                    // viaversion items
                    if (Objects.equals("Damage", key) || key.contains("VV|Protocol")) {
                        continue;
                    }
                    return true;
                }
                return false;
            } else return true;
        }
        return false;
    }

    /** Returns true only when the component has a non-removal value in the stack patch. */
    public static boolean hasInPatch(ItemStack stack, DataComponentType<?> type) {
        if (stack != null && !stack.isEmpty()) {
            var map = stack.components.patch;
            if (map == null) return false;
            //#if MC >= 260300
            //$$ return getInPatch(stack, type) != null;
            //#else
            return map.containsKey(type) && !Objects.equals(Optional.empty(), map.get(type));
            //#endif
        }
        return false;
    }

    /** Sets a component patch value; null removes the patch entry and restores default behavior. */
    public static <T> void setOrRemoveChange(ItemStack stack, DataComponentType<T> type, @Nullable T val) {
        if (stack != null && !stack.isEmpty()) {
            var cpmap = stack.components;
            var map = cpmap.patch;
            if (map == null) return;
            boolean shouldChange;
            if (val == null) {
                shouldChange = map.containsKey(type);
            } else {
                //#if MC >= 260300
                //$$ var op = map.get(type);
                //$$ if (op != null && Objects.equals(val, op)) {
                //#else
                var op = map.get(type);
                if (op != null && Objects.equals(val, op.orElse(null))) {
                //#endif
                    shouldChange = false;
                } else shouldChange = true;
            }
            if (shouldChange) {
                // copy before write
                cpmap.ensureMapOwnership();
                // update the map after copy
                map = cpmap.patch;
                //#if MC >= 260300
                //$$ if (val == null) map.remove(type);
                //$$ else map.put(type, val);
                //#else
                if (val == null) map.remove(type);
                else map.put(type, Optional.of(val));
                //#endif
            }
        }
    }

    /** Records an explicit component removal, overriding the item default. */
    public static <T> void markRemoveAsChange(ItemStack stack, DataComponentType<T> type) {
        if (stack != null && !stack.isEmpty()) {
            //#if MC >= 260300
            //$$ stack.components.remove(type);
            //#else
            var cpmap = stack.components;
            var map = cpmap.patch;
            if (map != null) {
                // no need to modify
                if (map.containsKey(type) && map.get(type) == Optional.empty()) return;
                cpmap.ensureMapOwnership();
                ;
                cpmap.patch.put(type, Optional.empty());
            }
            //#endif
        }
    }

    private static final Minecraft mc = Minecraft.getInstance();
    private static RegistryAccess staticRegistry;

    /** Returns the identifier of a keyed registry entry. */
    public static <T> Identifier solveDynamic(Holder<T> entry) {
        return entry.unwrapKey().get().identifier();
    }

    public static class DelegateRegistryWrapperLookup implements HolderLookup.Provider {
        protected static final DelegateRegistryWrapperLookup INSTANCE = new DelegateRegistryWrapperLookup();

        /** Streams all registry keys from the current dynamic registry manager. */
        @Override
        public Stream<ResourceKey<? extends Registry<?>>> listRegistryKeys() {
            return registry().listRegistryKeys();
        }

        /** Looks up a registry wrapper in the current dynamic registry manager. */
        @Override
        public <T> Optional<? extends HolderLookup.RegistryLookup<T>> lookup(
                ResourceKey<? extends Registry<? extends T>> registryRef) {
            return registry().lookup(registryRef);
        }

        /** Creates registry-aware operations using the current dynamic registry manager. */
        public <V> RegistryOps<V> createSerializationContext(DynamicOps<V> delegate) {
            return registry().createSerializationContext(delegate);
        }
    }

    /** Returns the registry provider that delegates to the current dynamic registry manager. */
    public static HolderLookup.Provider delegate() {
        return DelegateRegistryWrapperLookup.INSTANCE;
    }

    private static RegistryAccess cachedRegistry;

    /** Returns the active server registry manager, or an offline cached or static manager. */
    @Nonnull
    public static RegistryAccess registry() {
        if (mc.getConnection() != null) {
            return cachedRegistry = mc.getConnection().registryAccess();
        } else {
            // when asking registry() offline, just return the cache value
            if (cachedRegistry != null) {
                return cachedRegistry;
            }
            if (staticRegistry == null) {
                staticRegistry = ClientRegistryLayer.createRegistryAccess().compositeAccess();
            }
            return staticRegistry;
        }
    }

    /**
     * 物品数据组件是否已绑定。
     *
     * <p>26.2 起组件的最终值来自数据包：{@code DataComponentInitializers} 在加载数据包时统一
     * {@code bindComponents}，本次启动还没进过世界也没连过服时 {@code Holder.Reference#components()}
     * 仍是 null，此时任何 {@code new ItemStack(...)} 都会抛 {@code NullPointerException: Components not bound yet}。
     * 主菜单上的图标、注册表条目预览都处在这个阶段。
     */
    public static boolean itemComponentsBound() {
        if (BuiltInRegistries.ITEM.wrapAsHolder(Items.AIR).areComponentsBound()) {
            return true;
        }
        ItemComponentsBootstrap.ensure();
        return false;
    }

    /** 组件未绑定时给空槽，绑定后照常构造 —— 图标类调用点用它替代裸 {@code new ItemStack(...)}。 */
    public static ItemStack safeItemStack(ItemLike item) {
        return itemComponentsBound() ? new ItemStack(item) : ItemStack.EMPTY;
    }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** Decodes Minecraft text JSON with the current registry; returns null on invalid input or failure. */
    public static Component jsonRawToText(String jsonRaw) {
        try {
            if (jsonRaw == null) return null;
            JsonElement jsonElement = JsonParser.parseString(jsonRaw);
            return jsonElement == null
                    ? null
                    : ComponentSerialization.CODEC
                            .parse(registry().createSerializationContext(JsonOps.INSTANCE), jsonElement)
                            .getOrThrow(JsonParseException::new);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Encodes text as Minecraft JSON with the current registry; returns null on null input or failure. */
    public static String textToJsonRaw(Component text) {
        if (text == null) return null;
        try {
            var re = ComponentSerialization.CODEC
                    .encodeStart(registry().createSerializationContext(JsonOps.INSTANCE), text)
                    .getOrThrow(JsonParseException::new);
            return GSON.toJson(re);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Returns the patched custom name or Component.empty() when absent; the implementation returns non-null despite its Nullable annotation. */
    @Nullable
    public static Component getCustomName(ItemStack stack) {
        var text = getInPatch(stack, CUSTOM_NAME);
        return text == null ? Component.empty() : text;
    }

    /** Sets the custom name; null or empty text removes the override. */
    public static void setCustomName(ItemStack stack, Component text) {
        setOrRemoveChange(stack, CUSTOM_NAME, Objects.equals(text, Component.empty()) ? null : text);
    }

    /** Sets the ordinary enchantment component; the default component removes its override. */
    public static void applyItemEnchant(ItemStack stack, ItemEnchantments ench) {
        setOrRemoveChange(stack, ENCHANTMENTS, Objects.equals(ench, ItemEnchantments.EMPTY) ? null : ench);
    }

    /** Returns the patched ordinary enchantments, or the default component when absent. */
    public static ItemEnchantments getItemEnchant(ItemStack stack) {
        var itemEnchant = getInPatch(stack, ENCHANTMENTS);
        return itemEnchant == null ? ItemEnchantments.EMPTY : itemEnchant;
    }

    private static final Map<String, EquipmentSlot> NAME_TO_SLOT = new HashMap<>();

    static {
        for (var re : EquipmentSlot.values()) {
            NAME_TO_SLOT.put(re.getName(), re);
        }
    }

    /** Returns the patched attribute modifiers, or the default component when absent. */
    public static ItemAttributeModifiers getEntityModifier(ItemStack stack) {
        var attr = getInPatch(stack, ATTRIBUTE_MODIFIERS);
        return attr == null ? ItemAttributeModifiers.EMPTY : attr;
    }

    /** Sets the attribute modifiers; the default component removes its override. */
    public static void applyEntityModifier(ItemStack stack, ItemAttributeModifiers data) {
        setOrRemoveChange(stack, ATTRIBUTE_MODIFIERS, Objects.equals(data, ItemAttributeModifiers.EMPTY) ? null : data);
    }

    /** Checks whether the unbreakable component has an explicit non-removal patch value. */
    public static boolean getIsUnbreakable(ItemStack stack) {
        return hasInPatch(stack, UNBREAKABLE);
    }

    /** Sets the unbreakable component; false removes the override rather than recording an explicit removal. */
    public static void setUnbreakable(ItemStack stack, boolean ub) {
        Unit component = getInPatch(stack, UNBREAKABLE);
        if (component == null) {
            setOrRemoveChange(stack, UNBREAKABLE, ub ? Unit.INSTANCE : null);
        } else {
            if (!ub) {
                setOrRemoveChange(stack, UNBREAKABLE, null);
            }
        }
    }

    /** Sets positive damage directly; zero or a negative value removes the damage override. */
    public static void setDamage(ItemStack stack, int damage) {
        if (stack == ItemStack.EMPTY) return;
        if (damage > 0) {
            stack.setDamageValue(damage);
        } else {
            setOrRemoveChange(stack, DAMAGE, null);
        }
    }

    private static final Style LORE_STYLE =
            Style.EMPTY.withColor(ChatFormatting.DARK_PURPLE).withItalic(true);

    /** Returns a mutable list copy of the patched lore lines; edits to the list do not update the stack. */
    public static List<Component> getLore(ItemStack stack) {
        var itemLore = getInPatch(stack, LORE);
        return itemLore == null ? new ArrayList<>() : new ArrayList<>(itemLore.lines());
    }

    /** Returns the lore component lines without copying; callers should treat the list as read-only. */
    public static List<Component> getLoreReadOnly(ItemStack stack) {
        var itemLore = getInPatch(stack, LORE);
        return itemLore == null ? List.of() : itemLore.lines();
    }

    /** Replaces lore lines; null or an empty list removes the override. */
    public static void setLore(ItemStack itemStack, List<Component> lore) {
        if (lore != null && !lore.isEmpty()) {
            setOrRemoveChange(itemStack, LORE, new ItemLore(lore));
        } else {
            setOrRemoveChange(itemStack, LORE, null);
        }
    }

    /** Returns lore lines as plain strings without preserving text styling. */
    public static List<String> getLoreString(ItemStack stack) {
        return getLoreReadOnly(stack).stream()
                .map(txt -> txt.getString().replace("§.", ""))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** Returns the patched stored enchantments, or the default component when absent. */
    public static ItemEnchantments getStoredEnchantment(ItemStack stack) {
        var ench = getInPatch(stack, STORED_ENCHANTMENTS);
        return ench == null ? ItemEnchantments.EMPTY : ench;
    }

    /** Forces the enchantment glint override to true; this method does not provide a disable operation. */
    public static void setEnchantmentGlow(ItemStack stack) {
        setOrRemoveChange(stack, ENCHANTMENT_GLINT_OVERRIDE, Boolean.TRUE);
    }

    /** Sets ordinary enchantments; the default component removes the override. */
    public static void setEnchantment(ItemStack stack, ItemEnchantments enchantments) {
        setOrRemoveChange(
                stack, ENCHANTMENTS, Objects.equals(enchantments, ItemEnchantments.EMPTY) ? null : enchantments);
    }

    /** Sets stored enchantments; the default component removes the override. */
    public static void setStoredEnchantment(ItemStack stack, ItemEnchantments enchantments) {
        setOrRemoveChange(
                stack, STORED_ENCHANTMENTS, Objects.equals(enchantments, ItemEnchantments.EMPTY) ? null : enchantments);
    }

    /** Returns the level of an enchantment in the patched ordinary enchantments. */
    public static int getEnchantmentLevel(ItemStack stack, ResourceKey<Enchantment> enchantment) {
        return getEnchantmentLevel(getItemEnchant(stack), enchantment);
    }

    /** Sets one ordinary enchantment level while preserving the others; non-positive levels remove it. */
    public static void setEnchantmentLevel(ItemStack stack, ResourceKey<Enchantment> enchantment, int level) {
        var ench = getItemEnchant(stack);
        var builder = new ItemEnchantments.Mutable(ench);
        builder.set(RegistryUtils.getRegistryEntry(registry(), enchantment), level);
        setEnchantment(stack, builder.toImmutable());
    }

    /** Returns a copy retaining all component patches, including damage and enchantments. */
    public static ItemStack getCleanedItem(ItemStack stack) {
        return getCleanedItem(stack, true);
    }

    /** Returns a copy while optionally removing the damage override. */
    public static ItemStack getCleanedItem(ItemStack stack, boolean keepDur) {
        return getCleanedItem(stack, keepDur, true);
    }

    /** Returns a copy while optionally removing damage, ordinary enchantments, and stored enchantments. */
    public static ItemStack getCleanedItem(ItemStack stack, boolean keepDur, boolean keepEnchant) {
        return getCleanedItem(stack, true, keepDur, keepEnchant);
    }

    /** When keepNBT is false, rebuilds from the default stack and discards all original components. */
    public static ItemStack getCleanedItem(ItemStack stack, boolean keepNBT, boolean keepDur, boolean keepEnchant) {
        return getCleanedItem(stack, -999, keepNBT, keepDur, keepEnchant);
    }

    /** Copies the stack and optionally changes its count; -999 means keep the original count. */
    public static ItemStack getCleanedItem(
            ItemStack stack, int setAmount, boolean keepNBT, boolean keepDur, boolean keepEnchant) {
        ItemStack cleaned = stack.getItem().getDefaultInstance();

        if (!keepNBT) {
            if (setAmount != -999) {
                cleaned.setCount(setAmount);
            }
            return cleaned;
        }
        ItemStack stackCopy = stack.copy();
        if (setAmount != -999) {
            stackCopy.setCount(setAmount);
        }
        if (!keepDur) {
            setOrRemoveChange(stackCopy, DAMAGE, null);
        }
        if (!keepEnchant) {
            setOrRemoveChange(stackCopy, ENCHANTMENTS, null);
            setOrRemoveChange(stackCopy, STORED_ENCHANTMENTS, null);
        }

        return stackCopy;
    }

    //#if MC >= 260300
    //$$ private static Map<DataComponentType, Optional> snapshotPatchValues(ItemStack stack) {
        //$$ Map<DataComponentType, Optional> map = new HashMap<>();
        //$$ var patch = stack.components.patch;
        //$$ if (patch != null) {
            //$$ for (DataComponentType<?> type : patch.keySet()) {
                //$$ map.put((DataComponentType) type, Optional.ofNullable(stack.components.get(type)));
            //$$ }
        //$$ }
        //$$ return map;
    //$$ }
    //#endif
    /** Compares item type and component patches while optionally ignoring damage, ordinary enchantments, or lore; stack count is ignored. */
    public static boolean matchItemWithout(
            ItemStack stack1, ItemStack stack2, boolean matchDur, boolean matchEnch, boolean matchLore) {

        if (stack1.isEmpty()) {
            return stack2.isEmpty();
        } else if (stack2.isEmpty()) {
            return false;
        } else if (!stack1.is(stack2.getItem())) {
            return false;
        }
        {
            // both not empty and with same item
            //            if(matchDur && matchEnch){
            //                return matchLore ? ItemStack.areItemsAndComponentsEqual(stack1, stack2) :
            // matchItemWithoutLore(stack1, stack2);
            //            }else{
            //                // optimize
            //                ItemStack clean1 = getCleanedItem(stack1, matchDur, matchEnch);
            //                ItemStack clean2 = getCleanedItem(stack2, matchDur, matchEnch);
            //                return matchLore ? ItemStack.areItemsAndComponentsEqual(clean1, clean2) :
            // matchItemWithoutLore(clean1, clean2);
            //            }
            if (matchDur && matchEnch && matchLore) {
                return ItemStack.isSameItemSameComponents(stack1, stack2);
            }
            var compound1 = stack1.components.patch;
            var compound2 = stack2.components.patch;
            if (compound1 == null || compound2 == null) {
                return compound1 == compound2;
            }

            //#if MC >= 260300
            //$$ Map<DataComponentType, Optional> map1 = snapshotPatchValues(stack1);
            //$$ Map<DataComponentType, Optional> map2 = snapshotPatchValues(stack2);
            //#else
            Map<DataComponentType, Optional> map1 = new HashMap<>(compound1);
            Map<DataComponentType, Optional> map2 = new HashMap<>(compound2);
            //#endif
            Optional n1;
            Optional n2;
            if (!matchLore) {
                n1 = map1.remove(LORE);
                n2 = map2.remove(LORE);
                // both having or not having lore
                if (!((n1 == null) ? (n2 == null || n2 == Optional.empty()) : (n2 != null && n2.isPresent()))) {
                    return false;
                }
            }

            if (!matchEnch) {
                n1 = map1.remove(ENCHANTMENTS);
                n2 = map2.remove(ENCHANTMENTS);
                // both having or not having lore
                if (!((n1 == null) ? (n2 == null || n2 == Optional.empty()) : (n2 != null && n2.isPresent()))) {
                    return false;
                }
            }
            if (!matchDur) {
                map1.remove(DAMAGE);
                map2.remove(DAMAGE);
            }
            return map1.equals(map2);
        }
    }

    /** Compares component patches while ignoring lore contents; lore presence must match and stack count is ignored. */
    public static boolean matchItemWithoutLore(ItemStack stack1, ItemStack stack2) {
        if (!stack1.is(stack2.getItem())) {
            return false;
        }
        if (stack1.isEmpty()) {
            return stack2.isEmpty();
        } else if (stack2.isEmpty()) {
            return false;
        } else {
            var compound1 = stack1.components.patch;
            var compound2 = stack2.components.patch;
            if (compound1 == null || compound2 == null) {
                return compound1 == compound2;
            }
            //#if MC >= 260300
            //$$ Map<DataComponentType, Optional> map1 = snapshotPatchValues(stack1);
            //$$ Map<DataComponentType, Optional> map2 = snapshotPatchValues(stack2);
            //#else
            Map<DataComponentType, Optional> map1 = new HashMap<>(compound1);
            Map<DataComponentType, Optional> map2 = new HashMap<>(compound2);
            //#endif
            var n1 = map1.remove(LORE);
            var n2 = map2.remove(LORE);
            // both having or not having lore
            return ((n1 == null) ? (n2 == null || n2 == Optional.empty()) : (n2 != null && n2.isPresent()))
                    && map1.equals(map2);
        }
    }

    /** 参与挖掘速度计算的属性。 */
    private static final List<Holder<Attribute>> MINING_ATTRIBUTES = List.of(
            Attributes.MINING_EFFICIENCY,
            Attributes.BLOCK_BREAK_SPEED,
            Attributes.SUBMERGED_MINING_SPEED);

    /** 参与挖掘速度计算的附魔。 */
    private static final List<ResourceKey<Enchantment>> MINING_ENCHANTMENTS =
            List.of(Enchantments.EFFICIENCY, Enchantments.AQUA_AFFINITY);

    /**
     * Compares everything on the stacks that affects mining speed when held: the tool component, the levels of
     * mining enchantments, and the main-hand bonuses to mining attributes. Item type, damage and other
     * components are ignored.
     */
    public static boolean matchItemMiningAbility(ItemStack stack1, ItemStack stack2) {
        return stack1 == stack2
                || Objects.equals(stack1.get(TOOL), stack2.get(TOOL))
                        && matchMiningEnchantments(stack1, stack2)
                        && matchMiningAttributes(stack1, stack2);
    }

    /** Compares item type and component patches, ignoring custom data except PublicBukkitValues; stack count is ignored. */
    public static boolean matchVersionedItem(ItemStack stack1, ItemStack stack2) {
        if (!stack1.is(stack2.getItem())) {
            return false;
        }
        if (stack1.isEmpty()) {
            return stack2.isEmpty();
        } else if (stack2.isEmpty()) {
            return false;
        } else {
            var compound1 = stack1.components.patch;
            var compound2 = stack2.components.patch;
            //#if MC >= 260300
            //$$ Map<DataComponentType, Optional> map1 = snapshotPatchValues(stack1);
            //$$ Map<DataComponentType, Optional> map2 = snapshotPatchValues(stack2);
            //#else
            Map<DataComponentType, Optional> map1 = compound1 == null ? new HashMap<>() : new HashMap<>(compound1);
            Map<DataComponentType, Optional> map2 = compound2 == null ? new HashMap<>() : new HashMap<>(compound2);
            //#endif
            var n1 = map1.remove(CUSTOM_DATA);
            var n2 = map2.remove(CUSTOM_DATA);
            // both having or not having lore
            if (map1.equals(map2)) {
                Tag nbt1 = (n1 == null || n1.isEmpty()) ? null : ((CustomData) n1.get()).tag.get(BUKKIT_NAMESPACE);
                Tag nbt2 = (n2 == null || n2.isEmpty()) ? null : ((CustomData) n2.get()).tag.get(BUKKIT_NAMESPACE);
                return Objects.equals(nbt1, nbt2);
            } else {
                return false;
            }
        }
    }

    private static boolean matchMiningEnchantments(ItemStack stack1, ItemStack stack2) {
        // 空手没有附魔组件，按没有附魔处理
        ItemEnchantments ench1 = stack1.getOrDefault(ENCHANTMENTS, ItemEnchantments.EMPTY);
        ItemEnchantments ench2 = stack2.getOrDefault(ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (ench1.equals(ench2)) {
            return true;
        }
        for (ResourceKey<Enchantment> key : MINING_ENCHANTMENTS) {
            Holder<Enchantment> entry = RegistryUtils.getRegistryEntry(registry(), key);
            if (entry != null && ench1.getLevel(entry) != ench2.getLevel(entry)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchMiningAttributes(ItemStack stack1, ItemStack stack2) {
        var modifiers1 = getMiningModifiers(stack1);
        var modifiers2 = getMiningModifiers(stack2);
        if (modifiers1.equals(modifiers2)) {
            return true;
        }
        // 修饰符不同但总增幅相同时，挖掘能力仍然一致
        for (Holder<Attribute> attribute : MINING_ATTRIBUTES) {
            double[] bonus1 = sumModifiers(modifiers1.getOrDefault(attribute, Map.of()));
            double[] bonus2 = sumModifiers(modifiers2.getOrDefault(attribute, Map.of()));
            for (int i = 0; i < bonus1.length; i++) {
                if (Math.abs(bonus1[i] - bonus2[i]) > 1.0E-6) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 主手持有该物品时对挖掘属性的修饰符（含附魔提供的），同一属性下相同 id 只保留最后一个，与实际应用时一致。 */
    private static Map<Holder<Attribute>, Map<Identifier, AttributeModifier>> getMiningModifiers(
            ItemStack stack) {
        Map<Holder<Attribute>, Map<Identifier, AttributeModifier>> modifiers = new HashMap<>();
        if (!stack.isEmpty()) {
            stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
                if (MINING_ATTRIBUTES.contains(attribute)) {
                    modifiers.computeIfAbsent(attribute, k -> new HashMap<>()).put(modifier.id(), modifier);
                }
            });
        }
        return modifiers;
    }

    /** 按运算类型汇总增幅：{加值, 基础倍率, 总倍率}。 */
    private static double[] sumModifiers(Map<Identifier, AttributeModifier> modifiers) {
        double add = 0.0D;
        double multipliedBase = 0.0D;
        double multipliedTotal = 1.0D;
        for (AttributeModifier modifier : modifiers.values()) {
            switch (modifier.operation()) {
                case ADD_VALUE -> add += modifier.amount();
                case ADD_MULTIPLIED_BASE -> multipliedBase += modifier.amount();
                case ADD_MULTIPLIED_TOTAL -> multipliedTotal *= 1.0D + modifier.amount();
            }
        }
        return new double[] {add, multipliedBase, multipliedTotal};
    }

    protected static String BUKKIT_NAMESPACE = "PublicBukkitValues";
    protected static String SLIMEFUN_ID_PATH = "slimefun:slimefun_item";
    protected static boolean isGrassOrShortGrass =
            BuiltInRegistries.ITEM.getValue(new Identifier("minecraft", "grass")) != Items.AIR;

    /** Creates a vanilla item by path; player_head may use a dollar-suffix profile, and the literal ID null means no Slimefun ID. */
    public static ItemStack newItem(String type, String id) {
        String[] typedString = type.split("[$]");
        String typedStr = typedString[0].toLowerCase(Locale.ROOT);
        if ("grass".equals(typedStr) || "short_grass".equals(typedStr)) {
            typedStr = isGrassOrShortGrass ? "grass" : "short_grass";
        }
        Item typed = BuiltInRegistries.ITEM.getValue(new Identifier("minecraft", typedStr));

        ItemStack stacked = new ItemStack(typed);
        if (typedString.length == 2) {
            if (typed == Items.PLAYER_HEAD) {
                setOrRemoveChange(
                        stacked, PROFILE, BukkitItemStackUtils.buildPlayerHeadProfileCSCoreLib(typedString[1]));
            }
        }
        if (id != null && !"null".equals(id)) {
            setSfId(stacked, id);
        }
        return stacked.isEmpty() ? null : stacked;
    }

    /** Checks whether the stack has non-empty custom data in its component patch. */
    public static boolean hasCustomData(ItemStack itemStack) {
        CustomData customData = getInPatch(itemStack, CUSTOM_DATA);
        return customData != null && !customData.isEmpty();
    }

    private static final CompoundTag EMPTY = new CompoundTag(ImmutableMap.of());

    /** Returns the custom-data NBT without copying; do not mutate the returned object directly. */
    public static CompoundTag getCustomDataReadOnly(ItemStack itemStack) {
        CustomData customData = getInPatch(itemStack, CUSTOM_DATA);
        return customData == null ? EMPTY : customData.tag;
    }

    /** Updates a copy of custom data; a null or empty result removes the patch entry. */
    public static void mapCustomData(ItemStack itemStack, UnaryOperator<CompoundTag> updater) {
        CustomData customData = getInPatch(itemStack, CUSTOM_DATA);
        CompoundTag nbtCompound;
        if (customData == null) {
            nbtCompound = new CompoundTag();
        } else {
            nbtCompound = customData.copyTag();
        }
        nbtCompound = updater.apply(nbtCompound);
        if (nbtCompound == null || nbtCompound.isEmpty()) {
            setOrRemoveChange(itemStack, CUSTOM_DATA, null);
        } else {
            setOrRemoveChange(itemStack, CUSTOM_DATA, new CustomData(nbtCompound));
        }
    }

    /** Mutates a copy of custom data; an empty result removes the patch entry. */
    public static void updateCustomData(ItemStack itemStack, Consumer<CompoundTag> updater) {
        CustomData customData = getInPatch(itemStack, CUSTOM_DATA);
        CompoundTag nbtCompound;
        if (customData == null) {
            nbtCompound = new CompoundTag();
        } else {
            nbtCompound = customData.copyTag();
        }
        updater.accept(nbtCompound);
        if (nbtCompound == null || nbtCompound.isEmpty()) {
            setOrRemoveChange(itemStack, CUSTOM_DATA, null);
        } else {
            setOrRemoveChange(itemStack, CUSTOM_DATA, new CustomData(nbtCompound));
        }
    }

    /** Returns the PublicBukkitValues child compound without copying, or null when absent. */
    public static CompoundTag getBukkitValueReadOnly(ItemStack stack) {
        CompoundTag compound = getCustomDataReadOnly(stack);
        return getBukkitValue(compound);
    }

    /** Returns the PublicBukkitValues child of the supplied custom-data compound, or null when absent. */
    public static CompoundTag getBukkitValue(@Nonnull CompoundTag nbt) {
        return nbt.get(BUKKIT_NAMESPACE) instanceof CompoundTag cpd ? cpd : null;
    }

    private static CompoundTag createBukkitValue(CompoundTag nbt) {
        CompoundTag nbt0;
        if (nbt.get(BUKKIT_NAMESPACE) instanceof CompoundTag nbt2) {
            return nbt2;
        }
        nbt0 = new CompoundTag();

        nbt.put(BUKKIT_NAMESPACE, nbt0);
        return nbt0;
    }

    /** Reads a Slimefun ID from a PublicBukkitValues compound, not from the outer custom-data compound. */
    public static String getSfIdFromBukkitValues(CompoundTag ntb) {
        return ntb == null
                ? null
                : (ntb.get(SLIMEFUN_ID_PATH) instanceof StringTag nbtString ? nbtString.value() : null);
    }

    /** Reads a Slimefun ID from the outer custom-data compound. */
    public static String getSfId(CompoundTag nbt) {
        CompoundTag bukkitValues = getBukkitValue(nbt);
        if (bukkitValues == null) return null;
        return getSfIdFromBukkitValues(bukkitValues);
    }

    /** Sets or removes the Slimefun ID while preserving other Bukkit values; the string null is stored literally. */
    public static void setSfId(ItemStack stack, String id) {
        if (id == null || id.isEmpty()) {
            mapCustomData(stack, (nbt) -> {
                var nbt0 = getBukkitValue(nbt);
                if (nbt0 != null) {
                    nbt0.remove(SLIMEFUN_ID_PATH);
                    if (nbt0.isEmpty()) {
                        nbt.remove(BUKKIT_NAMESPACE);
                    }
                }
                return nbt;
            });
        } else {
            mapCustomData(stack, (nbt) -> {
                CompoundTag compound = createBukkitValue(nbt);
                compound.putString(SLIMEFUN_ID_PATH, id);
                return nbt;
            });
        }
    }

    /** Reads the Slimefun ID from the stack custom data. */
    public static String getSfId(ItemStack stack) {
        CompoundTag bukkitValues = getBukkitValueReadOnly(stack);
        if (bukkitValues == null) return null;
        return getSfIdFromBukkitValues(bukkitValues);
    }

    /** Returns a new stack with the requested item type, original count, and component patches. */
    public static ItemStack withTypeChange(ItemStack itemStack, Item typeChange) {
        return itemStack.transmuteCopyIgnoreEmpty((ItemLike) typeChange, itemStack.getCount());
    }

    /** Sets the version-specific custom model data component. */
    public static void setCustomModelData(ItemStack stack, int customModelData) {
        setOrRemoveChange(stack, CUSTOM_MODEL_DATA, VItem.getInstance().createModelData(customModelData));
    }

    /** Returns an enchantment level from a component; null components return zero. */
    public static int getEnchantmentLevel(ItemEnchantments component, ResourceKey<Enchantment> key) {
        if (component == null) return 0;
        var enchantmentRegistry = ItemStackUtils.registry().lookupOrThrow(Registries.ENCHANTMENT);
        return component.getLevel(enchantmentRegistry.getOrThrow(key));
    }

    //    public static double getAttributeValue(ItemStack stack)
}
