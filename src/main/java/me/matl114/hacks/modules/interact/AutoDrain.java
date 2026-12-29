package me.matl114.hacks.modules.interact;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import me.matl114.events.Listener;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Removes nearby liquid sources, by replacing them with blocks or by scooping them with empty buckets. */
public class AutoDrain extends BaseModule {
    public AutoDrain() {
        super("AutoDrain");
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.INTERACT_CONFIG, "place-utils.auto-drain");
    public final ModulePath bucket = root.add("bucket");
    public final ModulePath block = root.add("block");
    public final ModulePath dropBucket = root.add("drop-bucket");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final EnumRef<MultiTaskMode> eatingAbort = builder(root.add("using-item-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final FlagRef lava = flagBuilder(root.add("lava"), true).build();

    public final FlagRef water = flagBuilder(root.add("water"), true).build();

    public final IntRef delay = intBuilder(root.add("delay"))
            .defaultValue(5)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final IntRef mul = intBuilder(root.add("multiply"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final EnumRef<GhostHandMode> ghostHand = builder(root.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final FlagRef useBucket = flagBuilder(bucket.add("use-bucket"), true).build();

    public final FlagRef useBlock = flagBuilder(block.add("use-block"), true).build();

    public final NBTRef<EntrySet<Block>> blockList = builder(block.add("block-list"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(
                    BuiltInRegistries.BLOCK,
                    List.of(Blocks.NETHERRACK, Blocks.SAND, Blocks.COBBLESTONE, Blocks.COBBLED_DEEPSLATE, Blocks.DIRT)))
            .build();

    public final EnumRef<LegalInteractMode> mode = builder(block.add("mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.NONE)
            .build();

    public final NBTRef<PlaceOption> placeOption = builder(block.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final NBTRef<AnimationOption> swingHand = builder(block.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();

    public final FlagRef dropEnable =
            flagBuilder(dropBucket.add("drop-filled-bucket")).build();

    public final IntRef dropThreshold = intBuilder(dropBucket.add("count-threshold"))
            .defaultValue(1)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final IntRef dropLimit = intBuilder(dropBucket.add("max-drop-per-tick"))
            .defaultValue(4)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef dropRotate =
            flagBuilder(dropBucket.add("override-rotation"), true).build();

    public final DoubleRef dropPitch = doubleBuilder(dropBucket.add("pitch"))
            .defaultValue(-90.0D)
            .validator(Configs.doubleRange(-90.0D, 90.0D))
            .show(dropRotate::get)
            .build();

    int timer;
    // buckets are being dropped this tick, including the tick that only turns for it
    boolean dropping;

    @Override
    public void registerAll() {
        super.registerAll();
        // before the actions of other modules, after the state trackers
        registerListener(Listener.getPreTick(), this::onPreTick, Integer.MIN_VALUE + 100);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
    }

    private void onPreTick() {
        dropping = false;
        if (!enable.get() || !dropEnable.get() || !checkUse()) return;
        if (eatingAbort.get().isMultiTask(mc.player)) return;
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        // a throw click does nothing while the cursor holds an item
        if (handler == null || !handler.getCarried().isEmpty()) return;
        List<Integer> slots = new ArrayList<>();
        collectExcessBuckets(Items.WATER_BUCKET, slots);
        collectExcessBuckets(Items.LAVA_BUCKET, slots);
        if (slots.isEmpty()) return;
        dropping = true;
        if (dropRotate.get()) {
            float pitch = (float) dropPitch.get();
            // over the threshold: always ask for the rotation. The server throws along the rotation it has now, so the
            // throw waits for the start of a tick where the last sent rotation is already there
            RotationManager.INSTANCE.request(
                    RotationManager.ofDirection(new Rotation(pitch, null)).applyMoveFix(true));
            if (Math.abs(PlayerStateManager.INSTANCE.lastServerSidePitch - pitch) > 1.0E-2F) return;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        // the rest is still over the threshold, so it goes on in the next tick
        for (int index : slots.subList(0, Math.min(slots.size(), dropLimit.get()))) {
            handler.findSlot(mc.player.getInventory(), index)
                    .ifPresent(slot ->
                            mc.gameMode.handleContainerInput(handler.containerId, slot, 1, ContainerInput.THROW, mc.player));
        }
    }

    /** Adds the slots of {@code item} beyond the threshold, the first ones (hotbar first) are kept. */
    private void collectExcessBuckets(Item item, List<Integer> slots) {
        int kept = 0;
        for (int i = 0; i < InventoryUtils.getPlayerBackpackSize(); ++i) {
            if (mc.player.getInventory().getItem(i).is(item) && ++kept > dropThreshold.get()) {
                slots.add(i);
            }
        }
    }

    private void onPreInputEvent() {
        if (!enable.get() || !checkInteract()) return;
        if (eatingAbort.get().isMultiTask(mc.player)) return;
        if (++timer < delay.get() || !PlayerStateManager.INSTANCE.canSendInteractPacket()) return;
        timer = 0;
        tickDrain();
    }

    /** Blocks are tried on every source first, buckets then use what is left of the shared multiply. */
    private void tickDrain() {
        Vec3 eyePos = mc.player.getEyePosition();
        // nearest to the eye first
        List<BlockPos> sources = InteractExtra.INSTANCE.getCurrentBlocksAround(mc.player.position()).stream()
                .filter(this::isTargetLiquid)
                .sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eyePos)))
                .toList();
        if (sources.isEmpty()) return;
        // the source of a delayed placement is still there on the client, so remember it for the bucket pass
        Set<BlockPos> filled = new HashSet<>();
        // block placement pauses while dropping, so that it does not compete for the rotation; bucket uses go on
        int blockLimit = useBlock.get() && !dropping ? getMultiply(mode.get().canMultiRotPlace()) : 0;
        // from top to bottom: a gravity block falls and fills a lower source too. The sort is stable, so each
        // layer stays nearest first horizontally
        List<BlockPos> topDown = sources.stream()
                .sorted(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed())
                .toList();
        for (BlockPos pos : topDown) {
            if (filled.size() >= blockLimit || !PlayerStateManager.INSTANCE.canSendInteractPacket()) break;
            InteractResult result = drainWithBlock(pos);
            if (result == null) continue;
            if (result.isSuccess()) {
                filled.add(pos);
            }
            // a pending or refused rotation takes the rest of this tick, as in the other place modules
            if (!result.isFinished()) break;
        }
        if (!useBucket.get()) return;
        // a bucket use carries its own rotation, so it does not depend on the place mode
        int limit = getMultiply(true);
        int count = filled.size();
        for (BlockPos pos : sources) {
            if (count >= limit || !PlayerStateManager.INSTANCE.canSendInteractPacket()) break;
            if (!filled.contains(pos) && isTargetLiquid(pos) && drainWithBucket(pos)) {
                ++count;
            }
        }
    }

    private int getMultiply(boolean canMultiRot) {
        return DisablerManager.INSTANCE.isMultiRotPlaceCheckDisabled(canMultiRot) ? mul.get() : 1;
    }

    /** Only sources count: flowing liquid vanishes by itself, and waterlogged blocks are not handled. */
    private boolean isTargetLiquid(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!state.liquid()) return false;
        FluidState fluid = state.getFluidState();
        return fluid.isSource()
                && ((lava.get() && fluid.is(FluidTags.LAVA)) || (water.get() && fluid.is(FluidTags.WATER)));
    }

    private boolean drainWithBucket(BlockPos pos) {
        IndexEntry<ItemStack> supply = InventoryUtils.findPlayerItem(
                stack -> stack.is(Items.BUCKET), ghostHand.get().getSearchSize(false), false, false);
        if (supply == null) return false;
        Vec2 rotation = InteractionTasks.createLiquidDrainRaycast(mc.player.getEyePosition(), pos);
        if (rotation == null) return false;
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(supply.index(), false, ghostHand.get());
        if (callback == null) return false;
        // swings as vanilla does, the swing option only belongs to block placement
        InteractionTasks.interactItem(InteractionHand.MAIN_HAND, rotation.x, rotation.y, true, true);
        callback.run();
        return true;
    }

    /** The result of the placement at {@code pos}, or {@code null} when no block can be placed there. */
    private InteractResult drainWithBlock(BlockPos pos) {
        EntrySet<Block> blocks = blockList.get();
        IndexEntry<ItemStack> supply = InventoryUtils.findPlayerItem(
                stack -> stack.getItem() instanceof BlockItem item && blocks.test(item.getBlock()),
                ghostHand.get().getSearchSize(false),
                false,
                false);
        if (supply == null || !(supply.val().getItem() instanceof BlockItem blockItem)) return null;
        FlagEntry<BlockHitResult> hitResult = InteractionTasks.createSpecificStateHitResult(
                pos, blockItem.getBlock().defaultBlockState(), placeOption.get());
        if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) return null;
        BlockHitResult hit = hitResult.val();
        if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), hit.getBlockPos())) return null;
        BlockState placement = InteractUtils.getBlockPlacement(blockItem, mc.player, mc.level, hit);
        // a block that would become waterlogged keeps the source
        if (placement == null
                || !placement.getFluidState().isEmpty()
                || !pos.equals(InteractUtils.getCurrentPlacePos(blockItem, mc.player, hit))) {
            return null;
        }
        if (!InteractionTasks.canHandleInteract(mode.get(), hit)) return null;
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(supply.index(), false, ghostHand.get());
        if (callback == null) return null;
        InteractResult result = InteractionTasks.handlePlaceMode(
                mode.get(), hit, InteractionHand.MAIN_HAND, swingHand.get().swing());
        InteractionTasks.finishInteractGhostHand(mode.get(), callback);
        return result;
    }
}
