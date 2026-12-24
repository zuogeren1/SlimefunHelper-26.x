package me.matl114.hacks.utils.move;

import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/** 精确角度约束：给出的分量与目标相差小于 {@link #TOLERANCE}（yaw 按 wrap 比较），未给出的分量不受约束。两个都未给出时用 {@link RotationConstraint#FREE}。 */
public final class ExactRotationConstraint implements RotationConstraint {
    public static final float TOLERANCE = 0.001F;

    private final @Nullable Float pitch;
    private final @Nullable Float yaw;

    public ExactRotationConstraint(@Nullable Float pitch, @Nullable Float yaw) {
        if (pitch == null && yaw == null) throw new IllegalArgumentException("use RotationConstraint.FREE");
        this.pitch = pitch;
        this.yaw = yaw;
    }

    public static RotationConstraint of(@Nullable Float pitch, @Nullable Float yaw) {
        return pitch == null && yaw == null ? FREE : new ExactRotationConstraint(pitch, yaw);
    }

    @Override
    public SectionSet pitchRange(Rotation locked) {
        // yaw 固定为与目标不符的值时无解
        if (locked.hasYaw() && !matchesYaw(locked.getYRot())) return SectionSet.EMPTY;
        return pitch == null ? SectionSet.FULL_PITCH : around(pitch);
    }

    @Override
    public SectionSet yawRange(Rotation locked) {
        // pitch 固定为与目标不符的值时无解
        if (locked.hasPitch() && !matchesPitch(locked.getXRot())) return SectionSet.EMPTY;
        return yaw == null ? SectionSet.FULL : around(yaw);
    }

    /** 目标 ± {@link #TOLERANCE} 的区间，中心即目标角度（yaw 与圈数无关）。 */
    private static SectionSet around(float angle) {
        return SectionSet.of(new AngleSection(angle, TOLERANCE));
    }

    private boolean matchesPitch(float value) {
        return pitch == null || Math.abs(pitch - value) < TOLERANCE;
    }

    private boolean matchesYaw(float value) {
        return yaw == null || Math.abs(Mth.wrapDegrees(yaw - value)) < TOLERANCE;
    }

    @Override
    public double f(float pitch, float yaw) {
        double result = 0.0D;
        if (this.pitch != null) result += excess(Math.abs(this.pitch - pitch));
        if (this.yaw != null) result += excess(Math.abs(Mth.wrapDegrees(this.yaw - yaw)));
        return result;
    }

    private static double excess(double difference) {
        return difference < TOLERANCE ? 0.0D : difference;
    }

    @Override
    public boolean hits(float pitch, float yaw) {
        return matchesPitch(pitch) && matchesYaw(yaw);
    }

    @Override
    public Rotation recommendRot(Rotation constraint) {
        // 目标角度本身；未给出的分量沿用 constraint（constraint 也没有时为 null，由求解器补齐）
        return new Rotation(pitch != null ? pitch : constraint.pitch(), yaw != null ? yaw : constraint.yaw());
    }

    public @Nullable Float pitch() {
        return pitch;
    }

    public @Nullable Float yaw() {
        return yaw;
    }
}
