package me.matl114.hacks.utils.move.goal;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Reach block column (x, z) at any height (Baritone GoalXZ). */
public record GoalXZ(int x, int z) implements IPathGoal {
    @Override
    public Vec3 sample() {
        Minecraft mc = Minecraft.getInstance();
        double y = mc.player == null ? 0.0D : mc.player.getY();
        return new Vec3(x + 0.5D, y, z + 0.5D);
    }

    @Override
    public boolean isInGoal(Vec3 playerPos) {
        return (int) Math.floor(playerPos.x) == x && (int) Math.floor(playerPos.z) == z;
    }
}
