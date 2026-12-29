package me.matl114.hooks.interfaces.xaeroworldmap;

/** A rectangle of whole chunks selected on the world map, all bounds inclusive. */
public record MapRegion(int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
    public int minX() {
        return minChunkX << 4;
    }

    public int minZ() {
        return minChunkZ << 4;
    }

    public int maxX() {
        return (maxChunkX << 4) + 15;
    }

    public int maxZ() {
        return (maxChunkZ << 4) + 15;
    }

    public int chunksX() {
        return maxChunkX - minChunkX + 1;
    }

    public int chunksZ() {
        return maxChunkZ - minChunkZ + 1;
    }

    /** Whether the block column is inside. */
    public boolean contains(int x, int z) {
        return x >= minX() && x <= maxX() && z >= minZ() && z <= maxZ();
    }
}
