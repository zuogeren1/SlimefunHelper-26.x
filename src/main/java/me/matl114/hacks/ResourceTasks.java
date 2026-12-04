package me.matl114.hacks;

import java.nio.file.Path;
import java.util.Arrays;
import lombok.Getter;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ModuleManager;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.models.CustomTextures;
import me.matl114.hacks.modules.models.ModelExtra;
import me.matl114.hacks.modules.models.NewStyleModel;
import me.matl114.hacks.modules.models.SlimefunModels;
import me.matl114.hacks.utils.resource.LocalAssetsResourcePackProvider;
import net.minecraft.server.packs.repository.RepositorySource;

public class ResourceTasks {
    private static boolean initialized;

    public static final ModuleGroup moduleManager = new ModuleGroup("Resource");

    @Getter
    private static ModelExtra modelExtra;

    @Getter
    private static CustomTextures customTextures;

    @Getter
    private static NewStyleModel newStyleModel;

    @Getter
    private static SlimefunModels slimefunModels;

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        moduleManager.registerFactories(ResourceTasks::initModule);
        HackModules.registerModuleGroup(moduleManager);
    }

    /** Creates the always-enabled provider during MinecraftClient construction. */
    public static RepositorySource createLocalAssetsProvider(Path gameDirectory) {
        return new LocalAssetsResourcePackProvider(gameDirectory);
    }

    public static RepositorySource[] addLocalAssetsProvider(RepositorySource[] providers, Path gameDirectory) {
        RepositorySource[] extended = Arrays.copyOf(providers, providers.length + 1);
        extended[providers.length] = createLocalAssetsProvider(gameDirectory);
        return extended;
    }

    private static void initModule(ModuleManager manager) {
        modelExtra = new ModelExtra().register(manager);
        customTextures = new CustomTextures().register(manager);
        newStyleModel = new NewStyleModel().register(manager);
        slimefunModels = new SlimefunModels().register(manager);
    }
}
