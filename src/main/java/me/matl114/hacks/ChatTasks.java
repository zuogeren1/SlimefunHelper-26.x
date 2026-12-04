package me.matl114.hacks;

import lombok.Getter;
import me.matl114.hacks.api.*;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.chat.*;
import me.matl114.hacks.modules.task.BuiltInCommand;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.managers.Tasks;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.*;
import me.matl114.utils.*;
import me.matl114.utils.algorithms.LimitedSpeedExecutor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public class ChatTasks {
    public static void init() {}

    @Getter
    @ApiMethod
    public static final ModuleGroup moduleManager = new ModuleGroup("Chat");

    @Getter
    private static ChatExtra chatExtra;

    @Getter
    private static ChatTools chatTools;

    @Getter
    private static ClientSideCommand clientSideCommand;

    @Getter
    private static ChatCombine chatCombine;

    @Getter
    private static InGuiChatBox inGuiChatBox;

    @Getter
    private static EncryptChat encryptChat;

    @Getter
    private static PlayerChat playerChat;

    @Getter
    private static RemoteCommand remoteCommand;

    @Getter
    private static ChatSpamFix chatSpamFix;

    private static void initModules(ModuleManager m) {
        chatExtra = new ChatExtra().register(m);

        chatTools = new ChatTools().register(m);

        clientSideCommand = new ClientSideCommand().register(m);

        chatCombine = new ChatCombine().register(m);
        inGuiChatBox = new InGuiChatBox().register(m);

        encryptChat = new EncryptChat().register(m);

        remoteCommand = new RemoteCommand().register(m);

        playerChat = new PlayerChat().register(m);

        chatSpamFix = new ChatSpamFix().register(m);
    }

    static {
        moduleManager.registerFactories(ChatTasks::initModules);
        HackModules.registerModuleGroup(moduleManager);
    }
    // ========================================== utilities ========================================
    private static final Minecraft mc = Minecraft.getInstance();

    @ApiMethod
    public static MutableComponent createCallbackText(Runnable callback) {
        return createCallbackText(Component.translatable("widget.chat.callback.confirm"), callback);
    }

    @ApiMethod
    public static MutableComponent createCallbackText(MutableComponent text, Runnable callback) {
        return text.withStyle(style ->
                style.withClickEvent(createCallbackClickAction(callback)).applyFormat(ChatFormatting.GREEN));
    }

    @ApiMethod
    public static ClickEvent createCallbackClickAction(Runnable callback) {
        return ChatUtils.getRunCommand(
                MainCommand.getMainCommandPrefix() + "callback " + createCallbackSession(callback));
    }

    @ApiMethod
    public static int createCallbackSession(Runnable callback) {
        return BuiltInCommand.createCallbackSession(callback);
    }

    // modified from @ChatScreen.class
    public static void sayMessage(String chatText, boolean addToHistory) {
        if (Minecraft.getInstance().player != null && Minecraft.getInstance().player.connection != null) {
            chatText = getChatExtra().normalizeSendText(chatText);
            // in world
            if (addToHistory) {
                ClientUtils.getChat().addRecentChat(chatText);
            }
            if (chatText.startsWith("/")) {
                Minecraft.getInstance().player.connection.sendCommand(chatText.substring(1));
            } else {
                Minecraft.getInstance().player.connection.sendChat(chatText);
            }
        }
    }

    @ApiMethod
    public static boolean sendRemoteCommand(String command) {
        return remoteCommand != null && remoteCommand.sendRemoteCommand(command);
    }

    @Getter
    private static final LimitedSpeedExecutor chatExecutor = new LimitedSpeedExecutor(new DoubleRef(5));

    public static void sendDelayChatMessage(Component text) {
        chatExecutor.addDelayedExecuteTask(() -> ClientUtils.getChat(mc).addClientSystemMessage(text));
    }

    static {
        Tasks.registerGameTask(player -> {
            chatExecutor.reset();
        });
    }
}
