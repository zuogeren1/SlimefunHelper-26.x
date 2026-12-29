package me.matl114.hacks.modules.interact;

import java.util.*;
import java.util.stream.DoubleStream;
import java.util.stream.Stream;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.RayCastCalculator;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.utils.MathUtils;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector2i;

public class InteractExtra extends BaseModule implements RayCastCalculator<BlockPos> {
    public final ModulePath interactFix = makePath(Configs.INTERACT_CONFIG, "interact-fix");
    public static InteractExtra INSTANCE;

    public InteractExtra() {
        super("InteractExtra");
        INSTANCE = this;
    }

    public List<Vec3i> blocksAround = new ArrayList<>();

    public List<Vector2i> platesAround = new ArrayList<>();
    public List<BlockPos> currentBlocksAround = new ArrayList<>();
    public List<BlockPos> currentBlocksInteractableAround = new ArrayList<>();
    public double lastRange;
    private double lastRangeEyeHeight = Double.NaN;
    private Vec3 lastAround = null;

    /** 返回相对玩家脚底方块的三维偏移，包含可交互方块及其可能的相邻放置位置。 */
    public List<Vec3i> getBlocksAround() {
        return Collections.unmodifiableList(blocksAround);
    }

    /** 返回相对玩家脚底方块的水平偏移，不包含高度信息。 */
    public List<Vector2i> getPlatesAround() {
        return Collections.unmodifiableList(platesAround);
    }

    /** 返回以 feet 所在方块为原点的绝对方块坐标，包含交互范围外的相邻放置位置。 */
    public List<BlockPos> getCurrentBlocksAround(Vec3 feet) {
        if (!Objects.equals(feet, lastAround)) {
            refreshCurrent(feet);
        }
        return currentBlocksAround;
    }

    /** 返回以 feet 所在方块为原点、经过实际交互距离筛选的绝对方块坐标。 */
    public List<BlockPos> getCurrentInteractBlocksAround(Vec3 feet) {
        if (!Objects.equals(feet, lastAround)) {
            refreshCurrent(feet);
        }
        return currentBlocksInteractableAround;
    }

    private void refreshCurrent(Vec3 feet) {
        lastAround = feet;
        List<BlockPos> bps = new ArrayList<>();
        List<BlockPos> bpis = new ArrayList<>();
        BlockPos bp = BlockPos.containing(feet);
        for (Vec3i pos : getBlocksAround()) {
            BlockPos bp2 = bp.offset(pos);
            bps.add(bp2);
            if (isWithinInteractRange(feet, bp2)) {
                bpis.add(bp2);
            }
        }
        currentBlocksAround = bps;
        currentBlocksInteractableAround = bpis;
    }

    public void onPreTick() {
        if (checkNull()) return;
        double range = getBlockReachAttribute();
        lastAround = null;
        refreshInteractionRange(range);
    }

    public void refreshInteractionRange(double val) {
        if (mc.player != null) {
            double eyeHeight = mc.player.getEyeHeight(mc.player.getPose());
            if (lastRange != val || lastRangeEyeHeight != eyeHeight) {
                // update interaction range lazily
                lastRange = val;
                lastRangeEyeHeight = eyeHeight;
                lastAround = null;
                Set<BlockPos> reachable = new HashSet<>();
                Set<BlockPos> outerReachable = new HashSet<>();
                double reach = val + realMaxExtraDistance.get();
                double reachSquared = reach * reach;
                double outerStart = Math.max(0.0, reach - 1.0);
                double interactionSquared = outerStart * outerStart;
                AABB eyeArea = new AABB(BlockPos.ZERO).move(0, eyeHeight, 0);
                int horizontalRange = Mth.ceil(reach + 0.1);
                int verticalRange = Mth.ceil(reach + Math.abs(eyeHeight)) + 1;
                int minX = -horizontalRange;
                int maxX = horizontalRange;
                int minY = -verticalRange;
                int maxY = verticalRange;
                int minZ = -horizontalRange;
                int maxZ = horizontalRange;
                for (int x = minX; x <= maxX; x++) {
                    for (int y = minY; y <= maxY; y++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos offset = new BlockPos(x, y, z);
                            double distanceSquared = MathUtils.squaredMagnitude(eyeArea, new AABB(offset));
                            if (distanceSquared <= reachSquared) {
                                reachable.add(offset);
                                if (distanceSquared > interactionSquared) {
                                    outerReachable.add(offset);
                                }
                            }
                        }
                    }
                }
                List<Vec3i> points = new ArrayList<>();
                for (int x = minX - 1; x <= maxX + 1; x++) {
                    for (int y = minY - 1; y <= maxY + 1; y++) {
                        for (int z = minZ - 1; z <= maxZ + 1; z++) {
                            BlockPos offset = new BlockPos(x, y, z);
                            boolean include = reachable.contains(offset);
                            if (!include) {
                                for (Direction direction : Direction.values()) {
                                    BlockPos neighbor = offset.relative(direction.getOpposite());
                                    double outward = direction.getStepX() * neighbor.getX()
                                            + direction.getStepY() * (neighbor.getY() - eyeHeight)
                                            + direction.getStepZ() * neighbor.getZ();
                                    if (outward >= 0 && outerReachable.contains(neighbor)) {
                                        include = true;
                                        break;
                                    }
                                }
                            }
                            if (include) {
                                points.add(offset);
                            }
                        }
                    }
                }
                points.sort(Comparator.comparingDouble(
                        v -> v.getX() * v.getX() + (v.getY() + 0.5) * (v.getY() + 0.5) + v.getZ() * v.getZ()));
                blocksAround = points;
                List<Vector2i> plates = new ArrayList<>();
                for (int x = minX - 1; x <= maxX + 1; x++) {
                    for (int y = minZ - 1; y <= maxZ + 1; y++) {
                        plates.add(new Vector2i(x, y));
                    }
                }
                plates.sort(Comparator.comparingDouble(v -> v.x * v.x + v.y * v.y));
                platesAround = plates;
            }
        }
    }

    public final FlagRef grimExpandEyeHeight =
            flagBuilder(interactFix.add("use-grim-expand-eye-height")).build();

    public final FlagRef recentNonAirDetection = builder(interactFix.add("recent-non-air-detection"), FlagRef.TYPE)
            .defaultValue(true)
            .build();

    public final DoubleRef reachDistance = builder(interactFix.add("reach-distance"), Double.class)
            .defaultValue(0.0)
            .build();

    public final DoubleRef ridingReachDistance = builder(interactFix.add("riding-reach-distance"), DoubleRef.TYPE)
            .defaultValue(1.0D)
            .build();

    public final DoubleRef realMaxExtraDistance = builder(
                    interactFix.add("max-extra-distance-ignore-expanding"), DoubleRef.TYPE)
            .defaultValue(1.0D)
            .validator(Configs.doubleRange(0.0D, 10.0D))
            .updateListener(s -> {
                lastRangeEyeHeight = Double.NaN;
                lastAround = null;
            })
            .build();

    public final FlagRef noCooldown =
            flagBuilder(interactFix.add("no-cool-down")).build();

    public final IntRef noCooldownValue =
            intBuilder(interactFix.add("cool-down-rewrite")).defaultValue(4).build();

    public final FlagRef rideUse = builder(interactFix.add("allow-ride-interact"), FlagRef.TYPE)
            .defaultValue(true)
            .build();

    public final FlagRef holdUse = builder(interactFix.add("hold-use"), FlagRef.TYPE)
            .defaultValue(false)
            .build();

    public final IntRef holdUseStartTick = intBuilder(interactFix.add("hold-use-start-tick"))
            .defaultValue(4)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final FlagRef clientUsingStateFix = builder(interactFix.add("client-using-state-fix"), Boolean.class)
            .defaultValue(true)
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getUseItemCooldownReset(), this::onCooldown);
        registerListener(Listener.getPreTick(), this::onPreTick);
    }

    public double getBlockReachAttribute() {
        return mc.player.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE);
    }

    public double getBlockReachDistance() {
        return getBlockReachAttribute() + (mc.player.isPassenger() ? ridingReachDistance.get() : reachDistance.get());
    }

    @Override
    public AABB getEffectiveBox(BlockPos target) {
        return new AABB(target);
    }

    @Override
    public double getReachDistance(BlockPos val) {
        return getBlockReachDistance();
    }

    private final double[] FALL_FLYING_EYE_HEIGHTS = {0.4D, 1.62D, 1.27D};
    private final double[] STANDING_EYE_HEIGHTS = {1.62D, 1.27D, 0.4D};

    public DoubleStream getPotentialEyeHeights() {
        if (grimExpandEyeHeight.get()) {
            double scale = mc.player.getScale();
            if (mc.player.isFallFlying() || mc.player.isAutoSpinAttack() || mc.player.isSwimming()) {
                return DoubleStream.concat(
                        Arrays.stream(FALL_FLYING_EYE_HEIGHTS).map(s -> s * scale),
                        DoubleStream.of(mc.player.dimensions.eyeHeight()));
            }
            return DoubleStream.concat(
                    Arrays.stream(STANDING_EYE_HEIGHTS).map(s -> s * scale),
                    DoubleStream.of(mc.player.dimensions.eyeHeight()));
        }
        return DoubleStream.of(mc.player.dimensions.eyeHeight());
    }

    public Stream<Vec3> getPotentialEyeHeights(Vec3 playerPos) {
        return getPotentialEyeHeights().mapToObj(s -> playerPos.add(0, s, 0));
    }

    public boolean isWithinInteractRange(Vec3 pos, BlockPos bp) {
        if (new AABB(bp).distanceToSqr(pos.add(0, mc.player.getEyeHeight(), 0))
                > MathUtils.s2(realMaxExtraDistance.get() + getBlockReachAttribute())) {
            return false;
        }
        return isWithinInteractRange(pos, bp, getBlockReachDistance());
    }

    public boolean isWithinInteractRange(Vec3 pos, BlockPos bp, double range) {
        return isWithinInteractRange(pos, new AABB(bp), range);
    }

    private boolean isWithinInteractRange(Vec3 pos, AABB box, double range) {
        if (box.distanceToSqr(pos) > MathUtils.s2(range + 2 + mc.player.dimensions.eyeHeight())) {
            // filter all outofrange
            // optimize calculation
            return false;
        }
        return getPotentialEyeHeights(pos).anyMatch(ps -> box.distanceToSqr(ps) < MathUtils.s2(range));
    }

    public void onCooldown(Event<Integer> event) {
        if (noCooldown.get() && noCooldownValue.get() >= 0) {
            event.context(noCooldownValue.get());
        }
    }
}
