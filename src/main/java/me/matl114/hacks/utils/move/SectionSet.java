package me.matl114.hacks.utils.move;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import net.minecraft.util.Mth;

/**
 * 圆周上互不重叠的 {@link AngleSection} 集合（度），用于表示约束在 pitch / yaw 上的投影范围。
 *
 * <p>区间按起点（规范到 [-180, 180)）升序排列；跨越 ±180 的区间保持为一段，不拆开。
 */
public final class SectionSet {
    public static final SectionSet EMPTY = new SectionSet(List.of());
    /** 整圈。 */
    public static final SectionSet FULL = new SectionSet(List.of(AngleSection.FULL));

    public static final double MIN_PITCH = -90.0D;
    public static final double MAX_PITCH = 90.0D;
    public static final SectionSet FULL_PITCH = of(MIN_PITCH, MAX_PITCH);

    private final List<AngleSection> sections;

    private SectionSet(List<AngleSection> sections) {
        this.sections = sections;
    }

    public static SectionSet of(AngleSection section) {
        return section.isFull() ? FULL : new SectionSet(List.of(section));
    }

    /** 从 lo 到 hi 的一段；lo > hi 时为空集。 */
    public static SectionSet of(double lo, double hi) {
        if (!(lo <= hi)) return EMPTY;
        return of(AngleSection.of(lo, hi));
    }

    public static SectionSet point(double angle) {
        return of(AngleSection.point(angle));
    }

    public boolean isEmpty() {
        return sections.isEmpty();
    }

    public boolean isFull() {
        return sections.size() == 1 && sections.get(0).isFull();
    }

    public List<AngleSection> sections() {
        return Collections.unmodifiableList(sections);
    }

    public boolean contains(double angle) {
        for (AngleSection section : sections) {
            if (section.contains(angle)) return true;
        }
        return false;
    }

    public SectionSet union(SectionSet other) {
        if (other.isEmpty()) return this;
        if (isEmpty()) return other;
        List<AngleSection> all = new ArrayList<>(sections.size() + other.sections.size());
        all.addAll(sections);
        all.addAll(other.sections);
        return normalize(all);
    }

    public SectionSet intersect(SectionSet other) {
        if (isEmpty() || other.isEmpty()) return EMPTY;
        if (isFull()) return other;
        if (other.isFull()) return this;
        List<AngleSection> result = new ArrayList<>();
        for (AngleSection a : sections) {
            for (AngleSection b : other.sections) result.addAll(a.intersect(b));
        }
        return result.isEmpty() ? EMPTY : normalize(result);
    }

    /**
     * 覆盖全部区间的最短一段：去掉相邻区间之间（含首尾之间）最大的空隙。
     * 不跨越 ±180 的集合（例如 pitch）中，首尾之间的空隙最大，得到的就是普通意义上的 [最小值, 最大值]。
     */
    public AngleSection hull() {
        if (isEmpty()) throw new IllegalStateException("empty section set");
        int size = sections.size();
        if (size == 1) return sections.get(0);
        // 首尾之间（经过 ±180）的空隙作为初始值，相等时优先保留它
        int gapAfter = size - 1;
        double gap = start(sections.get(0)) + 360.0D - end(sections.get(size - 1));
        for (int i = 0; i + 1 < size; i++) {
            double inner = start(sections.get(i + 1)) - end(sections.get(i));
            if (inner > gap) {
                gap = inner;
                gapAfter = i;
            }
        }
        double lo = start(sections.get((gapAfter + 1) % size));
        double hi = end(sections.get(gapAfter));
        while (hi < lo) hi += 360.0D;
        return AngleSection.of(lo, hi);
    }

    /** 区间起点，规范到 [-180, 180)。 */
    private static double start(AngleSection section) {
        return Mth.wrapDegrees(section.lo());
    }

    /** 区间终点，与 {@link #start} 在同一圈上（可能大于 180）。 */
    private static double end(AngleSection section) {
        return start(section) + section.range() * 2.0D;
    }

    /** 合并重叠或相接的区间，按起点升序排列。 */
    private static SectionSet normalize(List<AngleSection> input) {
        // 先在 [-180, 180] 上切成不绕圈的线段并合并
        List<double[]> pieces = new ArrayList<>(input.size() + 1);
        for (AngleSection section : input) {
            if (section.isFull()) return FULL;
            double lo = section.lo();
            double hi = section.hi();
            if (lo < -180.0D) {
                pieces.add(new double[] {lo + 360.0D, 180.0D});
                pieces.add(new double[] {-180.0D, hi});
            } else if (hi > 180.0D) {
                pieces.add(new double[] {lo, 180.0D});
                pieces.add(new double[] {-180.0D, hi - 360.0D});
            } else {
                pieces.add(new double[] {lo, hi});
            }
        }
        pieces.sort(Comparator.comparingDouble(piece -> piece[0]));
        List<double[]> merged = new ArrayList<>();
        double[] current = pieces.get(0).clone();
        for (int i = 1; i < pieces.size(); i++) {
            double[] next = pieces.get(i);
            if (next[0] <= current[1]) {
                current[1] = Math.max(current[1], next[1]);
            } else {
                merged.add(current);
                current = next.clone();
            }
        }
        merged.add(current);
        // 首尾在 ±180 处相接：接回成一段跨越 ±180 的区间（放在末尾，保持按起点升序）
        if (merged.size() > 1 && merged.get(0)[0] <= -180.0D && merged.get(merged.size() - 1)[1] >= 180.0D) {
            double[] first = merged.remove(0);
            merged.get(merged.size() - 1)[1] = first[1] + 360.0D;
        }
        List<AngleSection> result = new ArrayList<>(merged.size());
        for (double[] piece : merged) {
            AngleSection section = AngleSection.of(piece[0], piece[1]);
            if (section.isFull()) return FULL;
            result.add(section);
        }
        return new SectionSet(List.copyOf(result));
    }

    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder("[");
        for (AngleSection section : sections) {
            if (builder.length() > 1) builder.append(", ");
            builder.append('[')
                    .append(section.lo())
                    .append(", ")
                    .append(section.hi())
                    .append(']');
        }
        return builder.append(']').toString();
    }
}
