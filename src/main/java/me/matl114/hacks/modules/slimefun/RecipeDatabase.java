package me.matl114.hacks.modules.slimefun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.Object2ReferenceArrayMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceArraySet;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import lombok.Getter;
import lombok.experimental.Accessors;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.catchers.TimedPacketCatcherImpl;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.multiblock.BlockMatcher;
import me.matl114.hacks.utils.recipes.RecipeEntry;
import me.matl114.hacks.utils.recipes.RecipeIngredient;
import me.matl114.managers.Configs;
import me.matl114.managers.FileManager;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.file.FileStorage;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.collections.Point;
import me.matl114.utils.itemdb.ItemStackData;
import me.matl114.utils.itemdb.ItemStackDataWithAmount;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public class RecipeDatabase extends BaseModule {

    public final ModulePath recipeRecord = makePath(Configs.SLIMEFUN_CONFIG, "recipe-record");

    public RecipeDatabase() {
        super("RecipeDatabase");
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(recipeRecord.addEnable()).build();

    public final FlagRef saveData = builder(recipeRecord.add("save-data"), FlagRef.TYPE)
            .defaultValue(true)
            .build();

    public final FlagRef lockExistingData =
            flagBuilder(recipeRecord.add("lock-existing")).build();

    public final FlagRef lockCurrentData =
            flagBuilder(recipeRecord.add("lock-current-data")).build();

    public final StringRef multiBlockRecipeType = builder(recipeRecord.add("multiblock-pattern"), StringRef.TYPE)
            .defaultValue("^(多方块结构|MultiBlock)$")
            .validator(Configs.REGEX_VALIDATOR)
            .build();

    public final NBTRef<Regex> slimefunBookTitle = builder(recipeRecord.add("rp-title"), Regex.class)
            .defaultValue(new Regex("^(Slimefun 指南.*)$"))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        // specific this database
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseLoad(), this::onLoad);
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseSave(), this::onSave);
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseUnload(), this::onUnload);
        // load lately
        id2CraftType.clear();
        id2Recipe.clear();
        if (InvTasks.getCustomItemDatabase().isLoaded()) {
            onLoad();
        }
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundOpenScreenPacket.class), this::onScreenOpen);
    }

    @Getter
    boolean loaded = false;

    public boolean ensureLoaded() {
        if (!loaded) {
            // trigger load
            return InvTasks.getCustomItemDatabase().checkAccess();
        }
        return true;
    }

    private static final String RECIPE_FILE = "recipe-data.nbt";
    private static final String RECIPE_TYPE_FILE = "craft-types.nbt";
    private final Map<String, CraftingType> id2CraftType = new LinkedHashMap<>();
    private boolean dirtyCraftType = false;
    private final Map<String, SlimefunRecipeEntry> id2Recipe = new LinkedHashMap<>();
    private boolean dirtyRecipe = false;
    private final Codec<Map<String, CraftingType>> craftTypeMapCodec =
            Codec.unboundedMap(Codec.STRING, CraftingType.CODEC);
    private final Codec<Map<String, SlimefunRecipeEntry>> recipeMapCodec =
            Codec.unboundedMap(Codec.STRING, SlimefunRecipeEntry.CODEC);

    public void onLoad() {
        loaded = true;
        try {
            id2CraftType.clear();
            Map<String, CraftingType> craftTypeMap = loadMap(craftTypeMapCodec, RECIPE_TYPE_FILE);
            id2CraftType.putAll(craftTypeMap);
            dirtyCraftType = false;
        } catch (Throwable e) {
            Debug.info("反序列化RecipeTypes数据失败, 错误:");
            Debug.info(e);
        }
        try {
            id2Recipe.clear();
            Map<String, SlimefunRecipeEntry> recipeMap = loadMap(recipeMapCodec, RECIPE_FILE);
            id2Recipe.putAll(recipeMap);
            dirtyRecipe = false;
        } catch (Throwable e) {
            Debug.info("反序列化RecipeEntry数据失败, 错误:");
            Debug.info(e);
        }
        resetMultiblockRegistry();
        id2Recipe.forEach((k, v) -> {
            if (Pattern.matches(multiBlockRecipeType.get(), v.rid)) {
                addToMultiblockRegistry(v);
            }
        });
    }

    public void onSave() {
        if (saveData.get()) {
            if (dirtyCraftType) {
                dirtyCraftType = false;
                try {
                    Map<String, CraftingType> snapshot = new LinkedHashMap<>(id2CraftType);
                    CompletableFuture.runAsync(() -> {
                        try {
                            FileStorage storage = FileManager.getInstance().getRecipeDatabaseStorage(RECIPE_TYPE_FILE);
                            storage.write(craftTypeMapCodec, snapshot).getOrThrow();
                            storage.write();
                        } catch (Throwable e) {
                            Debug.info(e);
                        }
                    });
                } catch (Throwable e) {
                    Debug.info("序列化RecipeTypes数据失败, 错误:");
                    Debug.info(e);
                }
            }
            if (dirtyRecipe) {
                dirtyRecipe = false;
                try {
                    Map<String, SlimefunRecipeEntry> snapshot = new LinkedHashMap<>(id2Recipe);
                    CompletableFuture.runAsync(() -> {
                        try {
                            FileStorage storage = FileManager.getInstance().getRecipeDatabaseStorage(RECIPE_FILE);
                            storage.write(recipeMapCodec, snapshot).getOrThrow();
                            storage.write();
                        } catch (Throwable e) {
                            Debug.info(e);
                        }
                    });
                } catch (Throwable e) {
                    Debug.info("序列化RecipeEntry数据失败, 错误:");
                    Debug.info(e);
                }
            }
        }
    }

    private <T> Map<String, T> loadMap(Codec<Map<String, T>> codec, String fileName) {
        FileManager fileManager = FileManager.getInstance();
        FileStorage storage = fileManager.getRecipeDatabaseStorage(fileName);
        if (storage.getFile().exists()) {
            return new LinkedHashMap<>(storage.readOrThrow(codec));
        }
        return new LinkedHashMap<>();
    }

    public void onUnload() {
        loaded = false;
    }

    private void putInternal(SlimefunRecipeEntry entry) {
        id2Recipe.put(entry.id, entry);
        dirtyRecipe = true;
        if (Pattern.matches(multiBlockRecipeType.get(), entry.rid)) {
            addToMultiblockRegistry(entry);
        }
    }

    private void putRecipeType(String rid, ItemStack icon) {
        if (!id2CraftType.containsKey(rid)) {
            ItemStack icon2 = icon.isEmpty() ? itemNullType().copy() : icon.copy();
            icon2.setCount(1);
            id2CraftType.put(rid, new CraftingType(rid, ItemStackDataWithAmount.of(icon2)));
            dirtyCraftType = true;
        }
    }

    public void putSlimefunEntry(SlimefunRecipeEntry entry) {
        if (ensureLoaded()) putInternal(entry);
    }

    public void validateRecipeType(String rid, ItemStack icon) {
        if (ensureLoaded()) putRecipeType(rid, icon);
    }

    private static final Set<?> SCREEN_TYPES =
            Set.of(MenuType.GENERIC_9x6, MenuType.GENERIC_9x3, MenuType.GENERIC_9x4, MenuType.GENERIC_9x5);

    public void onScreenOpen(Event<ClientboundOpenScreenPacket> event) {
        if (mc.player == null) return;
        AbstractContainerMenu handler = InvTasks.getCurrentHandler();

        if (handler == mc.player.inventoryMenu || handler.containerId != event.context.getContainerId()) {
            return;
        }
        Screen screen = ClientUtils.getScreen(mc);
        if (screen == null) {
            return;
        }
        if (this.enable.get()
                && !lockCurrentData.get()
                && SCREEN_TYPES.contains(handler.getType())
                && handler instanceof ChestMenu generic
                && screen.getTitle() != null) {
            String title = screen.getTitle().getString();
            if (title != null) {
                title = title.replaceAll("§.", "");
                if (slimefunBookTitle.get().test(title)) {
                    Listener.addPostPacketCatcher(new TimedPacketCatcherImpl<>(
                            ClientboundContainerSetContentPacket.class, 20, (packetEvent) -> {
                                var packet = packetEvent.context();
                                if (packet.containerId() == generic.containerId) {
                                    mc.execute(() -> onScreenContent(generic));
                                    return true;
                                }
                                return false;
                            }));
                }
            }
        }
    }

    private static final int[] recipeSlots = {3, 4, 5, 12, 13, 14, 21, 22, 23};

    public void onScreenContent(ChestMenu handler) {
        if (mc.player == null) return;
        NonNullList<Slot> slots = handler.slots;
        // brief judgement of recipe
        if (slots.size() >= 27
                && slots.get(2).getItem().isEmpty()
                && slots.get(11).getItem().isEmpty()
                && slots.get(20).getItem().isEmpty()
                && slots.get(15).getItem().isEmpty()
                && slots.get(17).getItem().isEmpty()
                && slots.get(25).getItem().isEmpty()
                && !slots.get(16).getItem().isEmpty()) {
            ItemStack stack = slots.get(16).getItem();
            String id = ItemStackUtils.getSfId(stack);

            if (id != null) {
                boolean shouldUpdate = false;
                if (ensureLoaded()) {
                    if (id2Recipe.containsKey(id)) {

                        // 存在这个,
                        SlimefunRecipeEntry entry = id2Recipe.get(id);
                        if (entry.output().isEmpty() && !slots.get(16).getItem().isEmpty()) {
                            shouldUpdate = true;
                        } else if (lockExistingData.get()) {
                            shouldUpdate = false;
                        } else {
                            ItemStack[] ingredient = entry.inputs();
                            if (ingredient.length == 9) {
                                for (int i = 0; i < 9; ++i) {
                                    ItemStack stackI = slots.get(recipeSlots[i]).getItem();
                                    // if it is lock, return immediately
                                    if (isLockedItem(stackI)) return;
                                    if (!ItemStackUtils.matchItemWithoutLore(ingredient[i], stackI)) {
                                        shouldUpdate = true;
                                        break;
                                    }
                                }
                                // 都是相同的,不进行update
                            } else {
                                shouldUpdate = true;
                            }
                        }
                    } else {
                        for (int i = 0; i < 9; ++i) {
                            ItemStack stackI = slots.get(recipeSlots[i]).getItem();
                            // if it is lock, return immediately
                            if (isLockedItem(stackI)) return;
                        }
                        // 不存在这个
                        shouldUpdate = true;
                    }
                }
                if (shouldUpdate) {
                    ItemStack rtypeIcon = slots.get(10).getItem();
                    String recipeTypeName = rtypeIcon.isEmpty()
                            ? "NULL_RECIPE"
                            : ChatUtils.getDisplayedItem(rtypeIcon).getString().replace("§.", "");
                    validateRecipeType(recipeTypeName, rtypeIcon);

                    List<ItemStackDataWithAmount> ingredients = new ArrayList<>();
                    for (int i = 0; i < 9; ++i) {
                        ingredients.add(ItemStackDataWithAmount.of(
                                slots.get(recipeSlots[i]).getItem()));
                    }
                    ItemStackDataWithAmount output =
                            ItemStackDataWithAmount.of(slots.get(16).getItem());
                    SlimefunRecipeEntry entry = new SlimefunRecipeEntry(recipeTypeName, id, ingredients, output);
                    putSlimefunEntry(entry);
                }
            }
        }
    }

    public static boolean isLockedItem(ItemStack lockIcon) {
        if (lockIcon.getItem() == Items.BARRIER) {
            List<String> lore = ItemStackUtils.getLoreString(lockIcon);
            for (var str : lore) {
                if (str.contains("已锁定")) {

                    return true;
                }
            }
            return false;
        }
        return false;
    }

    public CraftingType getCraftType(String rid) {
        if (ensureLoaded()) return id2CraftType.get(rid);
        return null;
    }

    public SlimefunRecipeEntry getRecipeEntry(String id) {
        if (ensureLoaded()) return id2Recipe.get(id);
        return null;
    }

    public Map<String, CraftingType> getId2CraftType() {
        if (ensureLoaded()) {
            return Collections.unmodifiableMap(id2CraftType);
        }
        return Map.of();
    }

    public Map<String, SlimefunRecipeEntry> getId2Recipe() {
        if (ensureLoaded()) return Collections.unmodifiableMap(id2Recipe);
        return Map.of();
    }

    public Map<String, MultiBlockEntry> getMultiBlockRegistry() {
        if (ensureLoaded()) return Collections.unmodifiableMap(multiBlockRegistry);
        return Map.of();
    }

    public Set<MultiBlockEntry> getPotentialMultiBlocks(Block block) {
        if (ensureLoaded()) return multiBlockIndexedByBlockPotentials.getOrDefault(block, Set.of());
        return Set.of();
    }

    // 26.2: ItemStack 必须在组件绑定之后才能构造，改为首次访问时创建
    private static ItemStack itemNullTypeCache = null;

    public static ItemStack itemNullType() {
        if (itemNullTypeCache == null && ItemStackUtils.itemComponentsBound()) {
            itemNullTypeCache = new ItemStack(Items.BARRIER);
        }
        return itemNullTypeCache == null ? ItemStack.EMPTY : itemNullTypeCache;
    }

    public static record CraftingType(String id, ItemStackDataWithAmount icon) {
        // 26.2: 构造过程要用 itemNullType() 造 ItemStack，必须在组件绑定之后，改为首次访问时创建
        private static CraftingType emptyCache = null;

        public static CraftingType empty() {
            if (emptyCache == null) {
                emptyCache = new CraftingType(
                        "NULL", new ItemStackDataWithAmount(ItemStackData.wrapCopy(itemNullType()), 1));
            }
            return emptyCache;
        }

        public ItemStack iconStack() {
            return icon.getAsItemStack();
        }

        public static Codec<CraftingType> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                        Codec.STRING.optionalFieldOf("rid", "").forGetter(CraftingType::id),
                        InvTasks.CUSTOM_AMOUNT_ITEM_DATA_CODEC
                                .optionalFieldOf("icon", ItemStackDataWithAmount.EMPTY)
                                .forGetter(CraftingType::icon))
                .apply(instance, CraftingType::new));
    }

    @Accessors(fluent = true)
    public static class SlimefunRecipeEntry implements RecipeEntry {
        @Getter
        String rid;

        @Getter
        String id;

        public List<ItemStackDataWithAmount> getIngredientData() {
            return ingredients;
        }

        public ItemStackDataWithAmount getOutputData() {
            return output;
        }

        final List<ItemStackDataWithAmount> ingredients;
        final ItemStackDataWithAmount output;
        final ItemStack[] finalizedIngredients;
        final ItemStack finalizedOutput;

        public SlimefunRecipeEntry(
                String rid,
                String id,
                List<ItemStackDataWithAmount> ingredientEntry,
                @Nonnull ItemStackDataWithAmount output) {
            this.rid = rid;
            this.id = id;
            this.ingredients = List.copyOf(ingredientEntry);
            ItemStack[] itemStacks = new ItemStack[9];
            for (int i = 0; i < ingredientEntry.size(); ++i) {
                itemStacks[i] = ingredientEntry.get(i).getAsItemStack();
            }
            for (int i = ingredientEntry.size(); i < 9; ++i) {
                itemStacks[i] = ItemStack.EMPTY;
            }
            finalizedIngredients = itemStacks;
            this.output = output;
            this.finalizedOutput = output.getAsItemStack();
        }

        public ItemStack[] inputs() {
            return finalizedIngredients;
        }

        @Override
        public String recipeType() {
            return rid;
        }

        @Override
        public String recipeId() {
            return id;
        }

        public RecipeIngredient[] ingredient() {
            RecipeIngredient[] items = new RecipeIngredient[9];
            for (int i = 0; i < finalizedIngredients.length; ++i) {
                items[i] = new RecipeIngredient(finalizedIngredients[i]);
            }
            for (int i = finalizedIngredients.length; i < 9; ++i) {
                items[i] = RecipeIngredient.EMPTY;
            }
            return items;
        }

        @Override
        public ItemStack output() {
            return finalizedOutput;
        }

        @Override
        public String toString() {
            return "SlimefunRecipeEntry[ rid = " + rid + " , id = " + id + " , ingredient = " + ingredients.toString()
                    + ", output = " + output + " ]";
        }

        public static final Codec<SlimefunRecipeEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                        Codec.STRING.optionalFieldOf("rid", "").forGetter(SlimefunRecipeEntry::recipeType),
                        Codec.STRING.optionalFieldOf("id", "").forGetter(SlimefunRecipeEntry::recipeId),
                        Codec.list(InvTasks.CUSTOM_AMOUNT_ITEM_DATA_CODEC)
                                .optionalFieldOf("ingredient", List.of())
                                .forGetter(SlimefunRecipeEntry::getIngredientData),
                        InvTasks.CUSTOM_AMOUNT_ITEM_DATA_CODEC
                                .optionalFieldOf("output", ItemStackDataWithAmount.EMPTY)
                                .forGetter(SlimefunRecipeEntry::getOutputData))
                .apply(instance, SlimefunRecipeEntry::new));
    }

    private Map<String, MultiBlockEntry> multiBlockRegistry = new Object2ReferenceOpenHashMap<>();

    private Map<Block, Set<MultiBlockEntry>> multiBlockIndexedByBlockPotentials =
            new Reference2ReferenceOpenHashMap<>();

    private void resetMultiblockRegistry() {
        if (multiBlockRegistry != null) {
            multiBlockRegistry.clear();
        }
        multiBlockRegistry = new Object2ReferenceOpenHashMap<>();
        if (multiBlockIndexedByBlockPotentials != null) {
            multiBlockIndexedByBlockPotentials = new Reference2ReferenceOpenHashMap<>();
        }
    }

    // private method
    private void addToMultiblockRegistry(SlimefunRecipeEntry entry) {
        var newEntry = MultiBlockEntry.of(entry.inputs(), entry.id);
        if (newEntry == null) return;
        multiBlockRegistry.put(entry.id, newEntry);
        Set<Block> potentialTriggerBlocks = newEntry.getPotentials();
        for (Block block : potentialTriggerBlocks) {
            multiBlockIndexedByBlockPotentials
                    .computeIfAbsent(block, (b) -> new ReferenceArraySet<>())
                    .add(newEntry);
        }
    }

    public static record MultiBlockEntry(
            String id,
            BlockMatcher[] blockTypes,
            Collection<Point> optionalActionBlock,
            DispenserMultiBlockLookup lookup,
            boolean symm)
            implements BlockMatcher {
        public Set<Block> getPotentials() {
            Set<Block> blocks = new HashSet<>();
            blocks.addAll(blockTypes[1].getPotentials());
            blocks.addAll(blockTypes[4].getPotentials());
            blocks.addAll(blockTypes[7].getPotentials());
            return blocks;
        }

        private static final Tagged LOGS = new Tagged(BlockTags.LOGS);
        private static final Tagged WOODEN_TRAPDOORS = new Tagged(BlockTags.WOODEN_TRAPDOORS);
        private static final Tagged WOODEN_SLABS = new Tagged(BlockTags.WOODEN_SLABS);
        private static final Tagged WOODEN_FENCES = new Tagged(BlockTags.WOODEN_FENCES);
        private static final BlockMatcher FIRE = new BlockMatcher() {
            public Set<Block> getPotentials() {
                Set<Block> fires = BuiltInRegistries.BLOCK.getOrThrow(BlockTags.FIRE).stream()
                        .map(Holder::value)
                        .collect(Collectors.toCollection(HashSet::new));
                fires.add(Blocks.AIR);
                return fires;
            }

            public boolean match(Block b) {
                return b == Blocks.AIR || b.builtInRegistryHolder().is(BlockTags.FIRE);
            }

            @Override
            public boolean equals(Object o) {
                return o == this;
            }
        };

        public static MultiBlockEntry of(ItemStack[] inputs, String id) {
            if (inputs.length != 9) {
                return null;
            }
            BlockMatcher[] array = new BlockMatcher[9];
            for (int i = 0; i < 9; ++i) {
                Item item = inputs[i].getItem();
                net.minecraft.world.level.block.Block block = null;
                if (item == Items.AIR) {
                    block = Blocks.AIR;
                } else if (item == Items.FLINT_AND_STEEL) {
                    block = Blocks.FIRE;
                } else {
                    block = Block.byItem(item);
                }
                Holder<Block> blockRegistryEntry = block.builtInRegistryHolder();
                int idx = (2 - i / 3) * 3 + i % 3;
                if (blockRegistryEntry.is(BlockTags.LOGS)) {
                    array[idx] = LOGS;
                } else if (blockRegistryEntry.is(BlockTags.WOODEN_TRAPDOORS)) {
                    array[idx] = WOODEN_TRAPDOORS;
                } else if (blockRegistryEntry.is(BlockTags.WOODEN_SLABS)) {
                    array[idx] = WOODEN_SLABS;
                } else if (blockRegistryEntry.is(BlockTags.WOODEN_FENCES)) {
                    array[idx] = WOODEN_FENCES;
                } else if (blockRegistryEntry.is(BlockTags.FIRE)) {
                    array[idx] = FIRE;
                } else {
                    if (item == Items.AIR) {
                        array[idx] = ANY_MATCH;
                    } else {
                        array[idx] = block == Blocks.AIR ? NONE_MATCH : new Single(block);
                    }
                }
            }
            boolean symm = true;
            for (int i = 0; i < 3; ++i) {
                if (!Objects.equals(array[3 * i], array[3 * i + 2])) {
                    symm = false;
                    break;
                }
            }
            // judge the optional Action
            Collection<Point> coord = new HashSet<>();
            // 发射器在中间
            if (array[7].match(Blocks.DISPENSER)) {
                if (array[4].match(Blocks.DISPENSER)) {
                    if (array[1].match(Blocks.DISPENSER)) {
                        coord.add(new Point(1, 1));
                        coord.add(new Point(1, 2));
                    } else {
                        coord.add(new Point(1, 0));
                    }
                } else {
                    coord.add(new Point(1, 1));
                }
            } else {
                coord.add(new Point(1, 2));
            }
            DispenserMultiBlockLookup lookup = new DispenserMultiBlockLookup(array, symm);
            return new MultiBlockEntry(id, array, coord, lookup, symm);
        }
    }

    static Direction[] DIR_CONSIDER =
            new Direction[] {Direction.NORTH, Direction.WEST, Direction.SOUTH, Direction.EAST};
    static Direction[] DIR_SYMM = new Direction[] {Direction.NORTH, Direction.WEST};

    public static class DispenserMultiBlockLookup {
        public BlockMatcher[] blockTypes;
        public Point dispenserPos;
        boolean symm;
        public Map<BiPredicate<Level, BlockPos>, Vec3i> predicate2LeftRightAxis = new Object2ReferenceArrayMap<>();

        public DispenserMultiBlockLookup(BlockMatcher[] blockTypes, boolean isSymm) {
            this.blockTypes = blockTypes;
            this.symm = isSymm;
            initData();
        }
        // todo fix the press chamber and the supreme core-factory bug
        private void initData() {
            for (int i = 0; i < 9; ++i) {
                if (blockTypes[i] != BlockMatcher.ANY_MATCH && blockTypes[i].match(Blocks.DISPENSER)) {
                    dispenserPos = new Point(i % 3, i / 3);
                    break;
                }
            }
            if (dispenserPos != null) {
                // has dispensor
                for (Direction dir : symm ? DIR_SYMM : DIR_CONSIDER) {
                    {
                        generatePredicate(dir.getUnitVec3i());
                    }
                }
            }
        }

        private void generatePredicate(Vec3i axis) {
            List<BiPredicate<Level, BlockPos>> listPredicates = new ArrayList<>();
            for (int i = 0; i < 9; ++i) {
                BlockMatcher matcher = blockTypes[i];
                // jump dispenser
                if (i == dispenserPos.x + dispenserPos.y * 3) continue;
                if (matcher != BlockMatcher.ANY_MATCH) {
                    int daxis = -dispenserPos.x + i % 3;
                    int dy = -dispenserPos.y + i / 3;
                    Vec3i targetPos = new Vec3i(axis.getX() * daxis, dy, axis.getZ() * daxis);
                    listPredicates.add((world, pos) -> {
                        return matcher.match(
                                world.getBlockState(pos.offset(targetPos)).getBlock());
                    });
                }
            }
            predicate2LeftRightAxis.put(
                    ((clientWorld, blockPos) -> {
                        for (var pd : listPredicates) {
                            if (!pd.test(clientWorld, blockPos)) return false;
                        }
                        return true;
                    }),
                    axis);
        }

        public Collection<MultiBlockHelper.MultiBlockLocation> lookup(Level world, BlockPos dispensorPos) {
            Collection<MultiBlockHelper.MultiBlockLocation> block = new HashSet<>();
            if (dispensorPos != null) {
                for (var pd : predicate2LeftRightAxis.entrySet()) {
                    if (pd.getKey().test(world, dispensorPos)) {
                        BlockPos pos = dispensorPos.offset(
                                -this.dispenserPos.x * pd.getValue().getX(),
                                -this.dispenserPos.y,
                                -this.dispenserPos.x * pd.getValue().getZ());
                        block.add(new MultiBlockHelper.MultiBlockLocation(pos, pd.getValue()));
                    }
                }
            }
            return block;
        }
    }
}
