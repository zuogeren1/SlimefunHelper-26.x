package me.matl114.events;

import com.google.common.base.Preconditions;
import com.google.common.collect.Queues;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceArraySet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import lombok.Getter;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.annotations.Cancelable;
import me.matl114.events.annotations.ExtraArgs;
import me.matl114.events.channels.EventChannel;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.packets.PacketQueue;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.events.packets.PacketStorageSendImpl;
import me.matl114.managers.ScheduleService;
import me.matl114.utils.MathUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.CommonPacketTypes;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public class PacketManager {
    private static final Minecraft mc = Minecraft.getInstance();

    // ======================== 公共 ========================

    public static void schedule(Runnable runnable) {
        Connection connection = currentConnection();
        if (connection == null) {
            runnable.run();
            return;
        }
        scheduleInEventLoop(connection, runnable);
    }

    public static void scheduleInEventLoop(@Nonnull Connection connection, Runnable runnable) {
        if (connection.isConnected()) {
            if (connection.channel.eventLoop().inEventLoop(Thread.currentThread())) {
                runnable.run();
            } else {
                connection.channel.eventLoop().execute(runnable);
            }
        } else {
            runnable.run();
        }
    }

    /**
     * 当前连接：优先取 networkHandler 的连接，取不到（例如还没进入 PLAY）再取 {@link Listener#getClientConnection()}。都没有
     * 时返回 null。PacketManager 只通过它访问客户端状态，不访问 mc.level / mc.player。
     */
    @Nullable
    private static Connection currentConnection() {
        var handler = mc.getConnection();
        if (handler != null) return handler.getConnection();
        return Listener.getClientConnection();
    }

    private static boolean isConnectionOpen() {
        Connection conn = currentConnection();
        return conn != null && conn.isConnected();
    }

    private static final ReferenceSet<PacketType<?>> packetSet1 = new ReferenceArraySet<>();

    static {
        packetSet1.add(CommonPacketTypes.SERVERBOUND_KEEP_ALIVE);
        packetSet1.add(GamePacketTypes.SERVERBOUND_CHAT_COMMAND_SIGNED);
        packetSet1.add(GamePacketTypes.SERVERBOUND_CHAT_COMMAND);
        packetSet1.add(GamePacketTypes.SERVERBOUND_CHAT);
        packetSet1.add(GamePacketTypes.SERVERBOUND_COMMAND_SUGGESTION);
    }

    public static boolean isAsyncOrNotTransactionC2SPacket(Packet<?> pkt) {
        if (pkt instanceof ServerboundKeepAlivePacket
                || pkt instanceof ServerboundChatCommandSignedPacket
                || pkt instanceof ServerboundChatPacket
                || pkt instanceof ServerboundChatCommandPacket
                || pkt instanceof ServerboundCommandSuggestionPacket) return true;
        return false;
    }

    public static boolean isAsyncOrNotTransactionC2SPacket(PacketType<?> pkt) {
        return pkt != null && packetSet1.contains(pkt);
    }

    public static boolean isInventoryPacket(Packet<?> pkt) {
        return pkt instanceof ServerboundContainerClickPacket || pkt instanceof ServerboundContainerClosePacket;
    }

    public static boolean isInventoryPacket(PacketType<?> pkt) {
        return pkt == GamePacketTypes.SERVERBOUND_CONTAINER_CLICK || pkt == GamePacketTypes.SERVERBOUND_CONTAINER_CLOSE;
    }

    private static final Set<PacketType<?>> disconnectTypes =
            Set.of(CommonPacketTypes.CLIENTBOUND_DISCONNECT, GamePacketTypes.CLIENTBOUND_START_CONFIGURATION, GamePacketTypes.CLIENTBOUND_RESPAWN);

    public static boolean isDisconnectOrRespawn(PacketType<?> recv) {
        return disconnectTypes.contains(recv);
    }

    private static final ReferenceSet<PacketType<?>> packetSet2 = new ReferenceArraySet<>();

    static {
        packetSet2.add(CommonPacketTypes.CLIENTBOUND_KEEP_ALIVE);
        packetSet2.add(GamePacketTypes.CLIENTBOUND_PLAYER_CHAT);
        packetSet2.add(GamePacketTypes.CLIENTBOUND_SYSTEM_CHAT);
        packetSet2.add(GamePacketTypes.CLIENTBOUND_CONTAINER_CLOSE);
    }

    public static boolean isAsyncOrNotTransactionS2CPacket(Packet<?> pkt) {
        if (pkt instanceof ClientboundKeepAlivePacket
                || pkt instanceof ClientboundPlayerChatPacket
                || pkt instanceof ClientboundSystemChatPacket
                || pkt instanceof ClientboundContainerClosePacket
                || pkt instanceof ClientboundLevelChunkWithLightPacket) return true;
        return false;
    }

    public static boolean isAsyncOrNotTransactionS2CPacket(PacketType<?> pkt) {
        return pkt != null && packetSet2.contains(pkt);
    }

    /**
     * 事件派发后的判定，结果写回 storage：DROP 丢弃；状态为 QUEUE 或事件被 cancel 的保留（强制为 QUEUE）；FLUSH 通行。
     */
    private static PacketQueueStatus judge(PacketStorage storage, Event<?> event) {
        PacketQueueStatus result;
        if (storage.getStatus() == PacketQueueStatus.DROP) {
            result = PacketQueueStatus.DROP;
        } else if (event.isCancelled() || storage.getStatus() == PacketQueueStatus.QUEUE) {
            result = PacketQueueStatus.QUEUE;
        } else {
            result = PacketQueueStatus.FLUSH;
        }
        storage.setStatus(result);
        return result;
    }

    /**
     * 离开世界：用于重置跟连接、世界有关的状态（主要是 inbound）。在世界切换、reconfiguration 或断线时广播。
     *
     * <ol>
     *   <li>广播并不代表出站队列一定会 flush 或被清除，出站的状态请监听对应层的 flush 后事件。
     *   <li>在切换世界时需要注销某些 PacketManager 操作（扣包、延迟等）的，应监听这个事件。
     *   <li>一定在连接的 {@code channel.eventLoop()} 上广播：收到这个事件时一定存在 event loop。
     *   <li>切换维度、reconfiguration：在 inbound 收到对应的包时广播，先于 {@link #checkImmediatelyFlush()}；断线：在出站队列
     *       被清除之前广播。
     * </ol>
     */
    @Getter
    @Broadcast
    public static final EventChannel<LeaveWorld> worldShutdownEvent = new EventChannel<>();

    public static EventChannel<LeaveWorld> getQueueShutdownEvent() {
        return worldShutdownEvent;
    }

    /** 在 event loop 上 flush 所有出站层并写出：同 {@link #flushAll(Runnable)}。每一层都会派发 flush 后事件。 */
    public static void flushAllQueues() {
        flushAll(() -> {});
    }

    // 主线程上的离开世界：切换维度和 reconfiguration 只 flush 出站队列；断线时在 event loop 上先广播 worldShutdownEvent，再清除出站队列
    private static void onWorldLeave(Event<LeaveWorld> event) {
        LeaveWorld leave = event.context();
        if (!leave.isDisconnect()) {
            flushAllQueues();
            return;
        }
        Connection connection = currentConnection();
        if (connection == null || connection.channel == null) {
            // never connected: no event loop, nothing was queued through it
            clearAllQueuesInternal();
            return;
        }
        Runnable task = () -> {
            currentDimension = null;
            worldShutdownEvent.broadcast(leave);
            clearAllQueuesInternal();
        };
        if (connection.channel.eventLoop().inEventLoop()) {
            task.run();
        } else {
            connection.channel.eventLoop().execute(task);
        }
    }

    protected static <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler) {
        listener.registerHandler(handler);
    }

    static {
        registerListener(Listener.getWorldLeavePoint(), PacketManager::onWorldLeave);
    }

    // ======================== schedulePost ========================

    public static final WeakHashMap<Packet<?>, List<Consumer<Event<Packet<?>>>>> postScheduleSendQueue =
            new WeakHashMap<>();

    public static <T extends Packet<?>> void schedulePostScheduleCallback(T post, Runnable packet) {
        if (packet == null) return;
        schedulePostScheduleCallback(post, (ev) -> {
            packet.run();
        });
    }

    public static <T extends Packet<?>> void schedulePostScheduleCallback(T post, Consumer<Event<T>> packet) {
        if (packet == null) return;
        postScheduleSendQueue.computeIfAbsent(post, (kv) -> new ArrayList<>()).add((Consumer) packet);
    }

    public static void onPostPacketScheduleSend(Event<Packet<?>> packet) {
        var lst = postScheduleSendQueue.remove(packet.context);
        if (lst != null && !lst.isEmpty()) {
            for (var pkt : lst) {
                pkt.accept(packet);
            }
        }
    }

    static {
        Listener.getPacketPostScheduleSendPoint().registerHandler(PacketManager::onPostPacketScheduleSend);
    }

    // ======================== inBound ========================

    /**
     * 入站队列事件。额外参数：0 为连接。新包派发时状态为 FLUSH，队列里的包派发时状态为 QUEUE；handler cancel 表示留下，
     * 设为 DROP 表示丢弃，见 {@link #judge}。
     */
    @Getter
    @Cancelable
    @ExtraArgs({Connection.class})
    public static EventChannel<PacketStorage.Recv> packetQueueInEvent = new EventChannel<>();

    // this queue should be accessed only in event loop
    public static ConcurrentLinkedQueue<PacketStorage.Recv> packetQueueIn = Queues.newConcurrentLinkedQueue();

    static boolean immediatelyFlush;

    public static void handleQueueInPacket(
            Packet<?> packet, Consumer<Packet<?>> callback, Connection connection) {
        if (connection.isConnected() && !connection.channel.eventLoop().inEventLoop()) {
            connection.channel.eventLoop().execute(() -> handleQueueInPacket(packet, callback, connection));
            return;
        }
        receiveInPacket(packet, callback, connection);
    }

    // 处理一个新包，只在 event loop 上调用
    // 当前所在维度，只在 event loop 上读写：由收到的 GameJoin / Respawn 包更新，reconfiguration 和断线时清空
    @Nullable
    private static ResourceKey<Level> currentDimension = null;

    // 收到的包是否表示离开当前世界：进入 reconfiguration，或者切换到另一个维度。只看包，不访问 mc.level，所以 oldWorld 为 null
    @Nullable
    private static LeaveWorld leaveWorldOf(Packet<?> packet) {
        if (packet instanceof ClientboundLoginPacket join) {
            currentDimension = join.commonPlayerSpawnInfo().dimension();
            return null;
        }
        if (packet instanceof ClientboundStartConfigurationPacket) {
            currentDimension = null;
            return LeaveWorld.reconfiguration(null);
        }
        if (packet instanceof ClientboundRespawnPacket respawn) {
            ResourceKey<Level> next = respawn.commonPlayerSpawnInfo().dimension();
            ResourceKey<Level> previous = currentDimension;
            currentDimension = next;
            if (previous != null && previous != next) {
                return LeaveWorld.dimensionChange(null);
            }
        }
        return null;
    }

    /**
     * 入站时钟，扣包判断到期的基准时间（{@link System#nanoTime()}），只在 event loop 上读写，严格递增：每轮 flush 开始时推进一次，
     * 整轮不变；收到新包时先推进，再用它作为新包的时间戳。所以任何入站包的 {@code timestampNanos() <= flushInBoundNanos} 恒成立。
     *
     * <p>{@link #packetQueueInEvent} 的 handler 按时间扣包时必须和它比较，不能自己取当前时间，否则同一轮里前一个包还没到期、
     * 后一个包却已到期，后到的包会先放行。
     */
    @Getter
    private static long flushInBoundNanos = System.nanoTime();

    // 推进入站时钟并返回新值。nanoTime 的精度有限，可能取到相同的值：强制严格递增
    private static long advanceFlushInBoundNanos() {
        long now = System.nanoTime();
        if (now - flushInBoundNanos <= 0) {
            now = flushInBoundNanos + 1;
        }
        flushInBoundNanos = now;
        return now;
    }

    private static void receiveInPacket(Packet<?> packet, Consumer<Packet<?>> callback, Connection connection) {
        LeaveWorld leave = leaveWorldOf(packet);
        if (leave != null) {
            worldShutdownEvent.broadcast(leave);
        }
        checkImmediatelyFlush();
        // todo: what about BundlePacket
        if (connection.getPacketListener() instanceof ClientGamePacketListener play) {
            // 先推进入站时钟，再创建包
            long timestampNanos = advanceFlushInBoundNanos();
            PacketStorage.Recv storage = new PacketStorageRecvImpl(packet, timestampNanos, connection, callback);
            storage.setStatus(PacketQueueStatus.FLUSH);
            Event<PacketStorage.Recv> queueEvent = new Event<>(storage, true, false, connection);
            packetQueueInEvent.handleValue(queueEvent);
            switch (judge(storage, queueEvent)) {
                case DROP -> {
                    return;
                }
                case QUEUE -> {
                    addToQueueIn(storage);
                    return;
                }
                case FLUSH -> {}
            }
        }
        // 不在队列里直接放行：异常照常抛给 netty，不像 flush 时的 handle() 那样吞掉
        callback.accept(packet);
    }

    /**
     * 直接把包放进入站队列，状态设为 QUEUE，不派发事件。
     *
     * <p>在 {@link #packetQueueInEvent} 的 handler 里调用时，行为等价于在当前事件的包之前向队列插入这个包：当前包要等
     * 派发结束、判定为 QUEUE 后才入队列，flush 时队列里也只有排在当前包之前的包。修改入站队列的实现时必须保持这一点。
     */
    public static void addToQueueIn(PacketStorage.Recv packet) {
        packet.setStatus(PacketQueueStatus.QUEUE);
        packetQueueIn.add(packet);
    }

    /** 要求在下一个包到达前先 flush 入站队列。flush 途中调用时，处理完当前包就停下，剩下的包留到下一次 flush。 */
    public static void scheduleImmediateFlush() {
        immediatelyFlush = true;
    }

    // 收包开始、尚未派发事件时调用
    private static void checkImmediatelyFlush() {
        if (immediatelyFlush) {
            immediatelyFlush = false;
            flushInBoundBody(false);
        }
    }

    private static void flushInEveryMs() {
        if (packetQueueIn.isEmpty()) return;
        if (!isConnectionOpen()) {
            // 连接已经关闭：扣下的入站包不会再处理，直接清理
            packetQueueIn.clear();
            return;
        }
        flushInBoundInternal(false);
    }

    static {
        ScheduleService.launchAsyncRepeatTask(PacketManager::flushInEveryMs, 1, 1);
    }

    /** 在 event loop 上 flush 入站队列，不在 event loop 上时提交到 event loop。 */
    private static void flushInBoundInternal(boolean escapePipeline) {
        Connection connection = currentConnection();
        if (connection != null && connection.channel != null) {
            Runnable task = () -> flushInBoundBody(escapePipeline);
            if (connection.channel.eventLoop().inEventLoop(Thread.currentThread())) {
                task.run();
            } else {
                connection.channel.eventLoop().execute(task);
            }
        } else {
            packetQueueIn.clear();
        }
    }

    /**
     * 清出入站队列：每个包都先派发事件，再处理：状态为 DROP 的丢弃（优先于 cancel），被 cancel 的设为 QUEUE 留回队列，其余
     * （包括状态仍是 QUEUE 的）设为 FLUSH 交给 handle。处理完一个包后若要求了 immediatelyFlush，剩下的包原样留在队列里。只在
     * event loop 上调用。
     */
    private static void flushInBoundBody(boolean escapePipeline) {
        try {
            Connection connection = currentConnection();
            if (connection != null && connection.isConnected()) {
                immediatelyFlush = false;
                advanceFlushInBoundNanos();
                var oldQueue = packetQueueIn;
                packetQueueIn = new ConcurrentLinkedQueue<>();
                var iter = oldQueue.iterator();
                while (iter.hasNext()) {
                    var packet = iter.next();
                    if (escapePipeline) {
                        packet.setStatus(PacketQueueStatus.FLUSH);
                        packet.handle();
                    } else {
                        Event<PacketStorage.Recv> queueEvent = new Event<>(packet, true, false, connection);
                        packetQueueInEvent.handleValue(queueEvent);
                        if (packet.getStatus() == PacketQueueStatus.DROP) {
                            // DROP 优先于 cancel：直接丢弃
                        } else if (queueEvent.isCancelled()) {
                            packet.setStatus(PacketQueueStatus.QUEUE);
                            addToQueueIn(packet);
                        } else {
                            // 没被 cancel：状态仍是 QUEUE 的也主动改成 FLUSH 放行
                            packet.setStatus(PacketQueueStatus.FLUSH);
                            packet.handle();
                        }
                    }
                    // 处理完这个包之后再检查 immediatelyFlush：剩下的包原样留回队列
                    if (immediatelyFlush) {
                        while (iter.hasNext()) {
                            packetQueueIn.add(iter.next());
                        }
                    }
                }
            } else {
                packetQueueIn.clear();
            }
        } catch (Throwable e) {
            packetQueueIn.clear();
        }
    }

    // ======================== outBound ========================

    // 出站层的优先级分段，每段从这里开始到下一段的起点为止（不含）。优先级越小越靠内：内层放行的包还要依次经过所有外层，
    // 所以内层对包做的撤销、重排，外层看到的都是结果。模块用 pseudoRandom(key, 段起点, 下一段起点) 在自己的分段里取优先级。

    /** 方法级 [MIN_VALUE, MIN_VALUE / 2)：在单个方法里扣包，用来撤销或打乱前面发出的包，方法结束前就放行或丢弃。 */
    public static final int METHOD_LEVEL_QUEUE = Integer.MIN_VALUE;

    /** tick 级 [MIN_VALUE / 2, 0)：在一个或几个 tick 里扣包。 */
    public static final int TICK_LEVEL_QUEUE = Integer.MIN_VALUE / 2;

    /** 模块级 [0, MAX_VALUE / 2)：跟着模块开关扣包，可能跨很多 tick，例如 Blink。 */
    public static final int MODULE_LEVEL_QUEUE = 0;

    /** 全局级 [MAX_VALUE / 2, MAX_VALUE)：对所有包生效的扣留，例如全局延迟。MAX_VALUE 是兜底层。 */
    public static final int GLOBAL_LEVEL_QUEUE = Integer.MAX_VALUE / 2;

    public static EventChannel<PacketStorage.Send> getPacketQueueOutEvent() {
        return getFallbackQueue().getQueueChannel();
    }

    @Getter
    @Broadcast
    @ExtraArgs({Connection.class})
    public static final EventChannel<PacketStorage.Send> packetObserveOutEvent = new EventChannel<>();

    /** 全局的 flush 后事件：任何一层 flush 时先派发这里，再派发那一层自己的 {@link PacketQueue#getPostFlushChannel()}。 */
    @Getter
    @Broadcast
    private static final EventChannel<PacketQueue> queuePostFlushEvent = new EventChannel<>();

    // 全部层，按 prio 查找；任意线程都可访问，读写时锁住它自己。新建层只在这里发生
    private static final Int2ObjectOpenHashMap<PacketQueue> unsafeQueueMap = new Int2ObjectOpenHashMap<>(4);
    // 全部层，按 prio 从小到大排列；只在 event loop 上更新和遍历（没有连接时直接访问）。由 unsafeQueueMap 新建层时同步过来
    private static PacketQueue[] safeQueues = new PacketQueue[0];

    // 观察者层的缓冲区，只在 event loop 上读写
    private static final ArrayDeque<PacketStorage.Send> observerQueue = new ArrayDeque<>(256);

    public static PacketQueue getFallbackQueue() {
        return getPacketQueue(PacketQueue.FALLBACK_PRIORITY);
    }

    public static EventChannel<PacketQueue> getQueuePostFlushEvent(int prio) {
        return getPacketQueue(prio).getPostFlushChannel();
    }

    public static PacketQueue getPacketQueue(int prio) {
        PacketQueue created;
        synchronized (unsafeQueueMap) {
            PacketQueue found = unsafeQueueMap.get(prio);
            if (found != null) return found;
            created = new PacketQueue(prio, new EventChannel<>());
            unsafeQueueMap.put(prio, created);
            schedule(() -> insertSafeQueue(created));
        }
        return created;
    }

    public static int pseudoRandom(String key, int from, int to) {
        Preconditions.checkArgument(from < to, "empty range [%s, %s)", from, to);
        // 把 64 位伪随机数映射到 [from, to)
        long range = (long) to - from;
        return (int) (from + Long.remainderUnsigned(MathUtils.pseudoRandom(key), range));
    }

    // multi-level queue array maintain
    private static void insertSafeQueue(PacketQueue created) {
        PacketQueue[] old = safeQueues;
        int i = 0;
        while (i < old.length && old[i].getPriority() < created.getPriority()) ++i;
        if (i < old.length && old[i].getPriority() == created.getPriority()) return;
        PacketQueue[] next = new PacketQueue[old.length + 1];
        System.arraycopy(old, 0, next, 0, i);
        next[i] = created;
        System.arraycopy(old, i, next, i + 1, old.length - i);
        safeQueues = next;
    }

    public static boolean handleQueueOutPacket(
            Packet<?> packet, BiConsumer<Packet<?>, Boolean> callback, Connection connection) {
        // just come to PLAY stage, do not queue
        if (packet instanceof ServerboundFinishConfigurationPacket) {
            //
            return false;
        }
        // sendInternal always runs in event loop; anything else is passed through
        if (connection.isConnected()
                && connection.channel.eventLoop().inEventLoop()
                && connection.getPacketListener() instanceof ClientGamePacketListener play) {
            queueNew(new PacketStorageSendImpl(packet, System.nanoTime(), callback));
            return true;
        }
        return false;
    }

    /** 新包的统一入口（原生发包与 Via 发包），必须在 event loop 上调用：从最内层开始 queue，再写出观察者层。 */
    public static void queueNew(PacketStorage.Send storage) {
        storage.setStatus(PacketQueueStatus.FLUSH);
        runOutOp(() -> queue(storage, null));
    }

    /**
     * 旧接口：把包直接放进兜底层的缓冲区，状态设为 QUEUE，不询问 handler。新代码应使用 {@link #queueNew}。
     */
    @Deprecated
    public static void handleQueueOut(PacketStorage.Send packet) {
        schedule(() -> {
            packet.setStatus(PacketQueueStatus.QUEUE);
            getFallbackQueue().buffer().add(packet);
        });
    }

    /**
     * 在 event loop 上按顺序 peek 某一层缓冲区里的包，可以读取或修改它们的状态（例如设为 DROP 或 FLUSH），在这一层下次
     * flush 时生效。不在 event loop 上时提交到 event loop。
     */
    public static void peekOutbound(PacketQueue layer, Consumer<PacketStorage.Send> consumer) {
        schedule(() -> {
            for (var storage : layer.buffer()) {
                consumer.accept(storage);
            }
        });
    }

    // 在 event loop 上执行一次出站操作，结束后写出观察者层。允许重入：嵌套的操作结束时就写出自己放行的包
    private static void runOutOp(Runnable op) {
        try {
            op.run();
        } finally {
            flushObserver();
        }
    }

    // 从 from 的外面一层开始逐层往外问（from 为 null 时从最内层开始），走完所有层进入观察者层；状态为 DROP 的包转到下一层时丢弃
    private static void queue(PacketStorage.Send storage, @Nullable PacketQueue from) {
        for (PacketQueue layer : safeQueues) {
            if (from != null && layer.getPriority() <= from.getPriority()) continue;
            if (storage.getStatus() == PacketQueueStatus.DROP) return;
            EventChannel<PacketStorage.Send> channel = layer.getQueueChannel();
            if (channel.isEmpty()) continue;
            storage.setStatus(PacketQueueStatus.FLUSH);
            Event<PacketStorage.Send> event = new Event<>(storage, true, false, currentConnection());
            channel.handleValue(event);
            switch (judge(storage, event)) {
                case DROP -> {
                    return;
                }
                case QUEUE -> {
                    layer.buffer().addLast(storage);
                    return;
                }
                case FLUSH -> {}
            }
        }
        if (storage.getStatus() == PacketQueueStatus.DROP) return;
        observerQueue.addLast(storage);
    }

    // 把观察者层的包按顺序全部写入当前连接，每写完一批刷新一次连接
    private static void flushObserver() {
        // 写出时直接调用原始发送，不再经过 mixin
        while (!observerQueue.isEmpty()) {
            Connection conn = currentConnection();
            if (conn == null || !conn.isConnected()) {
                observerQueue.clear();
                return;
            }
            List<PacketStorage.Send> batch = new ArrayList<>(observerQueue);
            observerQueue.clear();
            writeBatch(batch, conn);
        }
    }

    // conn 由 flushObserver 保证非 null 且打开
    private static void writeBatch(List<PacketStorage.Send> batch, Connection conn) {
        if (!packetObserveOutEvent.isEmpty()) {
            for (var storage : batch) {
                packetObserveOutEvent.handleValue(new Event<>(storage, false, false, conn));
            }
        }
        if (batch.size() == 1) {
            batch.get(0).send(true);
            return;
        }
        for (var storage : batch) {
            storage.send(false);
        }
        conn.flushChannel();
    }

    // 先全局再本层，两者共用同一个事件
    private static void firePostFlush(PacketQueue layer) {
        EventChannel<PacketQueue> local = layer.getPostFlushChannel();
        if (queuePostFlushEvent.isEmpty() && local.isEmpty()) return;
        Event<PacketQueue> event = new Event<>(layer, false, false);
        if (!queuePostFlushEvent.isEmpty()) queuePostFlushEvent.handleValue(event);
        if (!local.isEmpty()) local.handleValue(event);
    }

    /**
     * 单层 flush：这一层不派发事件，DROP 的丢弃，QUEUE 和 FLUSH 的全部设为 FLUSH 放行。先清空这一层的缓冲区，派发这一层的
     * flush 后事件，再执行 postFlushTask，最后把放行的包按原顺序一起从下一层开始往外 queue，外层可以接住；所以包到达外层时，
     * 这一层已经 flush 完毕，postFlushTask 也已经执行（它在这一层重新开始的扣包不会接住这些包）。连接已关闭时只清空，同样派发
     * 事件并执行 postFlushTask。不在 event loop 上时提交到 event loop。
     */
    public static void flush(PacketQueue layer, Runnable postFlushTask) {
        schedule(() -> flushOrClearLayer(layer, postFlushTask));
    }

    /** 同 {@link #flush(PacketQueue, Runnable)}，按优先级取层（不存在时创建）。 */
    public static void flush(int priority, Runnable postFlushTask) {
        flush(getPacketQueue(priority), postFlushTask);
    }

    /**
     * flush 这一层及其以内的所有层：先从外到内（这一层最先）把这些层清空到一个单独的队列，DROP 的丢弃，每清空一层派发这一层
     * 的 flush 后事件；全部清空后执行 postFlushTask，再把队列里的包设为 FLUSH，按顺序从这一层外面开始往外 queue。所以 flush 后
     * 事件按从外到内的顺序派发，postFlushTask 在所有层清空之后、包交给外层之前执行。连接已关闭时只清空，同样派发事件并执行
     * postFlushTask。不在 event loop 上时提交到 event loop。
     */
    public static void flushAll(PacketQueue layer, Runnable postFlushTask) {
        schedule(() -> runOutOp(() -> flushAllInternal(layer, postFlushTask)));
    }

    // event loop only
    private static void flushAllInternal(PacketQueue layer, Runnable postFlushTask) {
        List<PacketStorage.Send> released = new ArrayList<>();
        try {
            try {
                flushLowerInternal(released, layer.getPriority());
            } finally {
                postFlushTask.run();
            }
        } finally {
            if (isConnectionOpen()) {
                for (var storage : released) {
                    storage.setStatus(PacketQueueStatus.FLUSH);
                    queue(storage, layer);
                }
            }
        }
    }

    /** 同 {@link #flushAll(PacketQueue, Runnable)}，按优先级取层（不存在时创建）。 */
    public static void flushAll(int priority, Runnable postFlushTask) {
        flushAll(getPacketQueue(priority), postFlushTask);
    }

    /**
     * flush 所有层：所有层（直到 {@link PacketQueue#FALLBACK_PRIORITY}）从外到内直接进入观察者层并写出，不询问任何 handler，DROP
     * 的丢弃。每清空一层都派发这一层的 flush 后事件；所有层清空之后、观察者层写出之前执行 postFlushTask。不在 event loop 上时
     * 提交到 event loop。
     */
    public static void flushAll(Runnable postFlushTask) {
        schedule(() -> runOutOp(() -> {
            try {
                flushAllLayersInternal();
            } finally {
                postFlushTask.run();
            }
        }));
    }

    // event loop only：连接已关闭时只清空这一层，否则单层 flush 并写出
    private static void flushOrClearLayer(PacketQueue layer, Runnable postFlushTask) {
        if (!isConnectionOpen()) {
            layer.buffer().clear();
            firePostFlushThen(layer, postFlushTask);
            return;
        }
        runOutOp(() -> flushLayerInternal(layer, postFlushTask));
    }

    // event loop only
    private static void flushLayerInternal(PacketQueue layer, Runnable postFlushTask) {
        ArrayDeque<PacketStorage.Send> buffer = layer.buffer();
        List<PacketStorage.Send> released = new ArrayList<>(buffer.size());
        for (var storage : buffer) {
            if (storage.getStatus() == PacketQueueStatus.DROP) continue;
            storage.setStatus(PacketQueueStatus.FLUSH);
            released.add(storage);
        }
        // 先清空这一层，再交给外层：外层 handler 看到这些包时，这一层已经 flush 完毕
        buffer.clear();
        try {
            firePostFlushThen(layer, postFlushTask);
        } finally {
            for (var storage : released) {
                queue(storage, layer);
            }
        }
    }

    // event loop only：派发 flush 后事件，再执行 postFlushTask；事件里抛出异常时 postFlushTask 也照常执行
    private static void firePostFlushThen(PacketQueue layer, Runnable postFlushTask) {
        try {
            firePostFlush(layer);
        } finally {
            postFlushTask.run();
        }
    }

    /**
     * 向内收拢：把 target 以内所有层的包按顺序直接追加到 target 的缓冲区，不询问任何 handler，DROP 的丢弃，其余状态不变，
     * target 本身不 flush。target 为 null 时收拢所有层，直接进入观察者层，随后写出。从外到内逐层处理，每清空一层都派发这一层
     * 的 flush 后事件；全部送入 target 之后执行 postFlushTask。target 为 null 时在送入观察者层之后、写出之前执行，只有这时
     * 才写出观察者层。不在 event loop 上时提交到 event loop。
     */
    public static void flushLower(@Nullable PacketQueue target, Runnable postFlushTask) {
        schedule(() -> {
            if (target == null) {
                // 送入观察者层：postFlushTask 之后由 runOutOp 写出
                runOutOp(() -> {
                    try {
                        flushLowerInternal(observerQueue, Integer.MAX_VALUE);
                    } finally {
                        postFlushTask.run();
                    }
                });
            } else {
                // 只收拢到 target，不经过观察者层，不需要写出
                try {
                    flushLowerInto(target);
                } finally {
                    postFlushTask.run();
                }
            }
        });
    }

    public static void flushLower(int priority, Runnable postFlushTask) {
        flushLower(getPacketQueue(priority), postFlushTask);
    }

    // event loop only：把 target 以内各层收拢到 target；target 已是最内的优先级时下面没有层，不调用，避免 prio - 1 溢出
    private static void flushLowerInto(PacketQueue target) {
        if (target.getPriority() != Integer.MIN_VALUE) {
            flushLowerInternal(target.buffer(), target.getPriority() - 1);
        }
    }

    /**
     * event loop only：把优先级不超过 prioLimit 的各层从外到内（外层的包更早）追加到 dest，DROP 的丢弃，其余状态不变；每清空
     * 一层派发这一层的 flush 后事件。dest 是观察者层时不在这里写出。
     */
    private static void flushLowerInternal(Collection<? super PacketStorage.Send> dest, int prioLimit) {
        PacketQueue[] layers = safeQueues;
        for (int i = layers.length - 1; i >= 0; --i) {
            PacketQueue layer = layers[i];
            if (layer.getPriority() > prioLimit) continue;
            for (var storage : layer.buffer()) {
                if (storage.getStatus() != PacketQueueStatus.DROP) dest.add(storage);
            }
            layer.buffer().clear();
            firePostFlush(layer);
        }
    }

    // event loop only：和 flushAllQueues 一样 flush 所有层，但最后一层（观察者层）不写出，直接清空。用于断线
    private static void clearAllQueuesInternal() {
        flushAllLayersInternal();
        observerQueue.clear();
    }

    // event loop only：所有层直接进入观察者层（不在这里写出）
    private static void flushAllLayersInternal() {
        flushLowerInternal(observerQueue, Integer.MAX_VALUE);
    }

    /** 旧接口：放行兜底层（优先级 {@link PacketQueue#FALLBACK_PRIORITY}）的全部包，不询问 handler，和原来的行为一致。 */
    public static void flushOutBound(Runnable postFlushTask) {
        flush(getFallbackQueue(), postFlushTask);
    }
}
