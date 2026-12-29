package me.matl114.hacks.modules.inv;

import java.util.List;
import java.util.function.Consumer;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.interact.ContainerPlaceManager;
import me.matl114.hacks.utils.interact.EnderChestContainerPlaceManager;
import me.matl114.hacks.utils.interact.ShulkerBoxContainerPlaceManager;
import me.matl114.hacks.utils.interact.WorkStationPlaceManager;
import me.matl114.managers.Configs;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.ScreenUtils;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.ShulkerBoxBlock;

public class AutoOpenScreen extends BaseModule {
    public static AutoOpenScreen INSTANCE;

    private final WorkStationPlaceManager craftingTableManager = WorkStationPlaceManager.craftingTable();
    private final WorkStationPlaceManager anvilManager = WorkStationPlaceManager.anvil();
    private final EnderChestContainerPlaceManager enderChestManager = new EnderChestContainerPlaceManager();
    private final ShulkerBoxContainerPlaceManager shulkerBoxManager = new ShulkerBoxContainerPlaceManager();

    public AutoOpenScreen() {
        super("AutoScreen");
        INSTANCE = this;
    }

    public final ModulePath autoOpenRoot = makePath(Configs.INV_CONFIG, "auto-inv.auto-open-screen");

    public final KeyBindRef hotkeyCraftingTable = hotkey(autoOpenRoot.add("auto-crafting-table"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asHandler(this::requestCraftingTable))
            .build();

    public final KeyBindRef hotkeyAnvil = hotkey(autoOpenRoot.add("auto-anvil"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asHandler(this::requestAnvil))
            .build();

    public final KeyBindRef hotkeyEnderChest = hotkey(autoOpenRoot.add("auto-ender-chest"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asHandler(this::requestEnderChest))
            .build();

    public final KeyBindRef hotkeyPlaceShulker = hotkey(autoOpenRoot.add("auto-place-shulker"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asHandler(this::requestSelectedShulker))
            .build();

    public WorkStationPlaceManager getCraftingTableManager() {
        return craftingTableManager;
    }

    public WorkStationPlaceManager getAnvilManager() {
        return anvilManager;
    }

    public EnderChestContainerPlaceManager getEnderChestManager() {
        return enderChestManager;
    }

    public ShulkerBoxContainerPlaceManager getShulkerBoxManager() {
        return shulkerBoxManager;
    }

    public boolean requestCraftingTable() {
        if (checkNull()) return false;
        craftingTableManager.placeOrOpen(false, null, null, null);
        return true;
    }

    public boolean requestAnvil() {
        if (checkNull()) return false;
        anvilManager.placeOrOpen(false, null, null, null);
        return true;
    }

    public boolean requestEnderChest() {
        if (checkNull()) return false;
        enderChestManager.placeOrOpen(false, null, null, null);
        return true;
    }

    public boolean requestSelectedShulker() {
        if (checkNull()) return false;
        Slot slot = ScreenUtils.getSelectingOrHandSlot();
        if (slot == null
                || !(slot.getItem().getItem() instanceof BlockItem blockItem)
                || !(blockItem.getBlock() instanceof ShulkerBoxBlock)) return false;
        shulkerBoxManager.requestPlace(slot, false, null, null, null);
        return true;
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-block.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(Listener.getPlayerRespawnPoint(), this::clearAll);
        registerListener(Listener.getServerLeavePoint(), this::clearAll);
    }

    private List<ContainerPlaceManager> getContainerPlaceManagers() {
        return List.of(craftingTableManager, anvilManager, enderChestManager, shulkerBoxManager);
    }

    public void onPreInputEvent() {
        if (checkNull()) return;

        for (ContainerPlaceManager manager : getContainerPlaceManagers()) {
            boolean busy = false;
            for (ContainerPlaceManager manager2 : getContainerPlaceManagers()) {
                busy |= manager2.isWaitingOpen();
            }
            manager.tick(busy);
        }
    }

    public void clearAll() {
        craftingTableManager.clear();
        anvilManager.clear();
        enderChestManager.clear();
        shulkerBoxManager.clear();
    }
}
