package me.matl114.hacks.utils.config;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import me.matl114.gui.basic.*;
import me.matl114.managers.config.NBTParsable;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.config.Ref;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.config.PairLikeFactory;
import me.matl114.utils.config.kv.TypeConvertAttrKeyValue;
import net.minecraft.network.chat.Component;

/**
 * Placement option of a module that places blocks.
 *
 * @param airPlace whether a block may be placed against air (no supporting block face)
 * @param positionPlace whether position place is allowed, that is any face may be clicked from any position; false makes a
 *     placement pass the position check (the player has to be on the side of the clicked face)
 */
public record PlaceOption(boolean airPlace, boolean positionPlace) implements NBTParsable<PlaceOption> {
    public static final PairLikeFactory<Boolean, Boolean, PlaceOption> PAIR_FACTORY =
            PairLikeFactory.of(PlaceOption::new, PlaceOption::airPlace, PlaceOption::positionPlace);

    public static final NBTType<PlaceOption> TYPE = new NBTType<>(
            "placeoption",
            RecordCodecBuilder.<PlaceOption>create(s -> s.group(
                            Codec.BOOL.fieldOf("air_place").forGetter(PlaceOption::airPlace),
                            Codec.BOOL.fieldOf("position_place").forGetter(PlaceOption::positionPlace))
                    .apply(s, PlaceOption::new)),
            (factory, s, x, y, dx, dy) -> {
                SubScreenWidget subScreenWidget = SubScreenWidget.instance(x, y, dx, dy);
                return subScreenWidget
                        .addDrawableChild(factory.createLabel(
                                () -> Component.translatableWithFallback(
                                        "widget.nbt-parsable.place-option.air-place", "空中放置:"),
                                () -> ChatUtils.parseTooltipsTranslation(
                                        "widget.nbt-parsable.place-option.air-place.tooltips", ""),
                                0,
                                0,
                                3 * dy,
                                dy))
                        .addDrawableChild(new TypeConvertAttrKeyValue<>(
                                        s, PAIR_FACTORY.asFirstWrapper(s::get), NBTTypes.BOOLEAN_TYPE)
                                .generateValueWidget(factory, 3 * dy, 0, dy, dy))
                        .addDrawableChild(factory.createLabel(
                                () -> Component.translatableWithFallback(
                                        "widget.nbt-parsable.place-option.position-place", "反面放置:"),
                                () -> ChatUtils.parseTooltipsTranslation(
                                        "widget.nbt-parsable.place-option.position-place.tooltips", ""),
                                4 * dy,
                                0,
                                3 * dy,
                                dy))
                        .addDrawableChild(new TypeConvertAttrKeyValue<>(
                                        s, PAIR_FACTORY.asSecondWrapper(s::get), NBTTypes.BOOLEAN_TYPE)
                                .generateValueWidget(factory, 7 * dy, 0, dy, dy));
            },
            new PlaceOption(false, false));

    @Override
    public NBTType<PlaceOption> type() {
        return TYPE;
    }

    public PlaceOption withAirPlace(boolean airPlace) {
        return new PlaceOption(airPlace, positionPlace);
    }

    public PlaceOption withPositionPlace(boolean positionPlace) {
        return new PlaceOption(airPlace, positionPlace);
    }

    /** Migrates an old air-place flag (saved as a boolean, or as a byte in nbt) into this option's air place. */
    @Override
    public <W> Optional<PlaceOption> tryTypeConvert(Ref<W> ref) {
        Object value = ref.getValue();
        if (value instanceof Boolean flag) {
            return Optional.of(withAirPlace(flag));
        }
        if (value instanceof Number number) {
            return Optional.of(withAirPlace(number.intValue() != 0));
        }
        return Optional.empty();
    }
}
