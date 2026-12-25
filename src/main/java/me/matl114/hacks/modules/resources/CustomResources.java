package me.matl114.hacks.modules.resources;

//#if MC >= 260300
//$$ import com.mojang.blaze3d.Blaze3D;
//#endif
import com.mojang.blaze3d.audio.Channel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import me.matl114.SlimefunHelper;
import me.matl114.events.RenderListener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.utils.config.AssetPath;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.commandGroup.AbstractMainCommand;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import net.minecraft.ChatFormatting;
import net.minecraft.IdentifierException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CustomResources extends BaseModule {
    private static final Logger LOGGER = LoggerFactory.getLogger(CustomResources.class);
    private static final Set<Identifier> LOGGED_PRELOADS = ConcurrentHashMap.newKeySet();
    private static final Set<Identifier> LOGGED_FAILURES = ConcurrentHashMap.newKeySet();
    private static final Set<Identifier> LOGGED_MISSING = ConcurrentHashMap.newKeySet();

    // Set this when the separate resource repository is created.
    private static final String GITHUB_REPOSITORY_URL = "";
    private static final String GITHUB_REPOSITORY_BRANCH = "main";

    public static CustomResources INSTANCE;

    public CustomResources() {
        super("Resources");
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(RenderListener.getSoundApply(), this::onSoundManagerReload);
        registerAsSubCommand("assets", AssetsCommand::new);
    }

    public Path getAssetsDirectory() {
        return AssetPath.assetsRoot();
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        Path assetsDirectory = getAssetsDirectory();
        try {
            Files.createDirectories(assetsDirectory);
        } catch (IOException exception) {
            Debug.chat(Component.literal("Unable to show SlimefunHelper assets tree: " + exception.getMessage())
                    .withStyle(ChatFormatting.RED));
            return;
        }
        acceptor.accept(factory.createFileTree(assetsDirectory.toFile(), 0, dblank, dx, 240));
    }

    /** Preloads any resource the active Minecraft sound loader can decode. */
    public static boolean preloadSound(AssetPath asset) {
        return preloadSound(asset, null);
    }

    public static boolean preloadSound(AssetPath asset, Consumer<Throwable> onLoadFailure) {
        if (asset == null || asset.isEmpty()) return false;

        Identifier fileId = asset.id();
        Minecraft client = Minecraft.getInstance();
        var resource = client.getResourceManager().getResource(fileId);
        if (resource.isEmpty()) {
            if (LOGGED_MISSING.add(fileId)) {
                LOGGER.warn("Audio resource {} is not present in the active resource manager", fileId);
            }
            return false;
        }

        SoundManager soundManager = client.getSoundManager();
        soundManager.soundCache.put(fileId, resource.get());
        var loader = soundManager.soundEngine.soundBuffers;
        loader.getCompleteBuffer(fileId).whenComplete((sound, error) -> {
            if (error == null) {
                if (LOGGED_PRELOADS.add(fileId)) {
                    LOGGER.info("Preloaded audio resource {}", fileId);
                }
                return;
            }

            Throwable cause = unwrap(error);
            if (LOGGED_FAILURES.add(fileId)) {
                LOGGER.warn("Unable to decode audio resource {} (unsupported or invalid audio format)", fileId, cause);
            }
            if (onLoadFailure != null) {
                client.execute(() -> onLoadFailure.accept(cause));
            }
        });
        return true;
    }

    /** Plays a resource using its full identifier as the sound location, regardless of its path or suffix. */
    public static boolean playSound(AssetPath asset) {
        return playSound(asset, null);
    }

    public static boolean playSound(AssetPath asset, Consumer<Throwable> onLoadFailure) {
        return playSoundInstance(asset, onLoadFailure) != null;
    }

    public static SoundInstance playSoundInstance(AssetPath asset, Consumer<Throwable> onLoadFailure) {
        if (!preloadSound(asset, onLoadFailure)) return null;
        Minecraft client = Minecraft.getInstance();
        AssetSoundInstance sound = new AssetSoundInstance(asset.id(), false, false);
        client.getSoundManager().play(sound);
        return sound;
    }

    public static SoundInstance playStreamingLoop(AssetPath asset) {
        if (asset == null || asset.isEmpty()) return null;
        Minecraft client = Minecraft.getInstance();
        var resource = client.getResourceManager().getResource(asset.id());
        if (resource.isEmpty()) {
            if (LOGGED_MISSING.add(asset.id())) {
                LOGGER.warn("Audio resource {} is not present in the active resource manager", asset.id());
            }
            return null;
        }

        client.getSoundManager().soundCache.put(asset.id(), resource.get());
        AssetSoundInstance sound = new AssetSoundInstance(asset.id(), true, true);
        client.getSoundManager().play(sound);
        return sound;
    }

    /** Stops only this playback instance. */
    public static void stopSound(SoundInstance sound) {
        if (sound == null) return;
        var soundManager = Minecraft.getInstance().getSoundManager();
        var soundEngine = soundManager.soundEngine;
        soundEngine.queuedSounds.remove(sound);
        soundManager.stop(sound);
    }

    public static boolean isPlayingOrScheduled(SoundInstance sound) {
        if (sound == null) return false;
        var soundManager = Minecraft.getInstance().getSoundManager();
        var soundEngine = soundManager.soundEngine;
        return soundManager.isActive(sound) || soundEngine.queuedSounds.containsKey(sound);
    }

    public static void pauseSound(SoundInstance sound) {
        if (sound == null) return;
        var soundManager = Minecraft.getInstance().getSoundManager();
        var soundEngine = soundManager.soundEngine;
        var handle = soundEngine.instanceToChannel.get(sound);
        if (handle != null) handle.execute(Channel::pause);
    }

    public static void resumeSound(SoundInstance sound) {
        if (sound == null) return;
        var soundManager = Minecraft.getInstance().getSoundManager();
        var soundEngine = soundManager.soundEngine;
        var handle = soundEngine.instanceToChannel.get(sound);
        if (handle != null) handle.execute(Channel::unpause);
    }

    public void onSoundManagerReload() {
        LOGGED_PRELOADS.clear();
        LOGGED_FAILURES.clear();
        LOGGED_MISSING.clear();
    }

    private void playSoundCommand(String input) {
        try {
            Identifier id = input.contains(":")
                    ? Identifier.parse(input)
                    : Identifier.fromNamespaceAndPath(SlimefunHelper.MOD_ID, input);
            if (playSound(
                    new AssetPath(id),
                    error -> Debug.chat(Component.literal("Unable to play audio resource " + id + ": " + error.getMessage())
                            .withStyle(ChatFormatting.RED)))) {
                Debug.chat(Component.literal("Queued audio resource " + id).withStyle(ChatFormatting.GREEN));
            } else {
                Debug.chat(Component.literal("Audio resource is empty or missing: " + id)
                        .withStyle(ChatFormatting.RED));
            }
        } catch (IllegalArgumentException | IdentifierException exception) {
            Debug.chat(Component.literal("Invalid local sound path: " + input).withStyle(ChatFormatting.RED));
        }
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static final class AssetSoundInstance extends AbstractSoundInstance {
        private final WeighedSoundEvents soundSet;

        private AssetSoundInstance(Identifier resourceId, boolean streamed, boolean repeat) {
            super(resourceId, SoundSource.MASTER, SoundInstance.createUnseededRandom());
            this.volume = 0.25F;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.relative = true;
            this.looping = repeat;

            Sound assetSound = new AssetSound(resourceId, streamed);
            this.sound = assetSound;
            //#if MC >= 260400
            //$$ this.soundSet = new WeighedSoundEvents(null);
            //#else
            this.soundSet = new WeighedSoundEvents(resourceId, null);
            //#endif
            this.soundSet.addSound(assetSound);
        }

        //#if MC >= 260400
        //$$ @Override
        //$$ public boolean resolveAndSelectSound(SoundManager soundManager) {
        //$$     this.soundEvent = soundSet;
        //$$     this.sound = soundSet.getSound(random);
        //$$     return true;
        //$$ }
        //#elseif MC >= 260300
        //$$ @Override
        //$$ public WeighedSoundEvents getOrResolve(SoundManager soundManager) {
        //$$     this.soundEvent = soundSet;
        //$$     return soundSet;
        //$$ }
        //#else
        @Override
        public WeighedSoundEvents resolve(SoundManager soundManager) {
            return soundSet;
        }
        //#endif
    }

    private static final class AssetSound extends Sound {
        private final Identifier resourceId;

        private AssetSound(Identifier resourceId, boolean streamed) {
            super(
                    resourceId,
                    ConstantFloat.of(1.0F),
                    ConstantFloat.of(1.0F),
                    1,
                    Sound.Type.FILE,
                    streamed,
                    false,
                    16);
            this.resourceId = resourceId;
        }

        @Override
        public Identifier getLocation() {
            return resourceId;
        }
    }

    private void openAssetsFolder() {
        Path assetsDirectory = getAssetsDirectory();
        try {
            Files.createDirectories(assetsDirectory);
            //#if MC >= 260300
            //$$ Blaze3D.openPath(assetsDirectory);
            //#else
            Util.getPlatform().openPath(assetsDirectory);
            //#endif
            Debug.chat(Component.literal("Opened SlimefunHelper assets folder").withStyle(ChatFormatting.GREEN));
        } catch (IOException exception) {
            Debug.chat(Component.literal("Unable to open SlimefunHelper assets folder: " + exception.getMessage())
                    .withStyle(ChatFormatting.RED));
        }
    }

    private final class AssetsCommand extends AbstractMainCommand {
        private final TreeSubCommand main = mainBuilder().name("").build();

        {
            main.subBuilder(SubCommand.taskBuilder())
                    .name("openfolder")
                    .post(command -> command.executor(CommandContext.run(CustomResources.this::openAssetsFolder)))
                    .complete()
                    .subBuilder(SubCommand.taskBuilder())
                    .name("reload")
                    .post(command -> command.executor(CommandContext.run(CustomResources.this::reloadAssets)))
                    .complete()
                    .subBuilder(SubCommand.taskBuilder())
                    .name("play")
                    .arg(SimpleCommandArgs.argumentBuilder().name("path").build())
                    .post(command -> command.executor(CommandContext.run(
                            args -> CustomResources.this.playSoundCommand(args.nextNonnullString()))))
                    .complete();
        }
    }

    private void reloadAssets() {
        Minecraft.getInstance().reloadResourcePacks();
    }
}
