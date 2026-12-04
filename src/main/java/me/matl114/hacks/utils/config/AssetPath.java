package me.matl114.hacks.utils.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import me.matl114.SlimefunHelper;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.complex.file.FileSelectWidget;
import me.matl114.gui.elements.IconElement;
import me.matl114.gui.presets.single.CenterScreen;
import me.matl114.managers.config.NBTParsable;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.config.Ref;
import me.matl114.managers.config.StringRef;
import me.matl114.plugins.internal.MainPlugin;
import me.matl114.utils.config.WrapperFactory;
import me.matl114.utils.config.kv.TypeConvertAttrKeyValue;
import net.minecraft.IdentifierException;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** Resource identifier backed by a file in the local assets directory. */
public record AssetPath(Identifier id) implements NBTParsable<AssetPath> {
    public static final AssetPath EMPTY = new AssetPath(Identifier.fromNamespaceAndPath(SlimefunHelper.MOD_ID, ""));
    public static final NBTType<AssetPath> TYPE = NBTTypes.createComapFlatMap(
            "assetpath", NBTTypes.IDENTIFIER_TYPE, WrapperFactory.of(AssetPath::new, AssetPath::id), EMPTY);

    static {
        TYPE.customWidgetFactory((factory, value, x, y, width, height) -> {
            SubScreenWidget widget = new SubScreenWidget(x, y, width, height);
            widget.addDrawableChild(new TypeConvertAttrKeyValue<>(
                            value, WrapperFactory.of(AssetPath::new, AssetPath::id), NBTTypes.IDENTIFIER_TYPE)
                    .generateValueWidget(factory, 0, 0, width - height, height));
            widget.addDrawableChild(factory.createElement(
                    IconElement.fixed(
                            MainPlugin.identifier("textures/custom/file_tree_folder.png"),
                            ButtonAction.run(() -> openSelector(factory, value.get(), value::accept))),
                    null,
                    null,
                    width - height + 4,
                    4,
                    height - 8,
                    height - 8));
            return widget;
        });
    }

    public AssetPath {
        Objects.requireNonNull(id);
    }

    public static AssetPath of(String path) {
        return new AssetPath(Identifier.fromNamespaceAndPath(SlimefunHelper.MOD_ID, path));
    }

    public boolean isEmpty() {
        return id.getPath().isEmpty();
    }

    @Override
    public <W> Optional<AssetPath> tryTypeConvert(Ref<W> ref) {
        try {
            if (ref instanceof StringRef text && !text.get().isEmpty()) {
                String raw = text.get();
                return Optional.of(new AssetPath(
                        raw.contains(":") ? Identifier.parse(raw) : Identifier.fromNamespaceAndPath(SlimefunHelper.MOD_ID, raw)));
            }
            if (ref instanceof NBTRef<?> nbtRef
                    && nbtRef.get() instanceof Holder<?> holder
                    && holder.registry() == BuiltInRegistries.SOUND_EVENT
                    && holder.entry() instanceof SoundEvent soundEvent) {
                Identifier oldId = BuiltInRegistries.SOUND_EVENT.getKey(soundEvent);
                if (oldId == null || !SlimefunHelper.MOD_ID.equals(oldId.getNamespace())) return Optional.empty();
                String oldPath = oldId.getPath();
                if (oldPath.startsWith("event.") && oldPath.endsWith(".notify")) {
                    return Optional.of(of("sounds/event/"
                            + oldPath.substring("event.".length(), oldPath.length() - ".notify".length())
                            + ".ogg"));
                }
                if (oldPath.equals("event.test")) return Optional.of(of("sounds/event/test.ogg"));
                if (oldPath.startsWith("custom.")) {
                    return Optional.of(of("sounds/custom/" + oldPath.substring("custom.".length()) + ".ogg"));
                }
            }
        } catch (RuntimeException ignored) {
            // Leave an invalid legacy value at the setting default.
        }
        return Optional.empty();
    }

    public static Path assetsRoot() {
        return Minecraft.getInstance()
                .gameDirectory
                .toPath()
                .resolve(SlimefunHelper.MOD_ID)
                .resolve("assets");
    }

    public static AssetPath fromFile(File file) throws IOException {
        Path root = assetsRoot().toRealPath();
        Path selected = file.toPath().toRealPath();
        if (!selected.startsWith(root) || !file.isFile()) {
            throw new IllegalArgumentException("Asset is outside the local assets directory: " + file);
        }
        Path relative = root.relativize(selected);
        if (relative.getNameCount() < 2) {
            throw new IllegalArgumentException("Asset must be inside a namespace directory: " + file);
        }
        String namespace = relative.getName(0).toString();
        String resourcePath =
                relative.subpath(1, relative.getNameCount()).toString().replace('\\', '/');
        return new AssetPath(Identifier.fromNamespaceAndPath(namespace, resourcePath));
    }

    private static void openSelector(
            me.matl114.gui.interfaces.ElementFactory factory,
            AssetPath current,
            java.util.function.Consumer<AssetPath> onSelect) {
        Minecraft client = Minecraft.getInstance();
        int width = Math.max(120, Math.min(440, client.getWindow().getGuiScaledWidth() - 20));
        int height = Math.max(150, Math.min(320, client.getWindow().getGuiScaledHeight() - 30));
        FileSelectWidget selector = factory.createFileSelector(
                assetsRoot().toFile(),
                file -> {
                    try {
                        fromFile(file);
                        return true;
                    } catch (IOException | IllegalArgumentException | IdentifierException exception) {
                        return false;
                    }
                },
                file -> {
                    try {
                        onSelect.accept(fromFile(file));
                    } catch (IOException | IllegalArgumentException | IdentifierException ignored) {
                        return;
                    }
                    ClientUtils.setScreen(client, ScreenAccess.of(ClientUtils.getScreen(client)).getParent());
                },
                0,
                0,
                width,
                height);
        if (current != null) {
            File selectedFile = assetsRoot()
                    .resolve(current.id().getNamespace())
                    .resolve(current.id().getPath())
                    .toFile();
            try {
                if (selectedFile.isFile() && current.equals(fromFile(selectedFile))) {
                    selector.getTree().setExpandedDirectory(selectedFile.getParentFile());
                    selector.getTree().setSelectedFile(selectedFile);
                }
            } catch (IOException | IllegalArgumentException | IdentifierException ignored) {
                // The current resource is not a selectable file in the local pack.
            }
        }
        SubScreenWidget content = new SubScreenWidget(0, 0, width, height);
        content.addDrawableChild(selector);
        content.addDrawableChild(selector.getTree().createShortcutWidget());
        new CenterScreen(content).access().openFromCurrent();
    }

    @Override
    public NBTType<AssetPath> type() {
        return TYPE;
    }
}
