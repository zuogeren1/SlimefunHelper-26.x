package me.matl114.accessors.access;

import net.minecraft.world.entity.LivingEntity;

/**
 * @deprecated 改用 {@link me.matl114.accessors.events.LivingEntityAccess}；此处仅为尚未迁移到 events 包的实现类保留类型。
 */
@Deprecated
public interface LivingEntityAccess<T extends LivingEntity>
        extends me.matl114.accessors.events.LivingEntityAccess<T> {
    static <T extends LivingEntity> LivingEntityAccess<T> of(T val) {
        return (LivingEntityAccess<T>) val;
    }
}
