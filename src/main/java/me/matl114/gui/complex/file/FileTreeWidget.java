package me.matl114.gui.complex.file;

import static me.matl114.managers.input.KeyCode.KEY_DELETE;
import static me.matl114.managers.input.KeyCode.KEY_ENTER;
import static me.matl114.managers.input.KeyCode.KEY_KP_ENTER;

//#if MC >= 260300
//$$ import com.mojang.blaze3d.Blaze3D;
//#endif
import com.mojang.blaze3d.platform.InputConstants;
import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.MouseClickAction;
import me.matl114.gui.basic.AbstractElement;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.ContentDelegateWidget;
import me.matl114.gui.basic.DisplayWidget;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicListWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.basic.InputHandler;
import me.matl114.gui.basic.ScrollableListWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.basic.TextAlign;
import me.matl114.gui.basic.TextProvider;
import me.matl114.gui.basic.TooltipHandler;
import me.matl114.gui.elements.SelectBackgroundElement;
import me.matl114.gui.interfaces.DefaultElementFactory;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.plugins.internal.MainPlugin;
import me.matl114.utils.Debug;
import me.matl114.utils.FileUtils;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.BaseAttrKeyValue;
import me.matl114.utils.config.ValueAccessor;
import me.matl114.versioned.api.VDrawContext;
import me.matl114.hacks.utils.ClientUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.minecraft.resources.Identifier;
//#if MC >= 260300
//#else
import net.minecraft.util.Util;
//#endif
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * File display and single selection. All public methods must be called on the client thread.
 *
 * <p>With a root, only entries inside it are available and the path input is relative to it. Without one (null) the
 * tree starts at the drives of the system and the path input is absolute.
 */
public class FileTreeWidget extends SubScreenWidget {
    private static final long REFRESH_INTERVAL_NANOS = 500_000_000L;
    private static final long DOUBLE_CLICK_INTERVAL_NANOS = 400_000_000L;
    private static final int ROW_HEIGHT = 18;
    private static final int BUTTON_SIZE = ROW_HEIGHT;
    private static final int SELECTION_LABEL_WIDTH = 44;
    // Windows stock icons, exported as standalone 16 x 16 PNGs.
    private static final Identifier FILE_ICON_TEXTURE = MainPlugin.identifier("textures/custom/file_tree_file.png");
    private static final Identifier FOLDER_ICON_TEXTURE = MainPlugin.identifier("textures/custom/file_tree_folder.png");
    private static final Identifier OPEN_FOLDER_ICON_TEXTURE =
            MainPlugin.identifier("textures/custom/file_tree_folder_open.png");
    /** Null for the whole file system. */
    @Nullable
    private final File root;

    private final ElementFactory factory;
    private final DynamicListWidget rows;
    private final ScrollableListWidget scroll;
    /** Above everything else in this widget, empty unless a deletion waits for its confirmation. */
    private final ContentDelegateWidget<DrawableWidget> confirmation;

    private final Map<File, FileNameWidget> nameDelegates = new HashMap<>();
    private final Set<File> expanded = new HashSet<>();
    private Consumer<File> onSelection = file -> {};
    /** Path of the selection, typed by the user or following the selection. */
    private final BaseAttrKeyValue<String> pathInput = AttrKeyValue.str("", "");

    private boolean updatingPathInput;
    private CompletableFuture<Snapshot> refreshTask;
    private long lastRefreshStarted;
    private boolean dirty = true;
    private Node tree;
    private SelectedEntry selectedEntry;
    private RenameEdit renameEdit;
    private Matrix4f inverseTreeTransform;
    private Component refreshError;
    private File lastClickedFile;
    private long lastClickedAt;
    private File pendingDeselection;

    public FileTreeWidget(int x, int y, int width, int height, @Nullable File root) {
        this(x, y, width, height, root, DefaultElementFactory.INSTANCE);
    }

    public FileTreeWidget(int x, int y, int width, int height, @Nullable File root, ElementFactory factory) {
        super(x, y, width, height);
        if (width < 120 || height < 80) {
            throw new IllegalArgumentException("File tree requires at least 120 x 80 pixels");
        }
        this.root = root == null ? null : root.toPath().toAbsolutePath().normalize().toFile();
        this.factory = Objects.requireNonNull(factory);
        if (this.root != null) expanded.add(this.root);
        rows = new DynamicListWidget(0, 0, width - 16);
        int toolbarButtonWidth = (width - 12) / 5;
        addDrawableChild(createToolbarButton(
                "widget.file.new_folder", ButtonAction.run(this::createNewFolder), 2, toolbarButtonWidth));
        addDrawableChild(createToolbarButton(
                "widget.file.rename", ButtonAction.run(this::beginRename), toolbarButtonWidth + 4, toolbarButtonWidth));
        addDrawableChild(createToolbarButton(
                "widget.file.delete",
                ButtonAction.run(this::deleteSelection),
                toolbarButtonWidth * 2 + 6,
                toolbarButtonWidth));
        addDrawableChild(createToolbarButton(
                "widget.file.open_selected",
                ButtonAction.run(() -> {
                    resetClickSequence();
                    openInFileBrowser(getSelectedFile());
                }),
                toolbarButtonWidth * 3 + 8,
                toolbarButtonWidth));
        addDrawableChild(createToolbarButton(
                "widget.file.select_root",
                ButtonAction.run(() -> {
                    if (this.root != null && tree != null && tree.exists() && tree.directory()) {
                        resetClickSequence();
                        select(this.root, true);
                    }
                }),
                toolbarButtonWidth * 4 + 10,
                toolbarButtonWidth));
        scroll = new ScrollableListWidget(2, ROW_HEIGHT + 2, width - 16, height - 42);
        scroll.addScrollingWidget(rows);
        addDrawableChild(DisplayWidget.instance(scroll.x(), scroll.y(), scroll.width(), scroll.height())
                .setRenderHandler(new AbstractElement()
                        .setShowTooltips(false)
                        .combineRender((element, context, mouseX, mouseY, delta, alpha, highlight) -> context.fill(
                                0, 0, element.getTextureWidth(), element.getTextureHeight(), 0xD0101010))));
        addDrawableChild(scroll);
        addDrawableChild(factory.createText(
                this::selectionLabel,
                () -> refreshError == null ? List.of() : List.of(refreshError),
                2,
                height - 20,
                SELECTION_LABEL_WIDTH,
                ROW_HEIGHT));
        pathInput.addValidator(this::onPathInput);
        addDrawableChild(factory.createInput(
                pathInput,
                TextAlign.LEFT,
                SELECTION_LABEL_WIDTH + 4,
                height - 20,
                width - SELECTION_LABEL_WIDTH - 6,
                ROW_HEIGHT));
        confirmation = new ContentDelegateWidget<DrawableWidget>(0, 0, width, height).addToSub(this, 500);
    }

    private ExecutableWidget createToolbarButton(String translationKey, ButtonAction action, int x, int width) {
        return ExecutableWidget.instance(x, 0, width, ROW_HEIGHT)
                .setElementHandler(factory.createButton(
                        TextProvider.of(Component.translatable(translationKey)),
                        TooltipHandler.of(List.of()),
                        action,
                        () -> false,
                        () -> true));
    }

    /** Null for the whole file system. */
    @Nullable
    public File getRoot() {
        return root;
    }

    private boolean isInsideRoot(Path path) {
        return root == null || path.startsWith(root.toPath());
    }

    /** The root itself, or a drive when there is no root: neither can be renamed or deleted. */
    private boolean isTopLevel(File file) {
        return root == null ? file.getParentFile() == null : file.equals(root);
    }

    /** Expands the directory and its ancestors from the root. */
    public void setExpandedDirectory(File directory) {
        Path path = Objects.requireNonNull(directory).toPath().toAbsolutePath().normalize();
        if (!isInsideRoot(path) || !Files.isDirectory(path)) {
            throw new IllegalArgumentException("Expanded directory must exist inside the file tree root: " + directory);
        }
        expanded.clear();
        for (Path current = path; current != null && isInsideRoot(current); current = current.getParent()) {
            expanded.add(current.toFile());
        }
        requestDiskRefresh();
    }

    /** Selects an existing entry inside the root. */
    public void setSelectedFile(File file) {
        Path path = Objects.requireNonNull(file).toPath().toAbsolutePath().normalize();
        if (!isInsideRoot(path) || !Files.exists(path)) {
            throw new IllegalArgumentException("Selected file must exist inside the file tree root: " + file);
        }
        resetClickSequence();
        select(path.toFile(), Files.isDirectory(path));
    }

    @Nullable
    public File getSelectedFile() {
        return selectedEntry == null ? null : selectedEntry.file();
    }

    /** Uses the most recent disk snapshot and does not perform disk I/O. */
    public boolean isDirectorySelected() {
        return selectedEntry != null && selectedEntry.directory();
    }

    /** The listener receives null on explicit clearing or removal of the selected entry. */
    public void setSelectionListener(Consumer<File> listener) {
        onSelection = Objects.requireNonNull(listener);
    }

    public void clearSelection() {
        resetClickSequence();
        select(null, false);
    }

    private void resetClickSequence() {
        lastClickedFile = null;
        lastClickedAt = 0;
        pendingDeselection = null;
    }

    private void flushPendingDeselection(long now) {
        if (pendingDeselection != null && now - lastClickedAt > DOUBLE_CLICK_INTERVAL_NANOS) {
            if (pendingDeselection.equals(getSelectedFile())) clearSelection();
            else resetClickSequence();
        }
    }

    private void clickEntry(Node node, SelectBackgroundElement selection) {
        long now = System.nanoTime();
        flushPendingDeselection(now);
        boolean doubleClick = node.file().equals(lastClickedFile) && now - lastClickedAt <= DOUBLE_CLICK_INTERVAL_NANOS;
        if (doubleClick) {
            // Double clicks take priority over deselection.
            if (node.directory()) {
                if (expanded.remove(node.file())) dirty = true;
                else {
                    expanded.add(node.file());
                    requestDiskRefresh();
                }
            } else {
                openInFileBrowser(node.file());
            }
            resetClickSequence();
        } else {
            pendingDeselection = null;
            if (node.file().equals(getSelectedFile())) pendingDeselection = node.file();
            else selection.toggleSelection();
            lastClickedFile = node.file();
            lastClickedAt = now;
        }
    }

    private void openInFileBrowser(@Nullable File file) {
        if (file == null) return;
        File directory = file.isDirectory() ? file : file.getParentFile();
//#if MC >= 260300
//$$         if (directory != null) Blaze3D.openPath(directory.toPath());
//#else
        if (directory != null) Util.getPlatform().openPath(directory.toPath());
//#endif
    }

    private void createNewFolder() {
        resetClickSequence();
        File parent = isDirectorySelected() ? getSelectedFile() : root;
        if (parent == null) return;
        try {
            for (int suffix = 0; ; suffix++) {
                String name = suffix == 0 ? "new_folder" : "new_folder_" + suffix;
                try {
                    Files.createDirectory(parent.toPath().resolve(name));
                    expanded.add(parent);
                    requestDiskRefresh();
                    return;
                } catch (FileAlreadyExistsException exception) {
                    // Atomically try the next name; existing files and directories are both occupied names.
                }
            }
        } catch (IOException | SecurityException exception) {
            Debug.info(exception);
        }
    }

    private void deleteSelection() {
        resetClickSequence();
        File file = getSelectedFile();
        if (file == null || isTopLevel(file)) return;
        if (FileUtils.hasContents(file.toPath())) confirmation.setContentDelegate(new DeleteConfirmWidget(file));
        else deleteSelected(file);
    }

    private void deleteSelected(File file) {
        Path target = file.toPath().toAbsolutePath().normalize();
        if (isTopLevel(target.toFile()) || !isInsideRoot(target)) return;
        CompletableFuture.runAsync(() -> {
                    try {
                        FileUtils.deleteRecursively(target);
                    } catch (IOException | SecurityException exception) {
                        throw new CompletionException(exception);
                    }
                })
                .whenComplete((unused, error) -> Minecraft.getInstance().execute(() -> {
                    if (error == null) {
                        File selected = getSelectedFile();
                        if (selected != null && selected.toPath().startsWith(target)) clearSelection();
                        expanded.removeIf(directory -> directory.toPath().startsWith(target));
                    }
                    requestDiskRefresh();
                }));
    }

    private void beginRename() {
        resetClickSequence();
        SelectedEntry entry = selectedEntry;
        Screen screen = ClientUtils.getScreen();
        if (entry == null || entry.delegate() == null || renameEdit != null || screen == null) return;
        if (nameDelegates.get(entry.file()) != entry.delegate() || isTopLevel(entry.file())) return;
        BaseAttrKeyValue<String> name = AttrKeyValue.str("", entry.file().getName());
        name.addValidator(FileSaveWidget::isValidFileName);
        name.validateAndUpdate();
        DrawableWidget input =
                factory.createInput(name, TextAlign.LEFT, 0, 0, entry.delegate().width(), ROW_HEIGHT);
        RenameEdit edit = new RenameEdit(entry, entry.delegate().getDelegate(), input, name, screen);
        renameEdit = edit;
        entry.delegate().setContentDelegate(input);
        input.setSelected(true);

        // Observe raw presses so clicks outside this tree (including other screen widgets) also commit.
        Predicate<Event<MouseClickAction>> mouseListener = event -> {
            if (renameEdit != edit) return false;
            if (ClientUtils.getScreen() != screen) {
                cancelRename(edit);
                return false;
            }
            if (event.context().action() == InputConstants.PRESS && !isInsideRenameInput(edit)) {
                finishRename(edit);
                return false;
            }
            return true;
        };
        Listener.getMouseButton().registerHandler(mouseListener);
        ScreenAccess.of(screen).addCloseFuture(() -> {
            cancelRename(edit);
            Listener.getMouseButton().unregisterHandler(handler -> handler == mouseListener);
        });
    }

    private boolean isInsideRenameInput(RenameEdit edit) {
        Minecraft client = Minecraft.getInstance();
//#if MC >= 260400
//$$         double mouseX = client.mouseHandler.getScaledXPos(client.getWindow());
//$$         double mouseY = client.mouseHandler.getScaledYPos(client.getWindow());
//#else
        double mouseX = client.mouseHandler.xpos()
                * client.getWindow().getGuiScaledWidth()
                / client.getWindow().getWidth();
        double mouseY = client.mouseHandler.ypos()
                * client.getWindow().getGuiScaledHeight()
                / client.getWindow().getHeight();
//#endif
        if (inverseTreeTransform == null || edit.entry().delegate().inverseTransform == null) return false;
        Vector3f treePoint = inverseTreeTransform.transformPosition((float) mouseX, (float) mouseY, 0, new Vector3f());
        if (treePoint.x < scroll.x()
                || treePoint.x >= scroll.x() + scroll.width()
                || treePoint.y < scroll.y()
                || treePoint.y >= scroll.y() + scroll.height()) return false;
        Vector3f inputPoint = edit.entry()
                .delegate()
                .inverseTransform
                .transformPosition((float) mouseX, (float) mouseY, 0, new Vector3f());
        return inputPoint.x >= 0
                && inputPoint.x < edit.input().width()
                && inputPoint.y >= 0
                && inputPoint.y < edit.input().height();
    }

    private void cancelRename(RenameEdit edit) {
        if (renameEdit != edit) return;
        edit.input().setSelected(false);
        edit.entry().delegate().setContentDelegate(edit.original());
        renameEdit = null;
    }

    private void finishRename(RenameEdit edit) {
        if (renameEdit != edit) return;
        cancelRename(edit);
        File oldFile = edit.entry().file();
        String newName = edit.name().getInput();
        if (oldFile.getName().equals(newName)) return;
        if (!edit.name().isValidate()) {
            return;
        }
        try {
            File newFile = Files.move(oldFile.toPath(), oldFile.toPath().resolveSibling(newName))
                    .toFile();
            // Keep expanded descendants attached when their parent directory is renamed.
            Set<File> movedDirectories = new HashSet<>();
            for (File directory : expanded) {
                Path path = directory.toPath();
                movedDirectories.add(
                        path.startsWith(oldFile.toPath())
                                ? newFile.toPath()
                                        .resolve(oldFile.toPath().relativize(path))
                                        .toFile()
                                : directory);
            }
            expanded.clear();
            expanded.addAll(movedDirectories);
            nameDelegates.remove(oldFile);
            nameDelegates.put(newFile, edit.entry().delegate());
            select(newFile, edit.entry().directory());
        } catch (IOException | SecurityException exception) {
            Debug.info(exception);
        }
        requestDiskRefresh();
    }

    @Override
    public void renderInDefaultMatrix(
            VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        inverseTreeTransform = new Matrix4f(context.getMatrices().peek3D()).invert();
        super.renderInDefaultMatrix(context, mouseX, mouseY, delta, disableSelect);
    }

    @Override
    public boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
        if (renameEdit != null && (keyCode == KEY_ENTER || keyCode == KEY_KP_ENTER)) {
            finishRename(renameEdit);
            return true;
        }
        if (renameEdit != null) renameEdit.input().setSelected(true);
        return super.onKeyPressed(keyCode, scanCode, modifiers);
    }

    /** Add after all other widgets in the outermost container so inputs consume keys first. */
    public DrawableWidget createShortcutWidget() {
        return ExecutableWidget.instance(0, 0, 0, 0).setInputHandler(InputHandler.keyPress((element, keyCode) -> {
            if (keyCode != KEY_DELETE) return false;
            deleteSelection();
            return true;
        }));
    }

    @Override
    public boolean onCharTyped(char chr, int modifiers) {
        if (renameEdit == null) return super.onCharTyped(chr, modifiers);
        renameEdit.input().setSelected(true);
        return renameEdit.input().onCharTyped(chr, modifiers);
    }

    /** Selects from the tree and writes the path into the input. */
    private void select(@Nullable File file, boolean directory) {
        applySelection(file, directory);
        updatingPathInput = true;
        try {
            pathInput.setInput(file == null ? "" : displayPath(file));
            // an unchanged text is not validated again by itself
            pathInput.validateAndUpdate();
        } finally {
            updatingPathInput = false;
        }
    }

    /** Validator of the path input: a typed path selects its entry, one without an entry selects nothing. */
    private boolean onPathInput(String input) {
        if (!updatingPathInput) {
            resetClickSequence();
            File file = resolvePathInput(input);
            if (file != null) expandParents(file);
            applySelection(file, file != null && file.isDirectory());
        }
        // red only means that there is no such entry, not that the entry cannot be confirmed
        return getSelectedFile() != null || input.isBlank();
    }

    @Nullable
    private File resolvePathInput(String input) {
        if (input.isBlank()) return null;
        try {
            // without a root every path the file system supports is accepted, including network shares
            Path path = (root == null
                            ? Path.of(input).toAbsolutePath()
                            : root.toPath().resolve(input))
                    .normalize();
            return isInsideRoot(path) && Files.exists(path) ? path.toFile() : null;
        } catch (InvalidPathException exception) {
            return null;
        }
    }

    private void expandParents(File file) {
        boolean changed = false;
        for (File parent = file.getParentFile();
                parent != null && isInsideRoot(parent.toPath());
                parent = parent.getParentFile()) {
            changed |= expanded.add(parent);
        }
        if (changed) requestDiskRefresh();
    }

    private String displayPath(File file) {
        if (file.equals(root)) return ".";
        Path path = root == null ? file.toPath() : root.toPath().relativize(file.toPath());
        return path.toString().replace(File.separatorChar, '/');
    }

    /** Leaves the path input as it is. */
    private void applySelection(@Nullable File file, boolean directory) {
        boolean changed = !Objects.equals(getSelectedFile(), file) || isDirectorySelected() != directory;
        selectedEntry = file == null ? null : new SelectedEntry(file, directory, nameDelegates.get(file));
        if (changed) {
            pendingDeselection = null;
            onSelection.accept(file);
        }
    }

    private Component selectionLabel() {
        return Component.translatable("widget.file.selected")
                .withStyle(refreshError == null ? ChatFormatting.WHITE : ChatFormatting.RED);
    }

    @Override
    public void render0(VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        flushPendingDeselection(System.nanoTime());
        refreshFromDisk();
        if (dirty) {
            rows.setSelected(null);
            rows.clearChildren();
            Set<File> visibleFiles = new HashSet<>();
            if (tree == null) {
                rows.addDrawableChild(factory.createText("widget.file.loading", 0, 0, rows.width(), ROW_HEIGHT));
            } else if (tree.error() != null) {
                rows.addDrawableChild(factory.createText(tree.error(), 0, 0, rows.width(), ROW_HEIGHT));
            } else {
                for (Node child : tree.children()) addNode(child, 0, visibleFiles);
            }
            nameDelegates.keySet().retainAll(visibleFiles);
            if (renameEdit != null
                    && !nameDelegates.containsKey(renameEdit.entry().file())) cancelRename(renameEdit);
            if (selectedEntry != null) applySelection(selectedEntry.file(), selectedEntry.directory());
            dirty = false;
        }
        if (renameEdit != null) renameEdit.input().setSelected(true);
        super.render0(context, mouseX, mouseY, delta, disableSelect);
    }

    private void requestDiskRefresh() {
        lastRefreshStarted = 0;
        dirty = true;
    }

    private void refreshFromDisk() {
        if (refreshTask != null && refreshTask.isDone()) {
            Snapshot snapshot;
            try {
                snapshot = refreshTask.join();
                refreshError = null;
            } catch (CompletionException exception) {
                snapshot = null;
                refreshError = Component.translatable("widget.file.refresh_failed").withStyle(ChatFormatting.RED);
            }
            refreshTask = null;
            if (snapshot != null) {
                if (!Objects.equals(tree, snapshot.tree())) {
                    tree = snapshot.tree();
                    dirty = true;
                }
                // A worker result must not invalidate a newer selection, nor clear a path that is still being typed.
                File selected = getSelectedFile();
                if (selected != null && selected.equals(snapshot.selection())) {
                    if (!snapshot.selectionExists()) clearSelection();
                    else applySelection(selected, snapshot.selectionDirectory());
                }
            }
        }
        long now = System.nanoTime();
        if (refreshTask == null && (lastRefreshStarted == 0 || now - lastRefreshStarted >= REFRESH_INTERVAL_NANOS)) {
            Set<File> openDirectories = Set.copyOf(expanded);
            File selection = getSelectedFile();
            lastRefreshStarted = now;
            // No UI state is read or changed by the worker; only immutable snapshots cross threads.
            refreshTask = CompletableFuture.supplyAsync(() -> new Snapshot(
                    root == null ? scanDrives(openDirectories) : scan(root, openDirectories, new HashSet<>()),
                    selection,
                    selection != null && selection.exists(),
                    selection != null && selection.isDirectory()));
        }
    }

    /** The node above the drives has no file, it is never shown itself. */
    private static Node scanDrives(Set<File> openDirectories) {
        List<Node> drives = new ArrayList<>();
        for (File drive : File.listRoots()) drives.add(scan(drive, openDirectories, new HashSet<>()));
        return new Node(null, true, true, List.copyOf(drives), null);
    }

    private static Node scan(File file, Set<File> openDirectories, Set<Path> ancestors) {
        boolean directory = file.isDirectory();
        if (!file.exists()) return new Node(file, directory, false, List.of(), "widget.file.missing");
        if (!directory || !openDirectories.contains(file)) {
            return new Node(file, directory, true, List.of(), null);
        }
        Path realPath;
        try {
            realPath = file.toPath().toRealPath();
        } catch (IOException | SecurityException exception) {
            return new Node(file, true, true, List.of(), "widget.file.unreadable");
        }
        if (!ancestors.add(realPath)) return new Node(file, true, true, List.of(), "widget.file.cycle");
        try {
            File[] files = file.listFiles();
            if (files == null) return new Node(file, true, true, List.of(), "widget.file.unreadable");
            List<Node> children = new ArrayList<>();
            for (File child : files) children.add(scan(child, openDirectories, ancestors));
            children.sort(Comparator.comparing(Node::directory)
                    .reversed()
                    .thenComparing(node -> node.file().getName(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(node -> node.file().getName()));
            return new Node(file, true, true, List.copyOf(children), null);
        } finally {
            ancestors.remove(realPath);
        }
    }

    private void addNode(Node node, int depth, Set<File> visibleFiles) {
        int indent = Math.min(depth, (rows.width() - 64) / BUTTON_SIZE) * BUTTON_SIZE;
        int width = rows.width() - indent;
        // Indent the entire row, starting at its button slot.
        SubScreenWidget row = new SubScreenWidget(indent, 0, width, ROW_HEIGHT);
        visibleFiles.add(node.file());
        FileNameWidget delegate = nameDelegates.computeIfAbsent(
                node.file(), file -> new FileNameWidget(BUTTON_SIZE, width - BUTTON_SIZE));
        SelectBackgroundElement selection = factory.createSelectorTab(
                ValueAccessor.of(() -> selectedEntry != null && selectedEntry.delegate() == delegate, selected -> {
                    if (selected) select(node.file(), node.directory());
                    else select(null, false);
                }));
        TooltipHandler prefixTooltips =
                TooltipHandler.of(node.directory() ? List.of(Component.translatable("widget.file.expand")) : List.of());
        row.addDrawableChild(ExecutableWidget.instance(0, 0, BUTTON_SIZE, ROW_HEIGHT)
                .setElementHandler(new AbstractElement()
                        .withElement(factory.createButton(
                                TextProvider.of(Component.empty()),
                                prefixTooltips,
                                (element, widget, button) -> {
                                    if (button != 0
                                            || !node.exists()
                                            || !node.file().exists()) return false;
                                    if (node.directory()) {
                                        resetClickSequence();
                                        if (!expanded.remove(node.file())) {
                                            expanded.add(node.file());
                                            requestDiskRefresh();
                                        }
                                        dirty = true;
                                    } else {
                                        clickEntry(node, selection);
                                    }
                                    return true;
                                },
                                () -> node.directory() && expanded.contains(node.file()),
                                () -> node.directory() && expanded.contains(node.file())))
                        .combineRender((element, context, mouseX, mouseY, delta, alpha, highlight) -> {
                            context.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
                            Identifier icon = node.directory()
                                    ? (expanded.contains(node.file()) ? OPEN_FOLDER_ICON_TEXTURE : FOLDER_ICON_TEXTURE)
                                    : FILE_ICON_TEXTURE;
                            context.getMatrices().pushMatrix();
                            context.getMatrices().translate((BUTTON_SIZE - 8) / 2.0F, (ROW_HEIGHT - 8) / 2.0F);
                            context.getMatrices().scale(0.5F, 0.5F);
                            context.drawTexture(icon, 0, 0, 0, 0.0F, 0.0F, 16, 16, 16, 16);
                            context.getMatrices().popMatrix();
                            context.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                        })
                        .withTooltips(prefixTooltips)));
        String name = node.file().getName();
        Component label = Component.literal(name.isEmpty() ? node.file().getPath() : name + (node.directory() ? "/" : ""))
                .withStyle(node.directory() ? ChatFormatting.YELLOW : ChatFormatting.WHITE);
        if (node.error() != null) label = label.copy().append(Component.literal(" !").withStyle(ChatFormatting.RED));
        List<Component> tooltips = new ArrayList<>();
        if (node.error() != null) tooltips.add(Component.translatable(node.error()).withStyle(ChatFormatting.RED));
        // File icons and folder buttons occupy the same slot, keeping sibling names aligned.
        if (renameEdit == null || renameEdit.entry().delegate() != delegate) {
            delegate.setContentDelegate(ExecutableWidget.instance(0, 0, width - BUTTON_SIZE, ROW_HEIGHT)
                    .setElementHandler(selection
                            .withElement(factory.createText(
                                    TextProvider.of(label), TooltipHandler.of(tooltips), TextAlign.LEFT))
                            .withTooltips(TooltipHandler.of(tooltips))
                            .withInputHandler((element, mouseX, mouseY, button) -> {
                                if (button != 0) return false;
                                if (node.exists() && node.file().exists()) clickEntry(node, selection);
                                return true;
                            })));
        }
        row.addDrawableChild(delegate);
        rows.addDrawableChild(row);
        if (node.directory() && expanded.contains(node.file())) {
            for (Node child : node.children()) addNode(child, depth + 1, visibleFiles);
        }
    }

    /** Covers the whole tree and takes all of its input until the deletion is confirmed or cancelled. */
    private class DeleteConfirmWidget extends SubScreenWidget {
        private static final int PANEL_HEIGHT = 68;
        private final int panelY;

        private DeleteConfirmWidget(File folder) {
            super(0, 0, FileTreeWidget.this.width(), FileTreeWidget.this.height());
            panelY = (height() - PANEL_HEIGHT) / 2;
            int buttonWidth = (width() - 20) / 2;
            addDrawableChild(factory.createText(
                    () -> Component.translatable("widget.file.delete_confirm", folder.getName()),
                    () -> List.of(Component.literal(folder.getPath())),
                    8,
                    panelY + 2,
                    width() - 16,
                    ROW_HEIGHT));
            addDrawableChild(factory.createText(
                    () -> Component.translatable("widget.file.delete_confirm_contents")
                            .withStyle(ChatFormatting.RED),
                    List::of,
                    8,
                    panelY + 22,
                    width() - 16,
                    ROW_HEIGHT));
            addDrawableChild(factory.createExecuteButton(
                    "widget.file.delete",
                    ButtonAction.run(() -> {
                        close();
                        deleteSelected(folder);
                    }),
                    8,
                    panelY + 44,
                    buttonWidth,
                    20));
            addDrawableChild(factory.createExecuteButton(
                    "gui.cancel", ButtonAction.run(this::close), buttonWidth + 12, panelY + 44, buttonWidth, 20));
        }

        private void close() {
            confirmation.setContentDelegate(null);
        }

        @Override
        public void renderInDefaultMatrix(
                VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
            context.fill(0, 0, width(), height(), 0xB0000000);
            context.fill(4, panelY, width() - 4, panelY + PANEL_HEIGHT, 0xFF202020);
            super.renderInDefaultMatrix(context, mouseX, mouseY, delta, disableSelect);
        }

        @Override
        public boolean isOver(double mouseX, double mouseY) {
            return mouseX >= 0 && mouseY >= 0 && mouseX < width() && mouseY < height();
        }

        @Override
        public boolean onMouseClicked(double mouseX, double mouseY, int button) {
            return super.onMouseClicked(mouseX, mouseY, button) || isOver(mouseX, mouseY);
        }

        @Override
        public boolean onMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            return isOver(mouseX, mouseY);
        }

        @Override
        public boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
            return true;
        }

        @Override
        public boolean onCharTyped(char chr, int modifiers) {
            return true;
        }
    }

    private class FileNameWidget extends ContentDelegateWidget<DrawableWidget> {
        private Matrix4f inverseTransform;

        private FileNameWidget(int x, int width) {
            super(x, 0, width, ROW_HEIGHT);
        }

        @Override
        public void renderInDefaultMatrix(
                VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
            if ((selectedEntry != null && selectedEntry.delegate() == this)
                    || (renameEdit != null && renameEdit.entry().delegate() == this)) {
                inverseTransform = new Matrix4f(context.getMatrices().peek3D()).invert();
            }
            super.renderInDefaultMatrix(context, mouseX, mouseY, delta, disableSelect);
        }
    }

    private record SelectedEntry(File file, boolean directory, FileNameWidget delegate) {}

    private record RenameEdit(
            SelectedEntry entry,
            DrawableWidget original,
            DrawableWidget input,
            BaseAttrKeyValue<String> name,
            Screen screen) {}

    private record Node(File file, boolean directory, boolean exists, List<Node> children, String error) {}

    private record Snapshot(Node tree, File selection, boolean selectionExists, boolean selectionDirectory) {}
}
