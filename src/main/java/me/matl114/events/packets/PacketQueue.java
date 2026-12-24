package me.matl114.events.packets;

import java.util.ArrayDeque;
import lombok.Getter;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.annotations.Cancelable;
import me.matl114.events.annotations.ExtraArgs;
import me.matl114.events.channels.EventChannel;
import net.minecraft.network.Connection;

/**
 * 出站链上的一层。由 {@link me.matl114.events.PacketManager#getPacketQueue(int)} 创建，创建后一直存在。
 *
 * <p>{@link #queueChannel} 上的 handler cancel 一个包，表示这一层扣下它；扣下的包按到达顺序存入缓冲区，只能由这一层放行。
 * 缓冲区只在网络 event loop 上读写。
 */
public final class PacketQueue {
    /** 兜底层的优先级，{@link me.matl114.events.PacketManager#getPacketQueueOutEvent()} 是这一层的 channel。 */
    public static final int FALLBACK_PRIORITY = Integer.MAX_VALUE;

    @Getter
    private final int priority;

    /**
     * 包到达这一层时派发；handler cancel 表示扣下。只有这一层持有这个 channel，所以事件里不带优先级。额外参数：0 为连接
     * （Via 发出的包为 null）。
     */
    @Getter
    @Cancelable
    @ExtraArgs({Connection.class})
    private final EventChannel<PacketStorage.Send> queueChannel;

    /**
     * 这一层被 flush 时派发：缓冲区已经清空、放行的包还没交给外层之前；缓冲区为空时也派发。只能看，不能 cancel。先派发全局的
     * {@link me.matl114.events.PacketManager#getQueuePostFlushEvent()}，再派发这里，两者共用同一个事件。
     */
    @Getter
    @Broadcast
    private final EventChannel<PacketQueue> postFlushChannel = new EventChannel<>();

    // only in event loop
    final ArrayDeque<PacketStorage.Send> packetQueue = new ArrayDeque<>();

    public PacketQueue(int prio, EventChannel<PacketStorage.Send> queueChannel) {
        this.priority = prio;
        this.queueChannel = queueChannel;
    }

    /** 缓冲区里的包数。只在 event loop 上读取才准确。 */
    public int size() {
        return packetQueue.size();
    }

    public boolean isBufferEmpty() {
        return packetQueue.isEmpty();
    }

    /** 只供 PacketManager 使用：取出整个缓冲区。 */
    public ArrayDeque<PacketStorage.Send> buffer() {
        return packetQueue;
    }

    @Override
    public String toString() {
        return "PacketQueue{priority=" + priority + ", size=" + packetQueue.size() + "}";
    }
}
