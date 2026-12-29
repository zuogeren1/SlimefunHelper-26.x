package me.matl114.hacks.utils.transaction;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import me.matl114.events.Event;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.api.EventSubscriberImpl;
import me.matl114.hacks.api.Subscriber;

public class PacketGateIn implements Subscriber {
    protected final BooleanSupplier enable;

    protected final Predicate<PacketStorage.Recv> startQueue;

    protected final Predicate<PacketStorage.Recv> stopQueue;

    protected final int handlerPriority;

    // 正在生效的扣包会话，不在扣包时为 null。只在 event loop 上写
    @Nullable
    protected volatile Object queueSession = null;

    // 最近一次操作的令牌：开始扣包、stopQueue、离开世界各自换上一个新令牌（非 null）。只有 event loop 在确认已经停止扣包时，
    // 才用 CAS 把令牌清为 null，所以 session == null 时 queueSession 一定为 null
    private final AtomicReference<Object> session = new AtomicReference<>();

    protected final EventSubscriberImpl subscriber = new EventSubscriberImpl();

    private boolean registered = false;

    public PacketGateIn(
            BooleanSupplier enable, Predicate<PacketStorage.Recv> startQueue, Predicate<PacketStorage.Recv> stopQueue) {
        this(enable, startQueue, stopQueue, 0);
    }

    /** @param handlerPriority 在入站队列事件上的 handler 优先级 */
    public PacketGateIn(
            BooleanSupplier enable,
            Predicate<PacketStorage.Recv> startQueue,
            Predicate<PacketStorage.Recv> stopQueue,
            int handlerPriority) {
        this.enable = enable;
        this.startQueue = startQueue;
        this.stopQueue = stopQueue;
        this.handlerPriority = handlerPriority;
    }

    /** 注册入站队列事件和 worldShutdownEvent 上的监听器。重复调用无效。 */
    @Override
    public void registerAll() {
        if (registered) return;
        registered = true;
        subscriber.registerListener(PacketManager.getPacketQueueInEvent(), this::onQueueIn, handlerPriority);
        subscriber.registerListener(PacketManager.getWorldShutdownEvent(), this::onShutdown);
        subscriber.registerAll();
    }

    /** 注销监听器。正在扣包时停止扣包，已扣下的包随入站队列的定时 flush 放行。 */
    @Override
    public void unregisterAll() {
        registered = false;
        subscriber.unregisterAll();
        stopQueue();
    }

    /** 准确的扣包状态，只能在 event loop 上调用。 */
    public boolean isQueueing() {
        return queueSession != null;
    }

    /**
     * 不安全的读取，任意线程可用。返回 false 时一定已经停止扣包；返回 true 时可能正在扣包，或者已经调用了 stopQueue 但还没在
     * event loop 上完成。
     */
    public boolean isQueueingUnsafe() {
        return queueSession != null || session.get() != null;
    }

    protected void onQueueIn(Event<PacketStorage.Recv> event) {
        PacketStorage.Recv packet = event.context();
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(packet.packetType())) {
            return;
        }
        if (queueSession != null) {
            event.cancel();
            if (!enable.getAsBoolean()
                    || PacketManager.isDisconnectOrRespawn(packet.packetType())
                    || stopQueue.test(packet)) {
                close();
            }
            return;
        }
        if (enable.getAsBoolean() && startQueue.test(packet)) {
            Object token = new Object();
            // 先设 session 再设 queueSession：其他线程不会看到 session == null 而 queueSession != null
            session.set(token);
            queueSession = token;
            event.cancel();
        }
    }

    /**
     * 离开世界（断线、进入 reconfiguration、切换维度，即 worldShutdownEvent）时停止扣包。收到离开世界的包时，入站队列在这个包
     * 派发事件前 flush，所以已扣下的包先处理。
     */
    protected void onShutdown(Event<LeaveWorld> event) {
        Object token = new Object();
        session.set(token);
        close();
        clearIfLatest(token);
    }

    /** 停止扣包，并要求在下一个包到达前放行入站队列。任意线程可用，已在 event loop 上就同步执行。已经停止时什么都不做。 */
    public void stopQueue() {
        if (!isQueueingUnsafe()) return;
        Object token = new Object();
        session.set(token);
        PacketManager.schedule(() -> {
            close();
            clearIfLatest(token);
        });
    }

    // event loop only：停止扣包。session 仍是这次扣包的令牌（之后没有别的操作）时清空，否则交给之后的操作
    private void close() {
        Object active = queueSession;
        if (active == null) return;
        queueSession = null;
        session.compareAndSet(active, null);
        PacketManager.scheduleImmediateFlush();
    }

    // event loop only：已经停止扣包，并且 token 之后没有别的操作时，把 session 清为 null
    private void clearIfLatest(Object token) {
        if (queueSession == null) {
            session.compareAndSet(token, null);
        }
    }
}
