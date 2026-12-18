package me.matl114.hacks.utils.world;

import java.util.function.BiConsumer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;

public record BlockScanner(BlockPredicate blockPredicate, BiConsumer<BlockPos, BlockState> stateCallback) {}
