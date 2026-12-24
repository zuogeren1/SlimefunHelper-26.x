package me.matl114.hacks.utils.move;

import org.jetbrains.annotations.Nullable;

/** 单个转头请求对角度的约束，供 {@link RotationSolver} 求解。是否命中以 {@link #hits} 为准，{@link #f} 只用于指引搜索。 */
public interface RotationConstraint {
    /** 射线偏出目标时 f 的基准值：f = MISS + 偏离距离，大于任何"命中但超出射程"的 f。 */
    double MISS = Integer.MAX_VALUE;

    /** 无约束：任意方向都命中。 */
    RotationConstraint FREE = new RotationConstraint() {
        @Override
        public SectionSet pitchRange(Rotation locked) {
            return SectionSet.FULL_PITCH;
        }

        @Override
        public SectionSet yawRange(Rotation locked) {
            return SectionSet.FULL;
        }

        @Override
        public double f(float pitch, float yaw) {
            return 0.0D;
        }

        @Override
        public boolean hits(float pitch, float yaw) {
            return true;
        }

        @Override
        public Rotation recommendRot(Rotation constraint) {
            return constraint;
        }
    };

    /** 任何方向都不命中（例如目标不存在）。 */
    RotationConstraint IMPOSSIBLE = new RotationConstraint() {
        @Override
        public SectionSet pitchRange(Rotation locked) {
            return SectionSet.EMPTY;
        }

        @Override
        public SectionSet yawRange(Rotation locked) {
            return SectionSet.EMPTY;
        }

        @Override
        public double f(float pitch, float yaw) {
            return MISS;
        }

        @Override
        public boolean hits(float pitch, float yaw) {
            return false;
        }

        @Override
        public @Nullable Rotation recommendRot(Rotation constraint) {
            return null;
        }
    };

    /** 可行 pitch：locked 带 yaw 时为该 yaw 下能命中的 pitch；否则为投影（其中每个 pitch 都存在能命中的 yaw）。 */
    SectionSet pitchRange(Rotation locked);

    /** 可行 yaw：locked 带 pitch 时为该 pitch 下能命中的 yaw；否则为投影（其中每个 yaw 都存在能命中的 pitch）。 */
    SectionSet yawRange(Rotation locked);

    /** 距离命中还差多少，命中时为 0（多眼高取最小值）。 */
    double f(float pitch, float yaw);

    /** 真实判定，与请求的 canUseRotation 一致。 */
    boolean hits(float pitch, float yaw);

    /**
     * 在 constraint 的基础上推荐一个角度，用于无解检测、早停和搜索启发；不保证命中，由求解器核验。
     *
     * <ul>
     *   <li>null：无论如何都无法命中（一般是超出距离）；
     *   <li>constraint 为 EMPTY：本约束自己的推荐角度；
     *   <li>否则尽量保留 constraint：命中则原样返回，否则保留 yaw 求 pitch，再保留 pitch 求 yaw，都不行时返回自己的推荐角度。
     * </ul>
     *
     * <p>recommendRot(EMPTY) 还表示约束了哪些分量：EMPTY 为任意方向都命中（求解器忽略本约束）；分量为 null 表示该分量取任意值都
     * 不影响命中（与另一分量无关），合并结果不显式给出它。不确定时必须给出完整角度。
     */
    @Nullable
    Rotation recommendRot(Rotation constraint);
}
