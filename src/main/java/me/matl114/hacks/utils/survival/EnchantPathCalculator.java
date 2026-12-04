package me.matl114.hacks.utils.survival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.jetbrains.annotations.Nullable;

/** Calculates anvil merge trees without accessing the client. */
public final class EnchantPathCalculator {
    /** Anvil operations at or above this cost are unavailable outside creative mode. */
    public static final int TOO_EXPENSIVE = 40;
    /** Maximum number of enchanted books considered in one search. */
    public static final int MAX_BOOKS = 10;

    /** Cost objective used to compare merge paths. */
    public enum CostMetric {
        /** Uses the sum of anvil level costs. */
        LEVELS,
        /** Uses XP points spent when each step starts at level zero. */
        EXPERIENCE;

        /** Returns this metric's weight for an anvil level cost. */
        public long weight(int levelCost) {
            return this == LEVELS ? levelCost : experienceForLevels(levelCost);
        }
    }

    /** Returns the XP required to gain the given number of levels from level zero. */
    public static long experienceForLevels(int levels) {
        if (levels <= 0) {
            return 0;
        }
        long experience = 0;
        for (int level = 0; level < levels; level++) {
            experience += experienceToNextLevel(level);
        }
        return experience;
    }

    /** Returns vanilla XP to the next level (Player#getNextLevelExperience). */
    public static int experienceToNextLevel(int level) {
        return level >= 30 ? 112 + (level - 30) * 9 : level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2;
    }

    private EnchantPathCalculator() {}

    /** A leaf or anvil merge in a calculated path. */
    public sealed interface Node permits Leaf, Merge {
        /** Returns the stack represented by this node. */
        ItemStack stack();

        /** Returns the number of merges from this node to its deepest leaf. */
        int depth();

        /** Returns the number of input leaves represented by this node. */
        int leafCount();
    }

    /** A copied input stack in a merge tree. */
    public record Leaf(ItemStack stack) implements Node {
        /** Returns zero for a leaf. */
        @Override
        public int depth() {
            return 0;
        }

        /** Returns one for a leaf. */
        @Override
        public int leafCount() {
            return 1;
        }
    }

    /** An anvil merge and its resulting stack. */
    public record Merge(Node left, Node right, ItemStack stack, int cost) implements Node {
        /** Returns the deepest child depth plus one. */
        @Override
        public int depth() {
            return 1 + Math.max(left.depth(), right.depth());
        }

        /** Returns the sum of the child leaf counts. */
        @Override
        public int leafCount() {
            return left.leafCount() + right.leafCount();
        }
    }

    /** The output stack and level cost of one simulated anvil operation. */
    public record AnvilResult(ItemStack output, int cost) {}

    /**
     * The optimal tree, level total, selected weight, highest single-step cost, and unreachable enchantments.
     * @param root the calculated merge tree
     * @param totalCost the sum of merge level costs
     * @param totalWeight the total weight for {@code metric}
     * @param metric the cost metric used to select the tree
     * @param maxStepCost the highest single merge level cost
     * @param unreachable enchantments that cannot be applied
     */
    public record Result(
            Node root,
            long totalCost,
            long totalWeight,
            CostMetric metric,
            int maxStepCost,
            List<Holder<Enchantment>> unreachable) {}

    /** Missing enchantments and the result of planning with available books. */
    public record BookPlan(
            @Nullable Result result,
            List<Holder<Enchantment>> uncovered,
            List<Holder<Enchantment>> unreachable) {
        /** Returns whether every missing enchantment is covered by a chosen book. */
        public boolean complete() {
            return uncovered.isEmpty();
        }
    }

    /** Simulates vanilla's enchantment-combination branch for an anvil operation. */
    public static @Nullable AnvilResult simulate(ItemStack first, ItemStack second, boolean creative) {
        if (first == null
                || second == null
                || first.isEmpty()
                || second.isEmpty()
                || !EnchantmentHelper.canStoreEnchantments(first)
                || !second.is(Items.ENCHANTED_BOOK)
                || !second.has(DataComponents.STORED_ENCHANTMENTS)) {
            return null;
        }

        ItemEnchantments.Mutable builder =
                new ItemEnchantments.Mutable(EnchantmentHelper.getEnchantmentsForCrafting(first));
        ItemEnchantments incomingEnchantments =
                second.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        long operationCost = 0;
        long priorWorkCost = (long) repairCost(first) + repairCost(second);
        boolean applied = false;
        boolean rejected = false;

        for (var entry : incomingEnchantments.entrySet()) {
            Holder<Enchantment> enchantment = entry.getKey();
            int existingLevel = builder.getLevel(enchantment);
            int resultLevel = entry.getIntValue();
            resultLevel = existingLevel == resultLevel ? resultLevel + 1 : Math.max(resultLevel, existingLevel);
            boolean acceptable =
                    enchantment.value().canEnchant(first) || creative || first.is(Items.ENCHANTED_BOOK);

            for (Holder<Enchantment> existing : builder.keySet()) {
                if (!existing.equals(enchantment) && !Enchantment.areCompatible(enchantment, existing)) {
                    acceptable = false;
                    operationCost++;
                }
            }

            if (acceptable) {
                applied = true;
                resultLevel = Math.min(resultLevel, enchantment.value().getMaxLevel());
                builder.set(enchantment, resultLevel);
                int enchantmentCost = Math.max(1, enchantment.value().getAnvilCost() / 2);
                operationCost += (long) enchantmentCost * resultLevel;
            } else {
                rejected = true;
            }
        }

        if ((rejected && !applied) || operationCost <= 0) {
            return null;
        }

        int cost = (int) Math.min(Math.max(0L, priorWorkCost + operationCost), Integer.MAX_VALUE);
        ItemStack output = first.copy();
        output.setCount(1);
        EnchantmentHelper.setEnchantments(output, builder.toImmutable());
        output.set(DataComponents.REPAIR_COST, nextRepairCost(first, second));
        return new AnvilResult(output, cost);
    }

    /** Calculates the optimal path from a blank tool to the template enchantments. */
    public static @Nullable Result fromBlank(ItemStack template, boolean creative) {
        return fromBlank(template, creative, CostMetric.LEVELS);
    }

    /** Calculates the optimal path from a blank tool using the selected cost metric. */
    public static @Nullable Result fromBlank(ItemStack template, boolean creative, CostMetric metric) {
        if (template == null || template.isEmpty()) {
            return null;
        }
        ItemEnchantments enchantments =
                template.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (enchantments.isEmpty()) {
            return new Result(new Leaf(new ItemStack(template.getItem())), 0, 0, metric, 0, List.of());
        }

        ItemStack tool = new ItemStack(template.getItem());
        List<ItemStack> books = new ArrayList<>();
        for (var entry : enchantments.entrySet()) {
            books.add(book(entry.getKey(), entry.getIntValue()));
        }
        return solve(tool, books, List.of(), creative, metric);
    }

    /** Calculates the optimal path from a current tool to the template enchantments. */
    public static @Nullable Result fromCurrent(ItemStack current, ItemStack template, boolean creative) {
        return fromCurrent(current, template, creative, CostMetric.LEVELS);
    }

    /** Calculates the optimal path from a current tool using the selected cost metric. */
    public static @Nullable Result fromCurrent(
            ItemStack current, ItemStack template, boolean creative, CostMetric metric) {
        if (current == null || template == null || current.isEmpty() || template.isEmpty()) {
            return null;
        }

        ItemStack tool = current.copy();
        tool.setCount(1);
        List<ItemStack> books = new ArrayList<>();
        Classification classification = classifyMissing(tool, template, creative);
        for (MissingEnchantment missing : classification.missing()) {
            books.add(book(missing.enchantment(), missing.targetLevel()));
        }

        if (books.isEmpty()) {
            return new Result(new Leaf(tool), 0, 0, metric, 0, classification.unreachable());
        }
        return solve(tool, books, classification.unreachable(), creative, metric);
    }

    /** Returns the missing template enchantments in template order. */
    public static List<Holder<Enchantment>> missingEnchantments(
            ItemStack tool, ItemStack template, boolean creative) {
        if (tool == null || template == null || tool.isEmpty() || template.isEmpty()) {
            return List.copyOf(List.of());
        }
        ItemStack toolCopy = tool.copy();
        toolCopy.setCount(1);
        List<Holder<Enchantment>> missing = new ArrayList<>();
        for (MissingEnchantment enchantment :
                classifyMissing(toolCopy, template, creative).missing()) {
            missing.add(enchantment.enchantment());
        }
        return List.copyOf(missing);
    }

    /** Returns the minimum book level that covers a target enchantment level. */
    public static int requiredBookLevel(Holder<Enchantment> enchantment, int targetLevel) {
        return Math.max(enchantment.value().getMaxLevel(), targetLevel);
    }

    /** Returns whether a single enchanted book covers only missing enchantments at their required levels. */
    public static boolean isUsableBook(ItemStack book, ItemStack tool, ItemStack template, boolean creative) {
        if (book == null
                || !book.is(Items.ENCHANTED_BOOK)
                || book.getCount() != 1
                || tool == null
                || template == null) {
            return false;
        }
        ItemEnchantments storedEnchantments =
                book.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (storedEnchantments.isEmpty()) {
            return false;
        }

        ItemStack toolCopy = tool.copy();
        if (!toolCopy.isEmpty()) {
            toolCopy.setCount(1);
        }
        List<MissingEnchantment> missing =
                classifyMissing(toolCopy, template, creative).missing();
        for (var stored : storedEnchantments.entrySet()) {
            boolean coversMissing = false;
            for (MissingEnchantment target : missing) {
                if (target.enchantment().equals(stored.getKey())
                        && stored.getIntValue() >= requiredBookLevel(target.enchantment(), target.targetLevel())) {
                    coversMissing = true;
                    break;
                }
            }
            if (!coversMissing) {
                return false;
            }
        }
        return true;
    }

    /** Plans a complete set of disjoint book coverage and its lowest-cost merge tree. */
    public static BookPlan planWithBooks(
            ItemStack toolInput, List<ItemStack> books, ItemStack template, boolean creative, CostMetric metric) {
        ItemStack tool = toolInput.copy();
        tool.setCount(1);
        Classification classification = classifyMissing(tool, template, creative);
        List<MissingEnchantment> missing = classification.missing();
        List<Holder<Enchantment>> unreachable = List.copyOf(classification.unreachable());
        if (missing.isEmpty()) {
            return new BookPlan(
                    new Result(new Leaf(tool), 0, 0, metric, 0, unreachable), List.copyOf(List.of()), unreachable);
        }

        List<UsableBook> usable = new ArrayList<>();
        for (int index = 0; index < books.size(); index++) {
            ItemStack candidate = books.get(index);
            if (!isUsableBook(candidate, tool, template, creative)) {
                continue;
            }
            ItemStack copy = candidate.copy();
            ItemEnchantments storedEnchantments =
                    copy.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            int coverageCount = 0;
            for (var stored : storedEnchantments.entrySet()) {
                for (MissingEnchantment target : missing) {
                    if (target.enchantment().equals(stored.getKey())) {
                        coverageCount++;
                        break;
                    }
                }
            }
            usable.add(new UsableBook(copy, index, coverageCount));
        }
        usable.sort(Comparator.comparingInt(UsableBook::coverageCount)
                .reversed()
                .thenComparingInt(book -> repairCost(book.stack()))
                .thenComparingInt(UsableBook::originalIndex));

        Set<Holder<Enchantment>> covered = new HashSet<>();
        List<ItemStack> chosen = new ArrayList<>();
        for (UsableBook book : usable) {
            ItemEnchantments storedEnchantments = book.stack()
                    .getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            boolean overlaps = false;
            for (var stored : storedEnchantments.entrySet()) {
                if (covered.contains(stored.getKey())) {
                    overlaps = true;
                    break;
                }
            }
            if (overlaps) {
                continue;
            }
            chosen.add(book.stack());
            for (var stored : storedEnchantments.entrySet()) {
                covered.add(stored.getKey());
            }
        }

        List<Holder<Enchantment>> uncovered = new ArrayList<>();
        for (MissingEnchantment target : missing) {
            if (!covered.contains(target.enchantment())) {
                uncovered.add(target.enchantment());
            }
        }
        if (!uncovered.isEmpty()) {
            return new BookPlan(null, List.copyOf(uncovered), unreachable);
        }
        Result result = solve(tool, chosen, unreachable, creative, metric);
        return new BookPlan(result, List.copyOf(List.of()), unreachable);
    }

    /** Returns the next merge to execute, preferring merges in the right subtree. */
    public static @Nullable Merge nextStep(Node root) {
        if (!(root instanceof Merge merge)) {
            return null;
        }
        if (merge.right() instanceof Merge) {
            return nextStep(merge.right());
        }
        if (merge.left() instanceof Merge) {
            return nextStep(merge.left());
        }
        return merge;
    }

    private static Classification classifyMissing(ItemStack tool, ItemStack template, boolean creative) {
        ItemEnchantments templateEnchantments =
                template.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        ItemEnchantments.Mutable currentEnchantments =
                new ItemEnchantments.Mutable(EnchantmentHelper.getEnchantmentsForCrafting(tool));
        List<MissingEnchantment> missing = new ArrayList<>();
        List<Holder<Enchantment>> unreachable = new ArrayList<>();

        for (var entry : templateEnchantments.entrySet()) {
            Holder<Enchantment> enchantment = entry.getKey();
            int targetLevel = entry.getIntValue();
            if (currentEnchantments.getLevel(enchantment) >= targetLevel) {
                continue;
            }

            boolean canApply = creative || enchantment.value().canEnchant(tool);
            for (Holder<Enchantment> existing : currentEnchantments.keySet()) {
                if (!existing.equals(enchantment) && !Enchantment.areCompatible(enchantment, existing)) {
                    canApply = false;
                    break;
                }
            }
            if (canApply) {
                missing.add(new MissingEnchantment(enchantment, targetLevel));
            } else {
                unreachable.add(enchantment);
            }
        }
        return new Classification(List.copyOf(missing), List.copyOf(unreachable));
    }

    private static @Nullable Result solve(
            ItemStack tool,
            List<ItemStack> books,
            List<Holder<Enchantment>> unreachable,
            boolean creative,
            CostMetric metric) {
        if (books.size() > MAX_BOOKS) {
            return null;
        }

        List<ItemStack> items = new ArrayList<>(books.size() + 1);
        items.add(tool);
        items.addAll(books);
        int fullMask = (1 << items.size()) - 1;
        List<List<Entry>> table = buildTable(items, creative, metric);
        List<Entry> complete = table.get(fullMask);
        if (complete.isEmpty()) {
            return null;
        }
        Entry best = complete.get(0);
        for (int index = 1; index < complete.size(); index++) {
            Entry candidate = complete.get(index);
            if (candidate.weight() < best.weight()
                    || (candidate.weight() == best.weight()
                            && (candidate.repairCost() < best.repairCost()
                                    || (candidate.repairCost() == best.repairCost()
                                            && candidate.levels() < best.levels())))) {
                best = candidate;
            }
        }
        return new Result(
                best.node(), best.levels(), best.weight(), metric, maxStepCost(best.node()), List.copyOf(unreachable));
    }

    private static List<List<Entry>> buildTable(List<ItemStack> items, boolean creative, CostMetric metric) {
        int fullMask = (1 << items.size()) - 1;
        List<List<Entry>> table = new ArrayList<>(fullMask + 1);
        for (int mask = 0; mask <= fullMask; mask++) {
            table.add(new ArrayList<>());
        }
        for (int index = 0; index < items.size(); index++) {
            ItemStack item = items.get(index);
            table.get(1 << index).add(new Entry(new Leaf(item.copy()), 0, 0, repairCost(item)));
        }

        for (int size = 2; size <= items.size(); size++) {
            for (int mask = 1; mask <= fullMask; mask++) {
                if (Integer.bitCount(mask) != size) {
                    continue;
                }
                List<Entry> candidates = table.get(mask);
                for (int leftMask = (mask - 1) & mask; leftMask != 0; leftMask = (leftMask - 1) & mask) {
                    if ((mask & 1) != 0 && (leftMask & 1) == 0) {
                        continue;
                    }
                    int rightMask = mask ^ leftMask;
                    for (Entry left : table.get(leftMask)) {
                        for (Entry right : table.get(rightMask)) {
                            AnvilResult merge =
                                    simulate(left.node().stack(), right.node().stack(), creative);
                            if (merge == null || (!creative && merge.cost() >= TOO_EXPENSIVE)) {
                                continue;
                            }
                            Entry candidate = new Entry(
                                    new Merge(left.node(), right.node(), merge.output(), merge.cost()),
                                    left.weight() + right.weight() + metric.weight(merge.cost()),
                                    left.levels() + right.levels() + merge.cost(),
                                    repairCost(merge.output()));
                            addPareto(candidates, candidate);
                        }
                    }
                }
            }
        }
        return table;
    }

    private static void addPareto(List<Entry> entries, Entry candidate) {
        for (Entry entry : entries) {
            if (entry.repairCost() <= candidate.repairCost() && entry.weight() <= candidate.weight()) {
                if (entry.repairCost() < candidate.repairCost()
                        || entry.weight() < candidate.weight()
                        || entry.levels() <= candidate.levels()) {
                    return;
                }
            }
        }
        entries.removeIf(entry -> candidate.repairCost() <= entry.repairCost() && candidate.weight() <= entry.weight());
        entries.add(candidate);
    }

    private static ItemStack book(Holder<Enchantment> enchantment, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        ItemEnchantments.Mutable builder = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        builder.set(enchantment, level);
        book.set(DataComponents.STORED_ENCHANTMENTS, builder.toImmutable());
        return book;
    }

    private static int repairCost(ItemStack stack) {
        return stack.getOrDefault(DataComponents.REPAIR_COST, 0);
    }

    private static int nextRepairCost(ItemStack first, ItemStack second) {
        long priorWork = Math.max(repairCost(first), repairCost(second));
        return (int) Math.min(priorWork * 2L + 1L, Integer.MAX_VALUE);
    }

    private static int maxStepCost(Node node) {
        if (node instanceof Merge merge) {
            return Math.max(merge.cost(), Math.max(maxStepCost(merge.left()), maxStepCost(merge.right())));
        }
        return 0;
    }

    private record MissingEnchantment(Holder<Enchantment> enchantment, int targetLevel) {}

    private record UsableBook(ItemStack stack, int originalIndex, int coverageCount) {}

    private record Classification(List<MissingEnchantment> missing, List<Holder<Enchantment>> unreachable) {}

    private record Entry(Node node, long weight, long levels, int repairCost) {}
}
