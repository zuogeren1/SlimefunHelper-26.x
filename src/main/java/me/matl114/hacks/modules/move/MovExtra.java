package me.matl114.hacks.modules.move;

import java.util.Objects;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.events.EntityAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.phys.Vec3;

public class MovExtra extends BaseModule {
    public final ModulePath moveSafety = makePath(Configs.MOV_CONFIG, "move-safety");
    public final ModulePath flight = moveSafety.add("flight");
    public static MovExtra INSTANCE;

    public MovExtra() {
        super("MovExtra");
        INSTANCE = this;
    }

    public final FlagRef noStepHeightFeature =
            flagBuilder(moveSafety.add("disable-stepheight-feature")).build();

    public final KeyBindRef toggleFlyStateKeyBind = hotkey(flight.add("toggle-flying"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::onFlightToggle))
            .build();

    public final FlagRef noJumpDelay =
            flagBuilder(moveSafety.add("disable-jump-delay")).build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPlayerNotFlyJumpPoint(), this::onJumpDelay);
    }

    public boolean isFlyingControlled() {
        if (checkNull()) return false;
        var flightModule = Flight.INSTANCE;
        var boatFlyModule = BoatFly.INSTANCE;
        return (flightModule != null
                        && flightModule.isActive()
                        && mc.player.getAbilities().flying
                        && !mc.player.isPassenger())
                || (boatFlyModule != null && boatFlyModule.isActive() && mc.player.isPassenger());
    }

    public void onFlightToggle() {
        if (mc.player == null) return;
        if (mc.player.isFallFlying()) {
            // stop fallflying
            mc.getConnection()
                    .send(new ServerboundPlayerCommandPacket(
                            mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            EntityAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
        } else {
            if (mc.player.getAbilities().flying) {
                mc.player.getAbilities().flying = false;
            } else if (mc.player.getAbilities().mayfly) {
                mc.player.getAbilities().flying = true;
                // mc.player.setPos(mc.player.getX(), mc.player.getY() + 0.001, mc.player.getZ());
                Vec3 vec3d = mc.player.getDeltaMovement();
                mc.player.setDeltaMovement(vec3d.x, 0, vec3d.z);
                mc.player.setOnGround(false);
            } else {
                Debug.chat("You are not allowed to fly");
            }
        }
    }

    public void onJumpDelay(Event<Integer> event) {
        if (noJumpDelay.get()) {
            event.context(0);
        }
    }

    public void sendPacketsForInventoryAction() {
        sendSprintPacketsForInventoryAction();
        if (DisablerManager.INSTANCE.isInventoryWalkFix()) {
            if (ViaFabricPlusHooks.isSupportEndTick()) {
                sendNoMultiActionInputPacket(mc.player);
            }
        }
    }

    public void sendSprintPacketsForInventoryAction() {
        if (DisablerManager.INSTANCE.isInventorySprintFix()) {
            LocalPlayer player = mc.player;
            // only sprint need to be toggled
            PlayerStateManager.INSTANCE.sendSprintStatus(false, true);
            DisablerManager.INSTANCE.hasAnySprintPacketAlreadyOrPending = true;
        }
    }

    public void sendInputPacketsForInventoryAction() {
        if (DisablerManager.INSTANCE.isInventoryWalkFix() && ViaFabricPlusHooks.isSupportEndTick()) {
            LocalPlayer player = mc.player;
            sendNoMultiActionInputPacket(player);
        }
    }

    private void sendNoMultiActionInputPacket(LocalPlayer player) {
        if (PlayerStateManager.INSTANCE.lastInput.hasMovement()
                || PlayerStateManager.INSTANCE.lastInput.sprint()
                || (ViaFabricPlusHooks.getInstance().getCurrentVersion().isHigherOrEqualTo(21, 9)
                        && PlayerStateManager.INSTANCE.lastInput.sneak())) {
            PlayerInputUtils.Input input = PlayerStateManager.INSTANCE.lastInput.clone();
            input.right(false)
                    .left(false)
                    .forward(false)
                    .backward(false)
                    .jump(false)
                    .sprint(false);
            if (ViaFabricPlusHooks.getInstance().getCurrentVersion().isHigherOrEqualTo(21, 9)) {
                input.sneak(false);
            }
            if (!Objects.equals(PlayerStateManager.INSTANCE.lastInput, input)) {
                input.sendPlayerInputPacket();
                ClientPlayerEntityAccess.of(player).resyncInput();
            }
        }
    }
    // mostly same as InventoryAction packets
    public void sendPacketsForPreStartFallFlying() {
        if (DisablerManager.INSTANCE.isElytraInputFix() && ViaFabricPlusHooks.isSupportEndTick()) {
            if (PlayerStateManager.INSTANCE.lastInput.jump()) {
                var input = PlayerInputUtils.of(mc.player).jump(false);
                input.sendPlayerInputPacket();
                input.applyInput(mc.player);
            }
        }
    }

    public void sendPacketsForPostStartFallFlying() {
        if (DisablerManager.INSTANCE.isElytraInputFix() && ViaFabricPlusHooks.isSupportEndTick()) {
            if (!PlayerStateManager.INSTANCE.lastInput.jump() && mc.options.keyJump.isDown()) {
                var input = PlayerInputUtils.of(mc.player).jump(true);
                input.sendPlayerInputPacket();
                input.applyInput(mc.player);
                if (DisablerManager.INSTANCE.isGrimBadPacketsFix()) {
                    mc.getConnection().send(new ServerboundPongPacket(Integer.MIN_VALUE));
                }
            }
        }
    }
}
