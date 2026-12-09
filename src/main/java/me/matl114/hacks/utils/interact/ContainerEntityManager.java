package me.matl114.hacks.utils.interact;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import me.matl114.accessors.interfaces.EntityInventory;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.ScreenUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;

/**
 * A FIFO queue of single entity interactions that open a screen, such as villager trading. Requests run one at a time:
 * a request holds the queue for its whole screen session, so the next interaction is sent only after the previous
 * screen is closed (e.g. with {@code InvTasks.closeServerScreen()}).
 *
 * <p>After the interaction is sent, a request waits for the server's ack of the follow-up item use that
 * {@link EntityInteractionTracker} sends with it. The server acks at the end of its tick, after the screen packets of a
 * successful open (for a villager also its offers), so a request acked before its screen arrived did not open and
 * fails. An opened request stays active, in session, until the screen handler it opened is no longer the current
 * server screen handler. The vanilla server closes whatever screen is open on any close packet, ignoring its sync id,
 * so a close sent late would otherwise close the next interaction's screen.
 *
 * <p>Each non-null callback is called exactly once. On failure, callbacks that have not run yet receive {@code null}
 * in the order {@code postInteract}, {@code postOpen}. {@code postOpen} runs while the screen's inventory packet is
 * being handled. Inventory clicks work there, but closing the screen in the same call makes the server drop those
 * clicks; defer the close, e.g. with {@code Tasks.scheduleDelayed(..., 0)}.
 */
public class ContainerEntityManager {
    protected final Minecraft mc = Minecraft.getInstance();
    private final Deque<Request> queue = new ArrayDeque<>();
    private final EntityInteractionTracker tracker = new EntityInteractionTracker();
    private Request active;
    /** Only a screen future carrying this token belongs to the current interaction. */
    private Object waitingOpenToken;

    private static final class Request {
        private final Entity entity;
        private final Consumer<Entity> postInteract;
        private final Consumer<AbstractContainerMenu> postOpen;
        private boolean failed;
        private boolean opened;
        private boolean interactNotified;
        private boolean openNotified;
        private boolean sent;
        private boolean acked;
        private AbstractContainerMenu handler;
        private Object openToken;

        private Request(
                Entity entity,
                @Nullable Consumer<Entity> postInteract,
                @Nullable Consumer<AbstractContainerMenu> postOpen) {
            this.entity = entity;
            this.postInteract = postInteract;
            this.postOpen = postOpen;
        }
    }

    public void requestOpen(
            @Nullable Entity entity,
            @Nullable Consumer<Entity> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        Request request = new Request(entity, postInteract, postOpen);
        if (!EntityUtils.isEntityValid(entity)) {
            fail(request);
            return;
        }
        queue.addLast(request);
    }

    public void tick(boolean someBusy) {
        if (mc.player == null || mc.level == null) {
            clear();
            return;
        }
        while (true) {
            if (active == null) {
                active = queue.pollFirst();
                if (active == null) return;
            }
            Request request = active;
            if (request.failed) {
                evict(request);
                continue;
            }
            if (request.acked) {
                if (InvTasks.getCurrentServerScreenHandler(mc.player) == request.handler) return;
                // the session is over: the screen was closed
                evict(request);
            } else if (request.sent) {
                if (tracker.isWaitingResponse(request.entity)) return;
                onAck(request);
            } else if (!someBusy && InvExtra.INSTANCE.getInventoryPacketDelay() <= 0) {
                tryOpen(request);
            }
            if (active == request) return;
        }
    }

    private void tryOpen(Request request) {
        Entity entity = request.entity;
        if (!EntityUtils.isEntityValid(entity) || !isWithinInteractRange(entity)) {
            fail(request);
            return;
        }
        if (mc.player.isSecondaryUseActive()) {
            PlayerInputManager.INSTANCE.addSneakModifier(0, false, 0);
            return;
        }

        Object token = new Object();
        request.openToken = token;
        waitingOpenToken = token;
        ScreenUtils.getOpenScreenFuture().thenAcceptAsync(screen -> onScreen(token, request, screen), mc::execute);

        boolean sent = Interact.INSTANCE.interactEntity(entity);
        if (!sent) {
            request.openToken = null;
            if (waitingOpenToken == token) waitingOpenToken = null;
            return;
        }
        InvExtra.INSTANCE.markInventory();
        tracker.postInteract(entity);
        request.sent = true;
        notifyInteract(request, entity);
    }

    protected boolean isWithinInteractRange(Entity entity) {
        return TargetSelector.INSTANCE.isWithinAttackRange(mc.player.position(), entity);
    }

    private void onScreen(Object token, Request request, @Nullable AbstractContainerScreen<?> screen) {
        if (waitingOpenToken != token || request.failed) return;
        AbstractContainerMenu handler = screen == null ? null : screen.getMenu();
        if (handler == null
                || (screen instanceof EntityInventory<?> inventory && inventory.getOwner() != request.entity)) {
            fail(request);
            return;
        }
        request.opened = true;
        request.handler = handler;
        notifyOpen(request, handler);
    }

    private void onAck(Request request) {
        if (!request.opened) {
            fail(request);
            return;
        }
        request.acked = true;
        if (request.openToken != null && waitingOpenToken == request.openToken) waitingOpenToken = null;
    }

    private void evict(Request request) {
        if (active == request) active = null;
        if (request.openToken != null && waitingOpenToken == request.openToken) waitingOpenToken = null;
    }

    private void fail(Request request) {
        evict(request);
        if (request.failed) return;
        request.failed = true;
        notifyInteract(request, null);
        notifyOpen(request, null);
    }

    public void reset() {
        clear();
    }

    public boolean clear() {
        boolean hadRequests = active != null || !queue.isEmpty();
        List<Request> cancelled = new ArrayList<>();
        if (active != null) cancelled.add(active);
        cancelled.addAll(queue);
        active = null;
        queue.clear();
        waitingOpenToken = null;
        cancelled.forEach(this::fail);
        return hadRequests;
    }

    public boolean isBusy() {
        return active != null || !queue.isEmpty();
    }

    public boolean isWaitingOpen() {
        return active != null && active.sent && !active.acked;
    }

    /** True while the active request's screen is open and acked: all its open packets have been handled. */
    public boolean isInSession() {
        return active != null && active.acked;
    }

    /** The screen handler of the active request's session, or null when no session is open. */
    @Nullable
    public AbstractContainerMenu getSessionHandler() {
        return isInSession() ? active.handler : null;
    }

    @Nullable
    public Entity getCurrent() {
        return active == null ? null : active.entity;
    }

    public boolean contains(Entity entity) {
        if (active != null && active.entity == entity) return true;
        return queue.stream().anyMatch(request -> request.entity == entity);
    }

    public int size() {
        return (active == null ? 0 : 1) + queue.size();
    }

    public EntityInteractionTracker getTracker() {
        return tracker;
    }

    private void notifyInteract(Request request, @Nullable Entity entity) {
        if (request.interactNotified || request.postInteract == null) return;
        request.interactNotified = true;
        try {
            request.postInteract.accept(entity);
        } catch (Throwable e) {
            Debug.info(e);
        }
    }

    private void notifyOpen(Request request, @Nullable AbstractContainerMenu handler) {
        if (request.openNotified || request.postOpen == null) return;
        request.openNotified = true;
        try {
            request.postOpen.accept(handler);
        } catch (Throwable e) {
            Debug.info(e);
        }
    }
}
