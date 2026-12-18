package me.matl114.hacks;

import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.PlayerNoFallStatusAccess;
import static me.matl114.hacks.RenderTasks.*;
import static me.matl114.utils.CollisionUtil.*;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.With;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.EventContainer;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ModuleManager;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.move.*;
import me.matl114.hacks.utils.entity.EntityMovementStatus;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Tasks;
import me.matl114.utils.*;
import me.matl114.utils.commands.CommandUtils;
import me.matl114.utils.commands.interruption.LogicalError;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.ArgumentType;
import me.matl114.utils.commands.params.api.CommandExecution;
import me.matl114.utils.commands.params.api.InputArgument;
import me.matl114.utils.commands.params.api.TabResult;
import me.matl114.utils.commands.params.impl.AbstractArgumentType;
import me.matl114.utils.commands.params.impl.PosArgumentResult;
import me.matl114.utils.commands.params.impl.PosArgumentType;
import me.matl114.utils.commands.params.types.ExecutePos;
import me.matl114.versioned.api.VPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.util.*;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.apache.commons.lang3.function.Consumers;
import org.apache.commons.lang3.mutable.MutableObject;
import org.jetbrains.annotations.Nullable;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.RenderUtils;

// todo: add more Functional Method as API
public class MovTasks {
    public static void init() {}

    private static final Minecraft mc = Minecraft.getInstance();

    // todo more optimize

    // teleport module
    public static void farawayMoveTo(Vec3 vec3d, boolean updatePlayer) {
        farawayMoveFromTo(mc.player.position(), vec3d, null, updatePlayer);
    }

    public static void farawayMove(Vec3 vec3d, boolean updatePlayer) {
        farawayMoveFromTo(mc.player.position(), mc.player.position().add(vec3d), null, updatePlayer);
    }

    public static void farawayMoveFromTo(Vec3 from, Vec3 to, Boolean onGroundOverride, boolean updatePlayer) {
        Vec3 vec3d = to.subtract(from);
        double len = vec3d.length();
        // tiny movements considered as a method to reset falldistance

        if (mc.player.isPassenger()) {
            Entity vehicle = mc.player.getVehicle();
            double maxOnceLen = 10 - 1E-2;
            if (len >= maxOnceLen) {
                double speedArg = 10;
                int packetNum = (int) (((len + 1) / speedArg));
                // calculate when elytra
                // boolean mc.level.getGameRules().get()
                if (packetNum > 0)
                    for (var p = 0; p <= packetNum; ++p) mc.getConnection().send(VPacket.newVehicleMove(vehicle));
            }
            double deltaY = vehicle.getY() - mc.player.getY();
            vehicle.setPos(to.add(0, deltaY, 0));
            mc.getConnection().send(VPacket.newVehicleMove(vehicle));
            if (updatePlayer) {
                mc.player.setPos(to);
            }
        } else {
            double maxOnceLen = (mc.player.isFallFlying() ? (10 * Math.sqrt(3)) : 10) - 1E-2;

            if (len >= maxOnceLen) {
                double speedArg = 10;
                int packetNum = (int) (((len + 1) / speedArg));
                // calculate when elytra
                // boolean mc.level.getGameRules().get()
                if (packetNum > 0)
                    for (var p = 0; p <= packetNum; ++p)
                        mc.getConnection().send(VPacket.newOnGroundOnly(mc.player.onGround(), false));
            }

            if (onGroundOverride != null) {
                mc.player.setOnGround(onGroundOverride);
            }
            mc.getConnection()
                    .send(VPacket.newPositionAndOnGround(to.x(), to.y(), to.z(), mc.player.onGround(), false));
            if (updatePlayer) mc.player.setPos(to);
        }
    }

    public static void moveToWithPackets(Vec3 to, Boolean onGroundOverride) {
        Entity entity = mc.player.getRootVehicle();
        if (Objects.equals(to, mc.player.position())) {
            if (mc.player.isPassenger()) {
                mc.getConnection().send(VPacket.newVehicleMove(entity));
            } else {
                mc.getConnection()
                        .send(VPacket.newOnGroundOnly(
                                onGroundOverride != null ? onGroundOverride : mc.player.onGround(), false));
            }
        } else {
            double deltaY = entity.getY() - mc.player.getY();
            //            Vec3d curr = entity.getPos();
            //            Vec3d currPlayer = mc.player.getPos();
            entity.setPos(to.add(0, deltaY, 0));
            mc.player.setPos(to);
            if (mc.player.isPassenger()) {
                mc.getConnection().send(VPacket.newVehicleMove(entity));
            } else {
                mc.getConnection()
                        .send(VPacket.newPositionAndOnGround(
                                to.x(),
                                to.y(),
                                to.z(),
                                onGroundOverride != null ? onGroundOverride : mc.player.onGround(),
                                false));
            }
        }
    }

    @With
    public static record MovInfo(Vec3 vec3d, Boolean oGroundOverride, boolean updatePlayer, Vec2 rotationOverride) {
        public static MovInfo create(Vec3 to) {
            return new MovInfo(to, null, true, null);
        }

        public static MovInfo createNotOnGround(Vec3 to) {
            return new MovInfo(to, Boolean.FALSE, true, null);
        }

        public static MovInfo createNoUpdate(Vec3 to) {
            return new MovInfo(to, null, false, null);
        }

        public boolean isEmptyTo(Vec3 currentPos) {
            return vec3d.distanceToSqr(currentPos) < 1e-4 && rotationOverride == null && oGroundOverride == null;
        }
    }

    public static record MovingContext(
            MutableObject<Vec3> from,
            MutableObject<Vec3> tickFirstGoodVec,
            AtomicInteger currentTokenLimit,
            AtomicInteger currentTokenInTick) {
        public static MovingContext create(Vec3 from) {
            return new MovingContext(
                    new MutableObject<>(from), new MutableObject<>(from), new AtomicInteger(0), new AtomicInteger(0));
        }

        public MovingContext resetTick() {
            currentTokenInTick.set(0);

            currentTokenLimit.set(0);
            tickFirstGoodVec.setValue(from.getValue());
            return this;
        }
    }

    public static MovingContext createMovContext(double a1, double b1, double c1) {
        return MovingContext.create(new Vec3(a1, b1, c1));
    }

    public static MovingContext createMovContext(Vec3 vec3d) {
        return MovingContext.create(vec3d);
    }

    public static MovingContext createPlayerMovContext() {
        return MovingContext.create(mc.player.position());
    }

    public static MovInfo createNotOnGround(Vec3 vec3) {
        return MovInfo.createNotOnGround(vec3);
    }

    public static MovInfo createMovInfo(Vec3 to) {
        return MovInfo.create(to);
    }

    public static MovInfo createMovInfo(Vec3 to, Boolean onGround, boolean updatePlayerPos, Vec2 rotationOverride) {
        return new MovInfo(to, onGround, updatePlayerPos, rotationOverride);
    }

    public static List<MovInfo> createMovInfoList(List<Vec3> vec3ds) {
        return vec3ds.stream().map(MovTasks::createMovInfo).collect(Collectors.toCollection(ArrayList::new));
    }

    public static List<MovInfo> createMovInfoList(
            List<Vec3> vec3ds, boolean onGround, boolean updateplayerpos, Vec2 rotation) {
        return vec3ds.stream()
                .map(v -> MovTasks.createMovInfo(v, onGround, updateplayerpos, rotation))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public static List<MovInfo> createNotOnGroundList(List<Vec3> vec3ds) {
        return vec3ds.stream().map(MovTasks::createNotOnGround).collect(Collectors.toCollection(ArrayList::new));
    }

    public static void scheuleFarawayMove(
            Vec3 from, List<MovInfo> deltaMovements, boolean allowNextTick, boolean considerNoFall) {

        scheduleFarawayMoveInternal(deltaMovements, allowNextTick, MovingContext.create(from), considerNoFall);
    }

    public static void scheduleMoveSequence(
            MovingContext context, List<MovInfo> deltaMovements, boolean allowNextTick, boolean noFall) {
        scheduleFarawayMoveInternal(deltaMovements, allowNextTick, context, noFall);
    }

    public static void scheduleFarawayMoveInternal(
            List<MovInfo> deltaMovements, boolean allowNextTick, MovingContext context, boolean considerNoFall) {

        //        boolean shouldCheckSpeed = ! mc.player.isFallFlying() || (!
        // mc.level.getGameRules().getBoolean(GameRules.DISABLE_ELYTRA_MOVEMENT_CHECK));
        //        double maxOnceLen = (mc.player.isFallFlying()? (10 * Math.sqrt(3)) : 10) - 1E-2;
        // filter front not-needed packets
        if (true) {
            List<StepActionBundle> bundleList =
                    createMovingPacketsForMovSequence(context, deltaMovements, allowNextTick, considerNoFall);
            for (int i = 0; i < bundleList.size(); ++i) {
                if (bundleList.get(i).success) {
                    bundleList.get(i).run();
                } else {
                    if (allowNextTick) {
                        List<MovInfo> leftTasks = deltaMovements.subList(i, deltaMovements.size());
                        Tasks.scheduleDelayed(
                                () -> {
                                    scheduleFarawayMoveInternal(
                                            leftTasks, allowNextTick, context.resetTick(), considerNoFall);
                                },
                                1);
                        return;
                    } else {
                        bundleList.get(i).run();
                    }
                }
            }
            return;
        }
    }

    public static final class StepActionBundle {
        public ArrayList<Packet<?>> packets = new ArrayList<>(4);
        public ArrayList<Runnable> tasks = new ArrayList<>(1);
        public ArrayList<Runnable> postTasks = new ArrayList<>(1);
        public boolean success = true;

        public void failure() {
            success = false;
        }

        public StepActionBundle() {}

        public void add(Packet<?> packet) {
            packets.add(packet);
        }

        public void add(Runnable task) {
            tasks.add(task);
        }

        public void addPost(Runnable task) {
            postTasks.add(task);
        }

        public void run() {
            tasks.forEach(Runnable::run);
            for (var packet : packets) {
                mc.getConnection().send(packet);
            }
            postTasks.forEach(Runnable::run);
            // post move task
        }
    }

    // todo reconstruct the fucking project
    // return a N + 1 size of StepActionBundle
    public static List<StepActionBundle> createMovingPacketsForMovSequence(
            MovingContext context, List<MovInfo> deltaMovements, boolean allowFailure, boolean considerNoFall) {
        //        boolean shouldCheckSpeed = ! mc.player.isFallFlying() || (!
        // mc.level.getGameRules().getBoolean(GameRules.DISABLE_ELYTRA_MOVEMENT_CHECK));
        //        double maxOnceLen = (mc.player.isFallFlying()? (10 * Math.sqrt(3)) : 10) - 1E-2;
        // filter front not-needed packets
        List<StepActionBundle> packets = new ArrayList<>();
        int emptyMoveCnt = 0;
        // prepare for all movements,
        for (int i = 0; i <= deltaMovements.size(); ++i) {
            packets.add(new StepActionBundle());
        }
        {
            boolean startFirstMove = false;
            List<MovInfo> moveList = new ArrayList<>();
            Vec3 currentVec330 = context.from.getValue();
            for (int i = 0; i < deltaMovements.size(); ++i) {
                // filter packets that are not removing at the front
                if (!startFirstMove && deltaMovements.get(i).isEmptyTo(currentVec330)) {
                    emptyMoveCnt += 1;
                    continue;
                } else {
                    startFirstMove = true;
                    moveList.add(deltaMovements.get(i));
                }
            }
            if (moveList.isEmpty()) return packets;
            deltaMovements = moveList;
        }

        Vec3 originalPositionTick = context.tickFirstGoodVec.getValue();
        boolean riding = mc.player.isPassenger();
        Entity rootEntity = mc.player.getRootVehicle();
        double deltaY = rootEntity.getY() - mc.player.getY();
        double minY = context.from.getValue().y;
        double maxY = minY;
        boolean currentOnGround = !considerNoFall && mc.player.onGround();
        Vec2 currentPitchYaw = new Vec2(mc.player.getXRot(), mc.player.getYRot());
        // calculate current tokens if it is the first move of the tick
        if (context.currentTokenInTick.get() == 0) {
            // gain tokens
            int maxTokenNeeded = 0;
            Vec3 lastPos = originalPositionTick;
            int packetCount = 0;
            for (var move : deltaMovements) {
                packetCount += 1;
                Vec3 movingPos = move.vec3d();
                Vec3 movement = movingPos.subtract(lastPos);

                lastPos = movingPos;
                double d7 = movement.length();
                double d8 = movingPos.subtract(originalPositionTick).length();
                double d10 = Math.max(d7, d8);
                // 比如
                // 使用 9 9 9 9 9作为移动的， 每次packet + 1
                // 即使不用token,d10也不会超过packetNum * (...)

                int tokenNeeded = ((int) Math.ceil(d10 / 9.9)) - packetCount;
                maxTokenNeeded = Math.max(maxTokenNeeded, tokenNeeded);
            }
            //            Debug.info("check ", maxTokenNeeded);
            if (maxTokenNeeded > 0) {
                // 粗略估计
                // remove check, just do it 对的
                //                if(maxTokenNeeded > 20 - deltaMovements.size()){
                //                    //unable to reach so faraway
                ////                    Debug.info("UnReachable ");
                //                    return packets;
                //                }
                if (maxTokenNeeded > 20 - deltaMovements.size()) {
                    // unable to reach so faraway
                    //                    Debug.info("UnReachable ");
                    return packets;
                }
                for (int i = 0; i < maxTokenNeeded; ++i) {
                    context.currentTokenLimit.set(20);
                    context.currentTokenInTick.incrementAndGet();
                    //  Debug.chat("send zero packet !",context.currentTokenInTick.get(),
                    // context.currentTokenLimit.get());
                    if (riding) {
                        packets.get(emptyMoveCnt).add(VPacket.newVehicleMove(rootEntity));

                    } else {
                        packets.get(emptyMoveCnt).add(VPacket.newOnGroundOnly(currentOnGround, false));
                        //
                        // mc.getConnection().sendPacket(VPacket.newOnGroundOnly(mc.player.isOnGround()));
                    }
                }
            }
        }
        // calculate tokens depends on paper sourceocode
        for (int i = 0; i < deltaMovements.size(); ++i) {
            MovInfo info = deltaMovements.get(i);
            Vec3 fromNow = context.from.getValue();
            Vec3 vec3d = info.vec3d().subtract(fromNow);
            maxY = Math.max(maxY, info.vec3d().y);
            minY = Math.min(minY, info.vec3d().y);
            double len = vec3d.length();
            double len2 = originalPositionTick.subtract(info.vec3d()).length();
            double speedArg = 9.8;
            if (len == 0 && len2 == 0) {
                // d10 is 0 server side, can regain token
                context.currentTokenLimit.set(20);
                context.currentTokenInTick.incrementAndGet();
                if (info.oGroundOverride != null) {
                    currentOnGround = info.oGroundOverride;
                    final boolean of = currentOnGround;
                    packets.get(i + emptyMoveCnt).add(() -> mc.player.setOnGround(of));
                    //                    mc.player.setOnGround(info.oGroundOverride);
                }
                boolean hasRot =
                        info.rotationOverride != null && !Objects.equals(info.rotationOverride, currentPitchYaw);
                if (hasRot) {
                    currentPitchYaw = new Vec2(info.rotationOverride.x, info.rotationOverride.y);
                    final float px = currentPitchYaw.x;
                    final float py = currentPitchYaw.y;
                    packets.get(i + emptyMoveCnt).add(() -> {
                        mc.player.setXRot(px);
                        mc.player.setYRot(py);
                    });
                }
                if (riding) {
                    packets.get(i + emptyMoveCnt).add(VPacket.newVehicleMove(rootEntity));
                } else {
                    if (hasRot) {
                        packets.get(i + emptyMoveCnt)
                                .add(VPacket.newLookAndOnGround(
                                        currentPitchYaw.y, currentPitchYaw.x, currentOnGround, false));
                    } else {
                        packets.get(i + emptyMoveCnt).add(VPacket.newOnGroundOnly(currentOnGround, false));
                    }
                }
            } else {
                int ExtraTokenNeeded = (int) Math.ceil(((Math.max(len, len2)) / speedArg));
                // +1代表这个包发出去之后的结果
                int tokenNow = context.currentTokenInTick.get() + 1;
                //            tokenLimit = Math.max(tokenLimit, 1);
                // 超出了tokenLimit, 会被强制重置为1（server side)
                // 需要把剩下的移动到下一个tick执行
                if ((Math.min(ExtraTokenNeeded, tokenNow) >= Math.max(5, context.currentTokenLimit.get()))) {
                    if (allowFailure
                            && context.currentTokenInTick.get() > Math.max(5, context.currentTokenLimit.get())) {
                        //
                        packets.get(i + emptyMoveCnt).failure();
                        if (considerNoFall && i > 0) {
                            //                            if (Math.abs(maxY - minY)
                            //                                    >
                            // mc.player.getAttributeValue(EntityAttributes.SAFE_FALL_DISTANCE) - 1) {

                            //                                mc.player.fallDistance = MovTasks.
                            // FORCE_RESET_DISTANCE;
                            // in case that resync packet cause OnGround falldamage
                            packets.get(i - 1 + emptyMoveCnt).addPost(() -> {
                                PlayerNoFallStatusAccess.of(mc.player).setForceNoFall(true);
                                mc.player.setOnGround(false);
                            });
                            // }
                        }
                        // return here because of MovingContext currentPosition
                        return packets;
                    }
                }
                context.currentTokenLimit.decrementAndGet();
                context.currentTokenInTick.incrementAndGet();
                //  Debug.chat("before move", context.currentTokenInTick.get(), context.currentTokenLimit.get());
                if (info.oGroundOverride() != null) {
                    currentOnGround = info.oGroundOverride();
                    final boolean of = currentOnGround;
                    packets.get(i + emptyMoveCnt).add(() -> mc.player.setOnGround(of));
                }
                boolean hasRot =
                        info.rotationOverride != null && !Objects.equals(info.rotationOverride, currentPitchYaw);
                if (hasRot) {
                    currentPitchYaw = new Vec2(info.rotationOverride.x, info.rotationOverride.y);
                    final float px = currentPitchYaw.x;
                    final float py = currentPitchYaw.y;
                    packets.get(i + emptyMoveCnt).add(() -> {
                        mc.player.setXRot(px);
                        mc.player.setYRot(py);
                    });
                }
                Vec3 to = info.vec3d();
                if (riding) {
                    packets.get(i + emptyMoveCnt).add(() -> {
                        rootEntity.setPos(to.add(0, deltaY, 0));
                        if (info.updatePlayer()) {
                            mc.player.setPos(to);
                        }
                    });
                    packets.get(i + emptyMoveCnt).add(VPacket.newVehicleMove(rootEntity));
                    context.from.setValue(to);
                } else {
                    var packet = hasRot
                            ? VPacket.newFull(
                                    to.x(),
                                    to.y(),
                                    to.z(),
                                    currentPitchYaw.y,
                                    currentPitchYaw.x,
                                    currentOnGround,
                                    false)
                            : VPacket.newPositionAndOnGround(to.x(), to.y(), to.z(), currentOnGround, false);
                    packets.get(i + emptyMoveCnt).add(packet);
                    if (info.updatePlayer()) {
                        packets.get(i + emptyMoveCnt).add(() -> {
                            mc.player.setPos(to);
                        });
                    }
                    context.from.setValue(to);
                }
            }
        }
        if (considerNoFall) {
            // if (Math.abs(maxY - minY) > mc.player.getAttributeValue(EntityAttributes.SAFE_FALL_DISTANCE) - 1) {
            packets.get(packets.size() - 1).add(() -> {
                PlayerNoFallStatusAccess.of(mc.player).setForceNoFall(true); // = MovTasks. FORCE_RESET_DISTANCE;
                // in case that resync packet cause OnGround falldamage
                mc.player.setOnGround(false);
            });
            // }
        }
        return packets;
    }

    public static double searchFirstNoCollisionSpaceYHeight(Vec3 origin, double min, double max, boolean upOrDown) {
        AABB boundingBox = mc.player.dimensions.makeBoundingBox(origin);
        double tmin = upOrDown ? min : -max;
        double tmax = upOrDown ? max : -min;
        AABB involved = CollisionUtil.resetY(
                boundingBox,
                origin.y + tmin,
                origin.y + tmax); //  boundingBox.stretch(0, max * (upOrDown? 1.0D : -1.0D), 0).stretch();
        DEBUG_RENDER_COLLISION_RENDERING = true;
        STATIC_DEBUG_COLOR = Color.RED;
        debugBox(involved);
        DEBUG_RENDER_COLLISION_RENDERING = false;
        final List<AABB> collisionsBB = new java.util.ArrayList<>();
        final List<VoxelShape> collisionsVoxel = new java.util.ArrayList<>();
        CollisionUtil.getCollisions(
                mc.level,
                mc.player,
                involved,
                collisionsVoxel,
                collisionsBB,
                // CollisionUtil.COLLISION_FLAG_COLLIDE_WITH_UNLOADED_CHUNKS |
                CollisionUtil.COLLISION_FLAG_CHECK_BORDER,
                null,
                null,
                null);
        return searchFirstNoYConflictYHeight(origin.y, collisionsBB, collisionsVoxel, min, max, upOrDown);
    }

    public static double searchFirstNoYConflictYHeight(
            double originY,
            List<AABB> collisionsBB,
            List<VoxelShape> collisionShapes,
            double min,
            double max,
            boolean upOrDown) {
        List<AABB> allBoxes = new ArrayList<>(collisionsBB);
        for (VoxelShape shape : collisionShapes) {
            allBoxes.addAll(shape.toAabbs());
        }
        allBoxes.sort(Comparator.comparingDouble(b -> b.minY * (upOrDown ? 1.0D : -1.0D)));
        DEBUG_RENDER_COLLISION_RENDERING = true;
        STATIC_DEBUG_COLOR = Color.BLUE;
        for (var box : allBoxes) {
            debugBox(box);
        }
        DEBUG_RENDER_COLLISION_RENDERING = false;
        if (upOrDown) {
            // up sort minY from small to big
            double levelY = originY + min;
            // give 1E-7 more space
            double playerBoxHeight = mc.player.dimensions.height() + 2E-7;
            // double lastStableY;
            for (var re : allBoxes) {
                // 高度差上已经有碰撞了
                if (levelY + playerBoxHeight > re.minY && levelY < re.maxY) {
                    if (re.maxY < originY + max) {
                        levelY = re.maxY;
                    } else {
                        // new Y out of bound
                        break;
                    }
                } else if (levelY + playerBoxHeight <= re.minY) {
                    // 搜索结束
                    // 因为按re.minY从小到大排,这个位置将不会和任意后面的碰撞
                    break;
                }
            }
            // fixme returning y value out of bound (? need test, havn't seen problem )
            return levelY - originY;
        } else {
            double levelY = originY - min;
            double playerBoxHeight = mc.player.dimensions.height() + 2E-7;
            // 由大到小排
            for (var re : allBoxes) {
                // 高度差上已经有碰撞了
                if (levelY < re.maxY && levelY + playerBoxHeight > re.minY) {
                    double newLevelY = re.minY - playerBoxHeight;
                    if (newLevelY > originY - max) {
                        levelY = newLevelY;
                    } else {
                        // new Y out of bound
                        break;
                    }
                } else if (levelY >= re.maxY) {
                    // 搜索结束
                    break;
                }
            }
            return levelY - originY;
        }
    }

    public static boolean isCollidingWithEnvironment(Entity entity) {
        final List<AABB> collisionsBB = new java.util.ArrayList<>();
        final List<VoxelShape> collisionsVoxel = new java.util.ArrayList<>();
        return CollisionUtil.getCollisionsForBlocksOrWorldBorder(
                entity.level(),
                entity,
                entity.getBoundingBox(),
                collisionsVoxel,
                collisionsBB,
                null,
                CollisionUtil.COLLISION_FLAG_CHECK_BORDER,
                null,
                null,
                true);
    }

    public static boolean isCollidingWithEnvironment(Entity entity, AABB box) {
        final List<AABB> collisionsBB = new java.util.ArrayList<>();
        final List<VoxelShape> collisionsVoxel = new java.util.ArrayList<>();
        return CollisionUtil.getCollisionsForBlocksOrWorldBorder(
                mc.level,
                entity,
                box,
                collisionsVoxel,
                collisionsBB,
                null,
                CollisionUtil.COLLISION_FLAG_CHECK_BORDER,
                null,
                null,
                true);
    }

    private static boolean checkEnvironmentCollision(
            Entity entity, Vec3 pos, boolean checkLiquid, boolean ignoreChunkBorder) {
        // should also consider entity collision, shit shulker
        // set position for bounding box update!
        final List<AABB> collisionsBB = new java.util.ArrayList<>();
        final List<VoxelShape> collisionsVoxel = new java.util.ArrayList<>();
        AABB oldBox = entity.getBoundingBox();
        AABB newBox = entity.dimensions.makeBoundingBox(pos);
        BiFunction<BlockState, BlockPos, AABB> currentFromToPredicateFilter = checkLiquid
                ? (blockstate, blockpos) -> {
                    if (blockstate != null) {
                        Block block = blockstate.getBlock();
                        // I DO NOT WANT BY TP SEQUENCE ENTER ANY OF THESE FIRE BLOCKS BECAUSE IT MAY LIT ME UP!
                        if (block == Blocks.LAVA || block == Blocks.SOUL_FIRE || block == Blocks.FIRE) {
                            // filter lava blocks, we should be careful
                            AABB lavaBlockBox = AABB.encapsulatingFullBlocks(blockpos, blockpos);
                            if (CollisionUtil.voxelShapeIntersectHorizontal(lavaBlockBox, newBox)
                                    || CollisionUtil.voxelShapeIntersectHorizontal(lavaBlockBox, oldBox)) {
                                return lavaBlockBox;
                            }
                        }
                    }
                    return null;
                }
                : null;
        CollisionUtil.getCollisions(
                entity.level(),
                entity,
                newBox,
                collisionsVoxel,
                collisionsBB,
                // may cancel unloaded chunks?
                // COLLISION_FLAG_COLLIDE_WITH_UNLOADED_CHUNKS |
                ignoreChunkBorder
                        ? CollisionUtil.COLLISION_FLAG_CHECK_BORDER
                        : (COLLISION_FLAG_COLLIDE_WITH_UNLOADED_CHUNKS | CollisionUtil.COLLISION_FLAG_CHECK_BORDER),
                null,
                null,
                currentFromToPredicateFilter);

        for (int i = 0, len = collisionsBB.size(); i < len; ++i) {
            final AABB box = collisionsBB.get(i);
            if (!CollisionUtil.voxelShapeIntersect(box, oldBox)) {
                return true;
            }
        }

        for (int i = 0, len = collisionsVoxel.size(); i < len; ++i) {
            final VoxelShape voxel = collisionsVoxel.get(i);
            if (!CollisionUtil.voxelShapeIntersectNoEmpty(voxel, oldBox)) {
                return true;
            }
        }
        return false;
    }

    private static final double maxYDelta = 190;
    public static boolean doingTp = false;
    public static Vec3 LAST_TP_REQUEST;
    public static Vec3 LAST_TP_FROM;

    public static void executeTp(Vec3 target, double farawayTp, boolean command, boolean considerNoFall) {
        if (mc.player == null) return;
        LAST_TP_FROM = mc.player.position();
        LAST_TP_REQUEST = Vec3.ZERO.add(target);
        scheduleTpInternal(
                MovingContext.create(mc.player.position()), target, farawayTp, command, false, considerNoFall);
    }
    // TODO: add height limit: based on world height limit: some world do not want player to reach lower than height
    // limit-or higher than bedrock or sth
    public static List<Vec3> generateTpSequence(MovingContext context, Vec3 target, boolean considerEnvironment) {
        return generateTpSequence(context.from().getValue(), target, false, 200, considerEnvironment);
    }

    public static List<Vec3> generateTpSequence(
            Vec3 current, Vec3 target, boolean command, double farawayTp, boolean considerEnvironment) {
        return ENGIN.generateTpSequence(current, target, command, farawayTp, considerEnvironment);
    }

    private static List<Vec3> generateTpSequenceInternal(
            Vec3 current, Vec3 target, boolean command, double farawayTp, boolean considerEnvironment) {
        boolean collideAtTarget = checkEnvironmentCollision(mc.player, target, false, true);
        if (collideAtTarget) {
            if (command) {
                Debug.chat(Component.translatable("message.command.tpa.tp.target-collision"));
            }
            return List.of();
        }

        Vec3 movement0 = target.subtract(current);
        Vec3 sim = simulateMovement(mc.player, current, movement0, true);
        if (validMovementAsServer(movement0, sim)) {
            return List.of(current, current.add(movement0));
        }
        Vec3 horizontalMovement;
        horizontalMovement = new Vec3(movement0.x, 0, movement0.z);

        double len = horizontalMovement.length();
        //        Box tpHorizontalPlate = mc.player.dimensions.getBoxAt(current).stretch(horizontalMovement);
        AABB tpSmallerAxisPlate;
        AABB tpLargerAxisPlate;
        if (Math.abs(movement0.x) > Math.abs(movement0.z)) {
            tpSmallerAxisPlate = mc.player.dimensions.makeBoundingBox(current).expandTowards(movement0.x, 0, 0);
            tpLargerAxisPlate = mc.player
                    .dimensions
                    .makeBoundingBox(current)
                    .move(movement0.x, 0, 0)
                    .expandTowards(0, 0, movement0.z);
        } else {
            tpSmallerAxisPlate = mc.player.dimensions.makeBoundingBox(current).expandTowards(0, 0, movement0.z);
            tpLargerAxisPlate = mc.player
                    .dimensions
                    .makeBoundingBox(current)
                    .move(0, 0, movement0.z)
                    .expandTowards(movement0.x, 0, 0);
        }

        double currentY = current.y;
        double targetY = target.y;
        Level world = mc.level;
        double horizontalY;

        if (len <= farawayTp) {
            if (currentY >= world.getMinY() && currentY <= world.getMinY() + world.getHeight()) {
                AABB boundariesFromBox = mc.player.dimensions.makeBoundingBox(current);
                AABB boundariesToBox = mc.player.dimensions.makeBoundingBox(target);
                AABB boundariesSmallAxis;
                AABB boundariesLargeAxis;
                boundariesSmallAxis =
                        CollisionUtil.resetY(tpSmallerAxisPlate, world.getMinY(), world.getMinY() + world.getHeight());
                boundariesLargeAxis =
                        CollisionUtil.resetY(tpLargerAxisPlate, world.getMinY(), world.getMinY() + world.getHeight());
                boolean debug0 = DEBUG_RENDER_COLLISION_RENDERING;
                // DEBUG_RENDER_COLLISION_RENDERING = true;
                STATIC_DEBUG_COLOR = Color.CYAN;
                debugBox(tpSmallerAxisPlate);
                debugBox(tpLargerAxisPlate);
                STATIC_DEBUG_COLOR = Color.MAGENTA;
                debugBox(boundariesSmallAxis);
                debugBox(boundariesLargeAxis);
                //  DEBUG_RENDER_COLLISION_RENDERING = debug0;
                //
                ArrayList<AABB> intoAABB = new ArrayList<>();
                ArrayList<VoxelShape> intoVoxels = new ArrayList<>();
                // should add LAVA with current/target xz coord into to avoid searching TP into them
                BiFunction<BlockState, BlockPos, AABB> currentFromToPredicateFilter = considerEnvironment
                        ? (blockstate, blockpos) -> {
                            if (blockstate != null) {
                                Block block = blockstate.getBlock();
                                // I DO NOT WANT BY TP SEQUENCE ENTER ANY OF THESE FIRE BLOCKS BECAUSE IT MAY LIT ME UP!
                                if (block == Blocks.LAVA || block == Blocks.SOUL_FIRE || block == Blocks.FIRE) {
                                    // filter lava blocks, we should be careful
                                    AABB lavaBlockBox = AABB.encapsulatingFullBlocks(blockpos, blockpos);
                                    if (CollisionUtil.voxelShapeIntersectHorizontal(lavaBlockBox, boundariesFromBox)
                                            || CollisionUtil.voxelShapeIntersectHorizontal(
                                                    lavaBlockBox, boundariesToBox)) {
                                        return lavaBlockBox;
                                    }
                                }
                            }
                            return null;
                        }
                        : null;
                CollisionUtil.getCollisions(
                        world,
                        mc.player,
                        boundariesLargeAxis,
                        intoVoxels,
                        intoAABB,
                        COLLISION_FLAG_CHECK_BORDER,
                        null,
                        null,
                        currentFromToPredicateFilter);
                CollisionUtil.getCollisions(
                        world,
                        mc.player,
                        boundariesSmallAxis,
                        intoVoxels,
                        intoAABB,
                        COLLISION_FLAG_CHECK_BORDER,
                        null,
                        null,
                        currentFromToPredicateFilter);
                debug0 = DEBUG_RENDER_COLLISION_RENDERING;
                DEBUG_RENDER_COLLISION_RENDERING = true;
                STATIC_DEBUG_COLOR = Color.BLUE;
                for (var box : intoAABB) {
                    if (box.minY > 20) debugBox(box);
                }
                if (considerEnvironment) {
                    // some blocks are dangerous , so we should consider them as not passable
                    // for example LAVA , shit LAVA
                }
                DEBUG_RENDER_COLLISION_RENDERING = debug0;
                STATIC_DEBUG_COLOR = Color.CYAN;
                if (!intoAABB.isEmpty() || !intoVoxels.isEmpty()) {
                    //                        Box startPlace;
                    //                        Vec3d movement ;
                    Vec3 result;
                    //                        Box lastPlace;
                    double height1 = searchFirstNoYConflictYHeight(currentY, intoAABB, intoVoxels, 0, 180, true);
                    double height2 = searchFirstNoYConflictYHeight(currentY, intoAABB, intoVoxels, 0, 180, false);
                    //                        Debug.chat(height1, height2);
                    double height;
                    if (Math.abs(height1) > Math.abs(height2)) {
                        height = height2;
                    } else {
                        height = height1;
                    }
                    result = new Vec3(0, height, 0);
                    boolean debug = DEBUG_RENDER_COLLISION_RENDERING;
                    RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = true;
                    RenderTasks.STATIC_DEBUG_COLOR = Color.WHITE;
                    debugBox(tpSmallerAxisPlate.move(0, height, 0));
                    debugBox(tpLargerAxisPlate.move(0, height, 0));
                    RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = debug;
                    horizontalY = height + currentY;

                    // tp
                } else {
                    horizontalY = currentY;
                }
                // small use
                //

            } else {
                horizontalY = currentY;
            }
        } else {
            if (command) Debug.chat(Component.translatable("message.command.tpa.tp.horizontal-distance-too-large"));
            return List.of();
        }
        if (Math.abs(horizontalY - currentY) > maxYDelta || Math.abs(horizontalY - targetY) > maxYDelta) {
            if (command) Debug.chat(Component.translatable("message.command.tpa.tp.vertical-distance-too-large"));
            return List.of();
        }
        Vec3 vec3d1 = current;
        Vec3 vec3d2 = vec3d1.add(new Vec3(0, horizontalY - currentY, 0));
        Vec3 vec3d3 = vec3d2.add(horizontalMovement);
        Vec3 vec3d4 = vec3d3.add(new Vec3(0, targetY - horizontalY, 0));
        return List.of(vec3d1, vec3d2, vec3d3, vec3d4);
    }

    public static void scheduleTpInternal(
            MovingContext context,
            Vec3 target,
            double farawayThreshold,
            boolean command,
            boolean fastMode,
            boolean considerNoFall) {
        if (mc.player == null) return;
        if (command) {
            Debug.chat(Component.translatable(
                    "message.command.tpa.tp.executing", ChatUtils.getDisplayedLocationDouble(target)));
        }
        Vec3 current = context.from.getValue();
        // simulate direct move
        Vec3 movement0 = target.subtract(current);
        // flying into lava fuck, so we consider Environment
        List<Vec3> vc3d0 = generateTpSequence(current, target, command, farawayThreshold, true);
        if (vc3d0.size() == 2) {
            boolean downward = movement0.y < -4;
            Vec3 target0 = vc3d0.get(1);
            MovInfo mainMove = new MovInfo(target0, downward ? Boolean.FALSE : null, true, null);
            List<MovInfo> movements =
                    // downward ? List.of(mainMove, MovInfo.create(target0.add(0, 9E-8,0))):
                    List.of(mainMove);
            // direct tp should also consider about setBack falldistance, passing considerNoFall arguments to do that
            scheduleFarawayMoveInternal(movements, true, context, considerNoFall);
            if (considerNoFall) {
                PlayerNoFallStatusAccess.of(mc.player).setForceNoFall(true);
            }
        } else if (vc3d0.size() == 4) {
            if (command) {
                Debug.chat(Component.translatable("message.command.tpa.tp.executing-sequence"));
            }
            Vec3 vec3d1 = vc3d0.get(0);
            Vec3 vec3d2 = vc3d0.get(1);
            Vec3 vec3d3 = vc3d0.get(2);
            Vec3 vec3d4 = vc3d0.get(3);
            boolean downWard = vec3d1.y > vec3d2.y + 4;
            boolean downWard0 = vec3d3.y > vec3d4.y + 4;
            context.from.setValue(vec3d1);
            //            boolean currentOnGround = mc.player.isOnGround();
            mc.player.setOnGround(false);
            if (fastMode) {
                List<MovInfo> movingPositions = new ArrayList<>();
                movingPositions.add(MovInfo.createNotOnGround(vec3d2));
                if (downWard) movingPositions.add(MovInfo.create(vec3d2));
                movingPositions.add(MovInfo.create(
                        vec3d3
                        //  .add(0, downWard ? 9E-8: 0,0)
                        ));
                movingPositions.add(MovInfo.createNotOnGround(vec3d4));
                //                if(downWard0)
                //                    movingPositions.add();
                if (downWard0) movingPositions.add(MovInfo.create(vec3d4));
                scheduleFarawayMoveInternal(movingPositions, true, context, considerNoFall);
            } else {
                context.from.setValue(vec3d1);
                // it should be ignored consider No Fall
                scheduleFarawayMoveInternal(List.of(MovInfo.createNotOnGround(vec3d2)), false, context, true);
                // farawayMoveFromTo(vec3d1 , vec3d2, downWard? Boolean.FALSE: null, true);
                doingTp = true;

                Tasks.scheduleDelayed(
                        () -> {
                            doingTp = false;
                            scheduleFarawayMoveInternal(
                                    List.of(MovInfo.create(vec3d3)), false, context.resetTick(), false);
                            // farawayMoveFromTo(vec3d2, vec3d3, null, true);
                            doingTp = true;
                        },
                        2);
                ;
                Tasks.scheduleDelayed(
                        () -> {
                            doingTp = false;
                            scheduleFarawayMoveInternal(
                                    List.of(downWard0 ? MovInfo.createNotOnGround(vec3d4) : MovInfo.create(vec3d4)),
                                    false,
                                    context.resetTick(),
                                    false);
                            // reset fall distance after scheduleTpInternal
                            if (considerNoFall && downWard0 && mc.player != null) {
                                PlayerNoFallStatusAccess.of(mc.player).setForceNoFall(true);
                                mc.player.setOnGround(false);
                            }
                            //                    farawayMoveFromTo(vec3d3, vec3d4,  downWard0? Boolean.FALSE: null,
                            // true);
                            //                    if(downWard0)
                            //
                            // scheduleFarawayMoveInternal(Iterators.singletonIterator(MovInfo.create(vec3d4.add(0,
                            // 9E-8, 0))), false, context);
                        },
                        3);
            }

        } else {
            return;
        }

        if (command) Debug.chat(Component.translatable("message.command.tpa.tp.completed"));

        //        if(currentY > world.getBottomY() + 64){
        //            //most likely
        //            tpHorizontalPlate = world.getBottomY() + world.getHeight()
        //        }
    }

    //#if MC >= 260300
    //$$ // 26.3 服务端在收到 ClientTickEnd 前只接受 1 个带位置移动包，第 2 个起按非法移动包断开；
    //$$ // 不能丢弃后续位置包（否则重锤高度模拟/TP 攻击等双包序列会停在高空导致打空或被拉回），
    //$$ // 必须在连接仍在线时按真实出站顺序在连续位置包之间补发 ClientTickEnd 重置服务端状态。
    //$$ private static boolean sentPositionSinceTickEnd = false;
    //$$ private static Connection trackedPositionConnection = null;
    //$$
    //$$ private static void onClientTickEndPacket(Event<ServerboundClientTickEndPacket> event) {
    //$$     if (!event.isCancelled()) {
    //$$         sentPositionSinceTickEnd = false;
    //$$         if (event.getArgs(0) instanceof Connection con) {
    //$$             trackedPositionConnection = con;
    //$$         }
    //$$     }
    //$$ }
    //$$
    //$$ private static void resetPositionPacketTracking(Event<LocalPlayer> ignored) {
    //$$     sentPositionSinceTickEnd = false;
    //$$     trackedPositionConnection = null;
    //$$ }
    //$$
    //$$ private static void ensureSinglePositionPerTickEnd(Event<ServerboundMovePlayerPacket> event) {
    //$$     if (event.isCancelled() || !event.context.hasPosition()) {
    //$$         return;
    //$$     }
    //$$     Connection connection = event.getArgs(0) instanceof Connection con ? con : null;
    //$$     if (connection != trackedPositionConnection) {
    //$$         trackedPositionConnection = connection;
    //$$         sentPositionSinceTickEnd = false;
    //$$     }
    //$$     if (sentPositionSinceTickEnd) {
    //$$         boolean shouldEmitTickEnd = !ViaFabricPlusHooks.getInstance().isViaEnabled()
    //$$                 || ViaFabricPlusHooks.isSupportEndTick();
    //$$         if (shouldEmitTickEnd && connection != null && connection.isConnected()) {
    //$$             connection.send(ServerboundClientTickEndPacket.INSTANCE);
    //$$         }
    //$$     }
    //$$     sentPositionSinceTickEnd = true;
    //$$ }
    //#endif

    private static void doIntercepteMovingPacketsWhileTp(Event<ServerboundMovePlayerPacket> packet) {
        if (doingTp) {
            // capture no-tp packets
            packet.cancel();
        }
    }

    private static boolean doIntercepteMoveVehiclePacketsWhileTp(ServerboundMoveVehiclePacket packet) {
        if (doingTp) {
            return false;
        }
        return true;
    }

    private static void doStopPlayerSendMovementPackets(Event<LocalPlayer> entity) {

        if (doingTp) {
            entity.cancel();
        }
    }

    private static void configureTpMaskPlayer(Event<LocalPlayer> plaayer) {
        doingTp = false;
        // remove tick Movement packets when doing tp
        ClientPlayerEntityAccess.of(plaayer.context)
                .getLegalMovementManager()
                .addMovementModifier(new LegalMovementManager.MovementModifier() {
                    boolean resetThisTick;

                    @Override
                    public int priority() {
                        // every negative can override this
                        // it can override nofall or something
                        return 0;
                    }

                    @Override
                    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
                        if (doingTp) {
                            resetThisTick = true;
                        }
                    }

                    @Override
                    public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
                        if (resetThisTick) {
                            movementManagerEvent.cancel();
                        }
                    }

                    @Override
                    public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {
                        if (resetThisTick) {
                            movementManagerEvent.cancel();
                        }
                    }

                    @Override
                    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
                        if (resetThisTick) {
                            resetThisTick = false;
                            movementManagerEvent.context().resetPos();
                            movementManagerEvent.context().playerStatus.restoreOnGround();
                        }
                    }
                });
    }

    // movement simulation
    public static boolean hasCollidedSoftly(Vec3 adjustedMovement) {
        float f = mc.player.getYRot() * 0.017453292F;
        double d = (double) Mth.sin(f);
        double e = (double) Mth.cos(f);
        double g = (double) mc.player.xxa * e - (double) mc.player.zza * d;
        double h = (double) mc.player.zza * e + (double) mc.player.xxa * d;
        double i = Mth.square(g) + Mth.square(h);
        double j = Mth.square(adjustedMovement.x) + Mth.square(adjustedMovement.z);
        if (!(i < 9.999999747378752E-6) && !(j < 9.999999747378752E-6)) {
            double k = g * adjustedMovement.x + h * adjustedMovement.z;
            double l = Math.acos(k / Math.sqrt(i * j));
            return l < 0.13962633907794952;
        } else {
            return false;
        }
    }

    public static EntityMovementStatus<LocalPlayer> startSimulation() {
        return new EntityMovementStatus<>(mc.player);
    }

    public static Vec3 collide(Entity entity, Vec3 movement) {
        // Paper start - optimise collisions
        final boolean xZero = movement.x == 0.0;
        final boolean yZero = movement.y == 0.0;
        final boolean zZero = movement.z == 0.0;
        if (xZero & yZero & zZero) {
            return movement;
        }
        final double stepHeight = (double) entity.maxUpStep();

        final AABB currBoundingBox = entity.getBoundingBox();
        final List<AABB> potentialCollisionsBB = new ArrayList<>();
        final List<VoxelShape> potentialCollisionsVoxel = new ArrayList<>();
        collectBoxInvolvingInMovements(
                entity, entity.position(), movement, potentialCollisionsBB, potentialCollisionsVoxel, true);
        //        if (CollisionUtil.isEmpty(currBoundingBox)) {
        //            return movement;
        //        }
        //        Box collisionBox = makeCollectorBoxInvolvingCollision(currBoundingBox, movement, stepHeight,
        // onGround);
        //
        //        CollisionUtil.getCollisions(
        //            world, entity, collisionBox, potentialCollisionsVoxel, potentialCollisionsBB,
        //            CollisionUtil.COLLISION_FLAG_CHECK_BORDER,
        //            null, null, null
        //        );
        return collideWithTrustedList(
                currBoundingBox,
                movement,
                potentialCollisionsVoxel,
                potentialCollisionsBB,
                stepHeight,
                entity.onGround());
        // Paper end - optimise collisions
    }

    private static void collectBoxInvolvingInMovements(
            Entity entity,
            Vec3 startPos,
            Vec3 movement,
            List<AABB> intoAABB,
            List<VoxelShape> intoVoxels,
            boolean ignoreUnloadedChunk) {
        final AABB currBoundingBox = entity.dimensions.makeBoundingBox(startPos);
        if (CollisionUtil.isEmpty(currBoundingBox)) return;
        AABB collisionBox =
                makeCollectorBoxInvolvingCollision(currBoundingBox, movement, entity.maxUpStep(), entity.onGround());
        CollisionUtil.getCollisions(
                entity.level(),
                entity,
                collisionBox,
                intoVoxels,
                intoAABB,
                ignoreUnloadedChunk
                        ? COLLISION_FLAG_CHECK_BORDER
                        : (COLLISION_FLAG_CHECK_BORDER | COLLISION_FLAG_COLLIDE_WITH_UNLOADED_CHUNKS),
                null,
                null,
                null);
        if (DEBUG_RENDER_COLLISION_RENDERING) {
            for (var coll : intoAABB) {
                debugBox(coll);
            }
            for (var voxel : intoVoxels) {
                for (var box : voxel.toAabbs()) {

                    debugBox(box);
                }
            }
        }
    }

    public static AABB makeCollectorBoxInvolvingCollision(
            AABB currBoundingBox, Vec3 movement, double stepHeight, boolean onGround) {

        final boolean xZero = movement.x == 0.0;
        final boolean yZero = movement.y == 0.0;
        final boolean zZero = movement.z == 0.0;
        final AABB collisionBox;

        if (xZero & zZero) {
            if (movement.y > 0.0) {
                collisionBox = CollisionUtil.cutUpwards(currBoundingBox, movement.y);
            } else {
                collisionBox = CollisionUtil.cutDownwards(currBoundingBox, movement.y);
            }
        } else {
            // note: xZero == false or zZero == false
            // stepheight check 1.21.6
            if (!getMovExtra().noStepHeightFeature.get() && stepHeight > 0.0 && (onGround || (movement.y < 0.0))) {
                // don't bother getting the collisions if we don't need them.
                if (movement.y <= 0.0) {
                    collisionBox = CollisionUtil.expandUpwards(
                            currBoundingBox.expandTowards(movement.x, movement.y, movement.z), stepHeight);
                } else {
                    collisionBox =
                            currBoundingBox.expandTowards(movement.x, Math.max(stepHeight, movement.y), movement.z);
                }
            } else {
                collisionBox = currBoundingBox.expandTowards(movement.x, movement.y, movement.z);
            }
        }
        return collisionBox;
    }

    private static final ThreadLocal<Boolean> INTERNAL_VALUE_USE_STEPHEIGHT =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static Vec3 collideWithTrustedList(
            AABB currBoundingBox,
            Vec3 movement,
            List<VoxelShape> potentialCollisionsVoxel,
            List<AABB> potentialCollisionsBB,
            double stepHeight,
            boolean onGround) {
        if (potentialCollisionsVoxel.isEmpty() && potentialCollisionsBB.isEmpty()) {
            INTERNAL_VALUE_USE_STEPHEIGHT.set(false);
            return movement;
        }

        STATIC_DEBUG_COLOR = Color.YELLOW;
        final Vec3 limitedMoveVector = CollisionUtil.performCollisions(
                movement, currBoundingBox, potentialCollisionsVoxel, potentialCollisionsBB);

        if (!getMovExtra().noStepHeightFeature.get()
                && stepHeight > 0.0
                && (onGround || (limitedMoveVector.y != movement.y && movement.y < 0.0))
                && (limitedMoveVector.x != movement.x || limitedMoveVector.z != movement.z)) {
            // stepheight cause movement invalid in higher version
            // mark as not planned in 1.21.1; will do it in 1.21.6 version
            // auto jump to go across, do not move
            STATIC_DEBUG_COLOR = Color.BLUE;
            Vec3 vec3d2 = CollisionUtil.performCollisions(
                    new Vec3(movement.x, stepHeight, movement.z),
                    currBoundingBox,
                    potentialCollisionsVoxel,
                    potentialCollisionsBB);
            boolean debug = RenderTasks.DEBUG_RENDER_COLLISION_RENDERING;
            RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = false;
            // speed up jumping head

            final Vec3 vec3d3 = CollisionUtil.performCollisions(
                    new Vec3(0.0, stepHeight, 0.0),
                    currBoundingBox.expandTowards(movement.x, 0.0, movement.z),
                    potentialCollisionsVoxel,
                    potentialCollisionsBB);

            if (vec3d3.y < stepHeight) {
                final Vec3 vec3d4 = CollisionUtil.performCollisions(
                                new Vec3(movement.x, 0.0D, movement.z),
                                currBoundingBox.move(vec3d3),
                                potentialCollisionsVoxel,
                                potentialCollisionsBB)
                        .add(vec3d3);

                if (vec3d4.horizontalDistanceSqr() > vec3d2.horizontalDistanceSqr()) {
                    vec3d2 = vec3d4;
                }
            }
            RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = debug;
            if (vec3d2.horizontalDistanceSqr() > limitedMoveVector.horizontalDistanceSqr()) {
                //                STATIC_DEBUG_COLOR = Color.PINK;
                INTERNAL_VALUE_USE_STEPHEIGHT.set(true);
                return vec3d2.add(CollisionUtil.performCollisions(
                        new Vec3(0.0D, -vec3d2.y + movement.y, 0.0D),
                        currBoundingBox.move(vec3d2),
                        potentialCollisionsVoxel,
                        potentialCollisionsBB));
            }
            INTERNAL_VALUE_USE_STEPHEIGHT.set(false);
            return limitedMoveVector;
        } else {
            INTERNAL_VALUE_USE_STEPHEIGHT.set(false);
            return limitedMoveVector;
        }
    }

    public static boolean doMovementInvolveStepheight(Entity entity, Vec3 movement) {
        boolean stepheightFlag = getMovExtra().noStepHeightFeature.get();
        // enable stepheight feature to simulate
        getMovExtra().noStepHeightFeature.set(false);
        INTERNAL_VALUE_USE_STEPHEIGHT.set(false);
        DEBUG_RENDER_COLLISION_RENDERING = true;
        Vec3 c = collide(entity, movement);
        DEBUG_RENDER_COLLISION_RENDERING = false;
        boolean useStepheight = INTERNAL_VALUE_USE_STEPHEIGHT.get();
        getMovExtra().noStepHeightFeature.set(stepheightFlag);
        return useStepheight;
    }

    public static Vec3 simulateMovement(Entity entity, Vec3 from, Vec3 vec3d, boolean serverMode) {
        // var simu = startSimulation();
        Entity rootEnity = entity.getRootVehicle();
        double deltaY = rootEnity.getY() - entity.getY();
        //        entity.setPosition(from);
        Vec3 rootVec = rootEnity.position();
        rootEnity.setPos(from.add(0, deltaY, 0));
        // allow down velocity
        //

        //        vec3d = ((Player)mc.player).adjustMovementForSneaking(vec3d, MovementType.PLAYER);
        //        Vec3d movement = mc.player.adjustMovementForCollisions(vec3d);
        // mc.player.move(MovementType.PLAYER, vec3d);

        Vec3 result;
        RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = true;

        //        if(!serverMode){
        //            boolean onGround = mc.player.isOnGround();
        //            mc.player.setOnGround(false);
        //            Box box = mc.player.getBoundingBox();
        //            List<VoxelShape> list = mc.player.getWorld().getEntityCollisions(mc.player, box.stretch(vec3d));
        //            //0
        //            list =Entity.findCollisionsForMovement(mc.player, mc.player.getWorld(), list, box.stretch(vec3d));
        //
        //            if(RenderTasks.DEBUG_RENDER_COLLISION){
        //                for (var boxShape0 : list){
        //                    var box0 = boxShape0.getBoundingBox();
        //                    RenderTasks.registerVirtualRenderTask(new RenderTasks.BoxRenderingTask(box0.getMinPos(),
        // box0.getMaxPos(), DEBUG_TICK, Color.YELLOW));
        //                }
        //            }
        //
        //            result = Entity.adjustMovementForCollisions(vec3d, box, (List<VoxelShape>) list);
        //            mc.player.setOnGround(onGround);
        //
        //        }else{
        result = collide(rootEnity, vec3d);
        //        }
        RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = false;
        rootEnity.setPos(rootVec);
        //  simu.restore();
        return result;
    }

    public static boolean hasHorizontalCollision(Entity entity, Vec3 move) {
        if (entity.isVehicle()) {
            return false;
        } else {
            Vec3 movement = simulateMovement(entity, entity.position(), move, true);
            return !Mth.equal(movement.x, move.x) || !Mth.equal(movement.z, move.z);
        }
    }

    public static boolean validMovementAsServer(Vec3 expect, Vec3 sim) {
        return mc.gameMode.getPlayerMode().isCreative()
                || MathUtils.s2(expect.x - sim.x) + MathUtils.s2(expect.z - sim.z) < 0.0625D;
    }

    private static final RandomSource rand = RandomSource.create();

    public static List<Vec3> tpAttackSearch(
            Vec3 from, AABB to, double availableRange, double maxAtOnce, int maxAttempt) {
        double avRS = MathUtils.s2(availableRange);
        List<Vec3> vec = new ArrayList<>();
        // store player information
        Vec3 playerVec = mc.player.getDeltaMovement();
        Vec3 playerPos = mc.player.position();

        Vec3 currentPos = from;
        for_loop:
        for (int i = 0; i < maxAttempt; ++i) {
            // Debug.chat("on loop", i);
            if (!vec.isEmpty()) {
                currentPos = vec.get(vec.size() - 1);
            }
            Vec3 currentTry = to.getBottomCenter().subtract(currentPos);
            double len = Math.max(1.0F, currentTry.length() - availableRange + 1.0F);
            currentTry = currentTry.normalize().scale(Math.min(maxAtOnce, len));
            if (len >= maxAtOnce) {
                currentTry = currentTry.scale(maxAtOnce / len);
            }
            // mc.player.move(MovementType.PLAYER, currentTry);
            switch (validMovToEntity(ENGIN, currentPos, currentTry, to, avRS, vec)) {
                case 2:
                    break for_loop;
                case 1:
                    continue;
            }
            //            for (int s = -1; s <= 1; ++s){
            //                for (int t = -1; t <= 1; ++t){
            //                    if(s != 0 || t!= 0){
            //                        //rotate for more try
            //                        Vec3d currentFacingTry = EntityUtils.rotateVec(currentTry, 20 * s , 30* t);
            //                        switch (validMov(currentPos, currentFacingTry, to, avRS, vec)){
            //                            case 2:break for_loop;
            //                            case 1: continue for_loop;
            //                        }
            //                    }
            //                }
            //            }
            // java.util.Random rand = new java.util.Random();
            // random select
            //            for (int s = 0; s< 10; ++s ){
            //                Vec3d currentFacingTry = EntityUtils.rotateVec(currentTry, rand.nextFloat(- 50,
            // 50),rand.nextFloat(- 50, 50) );
            //                switch (validMov(currentPos, currentFacingTry, to, avRS, vec)){
            //                    case 2:break for_loop;
            //                    case 1: continue for_loop;
            //                }
            //            }
            break for_loop;
            // can not continue move
            // back to currentPos
        }
        mc.player.setDeltaMovement(playerVec);
        mc.player.setPos(playerPos);
        return vec;
    }

    private static int validMovToEntity(
            CollisionContext engin, Vec3 currentPos, Vec3 currentTry, AABB to, double avRS, List<Vec3> vec) {
        Vec3 testMov = engin.simulateMovement(mc.player, currentPos, currentTry);
        Vec3 testPos = currentPos.add(testMov);

        // test back
        // can back
        Vec3 expectedBack = Vec3.ZERO.subtract(testMov);
        Vec3 backTry = engin.simulateMovement(mc.player, testPos, expectedBack);
        //        if(collisionDebugRender()){
        //            Vec3d backPos = testPos.add(backTry);
        //            RenderTasks.registerVirtualRenderTask(new RenderTasks.BoxRenderingTask(testPos.add(new Vec3d(-0.5,
        // 0, -0.5)), testPos.add(new Vec3d(0.5, 2, 0.5)), DEBUG_TICK));
        //            RenderTasks.registerVirtualRenderTask(new RenderTasks.BoxRenderingTask(backPos.add(new Vec3d(-0.5,
        // 0, -0.5)), backPos.add(new Vec3d(0.5, 2, 0.5)), DEBUG_TICK));
        //            Debug.chat("Boundback", backPos.squaredDistanceTo(currentPos));
        //        }

        // there should be bug, but it works well, that's because only the y is unlimited
        if (validMovementAsServer(expectedBack, backTry)) {
            // distance available
            // check collision for safety
            if (to.distanceToSqr(testPos) < avRS && !engin.checkEnvironmentCollision(mc.player, testPos, false)) {
                vec.add(testPos);
                //  Debug.chat("add finish pos", RenderTasks.getDisplayedLocationDouble(testPos), "move",
                // RenderTasks.getDisplayedLocationDouble(testMov));
                return 2;
            }
            // valid move
            // move available

            else if (validMovementAsServer(currentTry, testMov)) {
                Vec3 nextPos = currentPos.add(currentTry);
                // fixme use expected Pos as target
                // fixme no need to check expected pos because of movement mech
                // check collision for safety
                if (!engin.checkEnvironmentCollision(mc.player, nextPos, false)) {
                    vec.add(nextPos);
                    return 1;
                }
                //  Debug.chat("add avail pos", RenderTasks.getDisplayedLocationDouble(testPos), "move",
                // RenderTasks.getDisplayedLocationDouble(testMov));
            }
        }
        // Debug.chat("fail check to ", RenderTasks.getDisplayedLocationDouble(testPos));
        return 0;
    }

    public static final CollisionContext ENGIN = new CollisionContext() {};
    public static final CollisionContext ENGIN_LOADED = new CollisionContext() {
        @Override
        public boolean checkEnvironmentCollision(Entity entity, Vec3 vec, boolean checkLiquid) {
            return MovTasks.checkEnvironmentCollision(entity, vec, checkLiquid, false);
        }
    };

    public static interface CollisionContext {
        default Vec3 simulateMovement(Entity entity, Vec3 currentPos, Vec3 currentTry) {
            return MovTasks.simulateMovement(entity, currentPos, currentTry, true);
        }

        default boolean checkEnvironmentCollision(Entity entity, Vec3 vec, boolean checkLiquid) {
            return MovTasks.checkEnvironmentCollision(entity, vec, checkLiquid, true);
        }

        default List<Vec3> generateTpSequence(
                Vec3 current, Vec3 target, boolean command, double farawayTp, boolean considerEnvironment) {
            return MovTasks.generateTpSequenceInternal(current, target, command, farawayTp, considerEnvironment);
        }
        // todo: add raycast methods
    }

    public static class CollisionCache implements CollisionContext {
        Entity entity;
        Vec3 startPos;
        Vec3 endPos;
        List<AABB> intoAABBs;
        List<VoxelShape> intoVoxels;
        List<AABB> allBoxes;
        boolean ignoreChunkBorder;

        public CollisionCache(Entity entity, Vec3 startPos, Vec3 endPos, boolean ignoreChunkBorder) {
            this.entity = entity;
            this.startPos = startPos;
            this.endPos = endPos;
            this.ignoreChunkBorder = ignoreChunkBorder;
            intoAABBs = new ArrayList<>();
            intoVoxels = new ArrayList<>();
            collectBoxInvolvingInMovements(
                    entity, startPos, endPos.subtract(startPos), this.intoAABBs, this.intoVoxels, ignoreChunkBorder);
            // makeCollectorBoxInvolvingCollision(entity.dimensions.getBoxAt(startPos), endPos.subtract(startPos))
            // collected all aabbs
            allBoxes = new ArrayList<>();
            allBoxes.addAll(intoAABBs);
            for (var voxel : intoVoxels) {
                allBoxes.addAll(voxel.toAabbs());
            }
        }

        public Vec3 simulateMovement(Entity entity, Vec3 currentPos, Vec3 currentTry) {
            Entity rootEntity = entity.getRootVehicle();
            //  double y = entity.getY() - rootEntity.getY();
            //            Vec3d originRoot = rootEntity.getPos();
            //            rootEntity.setPosition(currentPos);
            RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = true;
            Vec3 simu = collideWithTrustedList(
                    rootEntity.dimensions.makeBoundingBox(currentPos),
                    currentTry,
                    this.intoVoxels,
                    this.intoAABBs,
                    rootEntity.maxUpStep(),
                    rootEntity.onGround());
            RenderTasks.DEBUG_RENDER_COLLISION_RENDERING = false;
            //            rootEntity.setPosition(originRoot);
            return simu;
        }

        public boolean checkEnvironmentCollision(Entity entity, Vec3 vec, boolean checkLiquid) {
            return MovTasks.checkEnvironmentCollision(entity, vec, checkLiquid, this.ignoreChunkBorder);
        }

        @Override
        public List<Vec3> generateTpSequence(
                Vec3 current, Vec3 target, boolean command, double farawayTp, boolean considerEnvironment) {
            return CollisionContext.super.generateTpSequence(current, target, command, farawayTp, considerEnvironment);
        }
    }

    public static boolean validMoveTo(CollisionContext engin, Vec3 currentPos, Vec3 currentTry) {
        // fixme: currentPos may not be a suitable place for player to stay
        if (engin.checkEnvironmentCollision(mc.player, currentPos, false)) {
            return false;
        }
        Vec3 testMov = engin.simulateMovement(mc.player, currentPos, currentTry);

        if (validMovementAsServer(currentTry, testMov)) {
            Vec3 currentForward = currentPos.add(currentTry);
            // check collision for safety
            if (!engin.checkEnvironmentCollision(mc.player, currentForward, false)) {
                return true;
            }
        }
        return false;
    }

    public static boolean validMoveToAndBack(CollisionContext engin, Vec3 currentPos, Vec3 currentTry) {
        // fixme: currentPos may not be a suitable place for player to stay
        if (engin.checkEnvironmentCollision(mc.player, currentPos, false)) {
            return false;
        }
        Vec3 testMov = engin.simulateMovement(mc.player, currentPos, currentTry);

        if (validMovementAsServer(currentTry, testMov)) {
            // use expected position as server success position
            Vec3 currentForward = currentPos.add(currentTry);
            // check collision for safety
            if (!engin.checkEnvironmentCollision(mc.player, currentForward, false)) {
                Vec3 backMov = Vec3.ZERO.subtract(currentTry);
                Vec3 testBackMov = engin.simulateMovement(mc.player, currentForward, backMov);
                if (validMovementAsServer(backMov, testBackMov)) {
                    return true;
                }
            }
        }
        return false;
    }

    // copied from wurst
    // seems not work
    // shit
    public void onSpeedUp(LocalPlayer player) {
        // return if sneaking or not walking
        if (player.isShiftKeyDown() || player.zza == 0 && player.xxa == 0) return;

        // activate sprint if walking forward
        if (player.zza > 0 && !player.horizontalCollision) player.setSprinting(true);

        // activate mini jump if on ground
        if (!player.onGround()) return;

        Vec3 v = player.getDeltaMovement();
        player.setDeltaMovement(v.x * 1.8, v.y + 0.1, v.z * 1.8);

        v = player.getDeltaMovement();
        double currentSpeed = Math.sqrt(Math.pow(v.x, 2) + Math.pow(v.z, 2));

        // limit speed to highest value that works on NoCheat+ version
        // 3.13.0-BETA-sMD5NET-b878
        // UPDATE: Patched in NoCheat+ version 3.13.2-SNAPSHOT-sMD5NET-b888
        double maxSpeed = 0.66F;

        if (currentSpeed > maxSpeed)
            player.setDeltaMovement(v.x / currentSpeed * maxSpeed, v.y, v.z / currentSpeed * maxSpeed);
    }

    private static boolean noBlocksAround(Entity entity) {
        // Paper start - stop using streams, this is already a known fixed problem in Entity#move
        AABB box = entity.getBoundingBox().inflate(0.0625D).expandTowards(0.0D, -0.55D, 0.0D);
        int minX = Mth.floor(box.minX);
        int minY = Mth.floor(box.minY);
        int minZ = Mth.floor(box.minZ);
        int maxX = Mth.floor(box.maxX);
        int maxY = Mth.floor(box.maxY);
        int maxZ = Mth.floor(box.maxZ);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int y = minY; y <= maxY; ++y) {
            for (int z = minZ; z <= maxZ; ++z) {
                for (int x = minX; x <= maxX; ++x) {
                    pos.set(x, y, z);
                    BlockState type = mc.level.getBlockState(pos);

                    if (type != null && !type.isAir()) {

                        return false;
                    }
                }
            }
        }

        return true;
        // Paper end - stop using streams, this is already a known fixed problem in Entity#move
    }

    public static boolean seenAsFloating(boolean fakeGilding) {
        // add serverPacket result, if toggle flight at server, stop seen as floating, no need to antiKick
        return !flight.serverSideCanFly
                && mc.player.getDeltaMovement().y >= -0.03125D
                && mc.gameMode.getPlayerMode() != GameType.SPECTATOR
                && !mc.player.hasEffect(MobEffects.LEVITATION)
                && (fakeGilding || !mc.player.isFallFlying())
                && !mc.player.isAutoSpinAttack()
                && !mc.player.isSleeping()
                && !mc.player.isHandsBusy()
                && !mc.player.isDeadOrDying()
                && noBlocksAround(mc.player);
    }

    public static void setupAutoResync(Vec3 pos) {
        getAutoResync().setAutoResyncSchedule(Optional.of(pos));
    }

    public static void setupAutoResync() {
        getAutoResync().setAutoResyncSchedule(Optional.empty());
    }

    @Getter
    public static final ModuleGroup moduleManager = new ModuleGroup("Move");

    @Getter
    private static MovExtra movExtra;

    @Getter
    private static PlayerStateManager playerStateManager;

    @Getter
    private static RotationManager rotationManager;

    @Getter
    private static PlayerInputManager playerInputManager;

    @Getter
    private static LegacySnapRotManager legacySnapRotManager;

    @Getter
    private static ForwardTp forwardTp;

    @Getter
    private static NoSlowDown noSlowDown;

    @Getter
    private static NoFall noFall;

    @Getter
    private static NoGround noGround;

    @Getter
    private static SetBackLog setBackLog;

    @Getter
    private static AutoResync autoResync;

    @Getter
    private static AntiChunkLag antiChunkLag;

    @Getter
    private static Flight flight;

    @Getter
    private static Sprint sprint;

    @Getter
    private static SwimControl swimControl;

    @Getter
    private static BoatFly boatFly;

    @Getter
    private static MoveTimer moveTimer;

    @Getter
    private static StepHeight stepHeight;

    @Getter
    private static ElytraExtra elytraExtra;

    @Getter
    private static FireworkExtra fireworkExtra;

    @Getter
    private static ElytraFlight elytraFlight;

    //    @Getter
    //    private static ElytraFlightLegit elytraFlightLegit;

    @Getter
    private static ElytraGrimAccelerate elytraGrimAccelerate;

    @Getter
    private static ElytraJump elytraJump;

    @Getter
    private static AntiLiquid antiLiquid;

    @Getter
    private static Velocity velocity;

    @Getter
    private static FloatingUtils floatingUtils;

    @Getter
    private static TpaCommand tpaCommand;

    @Getter
    private static TargetCommand targetCommand;

    @Getter
    private static TravelManager travelManager;

    @Getter
    private static TravellingControl travellingControl;

    private static void initModules(ModuleManager m) {
        // move
        movExtra = new MovExtra().register(m);
        playerStateManager = new PlayerStateManager().register(m);
        rotationManager = new RotationManager().register(m);
        playerInputManager = new PlayerInputManager().register(m);
        // fallDistanceManager = new FallDistanceManager().register(m);
        legacySnapRotManager = new LegacySnapRotManager().register(m);
        forwardTp = new ForwardTp().register(m);
        noSlowDown = new NoSlowDown().register(m);
        noFall = new NoFall().register(m);
        noGround = new NoGround().register(m);
        setBackLog = new SetBackLog().register(m);
        autoResync = new AutoResync().register(m);
        antiChunkLag = new AntiChunkLag().register(m);
        flight = new Flight().register(m);
        sprint = new Sprint().register(m);
        swimControl = new SwimControl().register(m);
        boatFly = new BoatFly().register(m);
        moveTimer = new MoveTimer().register(m);
        stepHeight = new StepHeight().register(m);
        elytraExtra = new ElytraExtra().register(m);
        fireworkExtra = new FireworkExtra().register(m);
        elytraFlight = new ElytraFlight().register(m);
        elytraGrimAccelerate = new ElytraGrimAccelerate().register(m);
        elytraJump = new ElytraJump().register(m);
        antiLiquid = new AntiLiquid().register(m);
        // elytraFlightLegit = new ElytraFlightLegit().register(m);
        velocity = new Velocity().register(m);
        floatingUtils = new FloatingUtils().register(m);
        tpaCommand = new TpaCommand().register(m);
        targetCommand = new TargetCommand().register(m);
        travelManager = new TravelManager().register(m);
        travellingControl = new TravellingControl().register(m);
    }

    static {
        Listener.getPlayerInitConfiguration().registerHandler(MovTasks::configureTpMaskPlayer);

        //        //creative fly bad packets
        //        Listener.registerSinglePacketListener(UpdatePlayerAbilitiesC2SPacket.class, MovTasks::onPacketFly);
        //        //block server ability resync about flying
        //        Listener.registerSinglePacketListener(PlayerAbilitiesS2CPacket.class, MovTasks::onPacketFlyToggle);
        // force set ability flight
        //        PLAYER_PIPELINE_0.addMovementModifierFactory(MovTasks::configureCreativeFlyAbility);
        // PLAYER_PIPELINE_0.addMovementModifierFactory(MovTasks::configureFakeSprint);

        // watch setback packets
        //  Listener.registerSinglePacketListener(TeleportConfirmC2SPacket.class, MovTasks::listenAntiCheatSetBack);

        // teleport management

        // nofall
        // Listener.getTeleportationConfirm().registerHandler(MovTasks::onSetBackResponseAction);
        // PLAYER_PIPELINE_POS.addMovementModifierFactory(MovTasks::configureNoFall);
        // sprint
        // PLAYER_PIPELINE_ROT.addMovementModifierFactory(MovTasks::configureLegalDirectionalSprint);
        // stepheight
        // PLAYER_PIPELINE_POS.addMovementModifierFactory(MovTasks::configureEnhancedStepheight);
        //        Listener.getPlayerNotFlyJumpPoint().registerHandler(MovTasks::listenJump);
        // setback function
        //
        // Listener.getTeleportConfirmVelocityUpdatePoint().registerHandler(MovTasks::configurateTeleportBackVelocityUpdate);

        //        Listener.registerSinglePacketListener(PlayerPositionLookS2CPacket.class,
        // MovTasks::listenPositionResync);
        Listener.getPacketPoint()
                .getChannel(ServerboundMovePlayerPacket.class)
                .registerHandler(MovTasks::doIntercepteMovingPacketsWhileTp);
        //#if MC >= 260300
        //$$ Listener.getPacketPoint()
        //$$         .getChannel(ServerboundMovePlayerPacket.class)
        //$$         .registerHandler(MovTasks::ensureSinglePositionPerTickEnd, Integer.MAX_VALUE);
        //$$ Listener.getPacketPoint()
        //$$         .getChannel(ServerboundClientTickEndPacket.class)
        //$$         .registerHandler(MovTasks::onClientTickEndPacket, Integer.MAX_VALUE);
        //$$ Listener.getPlayerRespawnPoint().registerHandler(MovTasks::resetPositionPacketTracking);
        //#endif
        Listener.getClientPlayerSendMovementPoint().registerHandler(MovTasks::doStopPlayerSendMovementPackets);

        moduleManager.registerFactories(MovTasks::initModules);
        HackModules.registerModuleGroup(moduleManager);
    }

    public static Optional<Vec3> getTpaCommandResult(
            CommandExecution p, List<InputArgument<?>> args, ArgumentReader reader, Consumer<Component> errMsg) {
        TpaCommandEvent event = new TpaPositionResolver(reader, p, args, errMsg);
        EventContainer<TpaCommandEvent> container = new EventContainer<>(TpaCommandEvent.class, event);
        Listener.getCustomListener().broadcast(container);
        return container.getValue() instanceof TpaPositionResolver resolver && resolver.hasResolved()
                ? resolver.resolve
                : null;
    }

    public static List<String> getTpaCommandTabResult(CommandExecution p, List<InputArgument<?>> args) {
        TpaCommandEvent event = new TpaTabCompletor(p, args);
        EventContainer<TpaCommandEvent> container = new EventContainer<>(TpaCommandEvent.class, event);
        Listener.getCustomListener().broadcast(container);
        return container.getValue() instanceof TpaTabCompletor tabCompletor ? tabCompletor.tab : List.of();
    }

    @AllArgsConstructor
    public static class TpaCommandEvent {
        public EventMode mode;
        public CommandExecution player;
        public List<InputArgument<?>> inputs;

        public static enum EventMode {
            RESOLVE(TpaPositionResolver.class),
            TAB(TpaTabCompletor.class);
            public final Class<? extends TpaCommandEvent> clazz;

            EventMode(Class<? extends TpaCommandEvent> clazz) {
                this.clazz = clazz;
            }
        }
    }

    public static class TpaPositionResolver extends TpaCommandEvent {
        public Optional<Vec3> resolve = null;

        public boolean hasResolved() {
            return resolve != null;
        }

        public final Consumer<Component> errMsg;
        public ArgumentReader arguments;

        public TpaPositionResolver(
                ArgumentReader arguments,
                CommandExecution player,
                List<InputArgument<?>> inputs,
                Consumer<Component> errMsg) {
            super(EventMode.RESOLVE, player, inputs);
            this.arguments = arguments;
            this.errMsg = errMsg;
        }
    }

    public static class TpaTabCompletor extends TpaCommandEvent {
        public List<String> tab = new ArrayList<>();

        public TpaTabCompletor(CommandExecution player, List<InputArgument<?>> arguments) {
            super(EventMode.TAB, player, arguments);
        }
    }

    public static final TabResult specialTypeTabResult =
            TabResult.ofStreamSupplier(MovTasks::commandSpecialPositionType);

    public static final ArgumentType<String> specialTypeArgumentType = SimpleCommandArgs.argumentBuilder()
            .name("special_type")
            .tabCompletor(specialTypeTabResult)
            .build();

    public static void resolveSpecialType(Event<EventContainer<TpaCommandEvent>> tpaRequest) {
        TpaCommandEvent event = tpaRequest.context.getValue();
        switch (event.mode) {
            case TAB -> {
                var tabResult = specialTypeArgumentType.getTab(event.player, event.inputs);
                if (tabResult != null) {
                    tabResult.forEach(((TpaTabCompletor) event).tab::add);
                }
            }
            case RESOLVE -> {
                TpaPositionResolver eventResolver = (TpaPositionResolver) event;
                if (eventResolver.hasResolved()) return;
                ArgumentReader reader = eventResolver.arguments;
                if (reader.hasNext()) {
                    String type = reader.peek();
                    if (type.startsWith("#")) {
                        reader.step();
                        String val = type.substring(1);
                        if (specialPositionRegistry.containsKey(val)) {
                            SpecialPositionResolver resolver = specialPositionRegistry.get(val);
                            eventResolver.resolve = Optional.ofNullable(
                                    resolver.resolvePosition(reader, event.player.getExecutor(), eventResolver.errMsg));
                        } else {
                            eventResolver.errMsg.accept(
                                    Component.translatable("message.command.tpa.special-position.not-found", type)
                                            .withStyle(ChatFormatting.RED));
                            eventResolver.resolve = Optional.empty();
                        }
                    }
                }
            }
        }
    }

    public static final TabResult playerName = TabResult.ofStreamSupplier(
            () -> mc.level != null ? EntityUtils.getWorldPlayerNames(false).map(name -> "@" + name) : Stream.empty());

    public static final TabResult crossHairTarget = TabResult.ofStreamSupplier(() -> (mc.hitResult != null
                    && mc.hitResult.getType() == HitResult.Type.ENTITY)
            ? Stream.of("@" + ((EntityHitResult) (mc.hitResult)).getEntity().getStringUUID())
            : Stream.empty());

    public static final ArgumentType<?> entityAtArgumentType = SimpleCommandArgs.argumentBuilder(
                    me.matl114.utils.commands.params.impl.EntityArgumentType::new)
            .name("target")
            .tabCompletor(playerName)
            .tabCompletor(crossHairTarget)
            .build();

    public static void resolveEntityTarget(Event<EventContainer<TpaCommandEvent>> tpaRequest) {
        TpaCommandEvent event = tpaRequest.context.getValue();
        switch (event.mode) {
            case TAB -> {
                var result = entityAtArgumentType.getTab(event.player, event.inputs);
                if (result != null) {
                    result.forEach(((TpaTabCompletor) event).tab::add);
                }
            }
            case RESOLVE -> {
                TpaPositionResolver resolver = (TpaPositionResolver) event;
                if (resolver.hasResolved()) return;
                ArgumentReader reader = resolver.arguments;
                if (reader.hasNext()) {
                    String raw = reader.peek();
                    if (!raw.startsWith("@")) {
                        Player player = mc.level == null ? null : EntityUtils.getPlayerByName(raw);
                        if (player == null) {
                            return;
                        }
                        reader.step();
                        resolver.resolve = Optional.of(player.position());
                        return;
                    }
                    int startIndex = reader.cursor();
                    var parsed = entityAtArgumentType.consume(event.player, event.inputs, reader);
                    if (parsed == null || !parsed.isParseSuccess() || parsed.result() == null) {
                        reader.setCursor(startIndex);
                        return;
                    }
                    resolver.resolve = Optional.ofNullable(
                            ((me.matl114.utils.commands.params.types.EntitySelector) parsed.result())
                                    .pos(event.player));
                }
            }
        }
    }

    public static interface SpecialPositionResolver {
        public Vec3 resolvePosition(ArgumentReader re, Player var1, Consumer<Component> errMsg);
    }

    public static Map<String, SpecialPositionResolver> specialPositionRegistry = new LinkedHashMap<>();
    public static Vec3 MARK = null;

    static {
        specialPositionRegistry.put("this", (re, var1, errMsg) -> var1.position());
        specialPositionRegistry.put("near", (re, var1, errMsg) -> {
            var player = mc.level.players().stream()
                    .filter(m -> m != var1)
                    .sorted(Comparator.comparingDouble(m -> m.position().distanceToSqr(var1.position())))
                    .findFirst()
                    .orElse(null);
            if (player == null) {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.no-nearby-player")
                        .withStyle(ChatFormatting.RED));
                return null;
            } else {
                errMsg.accept(
                        Component.translatable("message.command.tpa.special-position.nearby-player-found", player.getName())
                                .withStyle(ChatFormatting.GREEN));
            }
            return player.position();
        });
        specialPositionRegistry.put("mark", (re, var1, errMsg) -> {
            if (MovTasks.MARK != null) {
                Vec3 pos = Vec3.ZERO.add(MovTasks.MARK);
                errMsg.accept(Component.translatable("message.command.tpa.special-position.using-mark")
                        .append(ChatUtils.getDisplayedLocationDouble(pos)));
                return pos;
            } else {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.mark-not-set"));
                return null;
            }
        });
        specialPositionRegistry.put("back", (re, var1, errMsg) -> {
            if (MovTasks.LAST_TP_FROM != null) {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.using-previous-position")
                        .append(ChatUtils.getDisplayedLocationDouble(MovTasks.LAST_TP_FROM)));
                return MovTasks.LAST_TP_FROM;
            }
            errMsg.accept(Component.translatable("message.command.tpa.special-position.previous-position-not-found"));
            return null;
        });
        specialPositionRegistry.put("desync", (re, var1, errMsg) -> {
            if (MovTasks.setBackLog.lastDesyncPos != null) {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.using-desynced-position")
                        .append(ChatUtils.getDisplayedLocationDouble(MovTasks.setBackLog.lastDesyncPos)));
                return MovTasks.setBackLog.lastDesyncPos;
            }
            errMsg.accept(Component.translatable("message.command.tpa.special-position.desynced-position-not-found"));
            return null;
        });
        specialPositionRegistry.put("lasttp", (re, var1, errMsg) -> {
            if (MovTasks.LAST_TP_REQUEST != null) {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.using-previous-tp-request")
                        .append(ChatUtils.getDisplayedLocationDouble(MovTasks.LAST_TP_REQUEST)));
                return MovTasks.LAST_TP_REQUEST;
            }
            errMsg.accept(Component.translatable("message.command.tpa.special-position.previous-tp-request-not-found"));
            return null;
        });
        specialPositionRegistry.put("death", (re, var1, errMsg) -> {
            var b0 = var1.getLastDeathLocation();
            if (b0.isPresent()) {
                if (Objects.equals(b0.get().dimension(), mc.level.dimension())) {
                    return Vec3.atBottomCenterOf(b0.get().pos());
                } else {
                    errMsg.accept(
                            Component.translatable("message.command.tpa.special-position.death-position-in-other-world"));
                }
            } else {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.no-death-history"));
            }
            return null;
        });
        specialPositionRegistry.put("camera", (re, var1, errMsg) -> {
            return RenderUtils.getCameraEntityPos();
        });
    }

    public static Vec3 resolveCommandSpecialPositions(
            String type, ArgumentReader reader, Player var1, Consumer<Component> errMsg) {
        if (type.startsWith("#")) {
            String val = type.substring(1);
            if (specialPositionRegistry.containsKey(val)) {
                SpecialPositionResolver resolver = specialPositionRegistry.get(val);
                return resolver.resolvePosition(reader, var1, errMsg);
            } else {
                errMsg.accept(Component.translatable("message.command.tpa.special-position.not-found", type)
                        .withStyle(ChatFormatting.RED));
            }
        }
        return null;
    }

    public static Stream<String> commandSpecialPositionType() {
        return specialPositionRegistry.keySet().stream().map(s -> "#" + s);
        // return List.of("#mark", "#near", "#this", "#back", "#death", "#desync", "#lasttp", "#warp");
    }

    static {
        Listener.getCustomListener()
                .<EventContainer<TpaCommandEvent>>getChannel(TpaCommandEvent.class)
                .registerHandler(MovTasks::resolveSpecialType, 0);
        // lastly resolve entity
        Listener.getCustomListener()
                .<EventContainer<TpaCommandEvent>>getChannel(TpaCommandEvent.class)
                .registerHandler(MovTasks::resolveEntityTarget, 2147483646);
    }

    //    public static final TabResult XResult = TabResult.ofStreamFunction(
    //        p -> Stream.of("%.2f %.2f %.2f".formatted(p.getExecutePos().x, p.getExecutePos().y, p.getExecutePos().z),
    // "~ ~ ~", "^ ^ ^"));
    //
    //    public static List<TabResult> xResultList = new ArrayList<>();
    //    static{
    //        xResultList.add(XResult);
    //    }
    //    public static TabResult createXResult() {
    //        return TabResult.ofAll(xResultList);
    //    }
    //
    //
    //    public static TabResult YResult = TabResult.ofStreamFunction(
    //            p -> Stream.of("%.2f".formatted(p.getExecutePos().y), "~"))
    //        .orElse(
    //            s -> {
    //                return !s.isEmpty()
    //                    && !s.get(s.size() - 1).nonnullResult().startsWith("^");
    //            },
    //            TabResult.ofStreamSupplier(() -> Stream.of("^")));
    //    public static List<TabResult> yResultList = new ArrayList<>();
    //    static{
    //        yResultList.add(YResult);
    //    }
    //    public static TabResult createYResult() {
    //        return TabResult.ofAll(yResultList);
    //    }
    //    public static TabResult ZResult = TabResult.ofStreamFunction(
    //            p -> Stream.of("%.2f".formatted(p.getExecutePos().z), "~"))
    //        .orElse(
    //            s -> {
    //                return !s.isEmpty()
    //                    && !s.get(s.size() - 1).nonnullResult().startsWith("^");
    //            },
    //            TabResult.ofStreamSupplier(() -> Stream.of("^")));
    //    public static List<TabResult> zResultList = new ArrayList<>();
    //    static{
    //        zResultList.add(ZResult);
    //    }
    //
    //    public static TabResult createZResult() {
    //        return TabResult.ofAll(zResultList);
    //    }

    //    public static SimpleCommandArgs coordinateArguments = new SimpleCommandArgs(
    //        SimpleCommandArgs.argumentBuilder()
    //            .name("x")
    //            .tabCompletor(createXResult())
    //            .defaultValue("~")
    //            .build(),
    //        SimpleCommandArgs.argumentBuilder()
    //            .name("y")
    //            .tabCompletor(createYResult())
    //            .defaultValue("~")
    //            .build(),
    //        SimpleCommandArgs.argumentBuilder()
    //            .name("z")
    //            .tabCompletor(createZResult())
    //            .defaultValue("~")
    //            .build()
    //    );

    private static Vec3 resolveCoord(Entity entity, InputArgument argx, InputArgument argy, InputArgument argz) {
        Vec3 parsedCoord;
        if (argx.nonnullResultAsString().startsWith("^")) {
            // use polar coord
            if (!(argy.nonnullResultAsString().startsWith("^")
                    && argz.nonnullResultAsString().startsWith("^"))) {
                throw new LogicalError("Illegal format of look coordinate");
            }
            String xcoord = argx.nonnullResultAsString();
            String ycoord = argy.nonnullResultAsString();
            String zcoord = argz.nonnullResultAsString();
            double x = xcoord.length() == 1 ? 0 : CommandUtils.gdouble(xcoord.substring(1), argx.getType());
            double y = ycoord.length() == 1 ? 0 : CommandUtils.gdouble(ycoord.substring(1), argy.getType());
            double z = zcoord.length() == 1 ? 0 : CommandUtils.gdouble(zcoord.substring(1), argz.getType());
            parsedCoord = EntityUtils.lookCoordToAbsolutePos(entity, x, y, z);
        } else {
            // use simple coord
            Vec3 pos = entity.position();
            double x = 0;
            double y = 0;
            double z = 0;
            String xcoord = argx.nonnullResultAsString();
            String ycoord = argy.nonnullResultAsString();
            String zcoord = argz.nonnullResultAsString();
            if (xcoord.startsWith("~")) {
                x = pos.x;
                xcoord = xcoord.substring(1);
            }
            if (!xcoord.isEmpty()) {
                x += CommandUtils.gdouble(xcoord, argx.getType());
            }
            if (ycoord.startsWith("~")) {
                y = pos.y;
                ycoord = ycoord.substring(1);
            }
            if (!ycoord.isEmpty()) {
                y += CommandUtils.gdouble(ycoord, argy.getType());
            }
            if (zcoord.startsWith("~")) {
                z = pos.z;
                zcoord = zcoord.substring(1);
            }
            if (!zcoord.isEmpty()) {
                z += CommandUtils.gdouble(zcoord, argz.getType());
            }

            parsedCoord = new Vec3(x, y, z);
        }
        return parsedCoord;
    }

    public static class TpaArgumentType extends AbstractArgumentType<ExecutePos> {

        public TpaArgumentType(String argsName) {
            super(argsName);
        }

        public Stream<String> getTab(CommandExecution sender, List<InputArgument<?>> args) {
            return Stream.concat(super.getTab(sender, args), tabCompleteTpaResult(sender, args));
        }

        @Nullable
        @Override
        public InputArgument<ExecutePos> consume(
                CommandExecution execution, List<InputArgument<?>> args, ArgumentReader reader) {
            if (reader.hasNext()) {
                int startIndex = reader.cursor();
                Optional<Vec3> parsePos = getTpaCommandResult(execution, args, reader, Consumers.nop());
                if (parsePos != null) {
                    // parsed success, maybe null
                    // output.forEach(execution::sendMessage);
                    return new PosArgumentResult(parsePos.map(ExecutePos::of), this, reader, startIndex);
                } else {
                    // parsed failure
                    return new PosArgumentResult(null, this, reader, startIndex);
                }
            } else {
                return new PosArgumentResult(null, this, reader, reader.cursor());
            }
        }

        public Stream<String> tabCompleteTpaResult(CommandExecution sender, List<InputArgument<?>> args) {
            if (args.isEmpty()) return Stream.empty();
            return filterTab(getTpaCommandTabResult(sender, args).stream(), args);
        }
    }

    public static class TpaAndPosArgumentType extends PosArgumentType {

        public TpaAndPosArgumentType(String argsName) {
            super(argsName);
        }

        @Override
        public Stream<String> getTab(CommandExecution sender, List<InputArgument<?>> args) {
            // first coord, then tpa result
            return Stream.concat(super.getTab(sender, args), tabCompleteTpaResult(sender, args));
        }

        public Stream<String> tabCompleteTpaResult(CommandExecution sender, List<InputArgument<?>> args) {
            if (args.isEmpty()) return Stream.empty();
            return filterTab(getTpaCommandTabResult(sender, args).stream(), args);
        }

        @Override
        public @Nullable InputArgument<ExecutePos> consume(
                CommandExecution execution, List<InputArgument<?>> args, ArgumentReader reader) {
            if (reader.hasNext()) {
                int startIndex = reader.cursor();
                Optional<Vec3> parsePos = getTpaCommandResult(execution, args, reader, Consumers.nop());
                if (parsePos != null) {
                    // parsed success, maybe null
                    //  output.forEach(execution::sendMessage);
                    return new PosArgumentResult(parsePos.map(ExecutePos::of), this, reader, startIndex);
                } else {
                    // parsed failure
                    // reset cursor
                    reader.setCursor(startIndex);
                    return super.consume(execution, args, reader);
                }
            } else {
                return new PosArgumentResult(null, this, reader, reader.cursor());
            }
        }
    }
}
