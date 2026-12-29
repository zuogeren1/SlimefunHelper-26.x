package me.matl114.mixins.events;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import me.matl114.events.RenderListener;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.resources.model.ClientItemInfoLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Environment(EnvType.CLIENT)
@Mixin(ClientItemInfoLoader.class)
public abstract class ItemAssetsLoaderEvents {
    // Wrap the future where it is created instead of injecting at RETURN: other mods may cancel at the RETURN of scheduleLoad,
    // which skips every later injector there, but they still receive the future that already contains our assets.
    @WrapOperation(
            method = "scheduleLoad",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Ljava/util/concurrent/CompletableFuture;thenCompose(Ljava/util/function/Function;)Ljava/util/concurrent/CompletableFuture;"))
    private static CompletableFuture<ClientItemInfoLoader.LoadedClientInfos> onItemAssetLoad(
            CompletableFuture<?> instance,
            Function<?, ?> function,
            Operation<CompletableFuture<ClientItemInfoLoader.LoadedClientInfos>> original,
            @Local(argsOnly = true) ResourceManager resourceManager,
            @Local(argsOnly = true) Executor executor) {
        CompletableFuture<ClientItemInfoLoader.LoadedClientInfos> future = original.call(instance, function);
        CompletableFuture<Map<Identifier, ClientItem>> customLoadingAssets = CompletableFuture.supplyAsync(
                () -> {
                    Collection<Identifier> ids = RenderListener.getReloadingResources(resourceManager);
                    Map<Identifier, ClientItem> autoAssets = new HashMap<>(ids.size());
                    for (Identifier id : ids) {
                        autoAssets.put(
                                id,
                                new ClientItem(
                                        new CuboidItemModelWrapper.Unbaked(
                                                id, java.util.Optional.empty(), new ArrayList<>()),
                                        new ClientItem.Properties(true, true, 1.0F)));
                    }
                    return autoAssets;
                },
                executor);
        return future.thenCombineAsync(
                customLoadingAssets,
                (result, autoAssets) -> {
                    // other mods may have replaced the result with an immutable map
                    Map<Identifier, ClientItem> contents = new HashMap<>(result.contents());
                    // do not override models that already exists
                    autoAssets.forEach(contents::putIfAbsent);
                    return new ClientItemInfoLoader.LoadedClientInfos(contents);
                },
                executor);
    }
}
