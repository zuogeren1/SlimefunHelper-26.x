package me.matl114.hacks.modules.inv;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.Getter;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.accessors.interfaces.MetadataHolder;
import me.matl114.accessors.interfaces.TileInventory;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.gui.basic.AbstractElement;
import me.matl114.gui.basic.ColorSampler;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.elements.PlateElement;
import me.matl114.gui.elements.SlotElement;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.task.ServerStorage;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.gui.InventorySelectScreen;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.render.RenderElements;
import me.matl114.hacks.utils.survival.StorageManager;
import me.matl114.hacks.utils.world.BlockStorage;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.collections.MutableEntry;
import me.matl114.utils.inventory.ImmutableListInventory;
import me.matl114.utils.render.RenderCollector;
import me.matl114.utils.world.BlockLocation;
import me.matl114.utils.world.ContainerPosition;
import me.matl114.versioned.api.VDrawContext3d;
import me.matl114.versioned.api.VDrawContext;
import me.matl114.versioned.api.VRender;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.WorldUtils;

public class ChestHistory extends BaseModule {
    public final ModulePath invCache = makePath(Configs.INV_CONFIG, "inv-cache");

    private final int AUTO_REFRESH_RANGE = 64;
    private final ConcurrentHashMap<ContainerPosition, MutableEntry<Block, Entry>> screens = new ConcurrentHashMap<>();
    private final Set<IndexEntry<BlockPos>> checkContainers = new HashSet<>();
    private final List<Entry> virtualScreens = new ArrayList<>();
    public static ChestHistory INSTANCE;

    public ChestHistory() {
        super("ChestHistory");
        INSTANCE = this;
    }

    public final KeyBindRef keyBind = hotkey(
                    invCache.add("open-inv-cache"), new MultiKeyBind(KeyCode.KEY_LEFT_CONTROL, KeyCode.KEY_J))
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::openInventoryCacheScreen))
            .build();

    public final NBTRef<Regex> ignoreList = builder(invCache.add("ignore-container-with-title"), Regex.class)
            .defaultValue(new Regex("^(Slimefun 指南.*|菜单)$"))
            .build();

    public final FlagRef enableTitle =
            flagBuilder(invCache.add("show-title")).defaultValue(false).build();

    public final FlagRef pointReview = flagBuilder(invCache.add("point-review")).build();

    public final DoubleRef pointReviewDistance = doubleBuilder(invCache.add("point-review-distance"))
            .defaultValue(6.0D)
            .validator(Configs.doubleRange(0.0D, 64.0D))
            .show(pointReview::get)
            .build();

    public final NBTRef<WrapColor> pointReviewColor = builder(invCache.add("point-review-color"), WrapColor.class)
            .defaultValue(WrapColor.WHITE)
            .build();

    public final IntRef pointReviewAlpha = builder(invCache.add("point-review-alpha"), IntRef.TYPE)
            .defaultValue(128)
            .validator(Configs.intRange(0, 255))
            .build();

    public final FlagRef enablePersistent =
            flagBuilder(invCache.add("enable-persistent-storage")).build();

    public List<Entry> getCachedInventories() {
        return Stream.concat(screens.values().stream().map(MutableEntry::getValue), virtualScreens.stream())
                .toList();
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPostOpenHandledScreen(), this::onOpenHandledScreen);
        registerListener(Listener.getPostPlayerUseItemOnBlock(), this::onPlaceShulkerBox);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundUseItemOnPacket.class), this::onCheckContainerPacket);
        registerListener(
                SequencedActionManager.getSequencedActionResponse().getChannel(UseItemOnBlock.class),
                this::onCheckContainerAck);
        registerListener(Listener.getGameJoinPoint(), this::onServerJoin);
        registerListener(Listener.getWorldSwitchPoint(), event -> {
            checkContainers.clear();
        });
        registerListener(Listener.getPostTick(), this::onTick);
        registerListener(Listener.getPostTick(), this::updateTitleCollector);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(ServerStorage.getServerStorageLoad(), this::onLoad);
        registerListener(ServerStorage.getServerStorageSave(), this::onSave);
    }

    public Entry currentEntry;

    public Entry currentEnderChestEntry;

    private static final Component ENDER_CHEST_TITLE = Component.translatable("container.enderchest");

    public static boolean isEnderChest(Screen handler) {
        return handler instanceof ContainerScreen screen && Objects.equals(screen.getTitle(), ENDER_CHEST_TITLE);
    }

    public void onOpenHandledScreen(Event<AbstractContainerScreen<?>> screenEvent) {
        AbstractContainerScreen<?> screen = screenEvent.context();
        if (screen instanceof TileInventory tile && tile.getPos() != null) {
            checkContainers.removeIf(entry -> entry.val().equals(tile.getPos()));
        }
        if (screen instanceof CreativeModeInventoryScreen) return;
        Pair<ClientLevel, BlockPos> data;
        String title = ChatUtils.textToPlainString(screen.getTitle());
        String enderChestTitle = ChatUtils.textToPlainString(ENDER_CHEST_TITLE);
        boolean isEnderChest = Objects.equals(title, enderChestTitle);
        if (!isEnderChest) {
            title = title.replaceAll("§.", "");
            // ignore certain screen
            if (ignoreList.get().test(title)) {
                return;
            }
        }
        Entry newEntry;
        if (screen instanceof TileInventory tile && !tile.isVirtual()) {
            ContainerPosition containerPosition = tile.getContainerPosition();
            BlockPos pos = tile.getPos();
            var state = mc.level.getBlockState(pos);
            newEntry = new Entry(screen, containerPosition);
            onAddEntry(containerPosition, state, newEntry);
        } else {
            virtualScreens.add(newEntry = new Entry(screen));
        }
        currentEntry = newEntry;
        if (isEnderChest) {
            currentEnderChestEntry = newEntry;
        }
    }

    private static final String KEY_SHULKER_BOX_PLACED_BY_PLAYER =
            "slimefunhelper:chest_history/tracked_self_place_shulker";

    public void onPlaceShulkerBox(Event<UseItemOnBlock> eventInteract) {
        UseItemOnBlock use = eventInteract.context();
        if (use.actionResult().consumesAction()
                && use.blockPlace()
                && use.handItem().getItem() instanceof BlockItem bi
                && bi.getBlock() instanceof ShulkerBoxBlock) {
            //
            BlockPos placePos = use.placingBlockPos().orElseThrow();
            // if it is a real place
            BlockState state = mc.level.getBlockState(placePos);
            if (state.getBlock() == bi.getBlock()
                    && mc.level.getBlockEntity(placePos) instanceof ShulkerBoxBlockEntity shulkerBoxBlock) {
                if (shulkerBoxBlock instanceof MetadataHolder holder) {
                    holder.getMetadata().put(this, KEY_SHULKER_BOX_PLACED_BY_PLAYER, true);
                }
                //                ItemStack stack = use.handItem();
                //                var container = stack.get(DataComponentTypes.CONTAINER);
                //                if(container != null){
                //                    ContainerPosition position = ContainerPosition.ofSingle(mc.level, placePos);
                //                    List<IndexEntry<ItemStack>> allItems =
                // InventoryUtils.getContainerInventory(container);
                //                    Text titleName = stack.get(DataComponentTypes.CUSTOM_NAME);
                //                    titleName = titleName == null ? shulkerBoxBlock.get
                //                    Entry previewEntry = new Entry(
                //                        allItems, allItems.size(),
                //                    )
                //                }
                ContainerPosition position = ContainerPosition.ofSingle(mc.level, placePos);
                Entry previewEntry = new Entry(
                        InventoryUtils.getInventoryEntries(shulkerBoxBlock),
                        shulkerBoxBlock.getContainerSize(),
                        Optional.ofNullable(shulkerBoxBlock.getName()),
                        Optional.of(bi.getBlock()),
                        Optional.of(position));
                onAddEntry(position, state, previewEntry);
            }
        }
    }

    public Entry getEntry(ContainerPosition containerPosition) {
        var re = screens.get(containerPosition);
        return re == null ? null : re.getValue();
    }

    public Block getCachedBlock(ContainerPosition position) {
        var entry = screens.get(position);
        return entry == null ? null : entry.getKey();
    }

    private void onCheckContainerPacket(Event<ServerboundUseItemOnPacket> event) {
        if (event.isCancelled() || mc.level == null) return;
        //#if MC >= 260300
        //$$ BlockPos pos = event.context().hitResult().getBlockPos();
        //#else
        BlockPos pos = event.context().getHitResult().getBlockPos();
        //#endif
        ContainerPosition position = ContainerPosition.resolve(mc.level, pos);
        if (getEntry(position) == null || StorageManager.isVanillaContainer(position)) return;
        //#if MC >= 260300
        //$$ int sequence = event.context().sequence();
        //#else
        int sequence = event.context().getSequence();
        //#endif
        checkContainers.add(new IndexEntry<>(sequence, pos.immutable()));
    }

    private void onCheckContainerAck(Event<IndexEntry<UseItemOnBlock>> event) {
        if (mc.level == null) return;
        int ack = event.context().index();
        checkContainers.removeIf(candidate -> {
            if (candidate.index() > ack) return false;
            removeEntry(ContainerPosition.resolve(mc.level, candidate.val()));
            return true;
        });
    }

    public ContainerPosition findDoubleChest(ContainerPosition containerPosition) {
        if (containerPosition.isDouble()) {
            return containerPosition;
        } else {
            BlockPos pos1 = containerPosition.getFirst().getPos();
            for (var re : MathUtils.HORIZONTALS) {
                BlockPos pos2 = pos1.relative(re);
                ContainerPosition optional = ContainerPosition.ofDouble(mc.level, pos1, pos2);
                if (screens.containsKey(optional)) {
                    return optional;
                }
            }
            return null;
        }
    }

    public boolean isShulkerBoxPlacedBySelf(BlockPos pos) {
        return mc.level.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity shulker
                && shulker instanceof MetadataHolder metadataHolder
                && !metadataHolder.isMetaEmpty()
                && metadataHolder.getMetadata().get(this, KEY_SHULKER_BOX_PLACED_BY_PLAYER) != null;
    }

    public Entry getTrackedEnderChestEntry() {
        return currentEnderChestEntry;
    }

    private static final List<ItemStack> EMPTY_LIST = Collections.nCopies(27, ItemStack.EMPTY);

    public Container getTrackedEnderChestInventory() {
        if (currentEnderChestEntry != null) {
            return currentEnderChestEntry.getInventory();
        } else {
            return new ImmutableListInventory(EMPTY_LIST);
        }
    }

    public static String KEY_INV_STORAGE = "slimefunhelper:chesthistory/inventory_content";

    public void onAddEntry(ContainerPosition containerPosition, BlockState state, Entry newEntry) {
        if (containerPosition.isDouble()) {
            removeEntry(ContainerPosition.ofPosition(containerPosition.getFirst()));
            removeEntry(ContainerPosition.ofPosition(containerPosition.getSecond()));
        }
        MutableEntry<Block, Entry> entry = screens.get(containerPosition);
        if (entry != null) {
            entry.key = state.getBlock();
            entry.value = newEntry;
        } else {
            // remove related single chests
            screens.put(containerPosition, new MutableEntry<>(state.getBlock(), newEntry));
        }
    }

    public void removeEntry(ContainerPosition containerPosition) {
        screens.remove(containerPosition);
        onRemoveEntry(containerPosition);
    }

    public void onRemoveEntry(ContainerPosition containerPosition) {
        screens.remove(containerPosition);
        var blockStorage = ServerStorage.getStorage()
                .getBlockStorage(
                        containerPosition.world(), containerPosition.getFirst().getPos(), false);
        if (blockStorage != null) {
            blockStorage.put(KEY_INV_STORAGE, null);
            ServerStorage.update(blockStorage, true);
        }
    }

    public boolean openInventoryCacheScreen() {
        if (mc.player == null || mc.level == null) return false;
        ScreenAccess.of(new InventorySelectScreen(this::getCachedInventories)).openFromCurrent();
        return true;
    }

    private static String lastServerName = null;

    private void onServerJoin() {
        checkContainers.clear();
        String serverName = ServerStorage.getCurrentServerName();
        if (!Objects.equals(serverName, lastServerName)) {
            // refresh
            screens.clear();
            virtualScreens.clear();
            currentEnderChestEntry = null;
            currentEntry = null;
        }
        lastServerName = serverName;
    }

    private int interval = 0;
    private static final int REFRESH_RATE = 40;

    public void onTick() {
        if (checkNull()) return;
        if (++interval < REFRESH_RATE) {
            return;
        }
        if (currentEntry != null && currentEntry.optionalScreen != null) {
            if (InvTasks.getCurrentHandler().containerId == currentEntry.optionalScreen.getMenu().containerId) {
                currentEntry.dirty = true;
            } else {
                currentEntry.update(currentEntry.optionalScreen);
                currentEntry = null;
            }
        }
        interval = 0;
        BlockLocation location = BlockLocation.of(mc.player);
        var iterator = screens.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().isInRenderRange(location, AUTO_REFRESH_RANGE)) {
                var chunkPos = entry.getKey().getChunk();
                if (!WorldUtils.isServerChunkLoaded(chunkPos.x, chunkPos.z)) {
                    continue;
                }
                Block chestType = entry.getValue().getKey();
                if (chestType == null || chestType == Blocks.AIR) {
                    continue;
                }
                if (!entry.getKey().isDouble()) {

                    BlockPos pos = entry.getKey().getFirst().getPos();
                    Block block = mc.level.getBlockState(pos).getBlock();
                    if (block != chestType) {
                        if (SequencedActionManager.INSTANCE.isWaitingBlockBreakResponse(pos)) {
                            continue;
                        }
                        iterator.remove();
                        onRemoveEntry(entry.getKey());
                        continue;
                    }
                } else if (entry.getKey() instanceof ContainerPosition d) {
                    BlockPos pos = d.getFirst().getPos();
                    BlockState block = mc.level.getBlockState(pos);
                    if (!(block.getBlock() instanceof ChestBlock)) {
                        if (SequencedActionManager.INSTANCE.isWaitingBlockBreakResponse(pos)) {
                            continue;
                        }
                        iterator.remove();
                        onRemoveEntry(entry.getKey());
                        continue;
                    }
                    // not a bigchest
                    if (block.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
                        iterator.remove();
                        onRemoveEntry(entry.getKey());
                        continue;
                    }
                    Direction direction = ChestBlock.getConnectedDirection(block);
                    BlockPos anotherBlock = pos.relative(direction);
                    BlockPos twoPos = d.getSecond().getPos();
                    // direction change
                    if (!twoPos.equals(anotherBlock)) {
                        iterator.remove();
                        onRemoveEntry(entry.getKey());
                        continue;
                    }
                    // not a chest
                    Block block2 = mc.level.getBlockState(twoPos).getBlock();
                    if (!(block2 instanceof ChestBlock)) {
                        if (SequencedActionManager.INSTANCE.isWaitingBlockBreakResponse(twoPos)) {
                            continue;
                        }
                        iterator.remove();
                        onRemoveEntry(entry.getKey());
                        continue;
                    }
                }
            }
        }
    }

    private static final int POSITION_FLAG = VRender.createTextPositionFlag(0, 1);
    private final RenderCollector<RenderElements.Text> titleCollector = RenderCollectors.createTextCollector();
    private static final int POINT_REVIEW_COLUMNS = 9;
    private static final int POINT_REVIEW_SLOT_SIZE = 18;
    private static final int POINT_REVIEW_BORDER_SIZE = 5;
    // a panel with 4 rows is exactly one block high
    private static final float POINT_REVIEW_WORLD_SCALE =
            1.0F / (4 * POINT_REVIEW_SLOT_SIZE + POINT_REVIEW_BORDER_SIZE * 2);
    private static final double POINT_REVIEW_TOP_OFFSET = 1.0D;
    private static final double POINT_REVIEW_FACE_OFFSET = 0.501D;

    private void updateTitleCollector() {
        titleCollector.clear();
        if (!enableTitle.get() || checkNull()) return;
        BlockLocation location = BlockLocation.of(mc.player);
        Set<Vec3> renderedPositions = new HashSet<>();
        for (var entry : screens.entrySet()) {
            if (!entry.getKey().isInRenderRange(location, AUTO_REFRESH_RANGE)) continue;
            Vec3 renderPos = entry.getKey().getCenterPosition();
            if (!renderedPositions.add(renderPos)) continue;
            int items =
                    (int) InventoryUtils.streamInventory(entry.getValue().value.getInventory())
                            .filter(s -> !s.isEmpty())
                            .count();
            Component text = entry.getValue()
                    .getValue()
                    .getTitle()
                    .orElse(Component.empty())
                    .copy()
                    .append(Component.literal("(x%d)".formatted(items)).withStyle(ChatFormatting.YELLOW));
            titleCollector.submit(
                    new RenderElements.Text(text, renderPos.add(0, 0.25, 0), POSITION_FLAG, 1.0F),
                    Color.WHITE.getRGB());
        }
    }

    public void onRender(Event<Render3D> event) {
        if (!enableTitle.get() && !pointReview.get()) return;
        var stack = event.context().stack();
        RenderUtils.startDrawVirtual(stack);
        try {
            if (enableTitle.get()) {
                titleCollector.render3D(stack, event.context().partialTicks());
            }
            if (pointReview.get()) {
                renderPointReview(event);
            }
        } finally {
            RenderUtils.stopDrawVirtual(stack);
        }
    }

    private void renderPointReview(Event<Render3D> event) {
        PointReviewTarget target = getPointReviewTarget(event.context().partialTicks());
        if (target == null) return;

        ContainerPosition containerPosition = target.containerPosition();
        Container inventory = target.inventory();
        int rows = getPointReviewRows(inventory);
        if (rows == 0) return;
        int width = POINT_REVIEW_COLUMNS * POINT_REVIEW_SLOT_SIZE + POINT_REVIEW_BORDER_SIZE * 2;
        int height = rows * POINT_REVIEW_SLOT_SIZE + POINT_REVIEW_BORDER_SIZE * 2;

        Vec3 containerCenter = containerPosition.getCenterPosition();
        Direction facing = getPointReviewFacing(containerPosition, event.context.partialTicks());
        // the top edge is fixed, panels with more rows only grow downwards
        Vec3 panelTop = new Vec3(
                        containerCenter.x, containerPosition.y() + POINT_REVIEW_TOP_OFFSET, containerCenter.z)
                .add(
                        facing.getStepX() * POINT_REVIEW_FACE_OFFSET,
                        0.0D,
                        facing.getStepZ() * POINT_REVIEW_FACE_OFFSET);
        Vec3 cameraPos = RenderUtils.getCameraPos();
        Vec3 panelCenter = panelTop.add(0.0D, -height * POINT_REVIEW_WORLD_SCALE / 2.0D, 0.0D)
                .subtract(cameraPos);
        var matrices = event.context().stack();
        matrices.pushPose();
        try {
            matrices.translate(panelCenter.x, panelCenter.y, panelCenter.z);
            float yaw = directionToYaw(facing);
            //#if MC >= 260300
            //$$ matrices.rotate(RenderUtils.getBillboardRotation(Display.BillboardConstraints.FIXED, 0.0F, yaw));
            //#else
            matrices.mulPose(RenderUtils.getBillboardRotation(Display.BillboardConstraints.FIXED, 0.0F, yaw));
            //#endif
            matrices.scale(POINT_REVIEW_WORLD_SCALE, -POINT_REVIEW_WORLD_SCALE, POINT_REVIEW_WORLD_SCALE);

            VDrawContext3d drawContext3d = VDrawContext3d.createDrawContext(matrices);
            VDrawContext drawContext = VDrawContext.of(drawContext3d.cast());
            renderPointReviewInventory(drawContext, inventory, rows, width, height);
            drawContext.tryDraw();
            drawContext3d.render();
        } finally {
            matrices.popPose();
        }
    }

    // trailing empty rows are cut, empty rows between items are kept so that the slots stay in place
    private int getPointReviewRows(Container inventory) {
        for (int index = inventory.getContainerSize() - 1; index >= 0; index--) {
            if (!inventory.getItem(index).isEmpty()) {
                return index / POINT_REVIEW_COLUMNS + 1;
            }
        }
        return 0;
    }

    private Direction getPointReviewFacing(ContainerPosition containerPosition, float partialTicks) {
        if (containerPosition.isDouble()) {
            BlockPos chestPos = containerPosition.getFirst().getPos();
            BlockState chestState = mc.level.getBlockState(chestPos);
            if (chestState.getBlock() instanceof ChestBlock) {
                return chestState.getValue(ChestBlock.FACING);
            }
        }

        Vec3 containerCenter = containerPosition.getCenterPosition();
        Vec3 playerPos = mc.player.getPosition(partialTicks);
        double dx = playerPos.x - containerCenter.x;
        double dz = playerPos.z - containerCenter.z;
        if (Math.abs(dx) + Math.abs(dz) < 1.0E-4D) {
            return mc.player.getDirection();
        }

        return Math.abs(dx) > Math.abs(dz)
                ? (dx > 0.0D ? Direction.EAST : Direction.WEST)
                : (dz > 0.0D ? Direction.SOUTH : Direction.NORTH);
    }

    private float directionToYaw(Direction direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.getStepX(), direction.getStepZ()));
    }

    private PointReviewTarget getPointReviewTarget(float partialTicks) {
        if (checkNull() || mc.getCameraEntity() == null) return null;

        HitResult hitResult = mc.getCameraEntity().pick(pointReviewDistance.get(), partialTicks, false);
        if (!(hitResult instanceof BlockHitResult blockHit) || hitResult.getType() == HitResult.Type.MISS) return null;

        ContainerPosition containerPosition = ContainerPosition.ofSingle(mc.level, blockHit.getBlockPos());
        Entry entry = getEntry(containerPosition);
        if (entry == null) {
            containerPosition = findDoubleChest(containerPosition);
            if (containerPosition == null) return null;
            entry = getEntry(containerPosition);
        }
        if (entry == null || entry.getInventory() == null) return null;
        return new PointReviewTarget(containerPosition, entry.getInventory());
    }

    private record PointReviewTarget(ContainerPosition containerPosition, Container inventory) {}

    private void renderPointReviewInventory(
            VDrawContext context, Container inventory, int rows, int width, int height) {
        int left = -width / 2;
        int top = -height / 2;
        ColorSampler sampler = ColorSampler.of(pointReviewColor.get().withAlpha(pointReviewAlpha.get()));
        context.getMatrices().pushMatrix();
        context.pushLayer(300);
        try {
            renderPointReviewElement(context, new PlateElement(false, sampler), width, height, left, top);
            for (int index = 0; index < rows * POINT_REVIEW_COLUMNS; index++) {
                ItemStack stack = index < inventory.getContainerSize() ? inventory.getItem(index) : ItemStack.EMPTY;
                SlotElement slot = new SlotElement(stack, sampler).setShowItemTooltips(false);
                renderPointReviewElement(
                        context,
                        slot,
                        POINT_REVIEW_SLOT_SIZE,
                        POINT_REVIEW_SLOT_SIZE,
                        left + POINT_REVIEW_BORDER_SIZE + index % POINT_REVIEW_COLUMNS * POINT_REVIEW_SLOT_SIZE,
                        top + POINT_REVIEW_BORDER_SIZE + index / POINT_REVIEW_COLUMNS * POINT_REVIEW_SLOT_SIZE);
            }
        } finally {
            context.popLayer();
            context.getMatrices().popMatrix();
        }
    }

    private void renderPointReviewElement(
            VDrawContext context, AbstractElement element, int width, int height, int x, int y) {
        DrawableWidget widget = new ExecutableWidget(x, y, width, height).setElementHandler(element);
        widget.render0(context, 0, 0, 0, true);
    }

    public void onLoad(Event<ServerStorage.Meta> metaLoad) {

        List<BlockStorage> blockStorageList = metaLoad.context.toBlockList();
        CompletableFuture.runAsync(() -> {
            for (BlockStorage blockStorage : blockStorageList) {
                if (blockStorage.contains(KEY_INV_STORAGE)) {
                    Entry entry = blockStorage.get(KEY_INV_STORAGE, Entry.CODEC);
                    if (entry != null) {
                        if (entry.getContainerPosition().isPresent()) {
                            ContainerPosition containerPosition =
                                    entry.getContainerPosition().get();
                            Block chestType = entry.getChestType().orElse(Blocks.AIR);
                            screens.put(containerPosition, new MutableEntry<>(chestType, entry));
                        } else {
                            // virtual screen should not be saved
                            virtualScreens.add(entry);
                        }
                    }
                }
            }
        });
    }

    public void onSave(Event<ServerStorage.Meta> metaSave) {
        if (enablePersistent.get()) {
            ServerStorage.Meta meta = metaSave.context();
            HolderLookup.Provider wrapperLookup = metaSave.getArgs(1);
            for (var re : screens.entrySet()) {
                Entry entry = re.getValue().getValue();

                if (entry.dirty) {
                    entry.dirty = false;
                    ResourceKey<Level> world = re.getKey().world();
                    var savePos = re.getKey().getFirst().getPos();
                    BlockStorage bs = meta.getBlockStorage(world, savePos, true);
                    bs.put(KEY_INV_STORAGE, entry, Entry.CODEC, wrapperLookup);
                    entry.getChestType().ifPresent(bs::setType);
                }
            }
        }
    }

    public static class Entry {
        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                        Codec.list(InventoryUtils.STACK_WITH_SLOT_CODEC)
                                .fieldOf("contents")
                                .forGetter(Entry::toSlots),
                        Codec.INT.fieldOf("size").forGetter(Entry::getSize),
                        ComponentSerialization.CODEC.optionalFieldOf("title").forGetter(Entry::getTitle),
                        BuiltInRegistries.BLOCK
                                .byNameCodec()
                                .optionalFieldOf("chest-type")
                                .forGetter(Entry::getChestType),
                        ContainerPosition.CODEC.optionalFieldOf("container-pos").forGetter(Entry::getContainerPosition))
                .apply(instance, Entry::new));

        boolean dirty = false;

        @Getter
        Container inventory;

        @Getter
        int size;

        boolean doubleChest;

        @Getter
        AbstractContainerScreen<?> optionalScreen;

        @Getter
        Optional<Component> title;

        @Getter
        Optional<Block> chestType;

        @Getter
        Optional<ContainerPosition> containerPosition;

        public Entry(
                List<IndexEntry<ItemStack>> slots,
                int size,
                Optional<Component> title,
                Optional<Block> chestType,
                Optional<ContainerPosition> containerPosition) {
            inventory = new SimpleContainer(size);
            this.title = title;
            this.chestType = chestType;
            this.containerPosition = containerPosition;
            this.size = size;
            this.doubleChest =
                    containerPosition.isPresent() && containerPosition.get().isDouble();
            for (IndexEntry<ItemStack> slot : slots) {
                if (slot.index() >= 0 && slot.index() < size) {
                    inventory.setItem(slot.index(), slot.val());
                }
            }
        }

        public Entry(Container inventory) {
            this(List.of(), inventory.getContainerSize(), Optional.empty(), Optional.empty(), Optional.empty());
            update(inventory);
        }

        public Entry(AbstractContainerScreen<?> handled) {
            this(InventoryUtils.getTopInventory(handled));
            this.title = Optional.ofNullable(handled.getTitle());
            if (handled instanceof TileInventory tile && !tile.isVirtual()) {
                Block blockType = tile.getBlockType();
                this.chestType = Optional.ofNullable(blockType);
            }
        }

        public Entry(AbstractContainerScreen<?> handled, ContainerPosition containerPosition) {
            this(handled);
            this.containerPosition = Optional.of(containerPosition);
        }

        public void update(Container inventory) {
            this.inventory = inventory;
            this.size = inventory.getContainerSize();
            dirty = true;
        }

        // todo: update update update
        public void update(AbstractContainerScreen<?> handledScreen) {
            this.optionalScreen = handledScreen;
            var guessInventory = InventoryUtils.getTopInventory(handledScreen);
            update(guessInventory);
            this.title = Optional.ofNullable(handledScreen.getTitle());
            if (handledScreen instanceof TileInventory tile && !tile.isVirtual()) {
                this.chestType = Optional.ofNullable(tile.getBlockType());
            }
            dirty = true;
        }

        public List<IndexEntry<ItemStack>> toSlots() {
            List<IndexEntry<ItemStack>> slots = new ArrayList<>();
            for (var re = 0; re < inventory.getContainerSize(); ++re) {
                var st = inventory.getItem(re);
                if (!st.isEmpty()) {
                    slots.add(new IndexEntry<>(re, st));
                }
            }
            return slots;
        }
    }
}
