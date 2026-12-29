package me.matl114.hacks.modules.render;

import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.MouseScrollAction;
import me.matl114.events.impl.Teleportation;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.entity.CameraEntity;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.MathUtils;
import me.matl114.utils.collections.FPoint;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public class Freecam extends BaseModule implements LegalMovementManager.MovementModifier {
    public final ModulePath freecam = makePath(Configs.RENDER_CONFIG, "freecam");
    private static LegalMovementManager.DelegateMovementModifier instance;

    public Freecam() {
        super("Freecam");
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(freecam.add("enable")).build();

    public final KeyBindRef keyBind = moduleEntry(
                    freecam.add("enable-hotkey"), new MultiKeyBind(KeyCode.KEY_U), freecam.add("enable"))
            .build();

    public final DoubleRef speed = builder(freecam.add("speed"), DoubleRef.TYPE)
            .defaultValue(1.0D)
            .validator(Configs.doubleRange(0.0, 100000))
            .updateListener(s -> currentSpeed = s)
            .build();

    public final NBTRef<OptionalPrimitive<Double>> speedAdjust = builder(
                    freecam.add("speed-adjust"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 0.05))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerListener(Listener.getWorldSwitchPoint(), this::onWorldSwitch);
        registerListener(Listener.getTeleportationConfirm(), this::onPosResync);
        registerListener(Listener.getPreTick(), this::onPreTick, Integer.MIN_VALUE);
        registerListener(Listener.getPostTick(), this::onPostTick, Integer.MAX_VALUE);
        registerListener(Listener.getPlayerKeyboardInputTick(), this::onKeyboardInputTick);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundInteractPacket.class), this::onStopInteractWithSelf);
        registerListener(Listener.getPlayerChangeLook(), this::onPlayerChangeLook);
        registerListener(Listener.getMouseScroll(), this::onScrollSpeedAdjust);
    }

    CameraEntity camera;
    CameraEntity displayEntity;
    double currentSpeed = 0.0D;

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        initializeCamera();
    }

    @Override
    public int priority() {
        return PRIORITY_LOW;
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        removeCamera();
    }

    public void onWorldSwitch() {
        if (enable.get()) {
            Tasks.scheduleDelayed(this::initializeCamera, 1);
        }
    }

    public void initializeCamera() {
        removeCamera();
        if (mc.player == null) return;
        camera = new CameraEntity(mc.level, mc.player, GameType.SPECTATOR, true);
        currentSpeed = speed.get();
        displayEntity = new CameraEntity(mc.level, mc.player, GameType.CREATIVE, false);
        mc.level.addEntity(camera);
        mc.level.addEntity(displayEntity);
        mc.setCameraEntity(camera);
    }

    public void removeCamera() {
        if (camera != null) {
            camera.remove(Entity.RemovalReason.DISCARDED);
        }
        if (displayEntity != null) {
            displayEntity.remove(Entity.RemovalReason.DISCARDED);
        }
        // only restore camera if camera not change
        if (mc.getCameraEntity() == camera) {
            mc.setCameraEntity(mc.player);
        }
        camera = null;
        currentSpeed = 0.0D;
        displayEntity = null;
    }

    public void onPosResync(Event<Teleportation> resync) {
        if (camera == null) return;
        Teleportation info = resync.context();
        Vec3 vec3d = info.vec3d();
        // may be a tp
        if (camera.position().distanceToSqr(vec3d) > MathUtils.s2(100)) {
            camera.setPos(vec3d);
        }
    }

    public void onStopInteractWithSelf(Event<ServerboundInteractPacket> packet) {
        if (camera != null) {
            var p = packet.context();
            if (displayEntity != null && p.entityId == displayEntity.getId()) {
                packet.cancel();
                return;
            }
            if (mc.player != null && p.entityId == mc.player.getId()) {
                packet.cancel();
                return;
            }
        }
    }

    public void onPlayerChangeLook(Event<FPoint> event) {
        if (camera == null) return;
        camera.turn(event.context.x, event.context.y);
        event.cancel();
    }

    public void onScrollSpeedAdjust(Event<MouseScrollAction> event) {
        if (ClientUtils.getScreen(mc) != null) {
            return;
        }
        if (enable.get() && camera != null && speedAdjust.get().isPresent()) {
            currentSpeed = Math.clamp(
                    currentSpeed + event.context.vertical() * speedAdjust.get().getValue(), 0.0D, 1000.0D);
            event.cancel();
        }
    }

    // the user's keys; all but sprint are taken out of the options from the pre tick to the end of the post tick
    private PlayerInputUtils.Input cachedInput;
    private Screen screenWhenConsumed;

    /**
     * Before every other handler of the tick: takes WASD, jump and sneak out of the options, so that no module that reads
     * them (ElytraFlight, Flight, ...) moves the player with the keys meant for the camera. Sprint is left alone, sneak
     * is given back in {@link #onKeyboardInputTick}.
     */
    public void onPreTick() {
        cachedInput = null;
        if (checkNull() || camera == null) return;
        screenWhenConsumed = ClientUtils.getScreen(mc);
        consumeKeys();
    }

    private void consumeKeys() {
        PlayerInputUtils.Input keys = PlayerInputUtils.of(mc.options);
        cachedInput = cachedInput == null ? keys : merge(cachedInput, keys);
        setKeys(PlayerInputUtils.EMPTY);
    }

    /**
     * After every other handler of the tick. A key that is held down sends no further press event, so its state has to
     * be put back; not when a screen has been opened in this tick, which releases all keys.
     */
    public void onPostTick() {
        PlayerInputUtils.Input keys = cachedInput;
        cachedInput = null;
        if (keys == null || ClientUtils.getScreen(mc) != null && ClientUtils.getScreen(mc) != screenWhenConsumed) return;
        setKeys(merge(keys, PlayerInputUtils.of(mc.options)));
    }

    /** The keys of {@code a} and {@code b} together; sprint is the current one. */
    private static PlayerInputUtils.Input merge(PlayerInputUtils.Input a, PlayerInputUtils.Input b) {
        return new PlayerInputUtils.Input(
                a.forward() || b.forward(),
                a.backward() || b.backward(),
                a.left() || b.left(),
                a.right() || b.right(),
                a.jump() || b.jump(),
                a.sneak() || b.sneak(),
                b.sprint());
    }

    /** Sets all keys but sprint. */
    private void setKeys(PlayerInputUtils.Input keys) {
        mc.options.keyUp.setDown(keys.forward());
        mc.options.keyDown.setDown(keys.backward());
        mc.options.keyLeft.setDown(keys.left());
        mc.options.keyRight.setDown(keys.right());
        mc.options.keyJump.setDown(keys.jump());
        // in toggle mode setDown(false) does nothing and setDown(true) flips the state
        KeyMapping sneak = mc.options.keyShift;
        if (sneak.isDown() != keys.sneak()) sneak.setDown(keys.sneak());
        if (sneak.isDown() != keys.sneak()) sneak.setDown(true);
    }

    /** Gives sneak back to the player, before the inputs of PlayerInputManager are applied on top. */
    public void onKeyboardInputTick(Event<ClientInput> event) {
        if (cachedInput == null || !cachedInput.sneak()) return;
        PlayerInputUtils.of(event.context()).sneak(true).applyInput(event.context());
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (camera == null || cachedInput == null) return;
        // closing a screen reads the keys again, possibly since the pre tick
        consumeKeys();
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        PlayerInputUtils.Input i0 = cachedInput;
        Vec3 movement = new Vec3(i0.sidewaysSpeed(), i0.upwardSpeed(), i0.forwardSpeed());
        Vec3 vec3d = EntityUtils.movementInputToVelocity(movement, (float) currentSpeed, camera.getYRot());
        camera.setDeltaMovement(vec3d);
        // keep sneak for interacting
        player.setShiftKeyDown(i0.sneak());
    }

    @Override
    public void applyBeforeInputPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        // used for sending packets
        if (camera != null && mc.getCameraEntity() == camera) {
            mc.setCameraEntity(movementManagerEvent.context.playerStatus.entity);
        }
    }

    @Override
    public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        if (camera != null && mc.getCameraEntity() == camera) {
            mc.setCameraEntity(movementManagerEvent.context.playerStatus.entity);
        }
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        if (camera != null && mc.getCameraEntity() == movementManagerEvent.context.playerStatus.entity) {
            mc.setCameraEntity(camera);
        }
    }
}
