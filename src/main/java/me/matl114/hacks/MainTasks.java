package me.matl114.hacks;

import me.matl114.hacks.modules.resources.CustomResources;
import me.matl114.hacks.modules.task.ConnectionProxy;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.task.PacketOrderManager;
import me.matl114.hacks.modules.task.PostManager;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.ClientUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.Getter;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleEntry;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ModuleManager;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.task.*;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.utils.*;
import net.minecraft.ChatFormatting;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundEditBookPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

public class MainTasks {
    public static void init() {}

    private static final Minecraft mc = Minecraft.getInstance();

    public static List<String> getSpecialTaskName() {
        return List.of(
                "xray_demo",
                "writable_book_generate",
                "strider_fix",
                "client_crash",
                "client_lite_crash",
                "check_translation_key",
                "show_window");
    }

    public static void runSpecialTask(String taskId, String[] args) {
        try {
            switch (taskId) {
                case "xray_demo" -> {
                    int a = Integer.parseInt(args[0]);
                    int b = Integer.parseInt(args[1]);
                    int c = Integer.parseInt(args[2]);
                }
                case "writable_book_generate" -> {
                    generateWritableBookContent(args);
                }
                case "strider_fix" -> {
                    versionedStriderFix(args);
                }
                case "client_crash" -> {
                    clientCrash(args);
                }
                case "client_lite_crash" -> {
                    clientLiteCrash(args);
                }
                case "check_translation_key" -> {
                    checkTranslationKey(args);
                }
                case "show_window" -> {
                    showWindows(args);
                }
            }
        } catch (Throwable e) {
            Debug.info(e);
        }
    }

    public static void generateWritableBookContent(String[] args) {
        if (mc.player != null) {
            if (mc.player.getMainHandItem().getItem() == Items.WRITABLE_BOOK) {
                Debug.chat("生成了书内容");
                if (!(ClientUtils.getScreen(mc) instanceof BookEditScreen)) {

                    InteractionTasks.interactItem(InteractionHand.MAIN_HAND, true, true);
                }
                int nCopies;
                if (args.length >= 1) {
                    nCopies = Integer.parseInt(args[0]);
                } else {
                    nCopies = 100;
                }
                int len;
                if (args.length >= 2) {
                    len = Integer.parseInt(args[1]);
                } else {
                    len = 250;
                }
                String generatedContent = "2222" + ("锟斤拷".repeat(len));
                mc.getConnection()
                        .send(new ServerboundEditBookPacket(
                                InventoryUtils.getSelectedSlot(),
                                Collections.nCopies(nCopies, generatedContent),
                                Optional.empty()));
            } else {
                Debug.chat("手持物品不是书");
            }
        }
    }

    public static void versionedStriderFix(String[] args) {
        // no version problem now
    }

    // store the crash exception

    public static void clientCrash(String[] args) {
        Tasks.scheduleDelayed(
                () -> {
                    mc.level = null;
                    throw new ReportedException(new CrashReport("test crash", new NullPointerException()));
                },
                1);
    }

    public static void clientLiteCrash(String[] args) {
        Tasks.scheduleDelayed(
                () -> {
                    throw new ReportedException(new CrashReport("test crash", new NullPointerException()));
                },
                1);
    }

    public static void checkTranslationKey(String[] args) {
        Set<String> checkedKeys = new LinkedHashSet<>();
        List<String> missingKeys = new ArrayList<>();
        int wrapperConfigCount = 0;
        int moduleEntryCount = 0;
        int configEnumCount = 0;
        int clickGuiModuleNameCount = 0;
        int configIndexCount = 0;

        for (ModuleGroup group : HackModules.getModuleGroups()) {
            for (BaseModule module : group.getModules()) {
                for (var configWrapper : module.getEditableConfig()) {
                    if (configWrapper.experimental()) {
                        continue;
                    }
                    ++wrapperConfigCount;
                    checkTranslationKey(configWrapper.keyName(), checkedKeys, missingKeys);
                }
                for (ModuleEntry entry : module.getModuleEntries().toList()) {
                    ++moduleEntryCount;
                    checkTranslationKey(entry.getTranslationKey(), checkedKeys, missingKeys);
                }
                ++clickGuiModuleNameCount;
                if (module.hasEditableConfig()) {
                    checkTranslationText(MainTasks.clickGui.getModuleName(module), checkedKeys, missingKeys);
                }
            }
        }

        for (var enumGroup : ConfigEnum.registeredConfigs.values()) {
            for (ConfigEnum configEnum : enumGroup.values()) {
                ++configEnumCount;
                checkTranslationText(configEnum.getDisplay(), checkedKeys, missingKeys);
            }
        }

        for (Config config : Config.REGISTRY) {
            Set<String> indexes = new LinkedHashSet<>();
            for (String path : config.getVisiblePaths()) {
                String[] cut = Config.cutToPath(path);
                if (cut.length > 0) {
                    indexes.add(cut[0]);
                }
                if (cut.length > 1) {
                    indexes.add(joinPath(cut, cut.length - 1));
                }
            }
            for (String index : indexes) {
                ++configIndexCount;
                checkTranslationKey("config.index." + index, checkedKeys, missingKeys);
            }
        }

        if (missingKeys.isEmpty()) {
            Debug.chat(Component.literal("翻译检查完成，WrapperConfig=" + wrapperConfigCount + "，快捷键入口=" + moduleEntryCount
                            + "，ConfigEnum=" + configEnumCount + "，ClickGui模块名=" + clickGuiModuleNameCount
                            + "，config.index=" + configIndexCount + "，未发现缺失翻译")
                    .withStyle(ChatFormatting.GREEN));
            return;
        }
        Debug.chat(Component.literal("翻译检查完成，WrapperConfig=" + wrapperConfigCount + "，快捷键入口=" + moduleEntryCount
                        + "，ConfigEnum=" + configEnumCount + "，ClickGui模块名=" + clickGuiModuleNameCount
                        + "，config.index=" + configIndexCount + "，共发现缺失翻译 " + missingKeys.size() + " 个")
                .withStyle(ChatFormatting.YELLOW));
        for (String key : missingKeys) {
            Debug.chat(Component.literal(" - " + key).withStyle(ChatFormatting.RED));
        }
    }

    private static void checkTranslationText(Component text, Set<String> checkedKeys, List<String> missingKeys) {
        if (text instanceof MutableComponent mutableText
                && mutableText.getContents() instanceof TranslatableContents translatableTextContent) {
            checkTranslationKey(translatableTextContent.getKey(), checkedKeys, missingKeys);
        }
    }

    private static void checkTranslationKey(String translationKey, Set<String> checkedKeys, List<String> missingKeys) {
        if (translationKey == null || translationKey.isEmpty() || !checkedKeys.add(translationKey)) {
            return;
        }
        if (!ChatUtils.hasTranslation(translationKey)) {
            missingKeys.add(translationKey);
            Debug.info("Missing translation key for", translationKey);
        }
    }

    private static String joinPath(String[] path, int length) {
        if (length <= 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder(path[0]);
        for (int i = 1; i < length; ++i) {
            builder.append('.').append(path[i]);
        }
        return builder.toString();
    }

    public static void showWindows(String[] args) {
        // WindowUtils.createNotificationWindow("test1", "test2");
        //        WindowUtils.createNotificationTrayWindow("test1", "test2");
        // WindowUtils.createScriptNotificationWindow("test3", "test4");
    }

    public static void fillFakeSubChunkWithStone() {}

    public static void openConfigScreen() {
        ClickGui.INSTANCE.openConfigScreen();
    }

    public static void openConfigScreen(Config config) {
        ClickGui.INSTANCE.openConfigScreen(config);
    }

    public static void openModuleScreen(BaseModule module) {
        clickGui.openConfigurateScreen(module);
    }

    public static final Component QUITTING_MULTIPLAYER_TEXT = Component.translatable("multiplayer.status.quitting");

    public static void scheduleDisconnect() {
        Tasks.scheduleDelayed(MainTasks::disconnectImmediately, 0);
    }

    public static void disconnectImmediately() {
        disconnect();
        if (Listener.getClientConnection() != null
                && Listener.getClientConnection().isConnected()) {
            Listener.getClientConnection().disconnect(QUITTING_MULTIPLAYER_TEXT);
        }
    }

    public static void disconnect() {
        if (mc.level != null) {
            mc.level.disconnect(QUITTING_MULTIPLAYER_TEXT);
        }
        mc.disconnect(new ProgressScreen(true), false);

        TitleScreen titleScreen = new TitleScreen();
        ClientUtils.setScreen(mc, new JoinMultiplayerScreen(titleScreen));
    }

    @Getter
    private static final ModuleGroup moduleManager = new ModuleGroup("Tasks");

    @Getter
    private static ModuleSettings moduleSettings;

    @Getter
    private static BuiltInCommand builtInCommand;

    @Getter
    private static ConfigPreset configPreset;

    @Getter
    private static ClickGui clickGui;

    @Getter
    private static HotkeyList hotkey;

    @Getter
    private static TextFont textFont;

    @Getter
    private static CustomResources customResources;

    @Getter
    private static ConfigManager configManager;

    @Getter
    private static BindCommand bindCommand;

    @Getter
    private static EventCommand eventCommand;

    @Getter
    private static ServerStorage serverStorage;

    @Getter
    private static ServerFeature serverFeature;

    @Getter
    private static MovementManager movementManager;

    @Getter
    private static PostManager postManager;

    @Getter
    private static DisablerManager disablerManager;

    @Getter
    private static PacketOrderManager packetOrderManager;

    @Getter
    private static ConnectionProxy connectionProxy;

    @Getter
    public static IQBoost iqBoost;

    private static void initModule(ModuleManager m) {
        moduleSettings = new ModuleSettings().register(m);
        builtInCommand = new BuiltInCommand().register(m);
        configPreset = new ConfigPreset().register(m);
        clickGui = new ClickGui().register(m);
        hotkey = new HotkeyList().register(m);
        textFont = new TextFont().register(m);
        customResources = new CustomResources().register(m);
        configManager = new ConfigManager().register(m);
        bindCommand = new BindCommand().register(m);
        eventCommand = new EventCommand().register(m);
        serverStorage = new ServerStorage().register(m);
        serverFeature = new ServerFeature().register(m);
        movementManager = new MovementManager().register(m);
        postManager = new PostManager().register(m);
        disablerManager = new DisablerManager().register(m);
        packetOrderManager = new PacketOrderManager().register(m);
        connectionProxy = new ConnectionProxy().register(m);
        iqBoost = new IQBoost().register(m);
    }

    // TODO: add entity inspect in info command
    //
    static {
        // initialize config
        NBTTypes.init();
        moduleManager.registerFactories(MainTasks::initModule);
        HackModules.registerModuleGroup(moduleManager);
        MineTasks.init();
        WorldTasks.init();
        ChatTasks.init();
        RenderTasks.init();
        InvTasks.init();
        CombatTasks.init();
        MovTasks.init();
        InteractionTasks.init();
        SurvivalTasks.init();
        SlimefunTasks.init();
        ResourceTasks.init();
        ExtraTasks.init();
    }
}
