package me.matl114.hacks.utils.world;

import java.util.List;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;

public interface BlockPredicate {
    /** 永远不匹配。 */
    BlockPredicate NONE = state -> false;

    // exist pos, s.t. test(pos, state) = true
    // 用作调色板预筛：必须接受 test 在任意位置可能接受的所有状态
    public boolean isType(BlockState state);

    // main logic, 只在 isType(state) 为 true 时调用
    default boolean test(BlockPos pos, BlockState state) {
        return isType(state);
    }

    public static BlockPredicate or(BlockPredicate a1, BlockPredicate a2) {
        return new BlockPredicate() {
            @Override
            public boolean isType(BlockState state) {
                return a1.isType(state) || a2.isType(state);
            }

            @Override
            public boolean test(BlockPos pos, BlockState state) {
                // 各自先过 isType，保证子谓词的 test 只在它自己的 isType 为 true 时调用
                return (a1.isType(state) && a1.test(pos, state)) || (a2.isType(state) && a2.test(pos, state));
            }
        };
    }

    public static BlockPredicate or(List<BlockPredicate> list) {
        if (list.isEmpty()) return NONE;
        if (list.size() == 1) return list.getFirst();
        BlockPredicate[] predicates = list.toArray(BlockPredicate[]::new);
        return new BlockPredicate() {
            @Override
            public boolean isType(BlockState state) {
                for (BlockPredicate predicate : predicates) {
                    if (predicate.isType(state)) return true;
                }
                return false;
            }

            @Override
            public boolean test(BlockPos pos, BlockState state) {
                for (BlockPredicate predicate : predicates) {
                    if (predicate.isType(state) && predicate.test(pos, state)) return true;
                }
                return false;
            }
        };
    }
}
