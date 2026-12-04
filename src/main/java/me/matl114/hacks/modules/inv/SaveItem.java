package me.matl114.hacks.modules.inv;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.FileManager;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.file.FileStorage;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.itemdb.ItemStackData;
import net.minecraft.ChatFormatting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public class SaveItem extends BaseModule {
    public final ModulePath inventory = makePath(Configs.INV_CONFIG, "inventory");

    public SaveItem() {
        super("SaveItem");
    }

    public KeyBindRef keyBind = hotkey(inventory.add("save-slot-item"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asHandler(this::saveItem))
            .build();

    private boolean loaded = false;
    Map<String, ItemStackData> savedItemDataMap = new LinkedHashMap<>();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseLoad(), (ev) -> {
            onLoad();
        });
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseSave(), (ev) -> {
            onSave();
        });
        registerListener(InvTasks.getCustomItemDatabase().getItemDataBaseUnload(), (ev) -> {
            onUnload();
        });
    }

    public boolean ensureLoad() {
        if (!loaded) {
            return InvTasks.getCustomItemDatabase().checkAccess();
        }
        return true;
    }

    public static final String SAVE_PATH = "saved-items.nbt";

    public Codec<Map<String, ItemStackData>> mapCodec = Codec.list(Codec.STRING)
            .xmap(
                    lst -> (Map<String, ItemStackData>) lst.stream()
                            .collect(Collectors.toMap(
                                    Function.identity(),
                                    InvTasks.getCustomItemDatabase()::getDataFromCodecId,
                                    (k, v) -> v,
                                    LinkedHashMap::new)),
                    mp -> mp.keySet().stream().toList())
            .optionalFieldOf("saved-ids", Map.of())
            .codec();
    boolean dirty = false;

    private Map<String, ItemStackData> loadMap() {
        FileManager fileManager = FileManager.getInstance();
        FileStorage storage = fileManager.getRecipeDatabaseStorage(SAVE_PATH);
        if (storage.getFile().exists()) {
            return storage.readOrThrow(mapCodec);
        }
        return Map.of();
    }

    public void onLoad() {
        try {
            savedItemDataMap.clear();
            Map<String, ItemStackData> itemDataMap = loadMap();
            savedItemDataMap.putAll(itemDataMap);
            dirty = false;
        } catch (Throwable e) {
            Debug.info(e);
        }
        loaded = true;
    }

    public void onSave() {

        if (dirty) {
            dirty = false;
            try {
                Map<String, ItemStackData> snapshot = new LinkedHashMap<>(savedItemDataMap);
                CompletableFuture.runAsync(() -> {
                    try {
                        FileStorage storage = FileManager.getInstance().getRecipeDatabaseStorage(SAVE_PATH);
                        storage.write(mapCodec, snapshot).getOrThrow();
                        storage.write();
                    } catch (Throwable e) {
                        Debug.info(e);
                    }
                });
            } catch (Throwable e) {
                Debug.info("序列化SavedItems数据失败, 错误:");
                Debug.info(e);
            }
        }
    }

    public void onUnload() {
        loaded = false;
    }

    public boolean saveItem() {
        LocalPlayer player = mc.player;
        if (player == null) return false;

        ItemStack heldItem = ScreenUtils.getSelectingOrHandItem();
        if (ensureLoad()) {
            if (heldItem != null && !heldItem.isEmpty()) {
                addSaveItem(heldItem);
                return true;
            } else if (heldItem != null) {
                Debug.chat(Component.translatable("message.module.save-item.cannot-save-empty")
                        .withStyle(ChatFormatting.RED));
            }
        } else {
            Debug.chat(Component.translatable("message.module.save-item.database-loading"));
        }

        return false;
    }

    public void addSaveItem(ItemStack item) {
        ensureLoad();
        Pair<String, ItemStackData> dataPair = InvTasks.getCustomItemDatabase().getOrRegisterItem(item);
        if (savedItemDataMap.containsKey(dataPair.getFirst())) {
            Debug.chat(
                    Component.translatable("message.module.save-item.already-saved").withStyle(ChatFormatting.YELLOW));
        } else {
            savedItemDataMap.put(dataPair.getFirst(), dataPair.getSecond());
            dirty = true;
            Debug.chat(Component.translatable("message.module.save-item.saved").withStyle(ChatFormatting.GREEN));
        }
    }

    public void removeSavedItem(ItemStack item) {
        ensureLoad();
        String id = InvTasks.getCustomItemDatabase().getItemIdOrNull(item);
        if (id != null && savedItemDataMap.remove(id) != null) {
            dirty = true;
            Debug.chat(Component.translatable("message.module.save-item.removed").withStyle(ChatFormatting.GREEN));
        }
    }

    public Map<String, ItemStackData> getSavedItemDataMap() {
        ensureLoad();
        return Collections.unmodifiableMap(savedItemDataMap);
    }
}
