package me.matl114.hacks.utils.move;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;

/**
 * 圆周上的一段角度区间 {@code [center - range, center + range]}（度）。
 *
 * <p>center 规范到 [-180, 180)，range 为宽度的一半，取值 [0, 180]，range = 180 表示整圈。区间按圆周处理，跨越 ±180
 * 时不需要拆分，也不依赖基准角度，所以 yaw 与 pitch 都用它表示（pitch 区间位于 [-90, 90] 内，不会绕圈）。
 */
public record AngleSection(double center, double range) {
    public static final double FULL_RANGE = 180.0D;
    /** 判定包含时允许的舍入误差（度）。 */
    public static final double EPSILON = 1.0E-9D;

    public static final AngleSection FULL = new AngleSection(0.0D, FULL_RANGE);

    public AngleSection {
        if (!(range >= 0.0D)) throw new IllegalArgumentException("range must be non-negative: " + range);
        if (range >= FULL_RANGE) {
            center = 0.0D;
            range = FULL_RANGE;
        } else {
            center = Mth.wrapDegrees(center);
        }
    }

    /** 从 lo 到 hi 的一段（lo ≤ hi，可以是任意圈数）；hi - lo 不小于 360 时为整圈。 */
    public static AngleSection of(double lo, double hi) {
        if (!(lo <= hi)) throw new IllegalArgumentException("lo > hi: " + lo + " > " + hi);
        return new AngleSection((lo + hi) * 0.5D, Math.min((hi - lo) * 0.5D, FULL_RANGE));
    }

    public static AngleSection point(double angle) {
        return new AngleSection(angle, 0.0D);
    }

    public boolean isFull() {
        return range >= FULL_RANGE;
    }

    /** 起点 center - range，可能小于 -180。 */
    public double lo() {
        return center - range;
    }

    /** 终点 center + range，可能大于 180。 */
    public double hi() {
        return center + range;
    }

    /** angle（任意圈数）是否落在区间内。 */
    public boolean contains(double angle) {
        return isFull() || Math.abs(Mth.wrapDegrees(angle - center)) <= range + EPSILON;
    }

    /** 同 {@link #contains}，但不留误差：两个单点必须完全相等（圈数不同但方向相同的角度规范化后相等）。 */
    private boolean covers(double angle) {
        return Math.abs(Mth.wrapDegrees(angle - center)) <= range;
    }

    /** 离 base 最近的那一圈上的中心。 */
    public double centerNear(double base) {
        return base + Mth.wrapDegrees(center - base);
    }

    /** 与 other 的交集；两段弧的两端分别重叠时有两段。 */
    public List<AngleSection> intersect(AngleSection other) {
        if (isFull()) return List.of(other);
        if (other.isFull()) return List.of(this);
        // 单点原样返回，不经过下面的换算：避免舍入让同一个角度在多次求交后不再相等
        if (range == 0.0D) return other.covers(center) ? List.of(this) : List.of();
        if (other.range == 0.0D) return covers(other.center) ? List.of(other) : List.of();
        // 以本区间中心为原点：本区间为 [-range, range]，other 为 offset ± other.range（及其 ±360 的副本）
        double offset = Mth.wrapDegrees(other.center - center);
        List<AngleSection> result = new ArrayList<>(2);
        for (int lap = -1; lap <= 1; lap++) {
            double shifted = offset + lap * 360.0D;
            double lo = Math.max(-range, shifted - other.range);
            double hi = Math.min(range, shifted + other.range);
            if (lo <= hi) result.add(of(center + lo, center + hi));
        }
        return result;
    }
}
