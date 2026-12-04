package me.matl114.hacks.utils.world;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import me.matl114.managers.config.ConfigEnum;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public enum OreType implements ConfigEnum {
    COAL(
            List.of(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE),
            List.of(Items.COAL),
            Blocks.COAL_BLOCK,
            null,
            null,
            Items.COAL,
            null,
            true),
    DIAMOND(
            List.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE),
            List.of(Items.DIAMOND),
            Blocks.DIAMOND_BLOCK,
            null,
            null,
            Items.DIAMOND,
            null,
            true),
    EMERALD(
            List.of(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE),
            List.of(Items.EMERALD),
            Blocks.EMERALD_BLOCK,
            null,
            null,
            Items.EMERALD,
            null,
            true),
    LAPIS(
            List.of(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE),
            List.of(Items.LAPIS_LAZULI),
            Blocks.LAPIS_BLOCK,
            null,
            null,
            Items.LAPIS_LAZULI,
            null,
            true),
    REDSTONE(
            List.of(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE),
            List.of(Items.REDSTONE),
            Blocks.REDSTONE_BLOCK,
            null,
            null,
            Items.REDSTONE,
            null,
            true),
    IRON(
            List.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE),
            List.of(Items.RAW_IRON),
            Blocks.IRON_BLOCK,
            Blocks.RAW_IRON_BLOCK,
            Items.IRON_NUGGET,
            Items.IRON_INGOT,
            Items.RAW_IRON,
            false),
    GOLD(
            List.of(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE),
            List.of(Items.RAW_GOLD, Items.GOLD_NUGGET),
            Blocks.GOLD_BLOCK,
            Blocks.RAW_GOLD_BLOCK,
            Items.GOLD_NUGGET,
            Items.GOLD_INGOT,
            Items.RAW_GOLD,
            true),
    COPPER(
            List.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE),
            List.of(Items.RAW_COPPER),
            //#if MC >= 260200
            Blocks.COPPER_BLOCK.weathering().unaffected(),
            //#else
            //$$ Blocks.COPPER_BLOCK,
            //#endif
            Blocks.RAW_COPPER_BLOCK,
            null,
            Items.COPPER_INGOT,
            Items.RAW_COPPER,
            false),
    QUARTZ(List.of(Blocks.NETHER_QUARTZ_ORE), List.of(Items.QUARTZ), null, null, null, Items.QUARTZ, null, true),
    NETHERITE(
            List.of(Blocks.ANCIENT_DEBRIS),
            List.of(Items.ANCIENT_DEBRIS, Items.NETHERITE_SCRAP),
            Blocks.NETHERITE_BLOCK,
            null,
            null,
            Items.NETHERITE_INGOT,
            null,
            false);

    private final List<Block> blocks;
    private final List<Item> potentialDrops;
    private final Optional<Block> compressBlock;
    private final Optional<Block> compressRawBlock;
    private final Optional<Item> nugget;
    private final Optional<Item> ingot;
    private final Optional<Item> raw;
    private final boolean dropsXp;

    OreType(
            List<Block> blocks,
            List<Item> potentialDrops,
            Block compressBlock,
            Block compressRawBlock,
            Item nugget,
            Item ingot,
            Item raw,
            boolean dropsXp) {
        this.blocks = blocks;
        this.potentialDrops = potentialDrops;
        this.compressBlock = Optional.ofNullable(compressBlock);
        this.compressRawBlock = Optional.ofNullable(compressRawBlock);
        this.nugget = Optional.ofNullable(nugget);
        this.ingot = Optional.ofNullable(ingot);
        this.raw = Optional.ofNullable(raw);
        this.dropsXp = dropsXp;
    }

    public List<Block> blocks() {
        return blocks;
    }

    public List<Item> potentialDrops() {
        return potentialDrops;
    }

    public Optional<Block> compressBlock() {
        return compressBlock;
    }

    public Optional<Block> compressRawBlock() {
        return compressRawBlock;
    }

    public Optional<Item> nugget() {
        return nugget;
    }

    public Optional<Item> ingot() {
        return ingot;
    }

    public Optional<Item> raw() {
        return raw;
    }

    public boolean dropsXp(Block block) {
        return dropsXp && contains(block) && (this != GOLD || block == Blocks.NETHER_GOLD_ORE);
    }

    public boolean contains(Block block) {
        return blocks.contains(block);
    }

    public boolean relative(Item item) {
        return blocks.stream().anyMatch(block -> block.asItem() == item)
                || potentialDrops.contains(item)
                || compressBlock.map(block -> block.asItem() == item).orElse(false)
                || compressRawBlock.map(block -> block.asItem() == item).orElse(false)
                || nugget.filter(value -> value == item).isPresent()
                || ingot.filter(value -> value == item).isPresent()
                || raw.filter(value -> value == item).isPresent();
    }

    public static Optional<OreType> forBlock(Block block) {
        return Arrays.stream(values()).filter(type -> type.contains(block)).findFirst();
    }

    public static Optional<OreType> forItem(Item item) {
        return Arrays.stream(values()).filter(type -> type.relative(item)).findFirst();
    }

    @Override
    public String getConfigEnumType() {
        return "world_ore_types";
    }
}
