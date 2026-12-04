package me.matl114.hacks.utils.resource;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import me.matl114.SlimefunHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
//#if MC >= 260300
//$$ import net.minecraft.server.packs.PackMetadataResources;
//#endif
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.world.flag.FeatureFlagSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Supplies the on-disk SlimefunHelper resource root as a vanilla pack. */
public final class LocalAssetsResourcePackProvider implements RepositorySource {
    public static final String PACK_ID = "slimefunhelper-local-assets";
    private static final String DEFAULT_NAMESPACE = SlimefunHelper.MOD_ID;
    private static final Logger LOGGER = LoggerFactory.getLogger(LocalAssetsResourcePackProvider.class);
    /**
     * required=true：里面放的是模组运行需要的模型与贴图，不能被玩家在资源包界面关掉。
     * fixedPosition=true：位置固定在最底层，玩家拖动其它资源包时不会挤掉它的优先级。
     */
    private static final PackSelectionConfig SELECTION =
            new PackSelectionConfig(true, Pack.Position.BOTTOM, true);
    private final Path root;

    public LocalAssetsResourcePackProvider(Path gameDirectory) {
        // 根目录挂在模组自己的名字下，与存档、配置分开放，卸载时整个目录可以一并删掉。
        this.root = gameDirectory.resolve(SlimefunHelper.MOD_ID);
    }

    @Override
    public void loadPacks(Consumer<Pack> packConsumer) {
        Path assetsRoot = root.resolve(PackType.CLIENT_RESOURCES.getDirectory());
        try {
            Files.createDirectories(assetsRoot);
        } catch (IOException exception) {
            LOGGER.warn("Unable to create local resource directory {}", root, exception);
            // 目录建不出来时注册上去也没有资源可取，反而会让每次重载都刷失败日志。
            return;
        }
        copyBundledCustomAssets(assetsRoot);

        PackLocationInfo info = new PackLocationInfo(
                PACK_ID, Component.literal("SlimefunHelper local assets"), PackSource.DEFAULT, Optional.empty());
        // 26.3 把资源包拆成「元数据」与「按 overlays 展开的资源流」两条通道，供应商接口的方法因此不同，
        // 这里按版本各写一份实现；两种实现取的都是同一份目录内容。
        //#if MC >= 260300
        //$$ Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
        //$$     @Override
        //$$     public PackMetadataResources openMetadata(PackLocationInfo ignored) {
        //$$         return new PathPackResources(info, root);
        //$$     }
        //$$
        //$$     @Override
        //$$     public Stream<PackResources> openResources(PackLocationInfo ignored, Pack.Metadata ignoredMetadata) {
        //$$         return Stream.of(new PathPackResources(info, root));
        //$$     }
        //$$ };
        //#else
        Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo ignored) {
                // PathPackResources 把传入目录当作资源包根目录，自己再拼 assets/ 或 data/，所以给的是 root 而不是 assetsRoot。
                return new PathPackResources(info, root);
            }

            @Override
            public PackResources openFull(PackLocationInfo ignored, Pack.Metadata ignoredMetadata) {
                // 本地目录没有 overlays，完整打开与打开主资源是同一份内容。
                return openPrimary(info);
            }
        };
        //#endif
        // 首次启动时目录里还没有 pack.mcmeta，元数据只能由代码给出，不能指望从磁盘读。
        Pack.Metadata metadata = new Pack.Metadata(
                Component.literal("Files in the Minecraft game directory"),
                PackCompatibility.COMPATIBLE,
                FeatureFlagSet.of(),
                List.of());
        packConsumer.accept(new Pack(info, supplier, metadata, SELECTION));
    }

    private static void copyBundledCustomAssets(Path assetsRoot) {
        FabricLoader.getInstance().getModContainer(DEFAULT_NAMESPACE).ifPresent(container -> {
            for (Path modRoot : container.getRootPaths()) {
                Path bundledAssets = modRoot.resolve("assets").resolve(DEFAULT_NAMESPACE);
                if (!Files.isDirectory(bundledAssets)) continue;
                try (var categories = Files.list(bundledAssets)) {
                    for (Path category : categories.filter(Files::isDirectory).toList()) {
                        Path custom = category.resolve("custom");
                        if (!Files.isDirectory(custom)) continue;
                        try (var files = Files.walk(custom)) {
                            for (Path source :
                                    files.filter(Files::isRegularFile).toList()) {
                                Path destination = assetsRoot
                                        .resolve(DEFAULT_NAMESPACE)
                                        .resolve(category.getFileName().toString())
                                        .resolve("custom")
                                        .resolve(custom.relativize(source).toString());
                                try {
                                    Files.createDirectories(destination.getParent());
                                    Files.copy(source, destination);
                                } catch (FileAlreadyExistsException ignored) {
                                    // 玩家自己放的同名资源优先，内置资源不覆盖它。
                                } catch (IOException exception) {
                                    LOGGER.warn(
                                            "Unable to copy bundled asset {} to {}", source, destination, exception);
                                }
                            }
                        }
                    }
                } catch (IOException exception) {
                    LOGGER.warn("Unable to inspect bundled assets in {}", bundledAssets, exception);
                }
            }
        });
    }
}
