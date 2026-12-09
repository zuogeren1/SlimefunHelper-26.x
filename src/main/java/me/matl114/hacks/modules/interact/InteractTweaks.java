package me.matl114.hacks.modules.interact;

import com.mojang.datafixers.util.Pair;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AllArgsConstructor;
import me.matl114.accessors.access.PlayerMoveC2SPacketAccess;
import me.matl114.accessors.access.KeyBindAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.impl.EventContainer;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.modules.combat.Attack;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.managers.command.MainCommand;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.utils.*;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.ArgumentType;
import me.matl114.utils.commands.params.api.CommandExecution;
import me.matl114.utils.commands.params.api.InputArgument;
import me.matl114.utils.commands.params.impl.*;
import me.matl114.utils.commands.params.types.EntitySelector;
import me.matl114.utils.commands.params.types.ExecutePos;
import me.matl114.utils.commands.params.types.ExecuteRotation;
import me.matl114.versioned.api.VItem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.stream.Streams;
import org.joml.Vector2f;
import org.joml.Vector3d;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.InteractUtils;

public class InteractTweaks extends BaseModule {
    public static InteractTweaks INSTANCE;

    private static final List<String> HAND_TABS = List.of("mainhand", "offhand");
    private static final List<String> SCHEDULE_TABS = List.of("once", "inf", "1", "4", "10", "20");
    private static final List<String> USE_TARGET_HEAD_TABS = List.of("look", "pos", "entity");
    private static final List<String> HELP_DISPATCH_TABS =
            List.of("useitem", "attack", "holduse", "interactentity", "useitemon");
    private static final String USEITEM_HELP =
            "[hand|item_id] [once|inf|interval] [delay] <look|pos|entity> [pitch yaw|pos参数|@entity] 提交使用物品请求";
    private static final String ATTACK_HELP = "entity|block 提交攻击请求";
    private static final String ATTACK_ENTITY_HELP = "[hand|item_id] [once|inf|interval] [delay] <@entity> 提交实体攻击请求";
    private static final String ATTACK_BLOCK_HELP = "[hand|item_id] [once|inf|interval] [delay] <pos参数> 提交挖掘请求";
    private static final String HOLD_USEITEM_HELP =
            "[hand|item_id] [once|inf|interval] [delay] [release_ticks] 提交持续使用物品请求";
    private static final String INTERACT_ENTITY_HELP = "[hand|item_id] [once|inf|interval] [delay] <@entity> 提交右键实体请求";
    private static final String USE_ITEM_ON_HELP = "[hand|item_id] [once|inf|interval] [delay] <pos参数> 提交右键方块请求";
    private static final String LIST_HELP = "显示当前循环交互请求";
    private static final String CANCEL_HELP = "<id|all> 取消指定或全部循环交互请求";
    private static final String CLEAR_HELP = "取消全部循环交互请求";
    private static final String HELP_HELP = "[useitem|attack|holduse|interactentity|useitemon] 显示交互指令帮助";

    private static final String AUTO_LEFT_CLICK_ID = "auto_leftclick";
    private static final String AUTO_LEFT_HOLD_ID = "auto_lefthold";
    private static final String AUTO_RIGHT_CLICK_ID = "auto_rightclick";
    private static final String AUTO_USE_ID = "auto_use";

    public final ModulePath module = makePath(Configs.INTERACT_CONFIG, "interaction-tweaks.interact-manager");

    public InteractTweaks() {
        super("InteractTweaks");
        INSTANCE = this;
    }

    public final FlagRef offhand = flagBuilder(module.add("offhand")).build();

    public final FlagRef swing = flagBuilder(module.add("swing-hand")).build();

    public final FlagRef logU = flagBuilder(module.add("log-command")).build();

    public final FlagRef logA = flagBuilder(module.add("log-action")).build();

    public final FlagRef offHandHoldUsage =
            flagBuilder(module.add("offhand-hold-use")).build();

    public final FlagRef keepTaskWhenExit =
            flagBuilder(module.add("keep-task-when-exit")).build();

    public final FlagRef ignorePotionLevel =
            flagBuilder(module.add("ignore-potion-level")).build();

    public final FlagRef disableLowVersionSpeedReset =
            flagBuilder(module.add("disable-low-version-speed-reset")).build();

    public final FlagRef disableLowVersionWhenUse = flagBuilder(
                    module.add("disable-low-version-speed-reset-when-command"))
            .build();

    public final EnumRef<GhostHandMode> ghostHand = builder(module.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();
    public final ModulePath autoInteract = module.add("auto-interact");

    public final FlagRef autoLeftClick =
            flagBuilder(autoInteract.add("left-click")).build();

    public final IntRef autoLeftClickDelay = intBuilder(autoInteract.add("left-click-delay"))
            .defaultValue(20)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef autoLeftHold =
            flagBuilder(autoInteract.add("left-hold")).build();

    public final IntRef autoLeftHoldDelay = intBuilder(autoInteract.add("left-hold-delay"))
            .defaultValue(40)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef autoLeftHoldTicks = intBuilder(autoInteract.add("left-hold-ticks"))
            .defaultValue(20)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef autoRightClick =
            flagBuilder(autoInteract.add("right-click")).build();

    public final IntRef autoRightClickDelay = intBuilder(autoInteract.add("right-click-delay"))
            .defaultValue(20)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef autoRightClickOffhand =
            flagBuilder(autoInteract.add("right-click-offhand")).build();

    public final FlagRef autoUse = flagBuilder(autoInteract.add("use")).build();

    public final IntRef autoUseDelay = intBuilder(autoInteract.add("use-delay"))
            .defaultValue(40)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef autoUseTicks = intBuilder(autoInteract.add("use-ticks"))
            .defaultValue(20)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef autoUseOffhand =
            flagBuilder(autoInteract.add("use-offhand")).build();

    private final Map<String, List<Object>> autoInteractSnapshots = new HashMap<>();
    private final Set<KeyMapping> pendingKeyRelease = new HashSet<>();
    private final Map<String, InteractRequest> runningRequests = new LinkedHashMap<>();
    private long requestCounter = 0L;

    @Override
    public void registerAll() {
        super.registerAll();
        registerCommandBootstrap(this::bootstrapCommands);
        registerListener(Listener.getPreHandleInputEvents(), this::onInputEvent, Integer.MAX_VALUE - 1);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEventLow, Integer.MIN_VALUE);
        registerListener(Listener.getPostHandleInputEvents(), this::onPostInputEventMonitor, Integer.MAX_VALUE);
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
        registerListener(Listener.getPlayerRespawnPoint(), this::onWorldSwitch);
        registerListener(Listener.getPostHandleInputEvents(), this::onPostInputEvent, Integer.MIN_VALUE);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundMovePlayerPacket.class), this::onPlayerMoveC2SPacket);
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onModulePreset);
    }

    public void onModulePreset(Event<EventContainer<ModulePreset>> event) {
        ModulePreset preset = event.context.getValue();
        ghostHand.set(preset.getGhostHandMode(ghostHand.get()));
        if (preset.isSwingPlacePreset()) swing.set(preset.getSwingPlace(swing.get()));
    }

    public boolean duringInputEvent = false;
    public boolean duringVanillaInput = false;
    public boolean duringCommand = false;

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        clearRunningRequests(null);
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact-manager.command", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.interact-manager.interact-command", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.attack.attack.use-argument", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.interact.interact-all.use-argument", 0, dblank, dx, dy));
    }

    public void onServerLeave() {
        clearRunningRequests(null);
    }

    public void onWorldSwitch() {
        clearRunningRequests(null);
    }

    private final HoldUseTransaction holdUse = new HoldUseTransaction();
    private final HoldAttackTransaction holdAttack = new HoldAttackTransaction();

    private static class HoldUseTransaction {
        int ticks = -1;
        Runnable callback;
    }

    private static class HoldAttackTransaction {
        int ticks = -1;
        boolean startedThisTick;
        AttackHoldContext context;

        void cancelBlockBreak() {
            if (context != null) context.cancelBlockBreak();
        }
    }

    public void onPreInputEventLow() {
        duringInputEvent = true;
    }

    public void onPostInputEventMonitor() {
        duringInputEvent = false;
    }

    public void onInputEvent(Event<Void> event) {
        if (checkNull()) return;
        syncAutoInteractRequests();
        duringCommand = true;
        try {
            var iter = runningRequests.entrySet().iterator();
            while (iter.hasNext()) {
                var entry = iter.next();
                var request = entry.getValue();
                Countdown countdown = request.countdown();
                if (countdown.canRun()) {
                    int cnt = countdown.countDown();
                    for (var i = 0; i < cnt; ++i) {
                        request.context().execute(this, mc.player);
                    }
                } else {
                    iter.remove();
                }
            }
            // hold use actions
            if (holdUse.ticks == 0 || (holdUse.ticks > 0 && !mc.player.isUsingItem())) {
                holdUse.ticks = -1;
                KeyBindAccess.of(mc.options.keyUse).resetKeyState();
                // force run one tick of input
                event.cancel(false);
                if (holdUse.callback != null) {
                    holdUse.callback.run();
                    holdUse.callback = null;
                }
            } else if (holdUse.ticks > 0) {
                holdUse.ticks--;
                mc.options.keyUse.setDown(true);
            }
            // hold attack actions
            if (holdAttack.ticks == 0) {
                holdAttack.ticks = -1;
                holdAttack.cancelBlockBreak();
                holdAttack.context = null;
            } else if (holdAttack.ticks > 0) {
                if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                    if (!holdAttack.startedThisTick && holdAttack.context != null) {
                        holdAttack.context.updateBlockBreak(hit.getBlockPos());
                    }
                } else {
                    holdAttack.cancelBlockBreak();
                }
                if (!holdAttack.startedThisTick) holdAttack.ticks--;
            }
        } finally {
            holdAttack.startedThisTick = false;
            duringCommand = false;
        }
        duringVanillaInput = true;
    }

    public void onPostInputEvent() {
        for (KeyMapping key : pendingKeyRelease) {
            if (mc.options != null) {
                if (key == mc.options.keyUse && holdUse.ticks > 0) {
                    continue;
                }
            }
            KeyBindAccess.of(key).resetKeyState();
        }
        pendingKeyRelease.clear();
        duringVanillaInput = false;
    }

    private void syncAutoInteractRequests() {
        syncAutoRequest(
                AUTO_LEFT_CLICK_ID,
                autoLeftClick.get(),
                autoLeftClickDelay.get(),
                0,
                false,
                () -> new KeyClickContext(mc.options.keyAttack, "leftclick"));
        syncAutoRequest(
                AUTO_LEFT_HOLD_ID,
                autoLeftHold.get(),
                autoLeftHoldDelay.get(),
                autoLeftHoldTicks.get(),
                false,
                () -> new AttackHoldContext(autoLeftHoldTicks.get()));
        boolean rightClickOffhand = autoRightClickOffhand.get();
        syncAutoRequest(
                AUTO_RIGHT_CLICK_ID,
                autoRightClick.get(),
                autoRightClickDelay.get(),
                0,
                rightClickOffhand,
                () -> new RightClickContext(rightClickOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND));
        boolean useOffhand = autoUseOffhand.get();
        syncAutoRequest(
                AUTO_USE_ID,
                autoUse.get(),
                autoUseDelay.get(),
                autoUseTicks.get(),
                useOffhand,
                () -> new HoldUseContext(
                        UseContextSelector.fixed(useOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND), autoUseTicks.get()));
    }

    private void syncAutoRequest(
            String id, boolean enabled, int delay, int length, boolean offhand, Supplier<InteractContext> factory) {
        if (enabled) {
            List<Object> snapshot = List.of(delay, length, offhand);
            if (!runningRequests.containsKey(id) || !Objects.equals(autoInteractSnapshots.get(id), snapshot)) {
                runningRequests.put(id, new InteractRequest(id, new RepeatCountdown(delay), factory.get()));
                autoInteractSnapshots.put(id, snapshot);
            }
        } else {
            runningRequests.remove(id);
            autoInteractSnapshots.remove(id);
        }
    }

    public void onPlayerMoveC2SPacket(Event<ServerboundMovePlayerPacket> eventPacket) {
        if (((disableLowVersionSpeedReset.get() && duringVanillaInput)
                        || (disableLowVersionWhenUse.get() && duringCommand))
                && ViaFabricPlusHooks.isSupportDupRot()
                && eventPacket.context instanceof ServerboundMovePlayerPacket.PosRot fullPacket) {
            if (fullPacket instanceof PlayerMoveC2SPacketAccess access
                    && access.getCause() == PlayerMoveC2SPacketAccess.Cause.LEGACY_SNAP) {
                eventPacket.cancel();
            }
            //            Vec3d vec3d1 = new Vec3d(fullPacket.getX(0), fullPacket.getY(0), fullPacket.getZ(0));
            //            Vec3d lastOut = new Vec3d(PlayerStateManager.INSTANCE.lastX,
            // PlayerStateManager.INSTANCE.lastY, PlayerStateManager.INSTANCE.lastZ);
            //            if(MathUtils.isInBox(vec3d1, lastOut, 2E-5)){
            //                eventPacket.cancel();
            //            }
        }
    }

    private void bootstrapCommands(MainCommand mainCommand) {
        TreeSubCommand interact = mainCommand.mainBuilder().name("interact").build();
        interact.subBuilder(SubCommand.taskBuilder())
                .name("useitem")
                .helper("message.command.interact.useitem.help")
                .arg(optionalHand("hand"))
                .arg(optionalTask("task"))
                .arg(optionalDelay("delay"))
                .arg(targetHeadArgument("target_type", USE_TARGET_HEAD_TABS))
                .arg(targetDispatchArgument(3, "target", true))
                .post(cmd -> cmd.executor((this::onUseItem)))
                .complete();
        interact.subBuilder(SubCommand.treeBuilder())
                .name("attack")
                .helper("message.command.interact.attack.help")
                .post(tree -> tree.subBuilder(SubCommand.taskBuilder())
                        .name("entity")
                        .helper("message.command.interact.attack.entity.help")
                        .arg(optionalHand("hand"))
                        .arg(optionalTask("task"))
                        .arg(optionalDelay("delay"))
                        .arg(new EntityArgumentType("target"))
                        .post(cmd -> cmd.executor((this::onAttackEntity)))
                        .complete()
                        .subBuilder(SubCommand.taskBuilder())
                        .name("block")
                        .helper("message.command.interact.attack.block.help")
                        .arg(optionalHand("hand"))
                        .arg(optionalTask("task"))
                        .arg(optionalDelay("delay"))
                        .arg(new PosArgumentType("target"))
                        .post(cmd -> cmd.executor((this::onMineBlock)))
                        .complete())
                .complete();
        interact.subBuilder(SubCommand.taskBuilder())
                .name("holduseitem")
                .helper("message.command.interact.holduseitem.help")
                .arg(optionalHand("hand"))
                .arg(optionalTask("task"))
                .arg(optionalDelay("delay"))
                .arg(optionalHoldUse("release_ticks"))
                .post(cmd -> cmd.executor((this::onHoldUseItem)))
                .complete();
        interact.subBuilder(SubCommand.taskBuilder())
                .name("interactentity")
                .helper("message.command.interact.interactentity.help")
                .arg(optionalHand("hand"))
                .arg(optionalTask("task"))
                .arg(optionalDelay("delay"))
                .arg(new EntityArgumentType("target"))
                .post(cmd -> cmd.executor((this::onInteractEntity)))
                .complete();
        interact.subBuilder(SubCommand.taskBuilder())
                .name("useitemon")
                .helper("message.command.interact.useitemon.help")
                .arg(optionalHand("hand"))
                .arg(optionalTask("task"))
                .arg(optionalDelay("delay"))
                .arg(new PosArgumentType("target"))
                .post(cmd -> cmd.executor((this::onUseItemOn)))
                .complete();

        registerInteractManCommands(mainCommand, "interacttweaks");
        registerInteractManCommands(mainCommand, "itweaks");
    }

    private void registerInteractManCommands(MainCommand mainCommand, String name) {
        TreeSubCommand interactMan = mainCommand.subMainBuilder().name(name).build();
        interactMan
                .subBuilder(SubCommand.taskBuilder())
                .name("list")
                .helper("message.command." + name + ".list.help")
                .post(cmd -> cmd.executor((this::onListRequests)))
                .complete();
        interactMan
                .subBuilder(SubCommand.taskBuilder())
                .name("cancel")
                .helper("message.command." + name + ".cancel.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("id")
                        .tabSupplier(() -> Stream.concat(Stream.of("all"), runningRequests.keySet().stream()))
                        .build())
                .post(cmd -> cmd.executor((this::onCancelRequest)))
                .complete();
        interactMan
                .subBuilder(SubCommand.taskBuilder())
                .name("clear")
                .helper("message.command." + name + ".clear.help")
                .post(cmd -> cmd.executor((this::onClearRequests)))
                .complete();
        interactMan
                .subBuilder(SubCommand.taskBuilder())
                .name("help")
                .helper("message.command." + name + ".help.help")
                .arg(new OptionalArgumentType<>(
                        "dispatch",
                        SimpleCommandArgs.argumentBuilder()
                                .name("dispatch")
                                .select(HELP_DISPATCH_TABS)
                                .build(),
                        "all"))
                .post(cmd -> cmd.executor((this::onShowInteractHelp)))
                .complete();
    }

    private OptionalArgumentType<String> optionalHand(String name) {
        return new OptionalArgumentType<>(
                name,
                handArgument(name),
                "mainhand",
                (execution, argument) -> isUseContextToken(argument.resultAsString()));
    }

    private ArgumentType<String> handArgument(String name) {
        return SimpleCommandArgs.argumentBuilder()
                .name(name)
                .tabCompletor((sender, args) -> useContextTabs(args))
                .build();
    }

    private OptionalArgumentType<String> optionalTask(String name) {
        return new OptionalArgumentType<>(
                name,
                SimpleCommandArgs.argumentBuilder()
                        .name(name)
                        .tabSupplier(SCHEDULE_TABS::stream)
                        .build(),
                "once",
                (execution, argument) -> isTaskToken(argument.resultAsString()));
    }

    private OptionalArgumentType<String> optionalDelay(String name) {
        return new OptionalArgumentType<>(
                name,
                SimpleCommandArgs.argumentBuilder().name(name).intValue().build(),
                "1",
                ((execution, inputArgument) -> parsePositiveInt(inputArgument.resultAsString()) != null));
    }

    private OptionalArgumentType<String> optionalHoldUse(String name) {
        return new OptionalArgumentType<>(
                name,
                SimpleCommandArgs.argumentBuilder().name(name).intValue().build(),
                "20",
                ((execution, inputArgument) -> parsePositiveInt(inputArgument.resultAsString()) != null));
    }

    private ArgumentType<String> targetHeadArgument(String name, List<String> allowedHeads) {
        return SimpleCommandArgs.argumentBuilder()
                .name(name)
                .select(allowedHeads)
                .build();
    }

    private ArgumentType<Object> targetDispatchArgument(int index, String name, boolean allowTarget) {
        DispatchArgumentType<Object> dispatch = new DispatchArgumentType<Object>(name)
                .registerArgumentDispatcher(index, "look", new RotationArgumentType(name + "_look"))
                .registerArgumentDispatcher(index, "pos", new MovTasks.TpaAndPosArgumentType(name + "_pos"));
        if (allowTarget) {
            dispatch.registerArgumentDispatcher(index, "entity", new EntityArgumentType(name + "_entity"));
        }
        return dispatch;
    }

    private Pair<UseContextSelector, Countdown> parseHandTaskContext(ArgumentInputStream streamArgs) {
        String handRaw = streamArgs.nextNonnullString();
        String taskRaw = streamArgs.nextNonnullString();
        int delay = streamArgs.nextInt();
        UseContextSelector hand = parseUseContextSelector(handRaw);
        Countdown task = parseInteractTask(taskRaw, delay);
        return Pair.of(hand, task);
    }

    private boolean checkNoRemainingArgs(ArgumentReader reader, CommandExecution context, String usage) {
        if (reader.hasNext()) {
            context.sendMessage("&c[Interact] &e参数多余:" + reader.getRemainingArgStr());
            sendUsage(context, usage);
            return false;
        }
        return true;
    }

    private boolean onUseItem(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(streamArgs);
        String typed = streamArgs.nextNonnullString();
        if (!USE_TARGET_HEAD_TABS.contains(typed)) {
            context.sendMessage("&c[Interact] &e不存在的目标类型: " + typed);
            sendUsage(context, USEITEM_HELP);
            return true;
        }
        InputArgument<?> target = streamArgs.next();
        LookSupplier supplier = LookSupplier.of(target);
        if (supplier == null) {
            context.sendMessage("&c[Interact] &e缺少或无效使用目标");
            sendUsage(context, USEITEM_HELP);
            return true;
        }
        if (!checkNoRemainingArgs(reader, context, USEITEM_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(
                        nextRequestId("useitem"), htd.getSecond(), new UseItemContext(htd.getFirst(), supplier)));
    }

    private boolean onAttackEntity(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(streamArgs);
        InputArgument<EntitySelector> targetArg = streamArgs.next();
        EntitySelector selector = targetArg.result();
        if (selector == null) {
            context.sendMessage("&c[Interact] &e缺少或无效使用目标");
            sendUsage(context, USEITEM_HELP);
            return true;
        }
        if (!checkNoRemainingArgs(reader, context, USEITEM_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(
                        nextRequestId("attack"), htd.getSecond(), new AttackContext(htd.getFirst(), selector)));
    }

    private boolean onMineBlock(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(streamArgs);
        InputArgument<ExecutePos> targetArg = streamArgs.next();
        ExecutePos selector = targetArg.result();
        if (selector == null) {
            context.sendMessage("&c[Interact] &e缺少或无效使用目标");
            sendUsage(context, USEITEM_HELP);
            return true;
        }
        if (!checkNoRemainingArgs(reader, context, USEITEM_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(nextRequestId("mine"), htd.getSecond(), new MineContext(htd.getFirst(), selector)));
    }

    private boolean onHoldUseItem(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(streamArgs);
        int value = streamArgs.nextInt();
        if (!checkNoRemainingArgs(reader, context, USEITEM_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(
                        nextRequestId("holduseitem"), htd.getSecond(), new HoldUseContext(htd.getFirst(), value)));
    }

    private boolean onInteractEntity(CommandExecution context, ArgumentInputStream args, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(args);
        InputArgument<EntitySelector> input = args.next();
        EntitySelector selector = input.result();
        if (selector == null || !checkNoRemainingArgs(reader, context, INTERACT_ENTITY_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(
                        nextRequestId("interactentity"),
                        htd.getSecond(),
                        new InteractEntityContext(htd.getFirst(), selector::resolve)));
    }

    private boolean onUseItemOn(CommandExecution context, ArgumentInputStream args, ArgumentReader reader) {
        if (!canSubmit(context)) return true;
        var htd = parseHandTaskContext(args);
        InputArgument<ExecutePos> input = args.next();
        ExecutePos target = input.result();
        if (target == null || !checkNoRemainingArgs(reader, context, USE_ITEM_ON_HELP)) return true;
        return submitRequest(
                context,
                new InteractRequest(
                        nextRequestId("useitemon"), htd.getSecond(), new UseItemOnContext(htd.getFirst(), execution -> {
                            Vector3d pos = target.getPosition(execution);
                            return me.matl114.hacks.InteractionTasks.createHitResult(
                                    new BlockPos(
                                            (int) Math.floor(pos.x), (int) Math.floor(pos.y), (int) Math.floor(pos.z)),
                                    mc.player.position());
                        })));
    }

    private boolean onListRequests(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        if (runningRequests.isEmpty()) {
            context.sendMessage("&c[Interact] &e当前没有循环请求");
            return true;
        }
        context.sendMessage("&c[Interact] &f当前循环请求:");
        runningRequests.values().forEach(request -> context.sendMessage("&7- " + request.id()));
        return true;
    }

    private boolean onCancelRequest(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        String rawId = streamArgs.nextNonnullString();
        if ("all".equalsIgnoreCase(rawId)) {
            int size = runningRequests.size();
            clearRunningRequests(context);
            context.sendMessage("&c[Interact] &f已取消全部 " + size + " 个循环请求");
            return true;
        }
        String id = findRequestId(context, rawId);
        if (id == null) return true;
        InteractRequest removed = runningRequests.remove(id);
        if (removed == null) {
            context.sendMessage("&c[Interact] &e找不到请求: " + rawId);
            return true;
        }
        context.sendMessage("&c[Interact] &f已取消请求 " + removed.id());
        return true;
    }

    private boolean onClearRequests(CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        int size = runningRequests.size();
        clearRunningRequests(context);
        context.sendMessage("&c[Interact] &f已清空 " + size + " 个循环请求");
        return true;
    }

    private boolean onShowInteractHelp(
            CommandExecution context, ArgumentInputStream streamArgs, ArgumentReader reader) {
        String dispatch = streamArgs.nextNonnullString().toLowerCase(Locale.ROOT);
        if (!checkNoRemainingArgs(reader, context, HELP_HELP)) return true;
        switch (dispatch) {
            case "useitem" -> sendUseItemHelp(context);
            case "attack" -> sendAttackHelp(context);
            case "holduse" -> sendHoldUseHelp(context);
            case "interactentity" -> sendUsage(context, INTERACT_ENTITY_HELP);
            case "useitemon" -> sendUsage(context, USE_ITEM_ON_HELP);
            default -> {
                context.sendMessage("&c[Interact] &e不存在的帮助: " + dispatch);
                sendUsage(context, HELP_HELP);
            }
        }
        return true;
    }

    private void sendUseItemHelp(CommandExecution context) {
        context.sendMessage(
                "&c[Interact] &fuseitem 用法: !!useitem [hand|item_id] [once|inf|interval] [delay] <look|pos|entity> [pitch yaw|pos参数|@entity]");
        context.sendMessage("&c[Interact] &fhand 可填 mainhand / offhand，也可直接填物品 id");
        context.sendMessage("&c[Interact] &finterval 可填 once(执行一次)、inf(一直执行)，或具体循环次数");
        context.sendMessage("&c[Interact] &fdelay 填非负整数,代表执行的间隔.若为0,则一次性执行至多9次");
        context.sendMessage("&c[Interact] &ftarget 可填 look(转头视角)、pos(看向的位置)、entity(目标实体)");
        context.sendMessage("&c[Interact] &f使用示例&e(可以点击直接拷贝):");
        context.sendMessage(ChatUtils.builder()
                .withColorString("1. 向上90度使用二级神龟喷溅药水: &e" + MainCommand.getMainCommandPrefix()
                        + "useitem splash_potion[strong_turtle_master] look -90 ~")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "useitem splash_potion[strong_turtle_master] look -90 ~")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("2. 向上90度使用延时神龟喷溅药水: &e" + MainCommand.getMainCommandPrefix()
                        + "useitem splash_potion[long_turtle_master] look -90 ~")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "useitem splash_potion[long_turtle_master] look -90 ~")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("3. 向下90度使用9个经验瓶,一次使用行完: &e" + MainCommand.getMainCommandPrefix()
                        + "useitem experience_bottle 9 0 look 90 ~")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "useitem experience_bottle 9 0 look 90 ~")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("4. 向下90度使用9个经验瓶,一gt使用一次: &e" + MainCommand.getMainCommandPrefix()
                        + "useitem experience_bottle 9 1 look 90 ~")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "useitem experience_bottle 9 1 look 90 ~")))
                .end()
                .build());
        context.sendMessage("&c[Interact] &f指令建议配合BindCmd模块一起使用,通过快捷键自动发送");
    }

    private void sendAttackHelp(CommandExecution context) {
        context.sendMessage("&c[Interact] &fattack 用法分两支: entity / block");
        context.sendMessage(
                "&c[Interact] &fentity: !!attack entity [hand|item_id] [once|inf|interval] [delay] <@entity>");
        context.sendMessage("&c[Interact] &fblock: !!attack block [hand|item_id] [once|inf|interval] [delay] <pos参数>");
        context.sendMessage("&c[Interact] &fhand 可填 mainhand / offhand，也可直接填物品 id");
        context.sendMessage("&c[Interact] &finterval 可填 once(执行一次)、inf(一直执行)，或具体循环次数");
        context.sendMessage("&c[Interact] &fdelay 填非负整数,代表执行的间隔.若为0,则一次性执行至多9次");
        context.sendMessage("&c[Interact] &f使用示例&e(可以点击直接拷贝):");
        context.sendMessage(ChatUtils.builder()
                .withColorString("1. 攻击距离玩家超过0.01的最近实体一次: &e" + MainCommand.getMainCommandPrefix()
                        + "attack entity mainhand once 1 @e[distance=0.1..,limit=1,sort=nearest]")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(MainCommand.getMainCommandPrefix()
                        + "attack entity mainhand once 1 @e[distance=0.1..,limit=1,sort=nearest]")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("2. 攻击距离玩家超过0.01的最近实体16次,间隔10gt: &e" + MainCommand.getMainCommandPrefix()
                        + "attack entity mainhand 16 10 @e[distance=1..,limit=1,sort=nearest]")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(MainCommand.getMainCommandPrefix()
                        + "attack entity mainhand 16 10 @e[distance=1..,limit=1,sort=nearest]")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString(
                        "3. 攻击脚下方块30次,1gt攻击一次: &e" + MainCommand.getMainCommandPrefix() + "attack block 30 1 ~ ~-1 ~")
                .withGlobal(Style.EMPTY.withClickEvent(
                        ChatUtils.getClickCopyText(MainCommand.getMainCommandPrefix() + "attack block 30 1 ~ ~-1 ~")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("2. 攻击脚下方块2次,100gt攻击一次(?): &e" + MainCommand.getMainCommandPrefix()
                        + "attack block 2 200 ~ ~-1 ~")
                .withGlobal(Style.EMPTY.withClickEvent(
                        ChatUtils.getClickCopyText(MainCommand.getMainCommandPrefix() + "attack block 2 200 ~ ~-1 ~")))
                .end()
                .build());
        context.sendMessage("&c[Interact] &f指令建议配合BindCmd模块一起使用,通过快捷键自动发送");
    }

    private void sendHoldUseHelp(CommandExecution context) {
        context.sendMessage(
                "&c[Interact] &fholduseitem 用法: !!holduseitem [hand|item_id] [once|inf|interval] [delay] [release_ticks]");
        context.sendMessage("&c[Interact] &fhand 可填 mainhand / offhand，也可直接填物品 id");
        context.sendMessage("&c[Interact] &finterval 可填 once(执行一次)、inf(一直执行)，或具体循环次数");
        context.sendMessage("&c[Interact] &fdelay 填非负整数,代表执行的间隔.若为0,则一次性执行至多9次");
        context.sendMessage("&c[Interact] &frelease_ticks 表示按住使用后多少 tick 松开，默认 20");
        context.sendMessage("&c[Interact] &f注:该模式中,使用物品将直接把物品长时间换到主手或副手,直到使用完毕");
        context.sendMessage("&c[Interact] &f使用示例&e(可以点击直接拷贝):");
        context.sendMessage(ChatUtils.builder()
                .withColorString("1. 使用下界合金矛3次,一次30gt,40gt使用一次: &e" + MainCommand.getMainCommandPrefix()
                        + "holduseitem netherite_spear 3 40 30")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "holduseitem netherite_spear 3 40 30")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("2. 使用下界合金矛3次,一次3gt,40gt使用一次: &e" + MainCommand.getMainCommandPrefix()
                        + "holduseitem netherite_spear 3 40 3")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "holduseitem netherite_spear 3 40 32")))
                .end()
                .build());
        context.sendMessage(ChatUtils.builder()
                .withColorString("3. 喝延时神龟药水3次,40gt喝一次: &e" + MainCommand.getMainCommandPrefix()
                        + "holduseitem potion[long_turtle_master] 3 40 32")
                .withGlobal(Style.EMPTY.withClickEvent(ChatUtils.getClickCopyText(
                        MainCommand.getMainCommandPrefix() + "holduseitem potion[long_turtle_master] 3 40 32")))
                .end()
                .build());
    }

    private boolean submitRequest(CommandExecution context, InteractRequest request) {
        runningRequests.put(request.id(), request);
        if (logU.get()) {
            context.sendMessage("&c[Interact] &f已提交请求 " + request.id());
        }
        return true;
    }

    private boolean submitApiRequest(String type, UseContextSelector hand, InteractContext context) {
        if (mc.player == null || mc.level == null || hand == null || context == null) return false;
        String id = nextRequestId(type);
        runningRequests.put(id, new InteractRequest(id, new OnceCountdown(0), context));
        return true;
    }

    public boolean requestUseItem(UseContextSelector hand, LookSupplier target) {
        return target != null && submitApiRequest("useitem", hand, new UseItemContext(hand, target));
    }

    public boolean requestAttackEntity(UseContextSelector hand, EntitySelector target) {
        return target != null && submitApiRequest("attack", hand, new AttackContext(hand, target));
    }

    public boolean requestAttackBlock(UseContextSelector hand, ExecutePos target) {
        return target != null && submitApiRequest("mine", hand, new MineContext(hand, target));
    }

    public boolean requestHoldUseItem(UseContextSelector hand, int releaseTicks) {
        return releaseTicks >= 0 && submitApiRequest("holduseitem", hand, new HoldUseContext(hand, releaseTicks));
    }

    public boolean requestInteractEntity(UseContextSelector hand, EntitySelector target) {
        return target != null
                && submitApiRequest("interactentity", hand, new InteractEntityContext(hand, target::resolve));
    }

    public boolean requestUseItemOn(UseContextSelector hand, ExecutePos target) {
        if (target == null) return false;
        return submitApiRequest("useitemon", hand, new UseItemOnContext(hand, execution -> {
            Vector3d pos = target.getPosition(execution);
            BlockPos block = new BlockPos((int) Math.floor(pos.x), (int) Math.floor(pos.y), (int) Math.floor(pos.z));
            return me.matl114.hacks.InteractionTasks.createHitResult(block, mc.player.position());
        }));
    }

    public boolean requestHoldAttackBlock(int holdTicks) {
        return holdTicks >= 0
                && submitApiRequest(
                        "holdattackblock", UseContextSelector.fixed(InteractionHand.MAIN_HAND), new AttackHoldContext(holdTicks));
    }

    public boolean requestRightClick(InteractionHand hand) {
        return hand != null
                && submitApiRequest("rightclick", UseContextSelector.fixed(hand), new RightClickContext(hand));
    }

    private void clearRunningRequests(CommandExecution reporter) {
        holdUse.callback = null;
        holdUse.ticks = -1;
        holdAttack.cancelBlockBreak();
        holdAttack.context = null;
        holdAttack.ticks = -1;
        holdAttack.startedThisTick = false;
        if (mc.options != null) {
            for (KeyMapping key : pendingKeyRelease) {
                KeyBindAccess.of(key).resetKeyState();
            }
        }
        pendingKeyRelease.clear();
        if (runningRequests.isEmpty() || (reporter == null && keepTaskWhenExit.get())) return;
        List<String> ids = List.copyOf(runningRequests.keySet());
        runningRequests.clear();
        autoInteractSnapshots.clear();
        if (reporter != null) {
            reporter.sendMessage("&c[Interact] &f已清理 " + ids.size() + " 个循环请求");
        }
    }

    private boolean canSubmit(CommandExecution context) {
        if (mc.player == null || mc.level == null) {
            context.sendMessage("&c[Interact] 当前没有可用玩家或世界");
            return false;
        }
        return true;
    }

    private void sendUsage(CommandExecution context, String usage) {
        if (usage == null || usage.isBlank()) return;
        context.sendMessage("&7用法: " + usage);
    }

    private String nextRequestId(String type) {
        String prefix = type == null || type.isBlank() ? "task" : type;
        String id;
        do {
            id = prefix + "_" + (++requestCounter);
        } while (runningRequests.containsKey(id));
        return id;
    }

    private String findRequestId(CommandExecution context, String raw) {
        if (runningRequests.containsKey(raw)) {
            return raw;
        }
        List<String> matches = runningRequests.keySet().stream()
                .filter(id -> id.startsWith(raw))
                .toList();
        if (matches.isEmpty()) {
            context.sendMessage("&c[Interact] 找不到请求: " + raw);
            return null;
        }
        if (matches.size() > 1) {
            context.sendMessage("&c[Interact] 请求 ID 前缀不唯一: " + raw);
            return null;
        }
        return matches.get(0);
    }

    // Tab completions
    private static String currentToken(List<InputArgument<?>> args) {
        if (args.isEmpty()) return "";
        InputArgument<?> last = args.get(args.size() - 1);
        return last == null || last.tabbingString() == null ? "" : last.tabbingString();
    }

    private static Stream<String> useContextTabs(List<InputArgument<?>> args) {
        Stream<String> handTabs = HAND_TABS.stream();
        return Stream.concat(handTabs, itemStackTabs(currentToken(args))).distinct();
    }

    private static Stream<String> itemStackTabs(String token) {
        String raw = token == null ? "" : token;
        int metaStart = raw.indexOf('[');
        if (metaStart >= 0) {
            return potionMetaTabs(raw, metaStart);
        }
        Stream<String> itemIds = itemIdTabs();
        Item itemId = BuiltInRegistries.ITEM.getValue(Identifier.tryParse(token));
        if (itemId != Items.AIR && hasPotionComponent(itemId)) {
            return Stream.concat(itemIds, Stream.of(raw + "[")).distinct();
        }
        return itemIds;
    }

    private static Stream<String> itemIdTabs() {
        return BuiltInRegistries.ITEM.stream()
                .map(BuiltInRegistries.ITEM::getKey)
                .map(Identifier::getPath);
    }

    private static Stream<String> potionMetaTabs(String raw, int metaStart) {
        if (raw.indexOf('[', metaStart + 1) >= 0 || raw.indexOf(']', metaStart + 1) >= 0) {
            return Stream.empty();
        }
        String itemRaw = raw.substring(0, metaStart);
        Item itemId = BuiltInRegistries.ITEM.getValue(Identifier.tryParse(itemRaw));
        if (itemId == Items.AIR || !hasPotionComponent(itemId)) return Stream.empty();
        String prefix = raw.substring(0, metaStart + 1);
        return potionIdTabs().map(id -> prefix + id + "]");
    }

    private static Stream<String> potionIdTabs() {
        return BuiltInRegistries.POTION.stream()
                .map(BuiltInRegistries.POTION::getKey)
                .filter(Objects::nonNull)
                .map(Identifier::getPath);
    }

    private static boolean hasPotionComponent(Item itemId) {
        return itemId != null && itemId.components().has(DataComponents.POTION_CONTENTS);
    }

    // Validations and parsers
    private static boolean isUseContextToken(String raw) {
        if (raw == null || raw.isBlank()) return false;
        return parseUseContextSelector(raw) != null;
    }

    private static UseContextSelector parseUseContextSelector(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw) {
            case "mainhand" -> UseContextSelector.fixed(InteractionHand.MAIN_HAND);
            case "offhand" -> UseContextSelector.fixed(InteractionHand.OFF_HAND);
            default -> UseContextSelector.item(parseItemStackSelector(raw));
        };
    }

    private static boolean isTaskToken(String raw) {
        if (raw == null || raw.isBlank()) return false;
        return parseInteractTask(raw, 0) != null;
    }

    private static Countdown parseInteractTask(String raw, int delay) {
        if (raw == null || raw.isBlank()) return new OnceCountdown(delay);
        String normalized = raw.toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "once" -> new OnceCountdown(delay);
            case "inf", "infinite", "forever" -> new RepeatCountdown(delay);
            default -> {
                Integer interval = parsePositiveInt(raw);
                yield interval == null ? null : new RepeatCountdown(interval, delay);
            }
        };
    }

    private static ItemStackSelector parseItemStackSelector(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String itemRaw = raw;
        String metaRaw = null;
        int metaStart = raw.indexOf('[');
        if (metaStart >= 0) {
            if (!raw.endsWith("]") || metaStart == 0) return null;
            itemRaw = raw.substring(0, metaStart);
            metaRaw = raw.substring(metaStart + 1, raw.length() - 1);
            if (metaRaw.isBlank() || metaRaw.indexOf('[') >= 0 || metaRaw.indexOf(']') >= 0) return null;
        }
        Item item =
                BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(itemRaw)).orElse(null);
        if (item == null) return null;
        if (metaRaw != null) {
            Identifier id = Identifier.tryParse(metaRaw);
            if (BuiltInRegistries.POTION.containsKey(id)) {
                Holder<Potion> potion = BuiltInRegistries.POTION.wrapAsHolder(BuiltInRegistries.POTION.getValue(id));
                return new ItemStackSelector(item, potion);
            }
        }
        return new ItemStackSelector(item, null);
    }

    private static Integer parsePositiveInt(String raw) {
        try {
            int val = Integer.parseInt(raw);
            return val >= 0 ? val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // Interaction request model
    public record InteractRequest(String id, Countdown countdown, InteractContext context) {}

    public interface Countdown {
        void cancel();

        boolean canRun();

        int countDown();
    }

    public abstract static class AbstractCountdown implements Countdown {
        final int delay;
        int currentDelay;

        public AbstractCountdown(int delay) {
            this.delay = delay;
            this.currentDelay = delay;
        }

        public final boolean countDownTimer() {
            if (++currentDelay >= delay) {
                currentDelay = 0;
                return true;
            }
            return false;
        }
    }

    public static class OnceCountdown extends AbstractCountdown {
        boolean hasRun;

        public OnceCountdown(int delay) {
            super(delay);
            currentDelay = 0;
        }

        @Override
        public void cancel() {
            hasRun = true;
        }

        @Override
        public boolean canRun() {
            return !hasRun;
        }

        @Override
        public int countDown() {
            if (hasRun) return 0;
            if (super.countDownTimer()) {
                hasRun = true;
                return 1;
            }
            return 0;
        }
    }

    public static class RepeatCountdown extends AbstractCountdown {
        private int repeatLeft;

        public RepeatCountdown(int intervalTicks, int delay) {
            super(delay);
            this.repeatLeft = intervalTicks;
        }

        public RepeatCountdown(int delay) {
            super(delay);
            this.repeatLeft = Integer.MAX_VALUE;
        }

        @Override
        public void cancel() {
            repeatLeft = 0;
        }

        @Override
        public boolean canRun() {
            return repeatLeft > 0;
        }

        public int countDown() {
            if (delay <= 0) {
                int re = Math.min(9, repeatLeft);
                repeatLeft -= re;
                return re;
            } else {
                if (super.countDownTimer()) {
                    repeatLeft--;
                    return 1;
                }
                return 0;
            }
        }
    }

    public interface InteractContext {
        String type();

        UseContextSelector hand();

        public void execute(InteractTweaks manager, Player player);
    }

    public record AttackContext(UseContextSelector hand, EntitySelector entity) implements InteractContext {
        @Override
        public String type() {
            return "attack";
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            Entity entitySelect = entity.first(PlayerStateManager.createServer());
            if (entitySelect == null) return;
            var entry = hand.getUseContext();
            if (entry != null) {
                Runnable runnable = InvExtra.INSTANCE.swapItemToHand(entry.index(), false, manager.ghostHand.get());
                if (runnable != null) {
                    Attack.INSTANCE.attackEntity(entitySelect);
                    if (InteractTweaks.INSTANCE.logA.get()) {
                        Component text = EntityUtils.getEntityDisplayable(entitySelect);
                        manager.logI18NSub("Interact", "message.module.interact-manager.interact.attack", text);
                    }
                    runnable.run();
                }
            } else {
                if (InteractTweaks.INSTANCE.logA.get()) {
                    manager.logI18NSub("Interact", "message.module.interact-manager.interact.no-item", hand.toString());
                }
            }
        }
    }

    public record MineContext(UseContextSelector hand, ExecutePos target) implements InteractContext {
        @Override
        public String type() {
            return "mine";
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            Vector3d vector3d = target.getPosition(PlayerStateManager.createServer());
            BlockPos blockPos = new BlockPos((int) vector3d.x, (int) vector3d.y, (int) vector3d.z);
            var entry = hand.getUseContext();
            if (entry != null) {
                Runnable runnable = InvExtra.INSTANCE.swapItemToHand(entry.index(), false, manager.ghostHand.get());
                if (runnable != null) {
                    mc.gameMode.startDestroyBlock(
                            blockPos, Direction.getApproximateNearest(mc.player.getEyePosition().subtract(Vec3.atCenterOf(blockPos))));
                    if (InteractTweaks.INSTANCE.logA.get()) {
                        manager.logI18NSub(
                                "Interact",
                                "message.module.interact-manager.interact.mine",
                                ChatUtils.getDisplayedLocation(Vec3.atLowerCornerOf(blockPos)));
                    }
                    runnable.run();
                }
            } else {
                if (InteractTweaks.INSTANCE.logA.get()) {
                    manager.logI18NSub("Interact", "message.module.interact-manager.interact.no-item", hand.toString());
                }
            }
        }
    }

    public record UseItemContext(UseContextSelector hand, LookSupplier target) implements InteractContext {
        @Override
        public String type() {
            return "useitem";
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            Vec2 supply = target.getLook(player);
            if (supply != null) {
                var entry = hand.getUseContext();
                if (entry != null) {
                    boolean shouldUseOffHand = InteractTweaks.shouldUseOffhandByDefault() || entry.index() == 40;
                    var runnable =
                            InvExtra.INSTANCE.swapItemToHand(entry.index(), shouldUseOffHand, manager.ghostHand.get());
                    if (runnable != null) {
                        Vec2 vec2f = new Vec2(player.getXRot(), player.getYRot());
                        player.setXRot(supply.x);
                        player.setYRot(supply.y);
                        InteractionHand hand = shouldUseOffHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                        var result = mc.gameMode.useItem(player, hand);
                        if (InteractTweaks.INSTANCE.logA.get()) {
                            Component text = VItem.getInstance().getFormattedName(entry.val());
                            manager.logI18NSub("Interact", "message.module.interact-manager.interact.use", text);
                        }
                        if (shouldSwingHandAfterUse()) {
                            InteractUtils.swingHandIfSuccess(result, hand);
                        }
                        player.setXRot(vec2f.x);
                        player.setYRot(vec2f.y);
                        runnable.run();
                    }
                } else {
                    if (InteractTweaks.INSTANCE.logA.get()) {
                        manager.logI18NSub(
                                "Interact", "message.module.interact-manager.interact.no-item", hand.toString());
                    }
                }
            }
        }
    }

    public record KeyClickContext(KeyMapping key, String type) implements InteractContext {
        @Override
        public UseContextSelector hand() {
            return UseContextSelector.fixed(InteractionHand.MAIN_HAND);
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            if (key == mc.options.keyAttack) {
                if (mc.hitResult instanceof EntityHitResult hit) {
                    new AttackContext(hand(), new EntitySelector() {
                                public List<Entity> resolve(CommandExecution execution) {
                                    return List.of(hit.getEntity());
                                }

                                public String asString() {
                                    return "crosshair";
                                }
                            })
                            .execute(manager, player);
                }
                return;
            }
            key.setDown(true);
            if (key.clickCount <= 0) {
                key.clickCount = 1;
            }
            manager.pendingKeyRelease.add(key);
            if (manager.logA.get()) {
                manager.logI18NSub("Interact", "message.module.interact-manager.interact.key-click", type);
            }
        }
    }

    public record RightClickContext(InteractionHand selectedHand) implements InteractContext {
        @Override
        public String type() {
            return "rightclick";
        }

        @Override
        public UseContextSelector hand() {
            return UseContextSelector.fixed(selectedHand);
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            HitResult target = mc.hitResult;
            if (target instanceof EntityHitResult hit) {
                new InteractEntityContext(hand(), execution -> List.of(hit.getEntity())).execute(manager, player);
            } else if (target instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                new UseItemOnContext(hand(), execution -> hit).execute(manager, player);
            } else {
                InteractionResult result = mc.gameMode.useItem(player, selectedHand);
                InteractUtils.swingHandIfSuccess(result, selectedHand);
            }
        }

        private void logRightClick(InteractTweaks manager) {
            if (manager.logA.get()) {
                manager.logI18NSub("Interact", "message.module.interact-manager.interact.key-click", type());
            }
        }
    }

    public record InteractEntityContext(
            UseContextSelector hand, java.util.function.Function<CommandExecution, List<Entity>> target)
            implements InteractContext {
        public String type() {
            return "interactentity";
        }

        public void execute(InteractTweaks manager, Player player) {
            var entry = hand.getUseContext();
            if (entry == null) return;
            Runnable restore = InvExtra.INSTANCE.swapItemToHand(entry.index(), false, manager.ghostHand.get());
            if (restore == null) return;
            for (Entity entity : target.apply(PlayerStateManager.createServer())) {
                if (entity != null && !entity.isRemoved()) Interact.INSTANCE.interactEntity(entity);
            }
            restore.run();
        }
    }

    public record UseItemOnContext(
            UseContextSelector hand, java.util.function.Function<CommandExecution, BlockHitResult> target)
            implements InteractContext {
        public String type() {
            return "useitemon";
        }

        public void execute(InteractTweaks manager, Player player) {
            BlockHitResult hit = target.apply(PlayerStateManager.createServer());
            var entry = hand.getUseContext();
            if (hit == null || entry == null) return;
            InteractionHand selected = entry.index() == 40 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            Runnable restore =
                    InvExtra.INSTANCE.swapItemToHand(entry.index(), selected == InteractionHand.OFF_HAND, manager.ghostHand.get());
            if (restore == null) return;
            Interact.INSTANCE.interactBlock(hit, selected);
            restore.run();
        }
    }

    public static class AttackHoldContext implements InteractContext {
        private final int holdTicks;
        private boolean isDestroying;

        public AttackHoldContext(int holdTicks) {
            this.holdTicks = holdTicks;
        }

        public void updateBlockBreak(BlockPos pos) {
            boolean broken = MineExtra.INSTANCE.tickUpdateMiningProgress(pos, false);
            // a break is still going on (needs an abort on cancel) unless this tick finished it
            PlayerInteractionAccess access =
                    mc.gameMode == null ? null : PlayerInteractionAccess.of(mc.gameMode);
            isDestroying = !broken && access != null && pos.equals(access.getCurrentMiningPos());
        }

        public void cancelBlockBreak() {
            if (isDestroying && mc.gameMode != null) {
                PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
                if (access != null) access.sendAbortBreakPacket();
            }
            isDestroying = false;
        }

        @Override
        public String type() {
            return "attack-hold";
        }

        @Override
        public UseContextSelector hand() {
            return UseContextSelector.fixed(InteractionHand.MAIN_HAND);
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            if (manager.holdAttack.context != null && manager.holdAttack.context != this) {
                manager.holdAttack.cancelBlockBreak();
            }
            manager.holdAttack.context = this;
            if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                isDestroying = mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
            } else {
                cancelBlockBreak();
            }
            manager.holdAttack.ticks = holdTicks;
            manager.holdAttack.startedThisTick = true;
            if (manager.logA.get()) {
                manager.logI18NSub("Interact", "message.module.interact-manager.interact.key-hold", holdTicks);
            }
        }
    }

    @AllArgsConstructor
    public static class HoldUseContext implements InteractContext {
        UseContextSelector hand;
        int releaseTicks;

        @Override
        public String type() {
            return "holduse";
        }

        @Override
        public UseContextSelector hand() {
            return hand;
        }

        @Override
        public void execute(InteractTweaks manager, Player player) {
            var entry = hand.getUseContext();
            if (entry != null) {
                boolean offhand = InteractTweaks.INSTANCE.offHandHoldUsage.get() || entry.index() == 40;
                var runnable = InvExtra.INSTANCE.swapItemToHand(entry.index(), offhand, manager.ghostHand.get());
                if (runnable != null) {
                    InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                    var result = mc.gameMode.useItem(player, hand);
                    if (InteractTweaks.INSTANCE.logA.get()) {
                        Component text = VItem.getInstance().getFormattedName(entry.val());
                        manager.logI18NSub("Interact", "message.module.interact-manager.interact.use", text);
                    }
                    manager.holdUse.ticks = releaseTicks;
                    if (shouldSwingHandAfterUse()) {
                        InteractUtils.swingHandIfSuccess(result, hand);
                    }
                    manager.holdUse.callback = runnable;
                }
            } else {
                if (InteractTweaks.INSTANCE.logA.get()) {
                    manager.logI18NSub("Interact", "message.module.interact-manager.interact.no-item", hand.toString());
                }
            }
        }
    }

    public interface UseContextSelector {
        IndexEntry<ItemStack> getUseContext();

        static UseContextSelector any() {
            return new AnyUseContextSelector();
        }

        static UseContextSelector fixed(InteractionHand hand) {
            return new FixedUseContextSelector(hand);
        }

        static UseContextSelector item(ItemStackSelector itemStack) {
            return itemStack == null ? null : new ItemUseContextSelector(itemStack);
        }
    }

    public record AnyUseContextSelector() implements UseContextSelector {
        @Override
        public IndexEntry<ItemStack> getUseContext() {
            return currentHandContext(preferredHand());
        }

        public String toString() {
            return "Any";
        }
    }

    public record FixedUseContextSelector(InteractionHand hand) implements UseContextSelector {
        @Override
        public IndexEntry<ItemStack> getUseContext() {
            return currentHandContext(normalizedHand(hand));
        }

        public String toString() {
            return "Fixed:" + hand;
        }
    }

    public record ItemUseContextSelector(ItemStackSelector itemStack) implements UseContextSelector {
        @Override
        public IndexEntry<ItemStack> getUseContext() {
            return itemStack == null
                    ? null
                    : InventoryUtils.findBestPlayerItem(
                            itemStack::matches, InventoryUtils.getPlayerInvSize(), false, false);
        }

        public String toString() {
            return "Item:" + itemStack.asString();
        }
    }

    public record ItemStackSelector(Item item, Holder<Potion> potionType) {
        public Double matches(ItemStack stack) {
            if (stack == null || stack.isEmpty() || item == null) return null;
            if (!item.equals(stack.getItem())) return null;
            if (potionType == null) return 10.0D;
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (InteractTweaks.INSTANCE.ignorePotionLevel.get()) {
                if (contents == null) return null;
                if (contents.is(potionType)) {
                    return 10.0D;
                }
                Set<Holder<MobEffect>> effectSet = Streams.of(contents.getAllEffects())
                        .map(MobEffectInstance::getEffect)
                        .collect(Collectors.toSet());
                Set<Holder<MobEffect>> required = Streams.of(potionType.value().getEffects())
                        .map(MobEffectInstance::getEffect)
                        .collect(Collectors.toSet());
                if (effectSet.containsAll(required)) {
                    return 5.0D;
                }
                return null;
            } else {
                return (contents != null && contents.is(potionType)) ? 10.0D : null;
            }
        }

        public String asString() {
            Identifier itemId = item == null ? null : BuiltInRegistries.ITEM.getKey(item);
            return (itemId == null ? "air" : itemId.toString()) + (potionType == null ? "" : "[" + potionType + "]");
        }
    }

    public interface LookSupplier {
        Vec2 getLook(Player pl);

        static LookSupplier of(InputArgument<?> inputArgument) {
            if (inputArgument instanceof PosArgumentResult pos) {
                ExecutePos pos2 = pos.nonnullResult();
                return new LookSupplier() {
                    @Override
                    public Vec2 getLook(Player pl) {
                        CommandExecution execution = PlayerStateManager.createServer();
                        Vector3d vector3d = pos2.getPosition(execution);
                        vector3d = vector3d.sub(execution.getExecuteEyePos());
                        return EntityUtils.rotationToPitchYaw(new Vec3(vector3d.x(), vector3d.y(), vector3d.z()));
                    }

                };
            } else if (inputArgument instanceof RotationArgumentResult rot) {
                ExecuteRotation executeRotation = rot.nonnullResult();
                return (pl) -> {
                    CommandExecution execution = PlayerStateManager.createServer();
                    Vector2f vector2f = executeRotation.getRotation(execution);
                    return new Vec2(vector2f.x(), vector2f.y());
                };
            } else if (inputArgument instanceof EntityArgumentResult result) {
                EntitySelector selector = result.nonnullResult();
                return (pl) -> {
                    CommandExecution execution = PlayerStateManager.createServer();
                    Entity entity = selector.first(execution);
                    if (entity != null) {
                        Vector3d vec3d = execution.getExecuteEyePos();
                        return EntityUtils.rotationToPitchYaw(
                                entity.getBoundingBox().getCenter().subtract(vec3d.x, vec3d.y, vec3d.z));
                    } else {
                        Vector2f rot = execution.getExecuteRot();
                        return new Vec2(rot.x, rot.y);
                    }
                };
            } else return null;
        }
    }

    private static InteractionHand preferredHand() {
        return shouldUseOffhandByDefault() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    private static InteractionHand normalizedHand(InteractionHand hand) {
        return hand == null ? InteractionHand.MAIN_HAND : hand;
    }

    private static IndexEntry<ItemStack> currentHandContext(InteractionHand hand) {
        if (mc.player == null) return null;
        InteractionHand normalized = normalizedHand(hand);
        int index = normalized == InteractionHand.OFF_HAND ? 40 : InventoryUtils.getSelectedSlot();
        return new IndexEntry<>(index, mc.player.getItemInHand(normalized));
    }

    private static boolean shouldUseOffhandByDefault() {
        return INSTANCE != null && INSTANCE.offhand.get();
    }

    private static boolean shouldSwingHandAfterUse() {
        return INSTANCE != null && INSTANCE.swing.get();
    }
}
