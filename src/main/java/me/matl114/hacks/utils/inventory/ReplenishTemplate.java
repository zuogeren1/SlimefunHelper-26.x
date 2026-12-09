package me.matl114.hacks.utils.inventory;

import java.util.List;
import java.util.Objects;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public record ReplenishTemplate(ItemStack stackTemplate, int hash) {
    public ReplenishTemplate(ItemStack stack) {
        this(stack.copyWithCount(1), hashTemplate(stack));
    }

    public static ReplenishTemplate of(ItemStack stack) {
        return new ReplenishTemplate(stack);
    }

    /** Template of {@code item} with its default components. */
    public static ReplenishTemplate of(Item item) {
        return new ReplenishTemplate(new ItemStack(item));
    }

    private static int hashTemplate(ItemStack stack) {
        int code = stack.getItem().hashCode();
        for (var re : MUST_MATCH) {
            var r = stack.get(re);
            code = 31 * code + (r == null ? 0 : r.hashCode());
        }
        return code;
    }

    public boolean match(ItemStack stack) {
        return canReplenish(stackTemplate, stack);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || (o instanceof ReplenishTemplate temp && match(temp.stackTemplate));
    }

    private static final List<DataComponentType<?>> MUST_MATCH = List.of(
            DataComponents.FIREWORKS,
            DataComponents.CONSUMABLE,
            DataComponents.DEATH_PROTECTION,
            DataComponents.POTION_CONTENTS,
            DataComponents.POTION_DURATION_SCALE,
            DataComponents.OMINOUS_BOTTLE_AMPLIFIER);

    @Override
    public int hashCode() {
        return hash;
    }

    public static boolean canReplenish(ItemStack template, ItemStack realStack) {
        return template.is(realStack.getItem())
                && MUST_MATCH.stream().allMatch(s -> Objects.equals(template.get(s), realStack.get(s)));
    }
}
