package me.matl114.hacks.modules.task;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import net.minecraft.client.player.LocalPlayer;

public class MovementManager extends BaseModule {
    public static MovementManager INSTANCE;

    public MovementManager() {
        super("MovementManager");
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPlayerInitConfiguration(), this::configurePipelinesForPlayer);
    }

    public static final LegalMovementManager.ModifierPipeline PLAYER_PIPELINE_0 =
            new LegalMovementManager.ModifierPipeline(0) {
                @Override
                public int priority() {
                    return 0;
                }
            };
    private static final Map<String, LegalMovementManager.DelegateMovementModifier> instanceMap = new LinkedHashMap<>();
    // the factory each owner's delegate was added to PLAYER_PIPELINE_0 with, kept for unregistering
    private static final Map<String, Supplier<LegalMovementManager.MovementModifier>> factoryMap =
            new LinkedHashMap<>();

    public static <T extends BaseModule> void registerMovementPipeline(T clazz) {
        registerMovementPipeline(clazz.getClass().getName(), clazz);
    }

    public static <T extends BaseModule> void registerMovementPipeline(String owner, T clazz) {
        if (LegalMovementManager.MovementModifier.class.isAssignableFrom(clazz.getClass())) {
            LegalMovementManager.MovementModifier movementModifier = (LegalMovementManager.MovementModifier) clazz;
            var delegate = instanceMap.computeIfAbsent(owner, (v) -> {
                var re = new LegalMovementManager.DelegateMovementModifier(() -> movementModifier);
                Supplier<LegalMovementManager.MovementModifier> factory = () -> re;
                factoryMap.put(owner, factory);
                PLAYER_PIPELINE_0.addMovementModifierFactory(factory);
                return re;
            });
            delegate.setDelegate(() -> movementModifier);
        }
    }

    public static <T extends BaseModule> boolean unregisterMovementPipeline(T clazz) {
        return unregisterMovementPipeline(clazz.getClass().getName());
    }

    /**
     * Removes the movement modifier registered for {@code owner} from the pipeline, for the current player and every
     * later one. Registering the owner again adds it back at the end of its priority. Do not call it from inside a
     * movement stage.
     *
     * @return whether {@code owner} was registered
     */
    public static boolean unregisterMovementPipeline(String owner) {
        var delegate = instanceMap.remove(owner);
        var factory = factoryMap.remove(owner);
        if (delegate == null || factory == null) {
            return false;
        }
        return PLAYER_PIPELINE_0.removeMovementModifierFactory(factory);
    }

    public static boolean isMovementPipelineRegistered(String owner) {
        return instanceMap.containsKey(owner);
    }

    public void configurePipelinesForPlayer(Event<LocalPlayer> playerEvent) {
        var player = playerEvent.context();
        var legalMovement = ClientPlayerEntityAccess.of(player).getLegalMovementManager();
        PLAYER_PIPELINE_0.resetForNewPlayer(player);
        legalMovement.addMovementModifier(PLAYER_PIPELINE_0);
    }
}
