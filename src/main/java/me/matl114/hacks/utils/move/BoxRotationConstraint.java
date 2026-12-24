package me.matl114.hacks.utils.move;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 射线命中碰撞箱：从任一候选眼高出发、长度为 range 的射线与 box 相交即命中，眼睛在 box 内恒命中。
 * 判定与 {@code RayCastCalculator.canRayCast} 一致，方向计算与 {@code EntityUtils.pitchYawToRotation} 相同。
 */
public final class BoxRotationConstraint implements RotationConstraint {
    private static final double EPS = 1.0E-12D;
    private static final int GAP_ITERATIONS = 40;
    private static final double INV_GOLDEN = (Math.sqrt(5.0D) - 1.0D) / 2.0D;

    private final AABB box;
    private final List<Vec3> eyes;
    private final double range;
    private final @Nullable Supplier<@Nullable Rotation> bestSupplier;
    private final boolean free;
    private @Nullable Rotation ownBest;

    public BoxRotationConstraint(
            AABB box, List<Vec3> eyes, double range, @Nullable Supplier<@Nullable Rotation> bestSupplier) {
        if (eyes.isEmpty()) throw new IllegalArgumentException("eyes");
        this.box = box;
        this.eyes = List.copyOf(eyes);
        this.range = range;
        this.bestSupplier = bestSupplier;
        boolean inside = false;
        for (Vec3 eye : this.eyes) {
            if (box.contains(eye)) {
                inside = true;
                break;
            }
        }
        this.free = inside;
    }

    public AABB box() {
        return box;
    }

    public List<Vec3> eyes() {
        return eyes;
    }

    public double range() {
        return range;
    }

    // ---- 真实判定 ----

    /** 与 EntityUtils.pitchYawToRotation 相同的方向计算（未归一化）。 */
    static Vec3 direction(float pitch, float yaw) {
        float f = pitch * 0.017453292F;
        float g = -yaw * 0.017453292F;
        float h = Mth.cos(g);
        float i = Mth.sin(g);
        float j = Mth.cos(f);
        float k = Mth.sin(f);
        return new Vec3(i * j, -k, h * j);
    }

    @Override
    public boolean hits(float pitch, float yaw) {
        Vec3 direction = direction(pitch, yaw).normalize();
        for (Vec3 eye : eyes) {
            if (hits(eye, direction)) return true;
        }
        return false;
    }

    private boolean hits(Vec3 eye, Vec3 direction) {
        return box.contains(eye)
                || box.clip(eye, eye.add(direction.scale(range))).isPresent();
    }

    // ---- f ----

    @Override
    public double f(float pitch, float yaw) {
        Vec3 direction = direction(pitch, yaw).normalize();
        double best = Double.POSITIVE_INFINITY;
        for (Vec3 eye : eyes) {
            best = Math.min(best, f(eye, direction));
            if (best == 0.0D) break;
        }
        return Math.max(0.0D, best);
    }

    /**
     * 射线穿过 box 时为 max(进入距离 - range, 0)；完全偏出时为 MISS + 射线到 box 的最近距离。
     */
    private double f(Vec3 eye, Vec3 d) {
        if (box.contains(eye)) return 0.0D;
        double[] t = {Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY};
        boolean hit = clip(t, eye.x, d.x, box.minX, box.maxX)
                && clip(t, eye.y, d.y, box.minY, box.maxY)
                && clip(t, eye.z, d.z, box.minZ, box.maxZ)
                && t[1] >= 0.0D;
        if (hit) return Math.max(Math.max(t[0], 0.0D) - range, 0.0D);
        return MISS + rayGap(eye, d);
    }

    private static boolean clip(double[] t, double start, double direction, double min, double max) {
        if (Math.abs(direction) < EPS) return start >= min && start <= max;
        double a = (min - start) / direction;
        double b = (max - start) / direction;
        if (a > b) {
            double swap = a;
            a = b;
            b = swap;
        }
        t[0] = Math.max(t[0], a);
        t[1] = Math.min(t[1], b);
        return t[0] <= t[1];
    }

    /** 射线 (t ≥ 0) 到 box 的最近距离；点到 AABB 的距离对 t 是凸函数，用黄金分割求最小值。 */
    private double rayGap(Vec3 eye, Vec3 d) {
        double far = Math.sqrt(farthestSquared(eye)) + 1.0D;
        double lo = 0.0D;
        double hi = far;
        double x1 = hi - INV_GOLDEN * (hi - lo);
        double x2 = lo + INV_GOLDEN * (hi - lo);
        double f1 = distanceSquared(eye, d, x1);
        double f2 = distanceSquared(eye, d, x2);
        for (int i = 0; i < GAP_ITERATIONS; i++) {
            if (f1 < f2) {
                hi = x2;
                x2 = x1;
                f2 = f1;
                x1 = hi - INV_GOLDEN * (hi - lo);
                f1 = distanceSquared(eye, d, x1);
            } else {
                lo = x1;
                x1 = x2;
                f1 = f2;
                x2 = lo + INV_GOLDEN * (hi - lo);
                f2 = distanceSquared(eye, d, x2);
            }
        }
        double min = Math.min(Math.min(f1, f2), distanceSquared(eye, d, 0.0D));
        return Math.sqrt(min);
    }

    private double distanceSquared(Vec3 eye, Vec3 d, double t) {
        double x = eye.x + d.x * t;
        double y = eye.y + d.y * t;
        double z = eye.z + d.z * t;
        double dx = Math.max(Math.max(box.minX - x, 0.0D), x - box.maxX);
        double dy = Math.max(Math.max(box.minY - y, 0.0D), y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - z, 0.0D), z - box.maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    private double farthestSquared(Vec3 eye) {
        double dx = Math.max(Math.abs(box.minX - eye.x), Math.abs(box.maxX - eye.x));
        double dy = Math.max(Math.abs(box.minY - eye.y), Math.abs(box.maxY - eye.y));
        double dz = Math.max(Math.abs(box.minZ - eye.z), Math.abs(box.maxZ - eye.z));
        return dx * dx + dy * dy + dz * dz;
    }

    // ---- 区间 ----

    /** locked 带有 yaw 时为该 yaw 下能命中的 pitch（{@link RaycastRotationSolver#pitchSectionAtYaw}），否则为投影区间。 */
    @Override
    public SectionSet pitchRange(Rotation locked) {
        SectionSet result = SectionSet.EMPTY;
        for (Vec3 eye : eyes) {
            if (locked.hasYaw()) {
                AngleSection section = RaycastRotationSolver.pitchSectionAtYaw(box, eye, range, locked.getYRot());
                if (section != null) result = result.union(SectionSet.of(section));
            } else {
                result = result.union(pitchRange(eye));
            }
        }
        return result;
    }

    /**
     * (h, v) 的可取集合为 [hMin, hMax] × [v0, v1] ∩ {h² + v² ≤ range²}，其中 h 为到眼睛的水平距离、v 为相对眼睛的高度；
     * 该集合为凸集且不含原点，仰角极值只出现在顶点或圆与边的交点上。
     */
    private SectionSet pitchRange(Vec3 eye) {
        double r2 = range * range;
        if (box.distanceToSqr(eye) > r2) return SectionSet.EMPTY;
        double hMin = Math.sqrt(horizontalSquared(eye, false));
        double hMax = Math.sqrt(horizontalSquared(eye, true));
        double v0 = box.minY - eye.y;
        double v1 = box.maxY - eye.y;
        double[] elevation = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (double h : new double[] {hMin, hMax}) {
            for (double v : new double[] {v0, v1}) {
                if (h * h + v * v <= r2) accept(elevation, h, v);
            }
            double rest = r2 - h * h;
            if (rest >= 0.0D) {
                double v = Math.sqrt(rest);
                if (v >= v0 && v <= v1) accept(elevation, h, v);
                if (-v >= v0 && -v <= v1) accept(elevation, h, -v);
            }
        }
        for (double v : new double[] {v0, v1}) {
            double rest = r2 - v * v;
            if (rest >= 0.0D) {
                double h = Math.sqrt(rest);
                if (h >= hMin && h <= hMax) accept(elevation, h, v);
            }
        }
        if (elevation[0] > elevation[1]) return SectionSet.EMPTY;
        return SectionSet.of(Math.max(-90.0D, -elevation[1]), Math.min(90.0D, -elevation[0]));
    }

    private static void accept(double[] elevation, double h, double v) {
        double angle = Math.toDegrees(Math.atan2(v, h));
        elevation[0] = Math.min(elevation[0], angle);
        elevation[1] = Math.max(elevation[1], angle);
    }

    /** 眼睛到 box 水平矩形的最近（farthest = false）或最远（farthest = true）水平距离的平方。 */
    private double horizontalSquared(Vec3 eye, boolean farthest) {
        double dx;
        double dz;
        if (farthest) {
            dx = Math.max(Math.abs(box.minX - eye.x), Math.abs(box.maxX - eye.x));
            dz = Math.max(Math.abs(box.minZ - eye.z), Math.abs(box.maxZ - eye.z));
        } else {
            dx = Math.max(Math.max(box.minX - eye.x, 0.0D), eye.x - box.maxX);
            dz = Math.max(Math.max(box.minZ - eye.z, 0.0D), eye.z - box.maxZ);
        }
        return dx * dx + dz * dz;
    }

    /** locked 带有 pitch 时为该 pitch 下能命中的 yaw（{@link RaycastRotationSolver#yawSectionsAtPitch}），否则为投影区间。 */
    @Override
    public SectionSet yawRange(Rotation locked) {
        SectionSet result = SectionSet.EMPTY;
        for (Vec3 eye : eyes) {
            result = result.union(
                    locked.hasPitch()
                            ? RaycastRotationSolver.yawSectionsAtPitch(box, eye, range, locked.getXRot())
                            : yawRange(eye));
        }
        return result;
    }

    /**
     * 水平面上可达的点为 box 水平矩形 ∩ 半径 sqrt(range² - vNear²) 的圆（vNear 为眼睛高度到 box 高度范围的距离）；
     * 眼睛水平投影在矩形内时为整圈，否则 yaw 极值只出现在矩形角点或圆与矩形边的交点上。
     */
    private SectionSet yawRange(Vec3 eye) {
        double r2 = range * range;
        if (box.distanceToSqr(eye) > r2) return SectionSet.EMPTY;
        double vNear = Math.max(Math.max(box.minY - eye.y, 0.0D), eye.y - box.maxY);
        double rh2 = r2 - vNear * vNear;
        if (rh2 < 0.0D) return SectionSet.EMPTY;
        if (eye.x >= box.minX && eye.x <= box.maxX && eye.z >= box.minZ && eye.z <= box.maxZ) {
            return SectionSet.FULL;
        }
        double reference = yawOf(box.getCenter().x - eye.x, box.getCenter().z - eye.z);
        double[] offset = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        double[] xs = {box.minX, box.maxX};
        double[] zs = {box.minZ, box.maxZ};
        for (double x : xs) {
            for (double z : zs) {
                double dx = x - eye.x;
                double dz = z - eye.z;
                if (dx * dx + dz * dz <= rh2) acceptYaw(offset, dx, dz, reference);
            }
        }
        for (double x : xs) {
            double dx = x - eye.x;
            double rest = rh2 - dx * dx;
            if (rest < 0.0D) continue;
            double dz = Math.sqrt(rest);
            for (double z : new double[] {eye.z - dz, eye.z + dz}) {
                if (z >= box.minZ && z <= box.maxZ) acceptYaw(offset, dx, z - eye.z, reference);
            }
        }
        for (double z : zs) {
            double dz = z - eye.z;
            double rest = rh2 - dz * dz;
            if (rest < 0.0D) continue;
            double dx = Math.sqrt(rest);
            for (double x : new double[] {eye.x - dx, eye.x + dx}) {
                if (x >= box.minX && x <= box.maxX) acceptYaw(offset, x - eye.x, dz, reference);
            }
        }
        if (offset[0] > offset[1]) return SectionSet.EMPTY;
        return SectionSet.of(reference + offset[0], reference + offset[1]);
    }

    private static void acceptYaw(double[] offset, double dx, double dz, double reference) {
        double value = Mth.wrapDegrees(yawOf(dx, dz) - reference);
        offset[0] = Math.min(offset[0], value);
        offset[1] = Math.max(offset[1], value);
    }

    /** 水平方向 (dx, dz) 对应的 yaw（度）。 */
    static double yawOf(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    // ---- 捷径 ----

    /**
     * 所有眼高都超出射程时返回 null；眼睛在 box 内时原样返回 constraint。其余同接口约定：固定一个分量求另一个分量使用
     * {@link RaycastRotationSolver}（算区间、缩到 80%、核验），自己的推荐角度为 {@link #ownBest}。
     */
    @Override
    public @Nullable Rotation recommendRot(Rotation constraint) {
        boolean reachable = false;
        for (Vec3 eye : eyes) {
            if (box.distanceToSqr(eye) <= range * range) {
                reachable = true;
                break;
            }
        }
        if (!reachable) return null;
        // 眼睛在 box 内：任意方向都命中，两个分量都不受约束
        if (free) return constraint;
        if (!constraint.hasRotate()) return ownBest();
        if (constraint.hasPitch() && constraint.hasYaw() && hits(constraint.getXRot(), constraint.getYRot()))
            return constraint;
        if (constraint.hasYaw()) {
            float desired =
                    constraint.hasPitch() ? constraint.getXRot() : ownBest().getPitch(0.0F);
            for (Vec3 eye : eyes) {
                Float pitch = RaycastRotationSolver.solvePitch(box, eye, range, constraint.getYRot(), desired);
                if (pitch != null) return new Rotation(pitch, constraint.getYRot());
            }
        }
        if (constraint.hasPitch()) {
            float desired =
                    constraint.hasYaw() ? constraint.getYRot() : ownBest().getYaw(0.0F);
            for (Vec3 eye : eyes) {
                Float yaw = RaycastRotationSolver.solveYaw(box, eye, range, constraint.getXRot(), desired);
                if (yaw != null) return new Rotation(constraint.getXRot(), yaw);
            }
        }
        return ownBest();
    }

    /** 本约束自己的推荐方向（只计算一次）：bestSupplier 的结果，没有时对准 box 中心。 */
    private Rotation ownBest() {
        if (ownBest == null) ownBest = computeOwnBest();
        return ownBest;
    }

    private Rotation computeOwnBest() {
        if (bestSupplier != null) {
            Rotation best = bestSupplier.get();
            if (best != null) return best;
        }
        // 默认：从第一个能命中中心的眼高对准 box 中心
        Vec3 center = box.getCenter();
        for (Vec3 eye : eyes) {
            Vec3 d = center.subtract(eye);
            double horizontal = Math.sqrt(d.x * d.x + d.z * d.z);
            float pitch = (float) Math.toDegrees(Math.atan2(-d.y, horizontal));
            float yaw = (float) yawOf(d.x, d.z);
            if (hits(pitch, yaw)) return new Rotation(pitch, yaw);
        }
        // 没有眼高能命中中心方向：退回第一个眼高对准中心的方向
        Vec3 d = center.subtract(eyes.get(0));
        double horizontal = Math.sqrt(d.x * d.x + d.z * d.z);
        return new Rotation((float) Math.toDegrees(Math.atan2(-d.y, horizontal)), (float) yawOf(d.x, d.z));
    }
}
