package me.matl114.hacks.modules.interact;

import java.awt.*;
import java.util.function.Consumer;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;

public class NoInteract extends BaseModule {
    public NoInteract() {
        super("NoInteract");
        bindFlag(enable);
    }

    public final ModulePath noInteract = makePath(Configs.INTERACT_CONFIG, "interaction-tweaks.no-interact");
    public final FlagRef enable = flagBuilder(noInteract.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(noInteract.addHotkey(), new MultiKeyBind(), noInteract.addEnable())
            .build();

    public final NBTRef<EntrySet<Block>> noInteractBlocks = builder(
                    noInteract.add("no-interact-block"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(new Regex("^(.*chest|.*pot)$"), BuiltInRegistries.BLOCK))
            .build();

    public final NBTRef<EntrySet<Item>> noInteractIgnoreItems = builder(
                    noInteract.add("no-interact-ignore-item"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(new Regex("^()$"), BuiltInRegistries.ITEM))
            .build();

    public final FlagRef vanillaOnly = builder(noInteract.add("no-interact-vanilla-only"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef autoDisableSameTickOffHand =
            flagBuilder(noInteract.add("auto-disable-same-tick-offhand")).build();

    public final FlagRef sneakIfInsta =
            flagBuilder(noInteract.add("sneak-if-may-instant")).build();

    public final FlagRef autoCorrect =
            flagBuilder(noInteract.add("auto-correct-placement")).build();

    public final EnumRef<LegalInteractMode> correctMode = builder(
                    noInteract.add("auto-correct-mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.NONE)
            .build();

    public final FlagRef correctAirPlace =
            flagBuilder(noInteract.add("auto-correct-air-place")).build();

    public final FlagRef correctState =
            flagBuilder(noInteract.add("auto-correct-state")).build();

    public final FlagRef swingHand = builder(noInteract.add("swing-hand"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef render =
            flagBuilder(noInteract.add("render-fail-interact")).build();

    public final NBTRef<WrapColor> color = builder(noInteract.add("render-fail-interact-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.RED)))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPrePlayerUseItemAtBlock(), this::onPreInteractBlock);
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onModulePreset);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3d);
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(WidgetUtils.withCondition(
                factory.createTitle("widget.block-rotate.yaw-deceive.use-argument", 0, dblank, dx, dy),
                correctState::get));
    }

    int lastCancelMainHandVanillaInputTick = 0;
    RenderCollector<AABB> failInteractPlace = RenderCollectors.createBoxCollector(true, false, false);

    int lastStartRenderFailPlace = 0;

    public void onPreInteractBlock(Event<UseItemOnBlock> event) {
        if (enable.get() && (!vanillaOnly.get() || InteractTweaks.INSTANCE.duringVanillaInput)) {
            InteractionHand hand = event.context.hand();
            ItemStack stack = mc.player.getItemInHand(hand);
            BlockHitResult hitResult = event.context.hitResult();
            if (autoDisableSameTickOffHand.get()
                    && hand == InteractionHand.OFF_HAND
                    && InteractTweaks.INSTANCE.duringVanillaInput
                    && Tasks.getTick() == lastCancelMainHandVanillaInputTick) {
                event.cancel();
                event.context.actionResult(InteractionResult.TRY_WITH_EMPTY_HAND);
                return;
            }
            if (hitResult != null
                    && !stack.isEmpty()
                    && !noInteractIgnoreItems.get().test(stack.getItem())) {
                BlockPos interactAtPos = hitResult.getBlockPos();
                BlockState state = mc.level.getBlockState(interactAtPos);
                if (!noInteractBlocks.get().test(state.getBlock())) return;
                boolean mayInteractAccept =
                        InteractUtils.isInteractOnBlockAcceptable(mc.level, mc.player, interactAtPos, state, stack);
                if (!InteractUtils.canInteractAndPlace(mc.player, mayInteractAccept)) {
                    onFailOriginalInteract(interactAtPos, state);
                    if (stack.getItem() instanceof BlockItem) {
                        if (sneakIfInsta.get()
                                && ViaFabricPlusHooks.isSupportInstaSneak()
                                && !mc.player.isShiftKeyDown()) {
                            PlayerInputUtils.of(mc.player)
                                    .sneak(true)
                                    .sendPlayerSneakUpdatePacket()
                                    .applyInput(mc.player);
                            ClientPlayerEntityAccess.of(mc.player).setLastSneakFlag(true);

                            return;
                        }
                        if (autoCorrect.get()) {
                            BlockState targetState = InteractUtils.getBlockPlacement(mc.player, hand, stack, hitResult);
                            if (targetState != null) {
                                BlockHitResult hitResultOverride = handleMayAutoCorrect(hitResult);
                                if (hitResultOverride != null) {
                                    if (correctState.get()) {
                                        // 修正后的命中点与目标状态不一致时，需要旋转欺骗才能放出正确朝向
                                        BlockRotate.INSTANCE.handleYawDeceivePlace(
                                                correctMode.get(),
                                                hitResultOverride,
                                                hand,
                                                targetState,
                                                swingHand.get());
                                    } else {
                                        InteractionTasks.handlePlaceMode(
                                                correctMode.get(), hitResultOverride, hand, swingHand.get());
                                    }

                                    event.cancel();
                                    event.context.actionResult(InteractionResult.SUCCESS);
                                    return;
                                }
                            }
                        }
                    }

                    event.cancel();
                    event.context.actionResult(InteractionResult.TRY_WITH_EMPTY_HAND);
                    if (InteractTweaks.INSTANCE.duringVanillaInput && hand == InteractionHand.MAIN_HAND) {
                        lastCancelMainHandVanillaInputTick = Tasks.getTick();
                    }
                }
            }
        }
    }

    public void onFailOriginalInteract(BlockPos interactAt, BlockState state) {
        if (render.get()) {
            VoxelShape stateShape = state.getCollisionShape(mc.level, interactAt);
            failInteractPlace.clear();
            lastStartRenderFailPlace = Tasks.getTick();
            if (!stateShape.isEmpty()) {
                for (var box : stateShape.toAabbs()) {
                    failInteractPlace.submit(box.move(interactAt), color.get().withAlpha(255));
                }
            }
        }
    }

    public void onRender3d(Event<Render3D> stackEvent) {
        if (enable.get() && render.get()) {
            if (Tasks.getTick() > lastStartRenderFailPlace + 200) {
                failInteractPlace.clear();
                ;
                return;
            }
            RenderUtils.startDrawVirtual(stackEvent.context.stack());
            try {
                failInteractPlace.render3D(stackEvent.context.stack(), stackEvent.context.partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(stackEvent.context.stack());
            }
        }
    }

    public BlockHitResult handleMayAutoCorrect(BlockHitResult hitResult) {
        BlockPos placePosition = InteractUtils.getCurrentPlacePos(mc.player, hitResult);
        var newHitResult = InteractionTasks.getPlaceSupportingResult(
                placePosition, correctAirPlace.get(), !correctMode.get().isLegal());
        return (newHitResult != null && !newHitResult.flag()) ? newHitResult.val() : null;
    }

    public void onModulePreset(Event<EventContainer<ModulePreset>> event) {
        ModulePreset preset = event.context.getValue();
        if (preset.isAirplacePreset()) correctAirPlace.set(preset.getAirplace(correctAirPlace.get()));
        if (preset.isSwingPlacePreset()) swingHand.set(preset.getSwingPlace(swingHand.get()));
        if (!preset.isOptionPreset()) {
            correctMode.set(LegalInteractMode.getFromPreset(preset));
            correctAirPlace.set(!preset.hasAC());
        }
    }
}
