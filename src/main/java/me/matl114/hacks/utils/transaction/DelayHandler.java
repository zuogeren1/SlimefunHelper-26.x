package me.matl114.hacks.utils.transaction;

import me.matl114.events.packets.PacketStorage;

/**
 * 是否延后关键包的一个条件，由 {@link TransactionDelayManager} 询问：任意一个启用就开始检查入站包，任意一个要求就开始延后，全部
 * 允许才放行，任意一个要求强制放行就立刻放行。
 *
 * <p>都在网络 event loop 上调用，读取主线程写的状态时要用 volatile。除 {@link #onStopDelay} 外只在玩家和世界存在时调用。各 handler 的调用顺序不作保证。
 *
 * @param <T> 所属的管理器类型，每个方法都传入正在询问的管理器
 */
public interface DelayHandler<T extends TransactionDelayManager<T>> {
    /** 现在是否需要检查关键包。任意一个为 true 时入站包才会短暂停留，以便在关键包前读到 transaction 包。 */
    boolean isEnabled(T manager);

    /** 收到关键包 keyPacket，是否要开始延后。自己没有启用时必须返回 false。 */
    boolean shouldStartDelay(T manager, PacketStorage.Recv keyPacket);

    /** 延后期间是否允许放行。自己不需要延后（包括没有启用）时必须返回 true，否则会卡住其他 handler 的放行。 */
    boolean canStopDelay(T manager);

    /** 延后期间派发到 packet 时是否强制放行，不管其他 handler 是否允许：packet 和比它更早收到的包都直接通过，不会再次延后。 */
    default boolean shouldForceDelay(T manager, PacketStorage.Recv packet) {
        return false;
    }

    /** 新的一次延后开始，不管是哪个 handler 要求的，所有 handler 都会收到。 */
    default void onStartDelay(T manager) {}

    /**
     * 延后结束，扣下的包即将放行，所有 handler 都会收到。离开世界时也会调用，这时玩家和世界可能不存在。
     *
     * @param force true 为强制放行（{@link #shouldForceDelay}、离开世界或重置），false 为全部 handler 允许放行
     */
    default void onStopDelay(T manager, boolean force) {}
}
