package me.matl114.hacks.modules.interact;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import me.matl114.accessors.moonrise.MoonriseBlockStateBaseAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.QueueMine;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.managers.Configs;
import me.matl114.managers.config.*;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.RenderUtils;

public class AutoSlab extends BaseModule {
    // One natural ground monster per spawn rule. A rule is the floor a monster may stand on (fire-immune ones also
    // on magma blocks) and the blocks it may stand in (fire for fire-immune ones, wither roses, powder snow). Every
    // other natural monster (skeleton, creeper, spider, husk, parched, bogged, enderman, ...) has the zombie's rule.
    // The judgement is the same everywhere: the client gets no biome spawn lists.
    private static final List<EntityType<?>> SPAWN_RULE_MONSTERS = List.of(
            EntityTypes.ZOMBIE, // ordinary monsters
            EntityTypes.ZOMBIFIED_PIGLIN, // fire immune: also blaze, ghast, magma cube
            EntityTypes.WITHER_SKELETON, // fire immune, may stand in wither roses
            EntityTypes.STRAY); // may stand in powder snow

    public AutoSlab() {
        super("AutoSlab");
        bindFlag(enable);
    }

    public final ModulePath autoPlate = makePath(Configs.INTERACT_CONFIG, "place-utils.auto-slab");

    public final FlagRef enable = flagBuilder(autoPlate.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(autoPlate.addHotkey(), new MultiKeyBind(), autoPlate.addEnable())
            .build();

    public final EnumRef<LegalInteractMode> mode = builder(autoPlate.add("mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.NONE)
            .build();

    public final NBTRef<PlaceOption> placeOption = builder(autoPlate.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final IntRef delay = intBuilder(autoPlate.add("delay"))
            .defaultValue(5)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final IntRef mul = intBuilder(autoPlate.add("multiply"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef slabOnly = flagBuilder(autoPlate.add("slab-only")).build();

    public final FlagRef useBlockEntities =
            flagBuilder(autoPlate.add("use-block-entities")).build();

    public final NBTRef<EntrySet<Block>> blackList = builder(
                    autoPlate.add("black-list-item"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(new Regex("^(ender_chest|chest)$"), BuiltInRegistries.BLOCK))
            .build();

    public final NBTRef<EntrySet<Block>> blackListBlock = builder(
                    autoPlate.add("black-list-block"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.BLOCK, Set.of()))
            .build();

    public final FlagRef useBlockRotate =
            flagBuilder(autoPlate.add("use-block-rotate")).build();

    public final FlagRef returnBlock =
            flagBuilder(autoPlate.add("ghost-hand-swap-back")).build();

    public final NBTRef<AnimationOption> swingHand = builder(autoPlate.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();

    public final FlagRef render = flagBuilder(autoPlate.add("render")).build();

    public final NBTRef<WrapColor> color = builder(autoPlate.add("render-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.GREEN)))
            .build();

    public final Set<Item> availableSlabs = new HashSet<>();
    public final Set<Block> canSpawnOnBlocks = new HashSet<>();
    public final Set<Block> availableBlocks = new HashSet<>();
    public final RenderCollector<AABB> boxCollector = RenderCollectors.createBoxCollector(true, false, false);

    public void onServerLeave() {
        availableBlocks.clear();
    }

    {
        for (var re : BuiltInRegistries.BLOCK) {
            if (allowsAnyMobSpawn(re.defaultBlockState())) {
                canSpawnOnBlocks.add(re);
            }
            if (re instanceof SlabBlock slab) {
                availableSlabs.add(re.asItem());
            }
        }
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(WidgetUtils.withCondition(
                factory.createTitle("widget.block-rotate.yaw-deceive.use-argument", 0, dblank, dx, dy),
                useBlockRotate::get));
    }

    public void initializeMap() {
        if (availableBlocks.isEmpty()) {
            for (var re : BuiltInRegistries.BLOCK) {
                try {
                    if (!canSpawnOnBlocks.contains(re)) {
                        BlockState state = re.defaultBlockState();
                        try {
                            if (!MoonriseBlockStateBaseAccess.of(state).isConstantCollisionShapeEmpty()) {
                                availableBlocks.add(re);
                            }
                        } catch (Throwable e) {
                        }
                        if (preventsAllMobSpawnsInside(state)) {
                            availableBlocks.add(re);
                        }
                    }
                } catch (Throwable e) {
                }
            }
        }
    }

    public boolean isAvailable(Item item) {
        if (slabOnly.get()) {
            return availableSlabs.contains(item);
        } else {
            if (item instanceof BlockItem bl) {
                initializeMap();
                Block block = bl.getBlock();
                if (availableBlocks.contains(block)) {
                    if (!useBlockEntities.get() && block instanceof BaseEntityBlock be) {
                        return false;
                    }
                    if (blackList.get().test(block)) {
                        return false;
                    }
                    return true;
                } else {
                    return false;
                }
            } else {
                return false;
            }
        }
    }

    int timer = 0;
    List<BlockPos> fillBlockPoses = new ArrayList<>();

    public void refreshBlocks() {
        fillBlockPoses.clear();
        EntrySet<Block> blacklistedBlocks = blackListBlock.get();
        for (var testPos : InteractExtra.INSTANCE.getCurrentBlocksAround(mc.player.position())) {
            BlockState testState = mc.level.getBlockState(testPos);
            if (blacklistedBlocks.test(testState.getBlock())
                    || blacklistedBlocks.test(
                            mc.level.getBlockState(testPos.below()).getBlock())
                    || !isPotentialSpawnSpace(testState, testPos)) {
                continue;
            }

            if (canAnyMonsterSpawnAt(mc.level, testPos)) {
                boxCollector.submit(new AABB(testPos), color.get().withAlpha(255));
                if (testState.isAir()) {
                    fillBlockPoses.add(testPos);
                } else if (QueueMine.INSTANCE != null) {
                    QueueMine.INSTANCE.sumitMine(testPos);
                }
            }
        }
    }

    private boolean preventsAllMobSpawnsInside(BlockState state) {
        return state.isSignalSource()
                || !state.getFluidState().isEmpty()
                || state.is(BlockTags.PREVENT_MOB_SPAWNING_INSIDE)
                || state.is(Blocks.CACTUS);
    }

    private boolean allowsAnyMobSpawn(BlockState state) {
        for (EntityType<?> type : SPAWN_RULE_MONSTERS) {
            try {
                if (state.isValidSpawn(null, null, type)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    // Spawn rules each block state allows, as bits over SPAWN_RULE_MONSTERS: as a floor, and as a block the monster
    // stands in. Worked out once per state from the vanilla checks, then reused for every position.
    private final Reference2IntOpenHashMap<BlockState> floorRules = createRuleCache();
    private final Reference2IntOpenHashMap<BlockState> spaceRules = createRuleCache();

    private static Reference2IntOpenHashMap<BlockState> createRuleCache() {
        Reference2IntOpenHashMap<BlockState> cache = new Reference2IntOpenHashMap<>();
        cache.defaultReturnValue(-1);
        return cache;
    }

    /**
     * Whether a natural ground monster could spawn at {@code pos}: one spawn rule allows the floor below and both
     * blocks the monster stands in, as the vanilla {@code ON_GROUND} location checks them. Biome, light, time,
     * difficulty, the monster's size and its random predicate are left out.
     */
    private boolean canAnyMonsterSpawnAt(Level world, BlockPos pos) {
        if (!world.getWorldBorder().isWithinBounds(pos)) {
            return false;
        }
        BlockPos floorPos = pos.below();
        BlockPos abovePos = pos.above();
        int rules = getFloorRules(world, floorPos, world.getBlockState(floorPos));
        if (rules != 0) {
            rules &= getSpaceRules(world, pos, world.getBlockState(pos));
        }
        if (rules != 0) {
            rules &= getSpaceRules(world, abovePos, world.getBlockState(abovePos));
        }
        return rules != 0;
    }

    private int getFloorRules(Level world, BlockPos pos, BlockState state) {
        int rules = floorRules.getInt(state);
        if (rules < 0) {
            rules = 0;
            for (int i = 0; i < SPAWN_RULE_MONSTERS.size(); i++) {
                if (state.isValidSpawn(world, pos, SPAWN_RULE_MONSTERS.get(i))) {
                    rules |= 1 << i;
                }
            }
            floorRules.put(state, rules);
        }
        return rules;
    }

    private int getSpaceRules(Level world, BlockPos pos, BlockState state) {
        int rules = spaceRules.getInt(state);
        if (rules < 0) {
            rules = 0;
            for (int i = 0; i < SPAWN_RULE_MONSTERS.size(); i++) {
                if (NaturalSpawner.isValidEmptySpawnBlock(world, pos, state, state.getFluidState(), SPAWN_RULE_MONSTERS.get(i))) {
                    rules |= 1 << i;
                }
            }
            spaceRules.put(state, rules);
        }
        return rules;
    }

    // a spot a monster could stand in: no fluid (water and lava are left alone) and no collision
    private boolean isPotentialSpawnSpace(BlockState state, BlockPos pos) {
        return state.getFluidState().isEmpty()
                && (state.isAir()
                        || state.canBeReplaced()
                        || state.getCollisionShape(mc.level, pos).isEmpty());
    }

    public void onPreInputEvent() {
        if (!checkInteract()) return;
        boxCollector.clear();
        if (enable.get()) {
            refreshBlocks();
            if (++timer >= delay.get() && PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                timer = 0;
                tickPlace();
            }
        }
    }

    public void onRender3D(Event<Render3D> event) {
        if (checkNull()) return;
        if (enable.get() && render.get()) {
            RenderUtils.startDrawVirtual(event.context.stack());
            try {
                boxCollector.render3D(event.context.stack(), event.context.partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(event.context.stack());
            }
        }
    }

    public void tickPlace() {
        // 幽灵手缓存会临时改选中槽，这里记下原槽以便收尾回滚
        int initialHotbarSlot = InventoryUtils.getSelectedSlot();
        int cnt = 0;
        int multiply = ((DisablerManager.INSTANCE.isMultiRotPlaceCheckDisabled(
                        mode.get().canMultiRotPlace())))
                ? mul.get()
                : 1;
        for (var testPos : fillBlockPoses) {
            if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                break;
            }
            var entry = supplyItem();
            if (entry != null && entry.val().getItem() instanceof BlockItem bl) {
                BlockState targetState = bl.getBlock().defaultBlockState();
                FlagEntry<BlockHitResult> hitResult =
                        InteractionTasks.createSpecificStateHitResult(testPos, targetState, placeOption.get());
                if (InteractUtils.canInteractAndPlace(mc.player, hitResult)
                        && InteractExtra.INSTANCE.isWithinInteractRange(
                                mc.player.position(), hitResult.val().getBlockPos())
                        && InteractUtils.getBlockPlacement(bl, mc.player, mc.level, hitResult.val()) != null) {
                    if (!InteractionTasks.canHandleInteract(mode.get(), hitResult.val())) break;
                    if (InvExtra.INSTANCE.swapItemToHotbarCache(entry.index()) == null) break;
                    boolean completed = useBlockRotate.get()
                            ? BlockRotate.INSTANCE
                                    .handleYawDeceivePlace(
                                            mode.get(),
                                            hitResult.val(),
                                            InteractionHand.MAIN_HAND,
                                            targetState,
                                            swingHand.get().swing())
                                    .isFinished()
                            : InteractionTasks.handlePlaceMode(
                                            mode.get(),
                                            hitResult.val(),
                                            InteractionHand.MAIN_HAND,
                                            swingHand.get().swing())
                                    .isFinished();
                    cnt += 1;
                    if (!completed || cnt >= multiply) {
                        break;
                    }
                }
            }
        }
        if (returnBlock.get() && InventoryUtils.getSelectedSlot() != initialHotbarSlot) {
            InvExtra.INSTANCE.pushHotbarRestoreAfterTick(initialHotbarSlot);
        }
    }

    public IndexEntry<ItemStack> supplyItem() {
        return InventoryUtils.findPlayerItem(s -> isAvailable(s.getItem()), false, false);
    }
}
