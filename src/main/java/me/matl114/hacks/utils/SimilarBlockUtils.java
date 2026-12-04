package me.matl114.hacks.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

public final class SimilarBlockUtils {
    private static final List<String> WOOD_TYPES = List.of(
            "oak",
            "spruce",
            "birch",
            "jungle",
            "acacia",
            "cherry",
            "dark_oak",
            "pale_oak",
            "mangrove",
            "bamboo",
            "crimson",
            "warped");
    private static final List<String> DYE_COLORS = List.of(
            "white",
            "orange",
            "magenta",
            "light_blue",
            "yellow",
            "lime",
            "pink",
            "gray",
            "light_gray",
            "cyan",
            "purple",
            "blue",
            "brown",
            "green",
            "red",
            "black");

    private SimilarBlockUtils() {}

    public static boolean isSimilarBlock(Block a, Block b) {
        if (a == b) {
            return false;
        }
        String aShape = Holder.DATA.blockToShape.get(a);
        return aShape != null && Objects.equals(aShape, Holder.DATA.blockToShape.get(b));
    }

    public static List<Block> getSimilarBlocks(Block block) {
        String shape = Holder.DATA.blockToShape.get(block);
        List<Block> blocks = shape == null ? null : Holder.DATA.shapeToBlocks.get(shape);
        if (blocks == null || blocks.size() <= 1) {
            return List.of();
        }
        List<Block> similarBlocks = new ArrayList<>(blocks.size() - 1);
        for (Block similarBlock : blocks) {
            if (similarBlock != block) {
                similarBlocks.add(similarBlock);
            }
        }
        return List.copyOf(similarBlocks);
    }

    public static BlockState copyProperties(BlockState from, Block to) {
        if (from.getBlock() == to) {
            return from;
        }
        BlockState result = to.defaultBlockState();
        for (Property<?> property : from.getProperties()) {
            if (to.getStateDefinition().getProperties().contains(property)) {
                result = copyProperty(from, result, property);
            }
        }
        return result;
    }

    private static <T extends Comparable<T>> BlockState copyProperty(
            BlockState from, BlockState to, Property<T> property) {
        return to.setValue(property, from.getValue(property));
    }

    private static SimilarBlockData buildData() {
        Map<String, String> pathToShape = new LinkedHashMap<>();
        String[] suffixes = {
            "planks",
            "stairs",
            "slab",
            "fence",
            "fence_gate",
            "door",
            "trapdoor",
            "pressure_plate",
            "button",
            "sign",
            "wall_sign",
            "hanging_sign",
            "wall_hanging_sign",
            "shelf"
        };
        String[] shapes = {
            "planks",
            "stairs",
            "slab",
            "fence",
            "fence_gate",
            "door",
            "trapdoor",
            "pressure_plate",
            "button",
            "sign",
            "wall_sign",
            "hanging_sign",
            "wall_hanging_sign",
            "shelf"
        };
        for (String woodType : WOOD_TYPES) {
            for (int i = 0; i < suffixes.length; ++i) {
                addPath(pathToShape, woodType + "_" + suffixes[i], "wood:" + shapes[i]);
            }
            if (woodType.equals("bamboo")) {
                addPath(pathToShape, "bamboo_block", "wood:log");
                addPath(pathToShape, "stripped_bamboo_block", "wood:stripped_log");
            } else if (woodType.equals("crimson") || woodType.equals("warped")) {
                addPath(pathToShape, woodType + "_stem", "wood:log");
                addPath(pathToShape, woodType + "_hyphae", "wood:wood");
                addPath(pathToShape, "stripped_" + woodType + "_stem", "wood:stripped_log");
                addPath(pathToShape, "stripped_" + woodType + "_hyphae", "wood:stripped_wood");
            } else {
                addPath(pathToShape, woodType + "_log", "wood:log");
                addPath(pathToShape, woodType + "_wood", "wood:wood");
                addPath(pathToShape, "stripped_" + woodType + "_log", "wood:stripped_log");
                addPath(pathToShape, "stripped_" + woodType + "_wood", "wood:stripped_wood");
            }
        }

        String[] dyeShapes = {
            "wool",
            "carpet",
            "terracotta",
            "glazed_terracotta",
            "concrete",
            "concrete_powder",
            "stained_glass",
            "stained_glass_pane",
            "shulker_box",
            "bed",
            "candle",
            "banner",
            "wall_banner"
        };
        for (String color : DYE_COLORS) {
            for (String dyeShape : dyeShapes) {
                addPath(pathToShape, color + "_" + dyeShape, "dye:" + dyeShape);
            }
        }
        addPath(pathToShape, "glass", "dye:stained_glass");
        addPath(pathToShape, "glass_pane", "dye:stained_glass_pane");
        addPath(pathToShape, "terracotta", "dye:terracotta");
        addPath(pathToShape, "shulker_box", "dye:shulker_box");
        addPath(pathToShape, "candle", "dye:candle");

        Map<Block, String> blockToShape = new LinkedHashMap<>();
        Map<String, Block> pathToBlock = new HashMap<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            if (!id.getNamespace().equals("minecraft")) {
                continue;
            }
            String shape = pathToShape.get(id.getPath());
            if (shape != null) {
                blockToShape.put(block, shape);
                pathToBlock.put(id.getPath(), block);
            }
        }

        Map<String, List<Block>> mutableShapeToBlocks = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : pathToShape.entrySet()) {
            Block block = pathToBlock.get(entry.getKey());
            if (block != null) {
                mutableShapeToBlocks
                        .computeIfAbsent(entry.getValue(), key -> new ArrayList<>())
                        .add(block);
            }
        }
        Map<String, List<Block>> shapeToBlocks = new LinkedHashMap<>();
        mutableShapeToBlocks.forEach((shape, blocks) -> shapeToBlocks.put(shape, List.copyOf(blocks)));

        return new SimilarBlockData(
                Collections.unmodifiableMap(blockToShape), Collections.unmodifiableMap(shapeToBlocks));
    }

    private static void addPath(Map<String, String> pathToShape, String path, String shape) {
        pathToShape.put(path, shape);
    }

    private static final class Holder {
        private static final SimilarBlockData DATA = buildData();
    }

    private static final class SimilarBlockData {
        private final Map<Block, String> blockToShape;
        private final Map<String, List<Block>> shapeToBlocks;

        private SimilarBlockData(Map<Block, String> blockToShape, Map<String, List<Block>> shapeToBlocks) {
            this.blockToShape = blockToShape;
            this.shapeToBlocks = shapeToBlocks;
        }
    }
}
