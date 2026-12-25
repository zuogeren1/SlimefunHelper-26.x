package me.matl114.hacks.utils.move;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.DoubleFunction;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/**
 * 求同时命中多个 {@link RotationConstraint} 的角度，尽量少转动（流程见 docs/rotation-solver-flow.md）。依次：
 *
 * <ol>
 *   <li>任一约束 recommendRot(EMPTY) 为 null → 无解；为 EMPTY 的约束忽略；
 *   <li>原角度命中 → 原角度；前 s 个请求的结果 old 命中 → old；
 *   <li>按 recommendRot(EMPTY) 看轴的约束：没有约束 → 原角度；只有一个分量受约束 → 该分量的投影求交，取离原值最近的点；
 *   <li>两个分量都受约束：投影求交（为空 → 无解，长度不超过 {@link #LOCK_WIDTH} → 锁定该分量）；固定 yaw 求 pitch，再固定 pitch 求 yaw；
 *       都不行时依次核验各约束的 recommendRot(EMPTY) / recommendRot(old)，最后二维分层搜索，命中即返回。
 * </ol>
 *
 * <p>只调整一个分量时，取点为区间内离原值最近的点（允许落在边界），核验失败再试该段中点。所有结果都经过 {@link RotationConstraint#hits} 核验。
 */
public final class RotationSolver {
    /** 分层搜索的停止阈值（度）：格子宽度小于该值后不再细分。 */
    public static final double SEARCH_EPSILON = 0.1D;

    /** 投影交集的长度（度）不超过该值时视为单点，锁定该分量。 */
    public static final double LOCK_WIDTH = 5.0E-3D;

    private static final int SEARCH_MAX_LEVELS = 64;
    private static final double DEGENERATE = 1.0E-9D;

    private RotationSolver() {}

    /** 是否存在同时命中所有约束的角度。 */
    public static boolean feasible(List<RotationConstraint> constraints, float pitch, float yaw) {
        return solve(constraints, pitch, yaw) != null;
    }

    /** 同 {@link #solve(List, float, float, Rotation)}，old 为 EMPTY。 */
    public static @Nullable Rotation solve(List<RotationConstraint> constraints, float pitch, float yaw) {
        return solve(constraints, pitch, yaw, Rotation.EMPTY);
    }

    /**
     * 求同时命中所有约束的角度，无解时返回 null。返回值中与原角度 (pitch, yaw) 相同的分量为 null（EMPTY 即原角度命中）。
     *
     * @param old 前 s 个请求的合并结果（首个请求为 EMPTY，null 分量即原角度）
     */
    public static @Nullable Rotation solve(List<RotationConstraint> constraints, float pitch, float yaw, Rotation old) {
        // 底层检测：recommendRot(EMPTY) 为 null 表示无论如何都无法命中，直接无解；为 EMPTY 表示任意方向都命中，忽略该约束
        List<RotationConstraint> active = new ArrayList<>(constraints.size());
        List<Rotation> owns = new ArrayList<>(constraints.size());
        for (RotationConstraint constraint : constraints) {
            Rotation own = constraint.recommendRot(Rotation.EMPTY);
            if (own == null) return null;
            if (!own.hasRotate()) continue;
            active.add(constraint);
            owns.add(own);
        }
        Rotation result = new Solver(active, owns, pitch, yaw, old).solve();
        if (result == null) return null;
        boolean pitchChanged = result.getXRot() != pitch;
        boolean yawChanged = result.getYRot() != yaw;
        if (!pitchChanged && !yawChanged) return Rotation.EMPTY;
        return new Rotation(pitchChanged ? result.getXRot() : null, yawChanged ? result.getYRot() : null);
    }

    private static final class Solver {
        private final List<RotationConstraint> constraints;
        /** 各约束的 recommendRot(EMPTY)，与 constraints 一一对应，均不为 EMPTY。 */
        private final List<Rotation> owns;

        private final float pitch0;
        private final float yaw0;
        /** 前 s 个请求的结果，null 分量已补为原角度。 */
        private final Rotation old;

        Solver(List<RotationConstraint> constraints, List<Rotation> owns, float pitch0, float yaw0, Rotation old) {
            this.constraints = constraints;
            this.owns = owns;
            this.pitch0 = pitch0;
            this.yaw0 = yaw0;
            this.old = new Rotation(old.getPitch(pitch0), old.getYaw(yaw0));
        }

        /** 返回完整的角度（两个分量都不为 null）。 */
        @Nullable
        Rotation solve() {
            Rotation current = new Rotation(pitch0, yaw0);
            if (hitsAll(current)) return current;
            // 前 s 个请求的结果直接通过新请求
            if (hitsAll(old)) return old;

            // 轴的约束：合并各约束的 recommendRot(EMPTY)，某个分量在所有约束中都为 null 即不受约束
            boolean pitchConstrained = false;
            boolean yawConstrained = false;
            for (Rotation own : owns) {
                pitchConstrained |= own.hasPitch();
                yawConstrained |= own.hasYaw();
            }
            // 都不受约束（所有约束都为 EMPTY，已在入口忽略）
            if (!pitchConstrained && !yawConstrained) return current;
            // 只有 yaw 受约束：pitch 保持原值，yaw 取投影交集中离原值最近的点
            if (!pitchConstrained) {
                SectionSet yaws = SectionSet.FULL;
                for (RotationConstraint constraint : constraints) {
                    yaws = yaws.intersect(constraint.yawRange(Rotation.EMPTY));
                    if (yaws.isEmpty()) return null;
                }
                if (yaws.isFull()) return current;
                if (isPoint(yaws)) return firstHit(List.of(pitch0), lockedYaws(yaws));
                return pickNearest(yaws, yaw0, true, value -> new Rotation(pitch0, (float) value));
            }
            // 只有 pitch 受约束：yaw 保持原值，pitch 取投影交集中离原值最近的点
            if (!yawConstrained) {
                SectionSet pitches = SectionSet.FULL_PITCH;
                for (RotationConstraint constraint : constraints) {
                    pitches = pitches.intersect(constraint.pitchRange(Rotation.EMPTY));
                    if (pitches.isEmpty()) return null;
                }
                if (covers(pitches)) return current;
                if (isPoint(pitches)) return firstHit(lockedPitches(pitches), List.of(yaw0));
                return pickNearest(pitches, pitch0, false, value -> new Rotation((float) value, yaw0));
            }

            // 两个分量都受约束：投影求交
            SectionSet pitchRange = SectionSet.FULL_PITCH;
            SectionSet yawRange = SectionSet.FULL;
            for (RotationConstraint constraint : constraints) {
                pitchRange = pitchRange.intersect(constraint.pitchRange(Rotation.EMPTY));
                yawRange = yawRange.intersect(constraint.yawRange(Rotation.EMPTY));
                if (pitchRange.isEmpty() || yawRange.isEmpty()) return null;
            }
            // 交集足够窄（视为单点）：锁定该分量，依次尝试候选值，只求另一个分量
            boolean pitchLocked = isPoint(pitchRange);
            boolean yawLocked = isPoint(yawRange);
            if (pitchLocked && yawLocked) return firstHit(lockedPitches(pitchRange), lockedYaws(yawRange));
            if (yawLocked) {
                for (float yaw : lockedYaws(yawRange)) {
                    Rotation result = solvePitch(yaw, pitch0);
                    if (result != null) return result;
                }
                return null;
            }
            if (pitchLocked) {
                for (float pitch : lockedPitches(pitchRange)) {
                    Rotation result = solveYaw(pitch, yaw0);
                    if (result != null) return result;
                }
                return null;
            }
            float pitchStart = pitch0;
            float yawStart = yaw0;

            // yaw 固定，只求 pitch
            if (yawRange.contains(yawStart)) {
                Rotation result = solvePitch(yawStart, pitchStart);
                if (result != null) return result;
            }
            // pitch 固定，只求 yaw
            if (pitchRange.contains(pitchStart)) {
                Rotation result = solveYaw(pitchStart, yawStart);
                if (result != null) return result;
            }
            // 两个分量都调整：只需找到一个命中的角度，不要求离原角度最近。先逐个核验各约束的推荐角度，命中即返回
            List<Rotation> hints = new ArrayList<>(constraints.size() * 2);
            for (Rotation own : owns) {
                Rotation hint = hint(own, yawStart);
                if (hitsAll(hint)) return hint;
                hints.add(hint);
            }
            for (RotationConstraint constraint : constraints) {
                Rotation near = constraint.recommendRot(old);
                if (near == null) continue;
                Rotation hint = hint(near, yawStart);
                if (hints.contains(hint)) continue;
                if (hitsAll(hint)) return hint;
                hints.add(hint);
            }
            // 都不命中：二维分层搜索，推荐角度与原角度（开头已核验、未命中）依次参与第一层的 f 比较
            if (!hints.contains(current)) hints.add(current);
            // 搜索范围：pitch 不绕圈，直接取外包；yaw 取外包后换到离起点最近的一圈（可以超出起点 ± 180）
            AngleSection pitchHull = pitchRange.hull();
            double[] pitchDomain = {pitchHull.lo(), pitchHull.hi()};
            double[] yawDomain = domainNear(yawRange.hull(), yawStart);
            Rotation found = search2D(pitchDomain, yawDomain, hints);
            return found == null ? null : lapNear(found, yawStart);
        }

        /** 推荐角度转为候选点：null 分量用 old 补齐，pitch 限制在 [-90, 90]，yaw 换到离 yawStart 最近的一圈。 */
        private Rotation hint(Rotation recommend, float yawStart) {
            Rotation filled = fill(recommend, old);
            return lapYaw(new Rotation(Math.clamp(filled.getXRot(), -90.0F, 90.0F), filled.getYRot()), yawStart);
        }

        // ---- 判定 ----

        private boolean hitsAll(float pitch, float yaw) {
            for (RotationConstraint constraint : constraints) {
                if (!constraint.hits(pitch, yaw)) return false;
            }
            return true;
        }

        private boolean hitsAll(Rotation rotation) {
            return hitsAll(rotation.getXRot(), rotation.getYRot());
        }

        private double f(Rotation rotation) {
            double sum = 0.0D;
            for (RotationConstraint constraint : constraints)
                sum += constraint.f(rotation.getXRot(), rotation.getYRot());
            return sum;
        }

        // ---- 锁定的分量 ----

        /** 锁定 pitch 的候选值：各约束自己推荐的 pitch 中落在区间内的（按优先级），最后是区间中点。 */
        private List<Float> lockedPitches(SectionSet range) {
            AngleSection section = range.sections().get(0);
            List<Float> result = new ArrayList<>(owns.size() + 1);
            for (Rotation own : owns) {
                if (own.hasPitch() && section.contains(own.getXRot())) result.add(own.getXRot());
            }
            result.add((float) section.center());
            return result;
        }

        /** 同 {@link #lockedPitches}，yaw 换到离原角度最近的一圈。 */
        private List<Float> lockedYaws(SectionSet range) {
            AngleSection section = range.sections().get(0);
            List<Float> result = new ArrayList<>(owns.size() + 1);
            for (Rotation own : owns) {
                if (own.hasYaw() && section.contains(own.getYRot()))
                    result.add((float) AngleSection.point(own.getYRot()).centerNear(yaw0));
            }
            result.add((float) section.centerNear(yaw0));
            return result;
        }

        private @Nullable Rotation firstHit(List<Float> pitches, List<Float> yaws) {
            for (float pitch : pitches) {
                for (float yaw : yaws) {
                    if (hitsAll(pitch, yaw)) return new Rotation(pitch, yaw);
                }
            }
            return null;
        }

        // ---- 固定一个分量 ----

        /** yaw 固定：各约束 pitchRange(Rotation(null, yaw)) 求交，取离 desiredPitch 最近的点。 */
        private @Nullable Rotation solvePitch(float yaw, float desiredPitch) {
            Rotation locked = new Rotation(null, yaw);
            SectionSet pitches = SectionSet.FULL_PITCH;
            for (RotationConstraint constraint : constraints) {
                pitches = pitches.intersect(constraint.pitchRange(locked));
                if (pitches.isEmpty()) return null;
            }
            return pickNearest(pitches, desiredPitch, false, value -> new Rotation((float) value, yaw));
        }

        /** pitch 固定：各约束 yawRange(Rotation(pitch, null)) 求交，取离 desiredYaw 最近的点。 */
        private @Nullable Rotation solveYaw(float pitch, float desiredYaw) {
            Rotation locked = new Rotation(pitch, null);
            SectionSet yaws = SectionSet.FULL;
            for (RotationConstraint constraint : constraints) {
                yaws = yaws.intersect(constraint.yawRange(locked));
                if (yaws.isEmpty()) return null;
            }
            return pickNearest(yaws, desiredYaw, true, value -> new Rotation(pitch, (float) value));
        }

        /**
         * 每段取离 desired 最近的点（desired 在段内时为 desired 本身，否则为最近的端点），各段按距离依次核验，失败再核验该段中点。
         *
         * @param circular yaw 为 true：各段换到离 desired 最近的一圈
         */
        private @Nullable Rotation pickNearest(
                SectionSet set, double desired, boolean circular, DoubleFunction<Rotation> point) {
            List<AngleSection> sections = set.sections();
            int size = sections.size();
            double[] centers = new double[size];
            double[] picked = new double[size];
            Integer[] order = new Integer[size];
            for (int i = 0; i < size; i++) {
                AngleSection section = sections.get(i);
                double center = circular ? section.centerNear(desired) : section.center();
                centers[i] = center;
                picked[i] = section.isFull()
                        ? desired
                        : Math.clamp(desired, center - section.range(), center + section.range());
                order[i] = i;
            }
            Arrays.sort(order, (a, b) -> Double.compare(Math.abs(picked[a] - desired), Math.abs(picked[b] - desired)));
            for (int index : order) {
                Rotation rotation = point.apply(picked[index]);
                if (hitsAll(rotation)) return rotation;
                rotation = point.apply(centers[index]);
                if (hitsAll(rotation)) return rotation;
            }
            return null;
        }

        // ---- 分层搜索 ----

        /**
         * 二维分层搜索：每层依次核验 3 × 3 个格子中心，命中即返回；都未命中则进入 f 最小的格子；两个方向的格子宽度都小于
         * {@link #SEARCH_EPSILON} 时停止。第一层先比较 hints（推荐角度、原角度，均已核验、未命中）的 f，再比较格子，被选中的 hint 作为下一层的中心。
         */
        private @Nullable Rotation search2D(double[] pitchDomain, double[] yawDomain, List<Rotation> hints) {
            double pa = pitchDomain[0];
            double pb = pitchDomain[1];
            double ya = yawDomain[0];
            double yb = yawDomain[1];
            for (int level = 0; level < SEARCH_MAX_LEVELS; level++) {
                int pCells = pb - pa <= DEGENERATE ? 1 : 3;
                int yCells = yb - ya <= DEGENERATE ? 1 : 3;
                double pCell = (pb - pa) / pCells;
                double yCell = (yb - ya) / yCells;
                for (int i = 0; i < pCells; i++) {
                    float p = (float) cellCenter(pa, pCell, pCells, i);
                    for (int j = 0; j < yCells; j++) {
                        float y = (float) cellCenter(ya, yCell, yCells, j);
                        if (hitsAll(p, y)) return new Rotation(p, y);
                    }
                }
                if (pCell < SEARCH_EPSILON && yCell < SEARCH_EPSILON) return null;
                // 全部未命中才计算 f，下一层为 f 最小的那一格
                double bestPitch = pa;
                double bestYaw = ya;
                double bestF = Double.POSITIVE_INFINITY;
                if (level == 0) {
                    for (Rotation hint : hints) {
                        double f = f(hint);
                        if (f < bestF) {
                            bestF = f;
                            bestPitch = hint.getXRot();
                            bestYaw = hint.getYRot();
                        }
                    }
                }
                for (int i = 0; i < pCells; i++) {
                    double p = cellCenter(pa, pCell, pCells, i);
                    for (int j = 0; j < yCells; j++) {
                        double y = cellCenter(ya, yCell, yCells, j);
                        double f = f(new Rotation((float) p, (float) y));
                        if (f < bestF) {
                            bestF = f;
                            bestPitch = p;
                            bestYaw = y;
                        }
                    }
                }
                // 以 hint 为中心时可能超出 pitch 的取值范围
                pa = Math.max(bestPitch - pCell * 0.5D, SectionSet.MIN_PITCH);
                pb = Math.min(bestPitch + pCell * 0.5D, SectionSet.MAX_PITCH);
                ya = bestYaw - yCell * 0.5D;
                yb = bestYaw + yCell * 0.5D;
            }
            return null;
        }

        private static double cellCenter(double start, double cell, int cells, int index) {
            return cells == 1 ? start : start + (index + 0.5D) * cell;
        }

        /** 把 yaw 换到离 base 最近的圈；换圈后不再全部命中（三角函数查表的舍入）则保留原值。 */
        private Rotation lapNear(Rotation rotation, float base) {
            Rotation lapped = lapYaw(rotation, base);
            return lapped.equals(rotation) || !hitsAll(lapped) ? rotation : lapped;
        }
    }

    // ---- 工具 ----

    /** 以 base 所在的圈展开 section：整圈时为 [base - 180, base + 180]。 */
    private static double[] domainNear(AngleSection section, double base) {
        if (section.isFull()) return new double[] {base - 180.0D, base + 180.0D};
        double center = section.centerNear(base);
        return new double[] {center - section.range(), center + section.range()};
    }

    /** 用 base 补齐 rotation 中为 null 的分量。 */
    private static Rotation fill(Rotation rotation, Rotation base) {
        return new Rotation(rotation.getPitch(base.getXRot()), rotation.getYaw(base.getYRot()));
    }

    /** pitch 集合是否覆盖整个取值范围 [-90, 90]。 */
    private static boolean covers(SectionSet pitches) {
        List<AngleSection> sections = pitches.sections();
        return sections.size() == 1
                && sections.get(0).lo() <= SectionSet.MIN_PITCH + AngleSection.EPSILON
                && sections.get(0).hi() >= SectionSet.MAX_PITCH - AngleSection.EPSILON;
    }

    /** 交集只有一段且长度不超过 {@link #LOCK_WIDTH}。 */
    private static boolean isPoint(SectionSet range) {
        return range.sections().size() == 1 && range.sections().get(0).range() * 2.0D <= LOCK_WIDTH;
    }

    private static Rotation lapYaw(Rotation rotation, float base) {
        return new Rotation(rotation.getXRot(), (float) (base + Mth.wrapDegrees(rotation.getYRot() - base)));
    }
}
