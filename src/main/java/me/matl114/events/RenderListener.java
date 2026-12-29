package me.matl114.events;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.*;
import javax.annotation.Nullable;
import lombok.Getter;
import lombok.Setter;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.annotations.Cancelable;
import me.matl114.events.annotations.ExtraArgs;
import me.matl114.events.annotations.Modifiable;
import me.matl114.events.channels.EventChannel;
import me.matl114.events.channels.EventChannelDispatcher;
import me.matl114.events.impl.ItemModel;
import me.matl114.events.impl.Render2D;
import me.matl114.events.impl.Render3D;
import me.matl114.events.impl.RenderScreen;
import me.matl114.events.impl.RenderSlot;
import me.matl114.events.impl.TooltipsRender;
import me.matl114.events.model.GuiModel;
import me.matl114.utils.Debug;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.joml.Matrix4f;
import me.matl114.hacks.utils.RenderUtils;

public class RenderListener {
    public static void init() {}

    private static final Minecraft mc = Minecraft.getInstance();

    @Getter
    @Modifiable
    @Cancelable
    private static final EventChannel<ItemStack> itemDataOverrideForModel = new EventChannel<>();

    @Getter
    @Modifiable
    @Cancelable
    @ExtraArgs(
            value = {ItemStack.class},
            names = {"originalItemStack"})
    private static final EventChannel<Identifier> customModelOverride = new EventChannel<>();

    public static Identifier wrapAsModModel(Identifier id) {
        return id;
    }

    public static Optional<ItemModel> getModModel(Identifier id) {
        return Optional.ofNullable(getModelOf(wrapAsModModel(id)));
    }

    public static Optional<ItemModel> getOptionalModelOf(Identifier id) {
        return Optional.ofNullable(getModelOf(id));
    }

    @Nullable
    public static ItemModel getModelOf(Identifier modeled) {
        return getCustomModelOf(modeled);
    }

    @Nullable
    public static ItemModel getCustomModelOf(Identifier identifier) {
        net.minecraft.client.renderer.item.ItemModel model =
                mc.getModelManager().getItemModel(identifier);
        return model == null || model == mc.getModelManager().missingModels.item() ? null : new ItemModel(model);
    }

    public static final String RESOURCE_SPECIAL_VARIANT = "fabric_resource";

    @Getter
    @Modifiable
    @Cancelable
    @ExtraArgs(
            value = {ItemStack.class},
            names = {"originItemStack"})
    private static final EventChannel<List<GuiModel>> detachedItemStackInformation = new EventChannel<>();

    public static List<GuiModel> getContainedItemInfo(ItemStack stack) {
        Event<List<GuiModel>> searchEvent = new Event<>(new ArrayList<>(), true, false, stack);
        detachedItemStackInformation.handleValue(searchEvent);
        if (searchEvent.isCancelled()) {
            return null;
        } else {
            return searchEvent.context();
        }
    }

    @Getter
    @Cancelable
    private static final EventChannel<PoseStack> applyWorldBobView = new EventChannel<>();

    // 在屏幕之上渲染的
    @Getter
    @Broadcast
    private static final EventChannel<Render3D> render3DEvent = new EventChannel<>();

    @Getter
    @Broadcast
    private static final EventChannel<Render2D> render2DEvent = new EventChannel<>();

    public static void renderWorldTasks(PoseStack stack, float tickDelta) {
        // GL11.glEnable(GL11.GL_LINE_SMOOTH);

        try {
            // This stack start with the position with RenderUtils.getCameraPose();
            Event<Render3D> renderEvent = new Event<>(new Render3D(stack, tickDelta), false, false);

            render3DEvent.handleValue(renderEvent);
        } catch (Exception e) {
            Debug.info("Error while handling Render Event:", e.getMessage());
        } finally {
            // GL11.glDisable(GL11.GL_LINE_SMOOTH);
        }
    }

    @Getter
    @Cancelable
    private static final EventChannel<RenderSlot> renderSlot = new EventChannel<>();

    @Getter
    @Cancelable
    private static final EventChannelDispatcher<RenderScreen> renderScreen = new EventChannelDispatcher<>(
            (v) -> Listener.screenClassIdentifierMapper.apply(v.screen().getClass()));

    @Getter
    @Broadcast
    private static final EventChannel<ResourceManager> resourceReload = new EventChannel<>();

    @Getter
    @Broadcast
    private static final EventChannel<SoundManager> soundApply = new EventChannel<>();

    public static void onSoundApply(SoundManager manager) {
        soundApply.handleValue(new Event<>(manager, false, false));
    }

    @Getter
    @Broadcast
    @ExtraArgs(value = {ResourceManager.class})
    private static final EventChannel<Set<Identifier>> asyncItemModelSupply = new EventChannel<>();

    public static void onResourceReload(ResourceManager manager) {
        Event<ResourceManager> resourceReloadEvent = new Event<>(manager, false, false);
        resourceReload.handleValue(resourceReloadEvent);
    }

    public static Collection<Identifier> getReloadingResources(ResourceManager manager) {
        Event<Set<Identifier>> resourceReloadEvent = new Event<>(new LinkedHashSet<>(), false, false, manager);
        asyncItemModelSupply.handleValue(resourceReloadEvent);
        return resourceReloadEvent.context();
    }

    @Getter
    @Broadcast
    @ExtraArgs(value = {ResourceManager.class, Identifier.class})
    private static final EventChannel<Set<Identifier>> atlasSourceSupply = new EventChannel<>();

    @Getter
    @Broadcast
    @ExtraArgs(
            value = {ItemStack.class, boolean.class, boolean.class},
            names = {"itemStack", "advance", "creative"})
    private static final EventChannel<List<Component>> tooltipShow = new EventChannel<>();

    @Getter
    @Broadcast
    private static final EventChannel<TooltipsRender> renderTooltipEvent = new EventChannel<>();

    @Getter
    @Cancelable
    private static final EventChannel<Entity> entityRenderListener = new EventChannel<>();

    @Getter
    @Cancelable
    private static final EventChannel<BlockEntity> blockEntityRenderListener = new EventChannel<>();

    @Getter
    @Cancelable
    private static final EventChannel<Particle> particleRenderListener = new EventChannel<>();

    @Getter
    @Setter
    private static Matrix4f worldModelViewMatrix = new Matrix4f().identity();

    @Getter
    @Setter
    private static Matrix4f worldBasicProjectionMatrix = new Matrix4f().identity();

    @Getter
    @Setter
    private static Matrix4f worldProjectionMatrix = new Matrix4f().identity();

    @Getter
    @Setter
    private static float handFov = 70.0F;

    @Getter
    @Modifiable
    private static final EventChannel<Float> fovGetListener = new EventChannel<>();
}
