package me.matl114.hacks.utils.transaction;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.hacks.api.EventSubscriberImpl;
import me.matl114.hacks.api.Subscriber;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;

/**
 * 从某个关键包开始延后入站包；关键包前一定有 ping 的，让这个 ping 也等到放行后才回应。流程：
 *
 * <ol>
 *   <li>{@link #canEnterDelay()} 成立并且有 handler 启用时，入站包停留 {@link #getPeekDelayNs()}，以便先读到关键包前的 transaction；
 *   <li>收到关键包（{@link #isKeyPacket}）并且有 handler 要求时开始延后：需要时在关键包前补一个 ping（{@link #shouldAddPingPacket()}），以关键包的时间戳为屏障，扣下
 *       它和之后的包，更早收到的照常通过；
 *   <li>全部 handler 允许，或者 {@link #shouldForceDelay} 要求强制放行时放行。离开世界时也强制放行。
 * </ol>
 *
 * <p>每次延后只有一个屏障、最多补一个 ping。除另有说明外，状态只在 event loop 上读写。
 *
 * @param <T> 子类自己的类型，传给 {@link DelayHandler}
 */
public abstract class TransactionDelayManager<T extends TransactionDelayManager<T>> implements Subscriber {
    protected static final Minecraft mc = Minecraft.getInstance();

    private final List<DelayHandler<T>> handlers = new CopyOnWriteArrayList<>();
    protected final int handlerPriority;
    protected final EventSubscriberImpl subscriber = new EventSubscriberImpl();

    /** 是否正在延后，任意线程可读。 */
    @Getter
    private volatile boolean delaying;

    // 开始这次延后的关键包的时间戳（ns）：更早收到的包照常通过，它自己、补在它前面的 ping（时间戳相同）和之后的包都扣下
    private long barrierNanos;

    // 上一次触发强制放行的包的时间戳（ns），离开世界或重置时为当时的入站时钟：时间戳小于等于它的包直接通过，否则刚强制放行的
    // 关键包会立刻又开始延后
    private long forceDelayNs = PacketManager.getFlushInBoundNanos();

    /** 上一次放行时的入站时钟：时间戳不大于它的包在那次放行前就已收到，可能是刚放行的包。 */
    @Getter
    private long releaseNanos = forceDelayNs;

    // 最近收到、还没回应的 transaction，主线程回应后清空
    private volatile Integer lastTransaction;
    // 已在关键包前补了 ping 的 transaction：放行前原来的 ping / pong 都要拦下
    private volatile Integer delayedTransaction;

    protected TransactionDelayManager() {
        this(0);
    }

    /** @param handlerPriority 在入站队列事件上的 handler 优先级 */
    protected TransactionDelayManager(int handlerPriority) {
        this.handlerPriority = handlerPriority;
    }

    @SuppressWarnings("unchecked")
    private T self() {
        return (T) this;
    }

    /** 能否进入延后的总条件，不成立时不询问 handler，入站包也不停留。只在玩家和世界存在时调用；已经开始的延后不受它影响。 */
    protected boolean canEnterDelay() {
        return true;
    }

    /** 进入延后前入站包停留的时间（ns），用来先读到关键包前面的 transaction 包；默认为 0，不停留。 */
    protected long getPeekDelayNs() {
        return 0L;
    }

    /**
     * 开始延后时是否在关键包前补一个 ping，由关键包的种类决定，默认不补。
     *
     * <p>只有 Grim 一定会在它前面发一个 ping 的关键包（例如玩家自己的停飞 metadata）才需要：Grim 收到这个 ping 的回应就认为
     * 客户端即将处理关键包，所以这个 ping 要和关键包一起延后。它可能已经先放行，因此补一个并拦下原来的 ping / pong；这类关键包通常
     * 还要覆写 {@link #getPeekDelayNs()}，以便先读到这个 ping。其他关键包（例如烟花移除）不要补，原来的 ping / pong 也不拦截。
     */
    protected boolean shouldAddPingPacket() {
        return false;
    }

    /** 是否不处理已被前面的 handler cancel 的包（例如 FakeLag 扣着的），等它们放行后再处理。默认照常处理。 */
    protected boolean ignoreCancelled() {
        return false;
    }

    /** 是否是要延后的关键包。 */
    protected abstract boolean isKeyPacket(Packet<?> packet);

    /** 延后期间派发到这个包时是否强制放行，默认为任意一个 handler 要求。只在玩家和世界存在时调用。 */
    protected boolean shouldForceDelay(PacketStorage.Recv storage) {
        for (var handler : handlers) {
            if (handler.shouldForceDelay(self(), storage)) return true;
        }
        return false;
    }

    /** 延后刚刚由 keyPacket 开始。 */
    protected void onDelayStart(PacketStorage.Recv keyPacket) {}

    /** 延后期间扣下了一个包，每次派发都会调用，新收到的包状态为 FLUSH。 */
    protected void onHoldPacket(PacketStorage.Recv storage, Packet<?> packet) {}

    /** 延后已经结束，扣下的包即将放行。 */
    protected void onDelayEnd() {}

    /** 重复注册同一个 handler 无效。 */
    public synchronized void registerHandler(DelayHandler<T> handler) {
        if (!handlers.contains(handler)) handlers.add(handler);
    }

    public synchronized void unregisterHandler(DelayHandler<T> handler) {
        handlers.remove(handler);
    }

    /** 注册入站队列、ping / pong 和 worldShutdownEvent 上的监听器。 */
    @Override
    public void registerAll() {
        subscriber.registerListener(PacketManager.getPacketQueueInEvent(), this::onQueueIn, handlerPriority);
        subscriber.registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundPingPacket.class),
                this::onPing,
                Integer.MIN_VALUE);
        subscriber.registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPongPacket.class), this::onPong, Integer.MIN_VALUE);
        subscriber.registerListener(PacketManager.getWorldShutdownEvent(), this::onShutdown);
        subscriber.registerAll();
    }

    /** 注销监听器，保留已注册的 handler。正在延后时强制放行。 */
    @Override
    public void unregisterAll() {
        subscriber.unregisterAll();
        reset();
    }

    /** 强制放行并丢弃全部状态。任意线程可用，已在 event loop 上就同步执行。 */
    public void reset() {
        PacketManager.schedule(this::resetBody);
    }

    // 收到离开世界的包时，入站队列在这个包派发事件前 flush，所以已扣下的包先处理
    protected void onShutdown(Event<LeaveWorld> event) {
        resetBody();
    }

    /** 离开世界和 {@link #reset()} 的处理，在 event loop 上调用。 */
    protected void resetBody() {
        if (delaying) {
            forceDelayNs = PacketManager.getFlushInBoundNanos();
            stopDelay(true);
        }
        lastTransaction = null;
        delayedTransaction = null;
    }

    protected void onQueueIn(Event<PacketStorage.Recv> event) {
        if (ignoreCancelled() && event.isCancelled()) return;
        PacketStorage.Recv storage = event.context;
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(storage.packetType())) return;
        Packet<?> packet = storage instanceof PacketStorageRecvImpl impl ? impl.packet() : null;
        if (packet instanceof ClientboundPingPacket ping) {
            lastTransaction = ping.getId();
        }
        boolean inWorld = mc.player != null && mc.level != null;
        if (delaying) {
            // 在关键包之前收到，只是因为 peek 还留在队列里：不属于这次延后
            if (storage.timestampNanos() - barrierNanos < 0) return;
            event.cancel();
            if (inWorld && packet != null) onHoldPacket(storage, packet);
            boolean forceDelay = !inWorld || shouldForceDelay(storage);
            if (forceDelay || allCanStopDelay()) {
                if (forceDelay) forceDelayNs = storage.timestampNanos();
                stopDelay(forceDelay);
            }
            return;
        }
        if (storage.timestampNanos() - forceDelayNs <= 0) return;
        if (!inWorld || !canEnterDelay() || !anyEnabled()) return;

        // give enough time to peek the transaction packet before the key packet comes
        if (PacketManager.getFlushInBoundNanos() - storage.timestampNanos() < getPeekDelayNs()) {
            event.cancel();
        }
        if (storage instanceof PacketStorageRecvImpl impl && isKeyPacket(packet) && anyShouldStartDelay(storage)) {
            startDelay(impl);
            event.cancel();
        }
    }

    private void startDelay(PacketStorageRecvImpl keyPacket) {
        barrierNanos = keyPacket.timestampNanos();
        delaying = true;
        onDelayStart(keyPacket);
        for (var handler : handlers) {
            handler.onStartDelay(self());
        }
        Integer transaction = lastTransaction;
        if (transaction != null && shouldAddPingPacket()) {
            // 直接进入队列，不派发事件，排在关键包前面
            PacketManager.addToQueueIn(new PacketStorageRecvImpl(
                    new ClientboundPingPacket(transaction),
                    keyPacket.timestampNanos(),
                    keyPacket.connection(),
                    keyPacket.callback()));
            delayedTransaction = transaction;
        }
    }

    private void stopDelay(boolean force) {
        releaseNanos = PacketManager.getFlushInBoundNanos();
        delaying = false;
        delayedTransaction = null;
        onDelayEnd();
        for (var handler : handlers) {
            handler.onStopDelay(self(), force);
        }
        PacketManager.scheduleImmediateFlush();
    }

    // 主线程处理 ping 之前：这个 transaction 已经补在关键包前面，原来的 ping 不再处理
    private void onPing(Event<ClientboundPingPacket> event) {
        if (mc.player == null || mc.level == null || event.isCancelled()) return;
        Integer delayed = delayedTransaction;
        if (delayed != null && event.context.getId() == delayed) {
            delayedTransaction = null;
            event.cancel();
        }
    }

    // 发出 pong 时：回应已经补过 ping 的 transaction 时拦下，等放行后由补的 ping 回应
    private void onPong(Event<ServerboundPongPacket> event) {
        if (mc.player == null || mc.level == null || event.isCancelled()) return;
        int parameter = event.context.getId();
        Integer last = lastTransaction;
        if (last != null && last == parameter) {
            lastTransaction = null;
        }
        Integer delayed = delayedTransaction;
        if (delayed != null && delayed == parameter) {
            delayedTransaction = null;
            event.cancel();
        }
    }

    private boolean anyEnabled() {
        for (var handler : handlers) {
            if (handler.isEnabled(self())) return true;
        }
        return false;
    }

    private boolean anyShouldStartDelay(PacketStorage.Recv keyPacket) {
        for (var handler : handlers) {
            if (handler.shouldStartDelay(self(), keyPacket)) return true;
        }
        return false;
    }

    // 不能短路：handler 可能在这里记录自己的延后时间
    private boolean allCanStopDelay() {
        boolean result = true;
        for (var handler : handlers) {
            result &= handler.canStopDelay(self());
        }
        return result;
    }
}
