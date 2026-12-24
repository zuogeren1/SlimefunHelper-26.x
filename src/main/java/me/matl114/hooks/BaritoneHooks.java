package me.matl114.hooks;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.event.events.ChatEvent;
import baritone.api.event.events.RotationMoveEvent;
import baritone.api.event.listener.AbstractGameEventListener;
import baritone.api.pathing.goals.*;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.BetterBlockPos;
import baritone.process.ElytraProcess;
import baritone.process.elytra.ElytraBehavior;
import java.awt.*;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.annotations.Cancelable;
import me.matl114.events.annotations.ExtraArgs;
import me.matl114.events.annotations.Modifiable;
import me.matl114.events.channels.EventChannel;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.move.goal.*;
import me.matl114.hooks.impl.baritone.*;
import me.matl114.hooks.interfaces.baritone.BaritoneFuture;
import me.matl114.hooks.interfaces.baritone.BaritoneLanding;
import me.matl114.managers.Tasks;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec2;

public abstract class BaritoneHooks implements IHooks {

    private static BaritoneHooks instance;

    public static BaritoneHooks getInstance() {
        if (instance == null) {
            try {
                try {
                    instance = new MeteorBaritoneImpl();
                } catch (Throwable e) {
                    instance = new UnknownBaritoneImpl();
                }
            } catch (Throwable e) {
                instance = new Default();
            }
        }
        return instance;
    }

    public static List<BlockPos> currentNetherElytraPath = List.of();

    private static final Minecraft mc = Minecraft.getInstance();

    public abstract boolean handleCommand(String command);

    public abstract Map<String, ValueAccessor<?>> getAllSettings();

    public abstract <T> ValueAccessor<T> getSetting(String name);

    /**
     * 这一项的出厂值：Baritone 的 {@code Setting} 自带 {@code defaultValue}。
     *
     * <p>拿不到（没有 Baritone、名字不在表里或版本不认识）返回 {@code null}，
     * 调用方据此决定要不要给出"恢复默认"的入口，不靠猜。
     */
    public Object getDefaultValue(String name) {
        return null;
    }

    public abstract boolean isBaritoneElytraProcessing();

    public abstract boolean isBaritonePathing();

    public abstract void setBaritoneNetherPathSupplier(Supplier<List<BlockPos>> blockPos);

    public abstract void updateBaritoneNetherPath();

    public final List<BlockPos> getCurrentNetherPath() {
        return currentNetherElytraPath;
    }

    public abstract void setBaritoneCurrentElytraDestination(@Nullable BlockPos pos);

    public abstract BlockPos getBaritoneCurrentElytraDestination();

    public abstract void setBaritoneCurrentPathingDestination(@Nullable BlockPos pos);

    public abstract void updateBaritoneLookTarget(float pitch, float yaw);

    public abstract Rotation getBaritoneCurrentMoveRot(LocalPlayer player);

    public abstract void setBaritoneCurrentGoal(IPathGoal goal);

    public abstract boolean isBaritoneGoalPathingActive();

    /**
     * Whether Baritone drives the player's movement keys right now: while it walks a path its InputOverrideHandler
     * replaces player.input with baritone.utils.PlayerMovementInput, and puts the keyboard input back when it stops.
     */
    public abstract boolean isBaritoneControllingMovement();

    public abstract void cancelBaritone();

    public abstract String getCommandPrefix();

    public abstract boolean isBaritoneAPISupported();

    public abstract boolean isBaritoneVersionSupported();

    public abstract boolean startMine(Collection<Block> blocks);

    public abstract boolean isMineProcessActive();

    public abstract void stopMine();

    /**
     * Pauses Baritone (a temporary REQUEST_PAUSE process, like Baritone's own pause command) for at most
     * {@code ticks} client ticks; the pause ends by itself after that, so a caller that never resets cannot leave
     * Baritone paused. Active processes (mining, goals) keep their state and continue after the pause. A later call
     * replaces the end tick.
     */
    public abstract void setPausing(int ticks);

    /** Ends a pause started by {@link #setPausing(int)} at once. */
    public abstract void resetPausing();

    /** A pause set by {@link #setPausing(int)} is in effect. */
    public abstract boolean isPausing();

    @Getter
    @Cancelable
    @ExtraArgs({BaritoneLanding.class})
    public static final EventChannel<BaritoneFuture> landingEvent = new EventChannel<>();

    @Getter
    @Cancelable
    public static final EventChannel<BlockPos> elytraPrePathingEvent = new EventChannel<>();

    @Getter
    @Broadcast
    public static final EventChannel<BlockPos> elytraPathingEvent = new EventChannel<>();

    @Getter
    @Modifiable
    public static final EventChannel<Vec2> moveRotEvent = new EventChannel<>();

    public abstract static class AbstractBaritoneVersion extends BaritoneHooks {
        final Settings settings;
        final Map<String, ValueAccessor<?>> settingsMap = new LinkedHashMap<>();
        final ValueAccessor<String> prefix;

        public void onMoveRot(RotationMoveEvent event) {
            if (event.getType() == RotationMoveEvent.Type.MOTION_UPDATE && !moveRotEvent.isEmpty()) {
                Vec2 vec2f = new Vec2(event.getPitch(), event.getYaw());
                var eventMe = new Event<>(vec2f, false, true);
                moveRotEvent.handleValue(eventMe);
                if (vec2f != eventMe.context) {
                    event.setPitch(eventMe.context.x);
                    event.setYaw(eventMe.context.y);
                }
            }
        }

        public AbstractBaritoneVersion() {
            Class<?> checkClass = BaritoneAPI.class;
            settings = BaritoneAPI.getSettings();
            buildMap();
            prefix = getSetting("prefix");
            BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getGameEventHandler()
                    .registerEventListener(new AbstractGameEventListener() {
                        @Override
                        public void onPlayerRotationMove(RotationMoveEvent rotationMoveEvent) {
                            AbstractBaritoneVersion.this.onMoveRot(rotationMoveEvent);
                        }
                    });
        }

        private void buildMap() {
            for (Settings.Setting re : settings.allSettings) {
                String name = re.getName();
                ValueAccessor accessor = ValueAccessor.of(() -> re.value, (va) -> re.value = va);
                settingsMap.put(name, accessor);
            }
            for (var field : settings.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                String string = field.getName();
                try {
                    Object value = field.get(settings);
                    if (value instanceof Settings.Setting<?> setting) {
                        var re = setting.value;
                        if (re == null) {
                            settingsMap.remove(string);
                        } else if (re instanceof Boolean || re instanceof Number || re instanceof String) {
                            continue;
                        } else if (re instanceof Color) {
                            Settings.Setting<Color> colorValue = (Settings.Setting<Color>) setting;
                            ValueAccessor<?> accessor = ValueAccessor.of(
                                    () -> new WrapColor(colorValue.value),
                                    (v) -> colorValue.value = new Color(v.asRGB()));
                            settingsMap.put(string, accessor);
                        } else if (setting.value instanceof List) {
                            Type listType = ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
                            Type type = ((ParameterizedType) listType).getActualTypeArguments()[0];
                            if (type == Block.class) {
                                Settings.Setting<List<Block>> blockValue = (Settings.Setting<List<Block>>) setting;
                                ValueAccessor<EntrySet<Block>> accessor = ValueAccessor.of(
                                        () -> new EntrySet<>(BuiltInRegistries.BLOCK, blockValue.value),
                                        (lst) -> blockValue.value = lst.list());
                                settingsMap.put(string, accessor);
                            } else if (type == Item.class) {
                                Settings.Setting<List<Item>> blockValue = (Settings.Setting<List<Item>>) setting;
                                ValueAccessor<EntrySet<Item>> accessor = ValueAccessor.of(
                                        () -> new EntrySet<>(BuiltInRegistries.ITEM, blockValue.value),
                                        (lst) -> blockValue.value = lst.list());
                                settingsMap.put(string, accessor);
                            } else {
                                settingsMap.remove(string);
                            }
                        } else if (setting.value instanceof Map) {
                            // ...
                            if (setting == settings.buildValidSubstitutes || setting == settings.buildSubstitutes) {
                                Settings.Setting<Map<Block, List<Block>>> settingMapList =
                                        (Settings.Setting<Map<Block, List<Block>>>) setting;
                                ValueAccessor<PrimitiveMap<Holder<Block>, PrimitiveList<Holder<Block>>>> wtf =
                                        ValueAccessor.of(
                                                () -> {
                                                    Map<Block, List<Block>> map = settingMapList.value;
                                                    Map<Holder<Block>, PrimitiveList<Holder<Block>>> map2 =
                                                            map.entrySet().stream()
                                                                    .collect(Collectors.toMap(
                                                                            s -> Holder.of(
                                                                                    BuiltInRegistries.BLOCK,
                                                                                    s.getKey()),
                                                                            s -> new PrimitiveList<>(
                                                                                    NBTTypes.HOLDER_TYPE.cast(),
                                                                                    s.getValue().stream()
                                                                                            .map(sss -> Holder.of(
                                                                                                    BuiltInRegistries
                                                                                                            .BLOCK,
                                                                                                    sss))
                                                                                            .toList(),
                                                                                    Holder.of(
                                                                                            BuiltInRegistries.BLOCK,
                                                                                            null)),
                                                                            (k, v) -> v));
                                                    return new PrimitiveMap<>(
                                                            NBTTypes.HOLDER_TYPE.cast(),
                                                            NBTTypes.PRIMITIVE_LIST_TYPE.cast(),
                                                            map2,
                                                            Holder.of(BuiltInRegistries.BLOCK, null),
                                                            new PrimitiveList<>(
                                                                    NBTTypes.HOLDER_TYPE.cast(),
                                                                    List.of(),
                                                                    Holder.of(BuiltInRegistries.BLOCK, null)));
                                                },
                                                (v) -> {
                                                    Map<Holder<Block>, PrimitiveList<Holder<Block>>> map3 = v.map();
                                                    settingMapList.value = map3.entrySet().stream()
                                                            .filter(s ->
                                                                    s.getKey().entry() != null)
                                                            .collect(Collectors.toMap(
                                                                    s -> s.getKey()
                                                                            .entry(),
                                                                    s -> s.getValue().list().stream()
                                                                            .filter(ss -> ss.entry() != null)
                                                                            .map(Holder::entry)
                                                                            .toList(),
                                                                    (k, v2) -> v2));
                                                });
                                settingsMap.put(string, wtf);
                            } else {
                                settingsMap.remove(string);
                            }
                        } else {
                            settingsMap.remove(string);
                        }
                    }
                } catch (Throwable e) {
                    settingsMap.remove(string);
                }
            }
        }

        @Override
        public Map<String, ValueAccessor<?>> getAllSettings() {
            return Collections.unmodifiableMap(settingsMap);
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public boolean handleCommand(String command) {
            String pfx = BaritoneAPI.getSettings().prefix.value;
            command = command.startsWith(pfx) ? command : (pfx + command);
            ChatEvent var4 = new ChatEvent(command);
            IBaritone var3;
            if ((var3 = BaritoneAPI.getProvider().getBaritoneForPlayer(mc.player)) != null) {
                var3.getGameEventHandler().onSendChatMessage(var4);
                if (var4.isCancelled()) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public <T> ValueAccessor<T> getSetting(String name) {
            return (ValueAccessor<T>) settingsMap.get(name);
        }

        @Override
        public Object getDefaultValue(String name) {
            if (name == null) {
                return null;
            }
            // byLowerName 是 Baritone 自己维护的小写索引（它建表时用的就是无参 toLowerCase），
            // 这里跟着用同一套转换，换到别的默认语言环境也不会对不上
            Settings.Setting<?> setting = settings.byLowerName.get(name.toLowerCase());
            return setting == null ? null : setting.defaultValue;
        }

        public String getCommandPrefix() {
            return prefix == null ? "#" : prefix.getValue();
        }

        public boolean isBaritoneAPISupported() {
            return true;
        }

        @Override
        public boolean startMine(Collection<Block> blocks) {
            if (blocks.isEmpty()) {
                return false;
            }
            BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess().mine(0, blocks.toArray(Block[]::new));
            return true;
        }

        @Override
        public boolean isMineProcessActive() {
            return BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getMineProcess()
                    .isActive();
        }

        @Override
        public void stopMine() {
            BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess().cancel();
        }

        private int pauseUntilTick = Integer.MIN_VALUE;
        private boolean pauseProcessRegistered;

        @Override
        public void setPausing(int ticks) {
            if (!pauseProcessRegistered) {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getPathingControlManager()
                        .registerProcess(new PauseProcess());
                pauseProcessRegistered = true;
            }
            pauseUntilTick = Tasks.getTick() + Math.max(0, ticks);
        }

        @Override
        public void resetPausing() {
            pauseUntilTick = Integer.MIN_VALUE;
        }

        @Override
        public boolean isPausing() {
            return Tasks.getTick() < pauseUntilTick;
        }

        /** Same as meteor-client's BaritonePathManager pause process; inactive once the pause tick has passed. */
        private final class PauseProcess implements IBaritoneProcess {
            @Override
            public boolean isActive() {
                return isPausing();
            }

            @Override
            public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getInputOverrideHandler()
                        .clearAllKeys();
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }

            @Override
            public boolean isTemporary() {
                return true;
            }

            @Override
            public void onLostControl() {}

            @Override
            public double priority() {
                return 0d;
            }

            @Override
            public String displayName0() {
                return "SlimefunHelper pause";
            }
        }

        @Override
        public boolean isBaritoneElytraProcessing() {
            return BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getElytraProcess()
                    .isActive();
        }

        public boolean isBaritonePathing() {
            return BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getPathingBehavior()
                    .isPathing();
        }

        @Override
        public Rotation getBaritoneCurrentMoveRot(LocalPlayer player) {
            float pitch = player.getXRot();
            float yaw = player.getYRot();
            RotationMoveEvent moveEvent = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE, yaw, pitch);
            BaritoneAPI.getProvider().getPrimaryBaritone().getGameEventHandler().onPlayerRotationMove(moveEvent);
            return new Rotation(
                    Float.compare(moveEvent.getPitch(), pitch) == 0 ? null : moveEvent.getPitch(),
                    Float.compare(moveEvent.getYaw(), yaw) == 0 ? null : moveEvent.getYaw());
        }

        @Override
        public void setBaritoneCurrentElytraDestination(BlockPos pos) {
            if (pos != null) {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getElytraProcess()
                        .pathTo(pos);
            } else {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getElytraProcess()
                        .onLostControl();
            }
        }

        public BlockPos getBaritoneCurrentElytraDestination() {
            return BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getElytraProcess()
                    .currentDestination();
        }

        @Override
        public void cancelBaritone() {
            BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().cancelEverything();
        }

        @Override
        public void updateBaritoneNetherPath() {
            BaritoneAPI.getProvider().getPrimaryBaritone().getElytraProcess().resetState();
        }

        @Override
        public void setBaritoneCurrentPathingDestination(BlockPos pos) {
            if (pos != null) {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getCustomGoalProcess()
                        .setGoalAndPath(new GoalBlock(pos));
            } else {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getCustomGoalProcess()
                        .onLostControl();
            }
        }

        @Override
        public void setBaritoneCurrentGoal(IPathGoal goal) {
            if (goal == null) {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getCustomGoalProcess()
                        .onLostControl();
            } else {
                BaritoneAPI.getProvider()
                        .getPrimaryBaritone()
                        .getCustomGoalProcess()
                        .setGoalAndPath(convertGoal(goal));
            }
        }

        public Goal convertGoal(IPathGoal goal) {
            return switch (goal) {
                case GoalBlockPos pos -> new GoalBlock(pos.pos());
                case me.matl114.hacks.utils.move.goal.GoalNear near ->
                    new GoalNearManhattan(near.center(), near.radius());
                case GoalNearBlockPos near -> new GoalGetToBlock(near.pos());
                case GoalList list ->
                    new GoalComposite(
                            list.goals().stream().map(this::convertGoal).toArray(Goal[]::new));
                case GoalFollow entity ->
                    new GoalDynamicGoal(
                            entity.entity()::position,
                            0.3
                                    + (entity.entity()
                                                    .getDimensions(
                                                            entity.entity().getPose())
                                                    .width()
                                            / 2));
                case GoalDynamic dynamic -> new GoalDynamicGoal(dynamic.supplier(), dynamic.radius());
                case GoalDirection direction -> new GoalYawDirection(mc.player.blockPosition(), direction.yaw());
                case me.matl114.hacks.utils.move.goal.GoalXZ xz -> new baritone.api.pathing.goals.GoalXZ(
                        xz.x(), xz.z());
            };
        }

        @Override
        public boolean isBaritoneControllingMovement() {
            // PlayerMovementInput.class not exposed to api
            return mc.player != null
                    && mc.player.input != null
                    && mc.player.input.getClass() != KeyboardInput.class
                    && mc.player.input.getClass().getName().startsWith("baritone");
        }

        @Override
        public boolean isBaritoneGoalPathingActive() {
            return BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getCustomGoalProcess()
                    .isActive();
        }

        @Override
        public void updateBaritoneLookTarget(float pitch, float yaw) {
            BaritoneAPI.getProvider()
                    .getPrimaryBaritone()
                    .getLookBehavior()
                    .updateTarget(new baritone.api.utils.Rotation(yaw, pitch), false);
        }
    }

    public static class MeteorBaritoneImpl extends AbstractBaritoneVersion {

        public static Supplier<List<BlockPos>> netherPathSupplier;

        public MeteorBaritoneImpl() {
            Class<?> clazz = ElytraProcess.class;
            clazz = ElytraBehavior.class;
            clazz = BetterBlockPos.class;
        }

        @Override
        public boolean isBaritoneVersionSupported() {
            return true;
        }

        @Override
        public void setBaritoneNetherPathSupplier(Supplier<List<BlockPos>> blockPos) {
            netherPathSupplier = blockPos;
        }
    }

    public static class UnknownBaritoneImpl extends AbstractBaritoneVersion {
        public UnknownBaritoneImpl() {}

        @Override
        public void setBaritoneNetherPathSupplier(Supplier<List<BlockPos>> blockPos) {}

        @Override
        public boolean isBaritoneVersionSupported() {
            return false;
        }
    }

    public static class Default extends BaritoneHooks {

        @Override
        public boolean isEnabled() {
            return false;
        }

        @Override
        public boolean handleCommand(String command) {
            return false;
        }

        @Override
        public Map<String, ValueAccessor<?>> getAllSettings() {
            return Map.of();
        }

        @Override
        public <T> ValueAccessor<T> getSetting(String name) {
            return null;
        }

        @Override
        public boolean isBaritoneElytraProcessing() {
            return false;
        }

        @Override
        public boolean isBaritonePathing() {
            return false;
        }

        @Override
        public void setBaritoneNetherPathSupplier(Supplier<List<BlockPos>> blockPos) {}

        @Override
        public void updateBaritoneNetherPath() {}

        @Override
        public void setBaritoneCurrentElytraDestination(BlockPos pos) {}

        @Override
        public BlockPos getBaritoneCurrentElytraDestination() {
            return null;
        }

        @Override
        public void setBaritoneCurrentPathingDestination(BlockPos pos) {}

        @Override
        public void updateBaritoneLookTarget(float pitch, float yaw) {}

        @Override
        public Rotation getBaritoneCurrentMoveRot(LocalPlayer player) {
            return Rotation.EMPTY;
        }

        @Override
        public void setBaritoneCurrentGoal(IPathGoal goal) {}

        @Override
        public boolean isBaritoneGoalPathingActive() {
            return false;
        }

        @Override
        public boolean isBaritoneControllingMovement() {
            return false;
        }

        @Override
        public void cancelBaritone() {}

        @Override
        public String getCommandPrefix() {
            return "#";
        }

        @Override
        public boolean isBaritoneAPISupported() {
            return false;
        }

        @Override
        public boolean isBaritoneVersionSupported() {
            return false;
        }

        @Override
        public boolean startMine(Collection<Block> blocks) {
            return false;
        }

        @Override
        public boolean isMineProcessActive() {
            return false;
        }

        @Override
        public void stopMine() {}

        @Override
        public void setPausing(int ticks) {}

        @Override
        public void resetPausing() {}

        @Override
        public boolean isPausing() {
            return false;
        }
    }
}
