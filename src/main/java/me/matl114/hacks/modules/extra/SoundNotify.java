package me.matl114.hacks.modules.extra;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.ChatRecv;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.resources.CustomResources;
import me.matl114.hacks.utils.config.AssetPath;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.WeakHolder;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.hooks.interfaces.baritone.BaritoneFuture;
import me.matl114.hooks.interfaces.baritone.BaritoneLanding;
import me.matl114.managers.Configs;
import me.matl114.managers.config.*;
import me.matl114.utils.ChatUtils;
import me.matl114.hacks.utils.DamageUtils;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class SoundNotify extends BaseModule {

    private static final String MOD_ID = "slimefunhelper";
    private static final int SOUND_COOLDOWN_TICKS = 10;
    public static SoundNotify INSTANCE;

    public final ModulePath path = makePath(Configs.EXTRA_CONFIG, "sounds.sound-notify");

    {
        portConfigs(makePath(Configs.EXTRA_CONFIG, "other.sound-notify"), path);
    }

    public SoundNotify() {
        super("SoundNotify");
        INSTANCE = this;
        bindFlag(enable);
        for (NBTRef<AssetPath> soundRef : soundRefs()) {
            soundRef.addUpdateListener(sound -> {
                undecodableSounds.remove(sound.id());
                requestPreload();
            });
        }
    }

    /** Sounds that failed to decode and were reported: neither decoded nor played again while recorded. */
    private final Set<Identifier> undecodableSounds = ConcurrentHashMap.newKeySet();

    // done in the post tick, once there is a player to tell about broken sounds
    private volatile boolean preloadPending = true;

    public final FlagRef enable = flagBuilder(path.addEnable()).build();

    private final ModulePath entityLogPath = path.add("entity-log");
    public final FlagRef playerEnter =
            flagBuilder(entityLogPath.add("player-enter-range")).build();
    public final FlagRef playerLeave =
            flagBuilder(entityLogPath.add("player-leave-range")).build();
    public final NBTRef<AssetPath> entityLogSound = soundBuilder(entityLogPath, "entity-log");

    private final ModulePath totemPath = path.add("totem");
    public final FlagRef selfTotem = flagBuilder(totemPath.add("self-pop")).build();
    public final FlagRef otherTotem = flagBuilder(totemPath.add("other-pop")).build();
    public final NBTRef<AssetPath> totemSound = soundBuilder(totemPath, "totem");

    private final ModulePath effectWarnPath = path.add("effect-warn");
    public final FlagRef effectWarn = flagBuilder(effectWarnPath.addEnable()).build();
    public final NBTRef<EntrySet<MobEffect>> warnedEffects = builder(
                    effectWarnPath.add("effects"), EntrySet.<MobEffect>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.MOB_EFFECT, List.of()))
            .build();
    public final IntRef effectWarnDuration = intBuilder(effectWarnPath.add("duration-ticks"))
            .defaultValue(200)
            .validator(Configs.INT_NONNEGATIVE)
            .build();
    public final NBTRef<AssetPath> effectWarnSound = soundBuilder(effectWarnPath, "effect-warn");

    private final ModulePath messagePath = path.add("message-detection");
    public final FlagRef messageDetection = flagBuilder(messagePath.addEnable()).build();
    public final ListRef messageKeywords = builder(messagePath.add("keywords"), ListRef.TYPE)
            .defaultValue(List.of())
            .build();

    // Private-message detection stays inactive until a server-specific format is defined.
    public final FlagRef privateMessageSound =
            flagBuilder(messagePath.add("private-message-sound")).build();
    public final NBTRef<AssetPath> messageDetectionSound = soundBuilder(messagePath, "message-detection");

    private final ModulePath itemSearchPath = path.add("item-search");
    public final FlagRef itemSearch = flagBuilder(itemSearchPath.addEnable()).build();
    public final NBTRef<EntrySet<Item>> importantItems = builder(
                    itemSearchPath.add("important-items"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(
                    new Regex(
                            "^(.*ton_skull|netherite.*|.*_star|.*_apple|.*potion|tot.*|end_c.*l|obsi.*|.*anchor|expe.*|mace|ely.*|.*shulker.*|trident)$"),
                    BuiltInRegistries.ITEM))
            .build();
    public final NBTRef<AssetPath> itemSearchSound = soundBuilder(itemSearchPath, "item-search");

    private final ModulePath durabilityPath = path.add("durability");
    public final FlagRef durabilityWarn =
            flagBuilder(durabilityPath.addEnable()).build();
    public final IntRef durabilityThresholdValue = intBuilder(durabilityPath.add("threshold"))
            .defaultValue(10)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final DoubleRef durabilityThresholdPercentage = doubleBuilder(durabilityPath.add("threshold-percentage"))
            .defaultValue(0.1)
            .validator(Configs.doubleRange(0.0D, 1.0D))
            .build();
    public final NBTRef<AssetPath> durabilitySound = soundBuilder(durabilityPath, "durability");

    private final ModulePath baritonePath = path.add("baritone");
    public final FlagRef baritoneLanding =
            flagBuilder(baritonePath.add("landing")).build();
    public final NBTRef<AssetPath> baritoneSound = soundBuilder(baritonePath, "baritone");

    private final ModulePath attackPath = path.add("attack");
    public final FlagRef clientMaceAttack =
            flagBuilder(attackPath.add("client-mace")).build();
    public final FlagRef serverMaceAttack =
            flagBuilder(attackPath.add("server-mace")).build();
    public final NBTRef<AssetPath> attackSound = soundBuilder(attackPath, "attack");

    private NBTRef<AssetPath> soundBuilder(ModulePath soundPath, String defaultName) {
        return builder(soundPath.add("sound"), AssetPath.class)
                .defaultValue(AssetPath.of("sounds/event/" + defaultName + ".ogg"))
                .build();
    }

    public static final Optional<Holder<SoundEvent>> ENTITY_LOG_SOUND = localSound("event.entity-log.notify");
    public static final Optional<Holder<SoundEvent>> TOTEM_SOUND = localSound("event.totem.notify");
    public static final Optional<Holder<SoundEvent>> EFFECT_WARN_SOUND =
            localSound("event.effect-warn.notify");
    public static final Optional<Holder<SoundEvent>> MESSAGE_DETECTION_SOUND =
            localSound("event.message-detection.notify");
    public static final Optional<Holder<SoundEvent>> ITEM_SEARCH_SOUND =
            localSound("event.item-search.notify");
    public static final Optional<Holder<SoundEvent>> DURABILITY_SOUND = localSound("event.durability.notify");
    public static final Optional<Holder<SoundEvent>> BARITONE_SOUND = localSound("event.baritone.notify");
    public static final Optional<Holder<SoundEvent>> ATTACK_SOUND = localSound("event.attack.notify");
    public static final Optional<Holder<SoundEvent>> SEARCH_LABEL_SOUND =
            localSound("event.search-label.notify");
    public static final Optional<Holder<SoundEvent>> TEST_SOUND = localSound("event.test");

    // 仅在客户端本地播放，不写入 BuiltInRegistries.SOUND_EVENT，避免开局域网时触发注册表同步校验
    private static Optional<Holder<SoundEvent>> localSound(String path) {
        Identifier id = Identifier.fromNamespaceAndPath(MOD_ID, path);
        return Optional.of(Holder.direct(SoundEvent.createVariableRangeEvent(id)));
    }

    public static WeakHolder<SoundEvent> soundHolder(Optional<Holder<SoundEvent>> defaultSound) {
        return new WeakHolder<>(
                Registries.SOUND_EVENT.identifier(),
                defaultSound.map(h -> h.value().location()).orElse(WeakHolder.DEFAULT_KEY));
    }

    public static Optional<Holder<SoundEvent>> resolveSound(WeakHolder<SoundEvent> holder) {
        if (holder == null || holder.location() == null || WeakHolder.DEFAULT_KEY.equals(holder.location())) {
            return Optional.empty();
        }
        Identifier id = holder.location();
        return BuiltInRegistries.SOUND_EVENT
                .get(id)
                .<Holder<SoundEvent>>map(h -> h)
                .or(() -> Optional.of(Holder.direct(SoundEvent.createVariableRangeEvent(id))));
    }

    private List<NBTRef<AssetPath>> soundRefs() {
        return List.of(
                entityLogSound,
                totemSound,
                effectWarnSound,
                messageDetectionSound,
                itemSearchSound,
                durabilitySound,
                baritoneSound,
                attackSound);
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        requestPreload();
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        undecodableSounds.clear();
    }

    private void requestPreload() {
        preloadPending = true;
    }

    private void preloadConfiguredSounds() {
        if (!preloadPending) return;
        preloadPending = false;
        for (NBTRef<AssetPath> soundRef : soundRefs()) {
            AssetPath sound = soundRef.get();
            if (undecodableSounds.contains(sound.id())) continue;
            CustomResources.preloadSound(sound, error -> onUndecodable(sound));
        }
    }

    private void onUndecodable(AssetPath sound) {
        // the player has left meanwhile: not recorded, so the next use in a world reports it
        if (checkNull()) return;
        if (undecodableSounds.add(sound.id())) {
            logI18N("message.module.sound-notify.undecodable", sound.id().toString());
        }
    }

    private enum Cue {
        ENTITY_LOG,
        TOTEM,
        EFFECT_WARN,
        MESSAGE_DETECTION,
        ITEM_SEARCH,
        DURABILITY,
        BARITONE,
        ATTACK
    }

    private final EnumMap<Cue, TimerExecutor> soundTimers;

    {
        EnumMap<Cue, TimerExecutor> timers = new EnumMap<>(Cue.class);
        for (Cue cue : Cue.values()) {
            timers.put(cue, new TimerExecutor());
        }
        soundTimers = timers;
    }

    private final Set<Holder<MobEffect>> alertedEffects = new HashSet<>();
    private final Set<SoundInstance> playingNotifySounds = new HashSet<>();
    private final Set<EquipmentSlot> lowDurabilitySlots = new HashSet<>();
    private boolean durabilityInitialized;
    private boolean soundPlaybackPaused;

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(RenderListener.getSoundApply(), this::requestPreload);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundAddEntityPacket.class), this::onEntitySpawn);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundRemoveEntitiesPacket.class), this::onEntityDestroy);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundEntityEventPacket.class), this::onEntityStatus);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundAttackPacket.class), this::onClientAttack);
        registerListener(Listener.getPacketPoint().getChannel(ClientboundDamageEventPacket.class), this::onServerAttack);
        registerListener(
                Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.ITEM), this::handleItemEntityItemData);
        registerListener(
                Listener.getEntityTrackDataUpdate().getChannel(EntityTypes.ITEM_FRAME), this::handleItemFrameItemData);
        registerListener(Listener.getPostTick(), this::onPostTick);
        registerListener(Listener.getServerDisconnectPoint(), this::onDisconnect);
        registerListener(Listener.getChatMessageReceive(), this::onChatReceive);
        registerListener(BaritoneHooks.getLandingEvent(), this::onBaritoneLanding);
    }

    public void onEntitySpawn(Event<ClientboundAddEntityPacket> event) {
        if (!enable.get() || !playerEnter.get() || checkNull() || loginServerCheck()) return;
        ClientboundAddEntityPacket packet = event.context();
        if (packet.getType() == EntityTypes.PLAYER && !packet.getUUID().equals(mc.player.getUUID())) {
            play(Cue.ENTITY_LOG);
        }
    }

    public void onEntityDestroy(Event<ClientboundRemoveEntitiesPacket> event) {
        if (!enable.get() || !playerLeave.get() || checkNull() || loginServerCheck()) return;
        //#if MC >= 260300
        //$$ for (int entityId : event.context().entityIds()) {
        //#else
        for (int entityId : event.context().getEntityIds()) {
        //#endif
            if (mc.level.getEntity(entityId) instanceof Player player && player != mc.player) {
                play(Cue.ENTITY_LOG);
                return;
            }
        }
    }

    public void onEntityStatus(Event<ClientboundEntityEventPacket> event) {
        if (!enable.get() || checkNull() || event.context().getEventId() != EntityEvent.PROTECTED_FROM_DEATH) {
            return;
        }
        Entity entity = event.context().getEntity(mc.level);
        if (entity == mc.player && selfTotem.get()) {
            play(Cue.TOTEM);
        } else if (entity instanceof Player && entity != mc.player && otherTotem.get()) {
            play(Cue.TOTEM);
        }
    }

    public void onClientAttack(Event<ServerboundAttackPacket> event) {
        if (!enable.get()
                || !clientMaceAttack.get()
                || checkNull()
                || event.isCancelled()) {
            return;
        }
        if (mc.player.getMainHandItem().is(Items.MACE) && PlayerStateManager.INSTANCE.fallDistance > 1.5D) {
            play(Cue.ATTACK);
        }
    }

    public void onServerAttack(Event<ClientboundDamageEventPacket> event) {
        if (!enable.get() || !serverMaceAttack.get() || checkNull()) return;
        ClientboundDamageEventPacket packet = event.context();
        if (packet.sourceCauseId() == mc.player.getId()
                && mc.level.getEntity(packet.entityId()) instanceof Player
                && DamageUtils.isType(packet.sourceType().unwrapKey().orElse(null), "mace_smash")) {
            play(Cue.ATTACK);
        }
    }

    public void onPostTick() {
        if (soundPlaybackPaused) playingNotifySounds.forEach(CustomResources::pauseSound);
        if (checkNull()) return;
        preloadConfiguredSounds();
        if (!enable.get()) {
            alertedEffects.clear();
            resetDurabilityTracking();
            return;
        }
        updateEffectWarnings();
        updateDurabilityWarnings();
    }

    private void updateEffectWarnings() {
        if (!effectWarn.get()) {
            alertedEffects.clear();
            return;
        }
        Set<Holder<MobEffect>> activeConfiguredEffects = new HashSet<>();
        int threshold = Math.max(0, effectWarnDuration.get());
        for (MobEffectInstance instance : mc.player.getActiveEffects()) {
            Holder<MobEffect> effect = instance.getEffect();
            if (!warnedEffects.get().test(effect.value())) continue;
            activeConfiguredEffects.add(effect);
            int duration = instance.getDuration();
            if (duration > 0 && duration < threshold && alertedEffects.add(effect)) {
                play(Cue.EFFECT_WARN);
            } else if (duration <= 0 || duration >= threshold) {
                alertedEffects.remove(effect);
            }
        }
        alertedEffects.retainAll(activeConfiguredEffects);
    }

    public void handleItemEntityItemData(Event<MetadataUpdate> entryUpdateEvent) {
        if (itemSearch.get()) {
            var entry = entryUpdateEvent.context().metadata();
            if (entry.id() == VDataFlag.ID_ITEM_ITEMSTACK
                    && (entry.value()) instanceof ItemStack stack
                    && entryUpdateEvent.context.entity() instanceof ItemEntity item) {
                onItemEntity(item, item.getItem(), stack);
            }
        }
    }

    public void handleItemFrameItemData(Event<MetadataUpdate> entryUpdateEvent) {
        if (itemSearch.get()) {
            var entry = entryUpdateEvent.context().metadata();
            if (entry.id() == VDataFlag.ID_ITEM_FRAME_ITEMSTACK
                    && entry.value() instanceof ItemStack stack
                    && entryUpdateEvent.context.entity() instanceof ItemFrame item) {
                onItemEntity(item, item.getItem(), stack);
            }
        }
    }

    public void onItemEntity(Entity itemEntity, ItemStack oldStack, ItemStack stack) {
        if (!stack.isEmpty()
                && importantItems.get().test(stack.getItem())
                && !importantItems.get().test(oldStack.getItem())) {
            play(Cue.ITEM_SEARCH);
        }
    }

    private void updateDurabilityWarnings() {
        if (!durabilityWarn.get()) {
            resetDurabilityTracking();
            return;
        }
        double per = Math.clamp(durabilityThresholdPercentage.get(), 0, 1);
        int thresholdValue = Math.max(0, durabilityThresholdValue.get());
        for (EquipmentSlot slot :
                new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.BODY, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = mc.player.getItemBySlot(slot);
            if (stack.isEmpty() || !stack.isDamageableItem()) {
                lowDurabilitySlots.remove(slot);
                continue;
            }
            ItemStack identity = stack.copy();
            identity.setDamageValue(0);
            int left = stack.getMaxDamage() - stack.getDamageValue();
            double remainingPercent = (double) (left) / stack.getMaxDamage();
            if (remainingPercent >= per && left >= thresholdValue) {
                lowDurabilitySlots.remove(slot);
            } else if (!durabilityInitialized) {
                lowDurabilitySlots.add(slot);
            } else if (lowDurabilitySlots.add(slot)) {
                play(Cue.DURABILITY);
            }
        }
        durabilityInitialized = true;
    }

    private void resetDurabilityTracking() {
        lowDurabilitySlots.clear();
        durabilityInitialized = false;
    }

    public void onChatReceive(Event<ChatRecv> event) {
        if (!enable.get() || !messageDetection.get() || event.isCancelled() || checkNull()) {
            return;
        }
        if (privateMessageSound.get()) {
            // todo: detect private message?
        }
        String message = ChatUtils.textToPlainString(event.context().text()).toLowerCase(Locale.ROOT);
        for (String keyword : messageKeywords.get()) {
            if (keyword != null && !keyword.isBlank() && message.contains(keyword.toLowerCase(Locale.ROOT))) {
                play(Cue.MESSAGE_DETECTION);
                return;
            }
        }
    }

    public void onBaritoneLanding(Event<BaritoneFuture> event) {
        if (enable.get() && baritoneLanding.get()) {
            BaritoneLanding landing = event.getArgs(0);
            if (landing != null) {
                play(Cue.BARITONE);
            }
        }
    }

    public void onDisconnect(Event<Void> event) {
        alertedEffects.clear();
        playingNotifySounds.clear();
        resetDurabilityTracking();
        for (TimerExecutor timer : soundTimers.values()) {
            timer.mark(-SOUND_COOLDOWN_TICKS);
        }
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createExecuteButton(
                "widget.sound-notify.test-usage", ButtonAction.run(this::playTestSound), 0, dblank, dx, dy));
        acceptor.accept(factory.createExecuteButton(
                "widget.sound-notify.pause-usage",
                ButtonAction.run(this::pauseSoundPlayback),
                () -> !soundPlaybackPaused,
                0,
                dblank + dy,
                dx,
                dy));
        acceptor.accept(factory.createExecuteButton(
                "widget.sound-notify.resume-usage",
                ButtonAction.run(this::resumeSoundPlayback),
                () -> soundPlaybackPaused,
                0,
                dblank + 2 * dy,
                dx,
                dy));
    }

    private void playTestSound() {
        playSound(AssetPath.of("sounds/event/test.ogg"));
    }

    private void play(Cue cue) {
        if (!enable.get() || checkNull()) return;
        soundTimers.get(cue).run(SOUND_COOLDOWN_TICKS, () -> playSound(soundRefFor(cue)));
    }

    public void playSound(AssetPath sound) {
        if (checkNull() || soundPlaybackPaused || sound == null || sound.isEmpty()) return;
        if (undecodableSounds.contains(sound.id())) return;
        trackNotifySound(CustomResources.playSoundInstance(sound, error -> onUndecodable(sound)));
    }

    private void playSound(NBTRef<AssetPath> soundRef) {
        playSound(soundRef.get());
    }

    private void trackNotifySound(SoundInstance sound) {
        if (sound == null) return;
        playingNotifySounds.removeIf(existing -> !CustomResources.isPlayingOrScheduled(existing));
        playingNotifySounds.add(sound);
        if (soundPlaybackPaused) CustomResources.pauseSound(sound);
    }

    private void pauseSoundPlayback() {
        soundPlaybackPaused = true;
        playingNotifySounds.forEach(CustomResources::pauseSound);
    }

    private void resumeSoundPlayback() {
        soundPlaybackPaused = false;
        playingNotifySounds.forEach(CustomResources::resumeSound);
    }

    private boolean loginServerCheck() {
        return mc.level.getWorldBorder().getSize() < 100;
    }

    private NBTRef<AssetPath> soundRefFor(Cue cue) {
        return switch (cue) {
            case ENTITY_LOG -> entityLogSound;
            case TOTEM -> totemSound;
            case EFFECT_WARN -> effectWarnSound;
            case MESSAGE_DETECTION -> messageDetectionSound;
            case ITEM_SEARCH -> itemSearchSound;
            case DURABILITY -> durabilitySound;
            case BARITONE -> baritoneSound;
            case ATTACK -> attackSound;
        };
    }
}
