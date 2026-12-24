package me.matl114.hacks.utils.config;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Locale;
import java.util.Optional;
import me.matl114.managers.config.NBTParsable;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.config.Ref;
import me.matl114.utils.config.WrapperFactory;
import me.matl114.utils.config.kv.TypeConvertAttrKeyValue;

/**
 * Whether a module swings the hand for its action. Edited exactly like a {@code FlagRef}: the widget is the boolean
 * toggle of {@link #swingHand}.
 *
 * @param source where the swing comes from; fixed by the declaring module and never edited, it only labels the source
 *     (the swing presets pick their settings by it)
 * @param swingHand whether to swing the hand
 */
public record AnimationOption(Type source, boolean swingHand) implements NBTParsable<AnimationOption> {
    public static final NBTType<AnimationOption> TYPE = new NBTType<>(
            "animationoption",
            RecordCodecBuilder.<AnimationOption>create(s -> s.group(
                            Type.CODEC.fieldOf("source").forGetter(AnimationOption::source),
                            Codec.BOOL.fieldOf("swing_hand").forGetter(AnimationOption::swingHand))
                    .apply(s, AnimationOption::new)),
            (factory, s, x, y, dx, dy) -> new TypeConvertAttrKeyValue<>(
                            s,
                            WrapperFactory.<Boolean, AnimationOption>of(
                                    swing -> s.get().withSwingHand(swing), AnimationOption::swingHand),
                            NBTTypes.BOOLEAN_TYPE)
                    .generateValueWidget(factory, x, y, dx, dy),
            new AnimationOption(Type.PLACE, true));

    public static AnimationOption place(boolean swingHand) {
        return new AnimationOption(Type.PLACE, swingHand);
    }

    public static AnimationOption mine(boolean swingHand) {
        return new AnimationOption(Type.MINE, swingHand);
    }

    public static AnimationOption interactEntity(boolean swingHand) {
        return new AnimationOption(Type.INTERACT_ENTITY, swingHand);
    }

    public static AnimationOption useItem(boolean swingHand) {
        return new AnimationOption(Type.USE_ITEM, swingHand);
    }

    @Override
    public NBTType<AnimationOption> type() {
        return TYPE;
    }

    public boolean swing() {
        return this.swingHand;
    }

    public AnimationOption withSwingHand(boolean swingHand) {
        return new AnimationOption(source, swingHand);
    }

    /** Migrates an old swing flag (saved as a boolean, or as a byte in nbt), keeping this option's source. */
    @Override
    public <W> Optional<AnimationOption> tryTypeConvert(Ref<W> ref) {
        Object value = ref.getValue();
        if (value instanceof Boolean flag) {
            return Optional.of(withSwingHand(flag));
        }
        if (value instanceof Number number) {
            return Optional.of(withSwingHand(number.intValue() != 0));
        }
        return Optional.empty();
    }

    public enum Type {
        PLACE,
        MINE,
        INTERACT_ENTITY,
        USE_ITEM;

        public static final Codec<Type> CODEC =
                Codec.STRING.xmap(name -> Type.valueOf(name.toUpperCase(Locale.ROOT)), Type::name);
    }
}
