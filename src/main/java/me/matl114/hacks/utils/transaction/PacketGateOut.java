package me.matl114.hacks.utils.transaction;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.packets.PacketQueue;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.api.EventSubscriberImpl;
import me.matl114.hacks.api.Subscriber;

public class PacketGateOut implements Subscriber {
    @Getter
    protected final PacketQueue layer;

    /** 默认的扣包判定：跳过 keepAlive、聊天、命令等包，其余都扣。 */
    public static final Predicate<PacketStorage.Send> DEFAULT_QUEUE_PREDICATE =
            send -> !PacketManager.isAsyncOrNotTransactionC2SPacket(send.packetType());

    // 正在生效的扣包会话，不在扣包时为 null。只在 event loop 上写；volatile 只为了 isQueueingUnsafe 能在其他线程读
    @Nullable
    protected volatile Object queueSession = null;

    // 最近一次操作的令牌。startQueue / stopQueue / pauseQueue / flush / 离开世界各自换上一个新令牌（非 null），任意线程可写；
    // 换上新令牌就让之前还没生效的 startQueue 作废。只有 event loop 在确认已经停止扣包（queueSession == null）时，才用 CAS 把
    // 自己处理完的那个令牌清为 null，所以 session == null 时 queueSession 一定为 null
    private final AtomicReference<Object> session = new AtomicReference<>();

    /** 扣包时这个包是否要扣，在 event loop 上调用。 */
    @Getter
    protected final Predicate<PacketStorage.Send> queuePredicate;

    protected final int handlerPriority;

    protected final EventSubscriberImpl subscriber = new EventSubscriberImpl();

    private boolean registered = false;

    private Runnable forceCloseHandler = () -> {};

    public PacketGateOut(PacketQueue layer) {
        this(layer, 0, DEFAULT_QUEUE_PREDICATE);
    }

    public PacketGateOut(PacketQueue layer, Predicate<PacketStorage.Send> queuePredicate) {
        this(layer, 0, queuePredicate);
    }

    public PacketGateOut(PacketQueue layer, int handlerPriority) {
        this(layer, handlerPriority, DEFAULT_QUEUE_PREDICATE);
    }

    /**
     * @param handlerPriority onQueue 在这一层 channel 上的 handler 优先级
     * @param queuePredicate 扣包时这个包是否要扣，默认为 {@link #DEFAULT_QUEUE_PREDICATE}
     */
    public PacketGateOut(PacketQueue layer, int handlerPriority, Predicate<PacketStorage.Send> queuePredicate) {
        this.layer = layer;
        this.handlerPriority = handlerPriority;
        this.queuePredicate = queuePredicate;
    }

    /** 扣包被 flush 关闭或离开世界时的处理，在 event loop 上调用，调用时扣包已经停止。 */
    public PacketGateOut onForceClose(Runnable handler) {
        this.forceCloseHandler = handler;
        return this;
    }

    /** 注册 queueChannel、这一层的 flush 后事件和 worldShutdownEvent 上的监听器。重复调用无效。 */
    @Override
    public void registerAll() {
        if (registered) return;
        registered = true;
        subscriber.registerListener(layer.getQueueChannel(), this::onQueue, handlerPriority);
        subscriber.registerListener(layer.getPostFlushChannel(), this::onLayerFlush);
        subscriber.registerListener(PacketManager.getWorldShutdownEvent(), this::onShutdown);
        subscriber.registerAll();
    }

    @Override
    public void unregisterAll() {
        registered = false;
        subscriber.unregisterAll();
    }

    /** 准确的扣包状态，只能在 event loop 上调用。 */
    public boolean isQueueing() {
        return queueSession != null;
    }

    /**
     * 不安全的读取，任意线程可用。返回 false 时一定已经停止扣包，也没有还没生效的 startQueue；返回 true 时可能正在扣包、
     * startQueue 还没生效，或者已经调用了 stop / pause / flush 但还没在 event loop 上完成。
     */
    public boolean isQueueingUnsafe() {
        return queueSession != null || session.get() != null;
    }

    /** 注册在 queueChannel 上：正在扣包且 {@link #queuePredicate} 判定要扣就 cancel。 */
    protected void onQueue(Event<PacketStorage.Send> event) {
        if (event.isCancelled()) return;
        if (queueSession != null && queuePredicate.test(event.context())) {
            event.cancel();
        }
    }

    /** 注册在这一层的 flush 后事件上：扣包期间这一层被 flush（不管是谁调用的），就关闭扣包。 */
    protected void onLayerFlush() {
        if (queueSession != null) {
            forceClose();
        }
    }

    /**
     * 注册在 worldShutdownEvent 上：离开世界时停止扣包。还没执行的 startQueue 也随之作废：它们是在离开世界前请求的，属于旧世界。
     */
    protected void onShutdown(Event<LeaveWorld> event) {
        Object token = new Object();
        session.set(token);
        if (queueSession != null) {
            forceClose();
        }
        clearIfLatest(token);
    }

    // event loop only：被 flush 或离开世界关闭。session 仍是这次扣包的会话（之后没有别的操作）时清空，否则交给之后的操作
    private void forceClose() {
        Object active = queueSession;
        queueSession = null;
        session.compareAndSet(active, null);
        forceCloseHandler.run();
    }

    // event loop only：已经停止扣包，并且 token 之后没有别的操作时，把 session 清为 null
    private void clearIfLatest(Object token) {
        if (queueSession == null) {
            session.compareAndSet(token, null);
        }
    }

    /**
     * 开始扣包。主线程和 event loop 都可以调用：在主线程上调用时提交到 event loop，按调用顺序生效，生效前如果又调用了 stop /
     * pause / flush、再次 startQueue 或者离开世界，这次请求作废；在 event loop 上调用时同步生效，之后经过这一层的包就会被扣下
     * （只有别的线程恰好同时调用了 stop / pause / flush 时才作废，相当于那次操作排在后面，它的任务随后清理）。先换令牌再生效，所以其他线程不会看到 unsafe 为 false 而实际在扣包。
     */
    public void startQueue() {
        Object token = new Object();
        session.set(token);
        PacketManager.schedule(() -> {
            // 作废时什么都不做：换掉它的那个操作的任务会负责清空 session
            if (session.get() == token) {
                queueSession = token;
            }
        });
    }

    /**
     * 停止扣包，不 flush：已经扣下的包留在层里，要放行用 {@link #flush()}。已在 event loop 上就同步执行。已经停止时什么都不做。
     */
    public void pauseQueue() {
        if (!isQueueingUnsafe()) return;
        Object token = new Object();
        session.set(token);
        PacketManager.schedule(() -> {
            // 关闭此时生效的会话：别的线程在 pause 之后调用、却先生效的 startQueue 也在这里关闭，session 随之清空
            Object active = queueSession;
            queueSession = null;
            if (active != null) session.compareAndSet(active, null);
            clearIfLatest(token);
        });
    }

    /** 停止扣包，并单层 flush 绑定的层。 */
    public void stopQueue() {
        stopQueue(null);
    }

    /**
     * 停止扣包，并单层 flush 绑定的层。在 event loop 上执行时已经不在扣包，就不 flush，直接执行 postFlushTask（pause 后留下的包
     * 不会放行，要放行用 {@link #flush(Runnable)}）。已经停止时不 schedule flush，只把 postFlushTask 交给 event loop。扣包由 flush
     * 后事件关闭，flush 结束时再设为关闭作为保险。
     *
     * @param postFlushTask flush 后（或判定不需要 flush 时）在 event loop 上执行，可为 null
     */
    public void stopQueue(@Nullable Runnable postFlushTask) {
        if (!isQueueingUnsafe()) {
            if (postFlushTask != null) PacketManager.schedule(postFlushTask);
            return;
        }
        Object token = new Object();
        session.set(token);
        PacketManager.schedule(() -> {
            if (queueSession == null) {
                runThenClear(token, postFlushTask);
                return;
            }
            flushBody(token, postFlushTask);
        });
    }

    /**
     * 放行这一层的全部包（DROP 的仍丢弃），不询问 handler，不管是否在扣包。正在扣包时扣包随之关闭，还没生效的 startQueue 作废。
     */
    public void flush() {
        flush(null);
    }

    public void flush(@Nullable Runnable postFlushTask) {
        Object token = new Object();
        session.set(token);
        PacketManager.schedule(() -> flushBody(token, postFlushTask));
    }

    // event loop only。回调在这一层清空、放行的包已经交给外层并写出之后执行：扣包通常已由 flush 后事件（onLayerFlush）关闭，
    // 这里再关闭一次作为保险（不回调；flush 后事件被异常打断或 gate 已注销时生效），然后执行 postFlushTask。保险只关闭 flush 开始时
    // 生效的那个会话：放行的包往外传时，外层 handler 在 event loop 上同步开始的新会话不受影响
    private void flushBody(Object token, @Nullable Runnable postFlushTask) {
        Object before = queueSession;
        PacketManager.flush(layer, () -> {
            if (before != null && queueSession == before) {
                queueSession = null;
                session.compareAndSet(before, null);
            }
            runThenClear(token, postFlushTask);
        });
    }

    // event loop only：先执行回调再清令牌。回调里再调用 startQueue（例如先 flush 再 start）时，session 从这次操作的令牌直接换成
    // 新令牌，中间没有为 null 的空窗；清令牌时 CAS 失败，新会话不受影响
    private void runThenClear(Object token, @Nullable Runnable postFlushTask) {
        try {
            orNothing(postFlushTask).run();
        } finally {
            clearIfLatest(token);
        }
    }

    /** 在 event loop 上按顺序 peek 这一层缓冲区里的包，可以修改它们的状态，在下次 flush 时生效。 */
    public void peek(Consumer<PacketStorage.Send> consumer) {
        PacketManager.peekOutbound(layer, consumer);
    }

    /** 把内层的包收拢到这一层，不改变这一层的扣包状态。 */
    public void flushLower(@Nullable Runnable postFlushTask) {
        PacketManager.flushLower(layer, orNothing(postFlushTask));
    }

    private static Runnable orNothing(@Nullable Runnable task) {
        return task == null ? () -> {} : task;
    }
}
