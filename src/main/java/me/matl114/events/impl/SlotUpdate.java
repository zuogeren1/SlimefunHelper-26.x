package me.matl114.events.impl;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * A non-cancellable event fired on the client main thread before a slot update packet is applied, while the old
 * stacks are still present.
 *
 * <p>{@link #getSyncId()} is always the sync id of the screen handler the packet updates: the packet's own sync id for
 * slot updates and full syncs, the current screen handler's sync id (taken when the packet arrives) for cursor
 * updates, and the player screen handler's sync id for player inventory updates, whose slot is a
 * {@code PlayerInventory} index. {@link #CURSOR_SLOT} represents the cursor stack, and {@link #NO_REVISION} means
 * that the packet carries no revision.
 */
public abstract class SlotUpdate {
    public static final int NO_REVISION = -1;
    public static final int CURSOR_SLOT = -1;

    public abstract Packet<?> getPacket();

    public abstract int getRevision();

    public abstract int getSyncId();

    /**
     * Returns the slot indices updated by this packet in packet order. Callers must not modify the returned array.
     */
    public abstract int[] getUpdatedSlots();

    /**
     * Returns the stack set at {@code index}, or {@code null} if this packet does not set that slot.
     */
    @Nullable
    public abstract ItemStack getUpdateStack(int index);

    /**
     * Returns whether this packet sets {@code slot}; {@link #CURSOR_SLOT} checks the cursor stack.
     */
    public abstract boolean contains(int slot);

    public boolean isFullSync() {
        return false;
    }

    public static final class Single extends SlotUpdate {
        private final ClientboundContainerSetSlotPacket packet;

        public Single(ClientboundContainerSetSlotPacket packet) {
            this.packet = packet;
        }

        @Override
        public ClientboundContainerSetSlotPacket getPacket() {
            return packet;
        }

        @Override
        public int getRevision() {
            return packet.getStateId();
        }

        @Override
        public int getSyncId() {
            return packet.getContainerId();
        }

        @Override
        public int[] getUpdatedSlots() {
            return new int[] {packet.getSlot()};
        }

        @Override
        public @Nullable ItemStack getUpdateStack(int index) {
            return index == packet.getSlot() ? packet.getItem() : null;
        }

        @Override
        public boolean contains(int slot) {
            return slot == packet.getSlot();
        }
    }

    public static final class FullSync extends SlotUpdate {
        private final ClientboundContainerSetContentPacket packet;
        private int[] updatedSlots;

        public FullSync(ClientboundContainerSetContentPacket packet) {
            this.packet = packet;
        }

        @Override
        public ClientboundContainerSetContentPacket getPacket() {
            return packet;
        }

        @Override
        public int getRevision() {
            return packet.stateId();
        }

        @Override
        public int getSyncId() {
            return packet.containerId();
        }

        @Override
        public int[] getUpdatedSlots() {
            if (updatedSlots == null) {
                int contentsSize = packet.items().size();
                updatedSlots = new int[contentsSize + 1];
                for (int i = 0; i < contentsSize; i++) {
                    updatedSlots[i] = i;
                }
                updatedSlots[contentsSize] = CURSOR_SLOT;
            }
            return updatedSlots;
        }

        @Override
        public @Nullable ItemStack getUpdateStack(int index) {
            if (index == CURSOR_SLOT) {
                return packet.carriedItem();
            }
            var contents = packet.items();
            return index >= 0 && index < contents.size() ? contents.get(index) : null;
        }

        @Override
        public boolean contains(int slot) {
            return true;
        }

        @Override
        public boolean isFullSync() {
            return true;
        }
    }

    public static final class Cursor extends SlotUpdate {
        private final ClientboundSetCursorItemPacket packet;
        private final int syncId;

        /**
         * @param syncId the sync id of the current screen handler, whose cursor the packet sets
         */
        public Cursor(ClientboundSetCursorItemPacket packet, int syncId) {
            this.packet = packet;
            this.syncId = syncId;
        }

        @Override
        public ClientboundSetCursorItemPacket getPacket() {
            return packet;
        }

        @Override
        public int getRevision() {
            return NO_REVISION;
        }

        @Override
        public int getSyncId() {
            return syncId;
        }

        @Override
        public int[] getUpdatedSlots() {
            return new int[] {CURSOR_SLOT};
        }

        @Override
        public @Nullable ItemStack getUpdateStack(int index) {
            return index == CURSOR_SLOT ? packet.contents() : null;
        }

        @Override
        public boolean contains(int slot) {
            return slot == CURSOR_SLOT;
        }
    }
}
