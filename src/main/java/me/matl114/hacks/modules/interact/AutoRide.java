package me.matl114.hacks.modules.interact;

import javax.swing.*;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.combat.CombatExtra;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.InteractUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HasCustomInventoryScreen;
import net.minecraft.world.entity.ItemSteerable;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;

public class AutoRide extends BaseModule {
    public AutoRide() {
        super("AutoRide");
        bindFlag(enable);
    }

    public final ModulePath autoRide = makePath(Configs.INTERACT_CONFIG, "interaction-tweaks.auto-ride");
    public final FlagRef enable = flagBuilder(autoRide.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(autoRide.addHotkey(), new MultiKeyBind(), autoRide.addEnable())
            .build();

    public final IntRef cd = intBuilder(autoRide.add("interact-cooldown"))
            .defaultValue(4)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::handleInput);
    }

    Entity lastEntity;
    int cd1 = 0;

    public void handleInput() {
        if (enable.get() && checkUse() && !mc.player.isPassenger()) {
            if (++cd1 > cd.get()) {
                cd1 = 0;
                double reach = CombatExtra.INSTANCE.getAttackRange();
                AABB box = mc.player.getBoundingBox().inflate(reach + 3, reach + 3, reach + 3);
                var entites = mc.level.getEntities(
                        mc.player,
                        box,
                        (entity) -> isRideable(entity)
                                && TargetSelector.INSTANCE.isWithinAttackRange(mc.player.position(), entity, reach));
                Entity selected = null;
                for (var re : entites) {
                    if (re == lastEntity) {
                        selected = re;
                    }
                }
                if (selected == null) {
                    for (var re : entites) {
                        selected = re;
                    }
                }
                lastEntity = selected;
                if (selected != null) {
                    var boxxx = lastEntity.getBoundingBox();
                    var re = new EntityHitResult(lastEntity, boxxx.getCenter().add(0, boxxx.getYsize() / 2, 0));
                    InteractUtils.simulateInteractEntity(re);
                }
            }
        }
    }

    private boolean isRideable(Entity entity) {
        return entity instanceof VehicleEntity
                || entity instanceof HasCustomInventoryScreen
                || entity instanceof ItemSteerable
                || entity instanceof HappyGhast;
    }
}
