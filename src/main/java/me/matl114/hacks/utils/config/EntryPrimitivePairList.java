package me.matl114.hacks.utils.config;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.config.Ref;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.WrapperFactory;
import me.matl114.utils.config.kv.TypeConvertAttrKeyValue;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

@Getter
@Accessors(fluent = true)
public class EntryPrimitivePairList<T, W> extends PrimitivePairList<Holder<T>, W> {

    public static <T, W> Class<EntryPrimitivePairList<T, W>> entryParameter() {
        return (Class<EntryPrimitivePairList<T, W>>) (Class) EntryPrimitivePairList.class;
    }

    public EntryPrimitivePairList(
            String firstName, String secondName, Registry<T> registry, NBTType<W> secondType, List<Pair<T, W>> list) {
        this(firstName, secondName, registry, secondType, Optional.empty(), toHolderList(registry, list));
    }

    public EntryPrimitivePairList(
            String firstName,
            String secondName,
            Registry<T> registry,
            NBTType<W> secondType,
            W defaultSecond,
            List<Pair<T, W>> list) {
        this(
                firstName,
                secondName,
                registry,
                secondType,
                Optional.ofNullable(defaultSecond).map(value -> Primitive.of(secondType, value)),
                toHolderList(registry, list));
    }

    public EntryPrimitivePairList(
            String firstName,
            String secondName,
            Registry<T> registry,
            NBTType<W> secondType,
            Optional<Primitive<W>> defaultSecondPrimitive,
            List<Pair<Holder<T>, W>> list) {
        super(
                firstName,
                secondName,
                Holder.TYPE.<Holder<T>>cast(),
                secondType,
                list,
                createDefaultFirstPrimitive(registry),
                defaultSecondPrimitive);
    }

    private static <T, W> List<Pair<Holder<T>, W>> toHolderList(Registry<T> registry, List<Pair<T, W>> list) {
        return list.stream()
                .map(pair -> Pair.of(Holder.of(registry, pair.getFirst()), pair.getSecond()))
                .toList();
    }

    private static <T> Optional<Primitive<Holder<T>>> createDefaultFirstPrimitive(Registry<T> registry) {
        return Optional.of(Primitive.of(Holder.TYPE.<Holder<T>>cast(), Holder.of(registry, null)));
    }

    private static <T, W> EntryPrimitivePairList<T, W> fromPrimitivePairList(PrimitivePairList<Holder<T>, W> pairList) {
        Registry<T> registry = pairList.defaultFirstPrimitive().orElseThrow().value().registry();
        return new EntryPrimitivePairList<>(
                pairList.firstName(),
                pairList.secondName(),
                registry,
                pairList.secondType(),
                pairList.defaultSecondPrimitive(),
                pairList.list());
    }

    private static <T, W>
            WrapperFactory<PrimitivePairList<Holder<T>, W>, EntryPrimitivePairList<T, W>> wrapperFactory() {
        return WrapperFactory.of(EntryPrimitivePairList::fromPrimitivePairList, pairList -> pairList);
    }

    public Registry<T> registry() {
        return defaultFirstPrimitive()
                .map(Primitive::value)
                .map(Holder::registry)
                .orElse(null);
    }

    @Getter(AccessLevel.NONE)
    private List<Pair<T, W>> entryListCache;

    @Getter(AccessLevel.NONE)
    private Map<T, List<W>> valuesByFirstCache;

    public List<Pair<T, W>> entryList() {
        if (entryListCache == null) {
            List<Pair<T, W>> entries = new ArrayList<>();
            for (var pair : list()) {
                Holder<T> holder = pair.getFirst();
                if (holder != null && holder.entry() != null) {
                    T entry = holder.entry();
                    entries.add(Pair.of(entry, pair.getSecond()));
                }
            }
            entryListCache = List.copyOf(entries);
        }
        return entryListCache;
    }

    private Map<T, List<W>> valuesByFirst() {
        if (valuesByFirstCache == null) {
            Map<T, List<W>> values = new LinkedHashMap<>();
            for (var pair : entryList()) {
                values.computeIfAbsent(pair.getFirst(), key -> new ArrayList<>())
                        .add(pair.getSecond());
            }
            Map<T, List<W>> immutableValues = new LinkedHashMap<>();
            values.forEach((key, value) -> immutableValues.put(key, Collections.unmodifiableList(value)));
            valuesByFirstCache = Collections.unmodifiableMap(immutableValues);
        }
        return valuesByFirstCache;
    }

    public List<W> getValues(T first) {
        return valuesByFirst().getOrDefault(first, List.of());
    }

    public boolean containsFirst(T first) {
        return valuesByFirst().containsKey(first);
    }

    public static <T, W> NBTType<EntryPrimitivePairList<T, W>> createEntry() {
        WrapperFactory<PrimitivePairList<Holder<T>, W>, EntryPrimitivePairList<T, W>> factory = wrapperFactory();
        NBTType<PrimitivePairList<Holder<T>, W>> parentType = PrimitivePairList.TYPE.cast();
        AttrKeyValue.CustomWidgetGenerator<EntryPrimitivePairList<T, W>> widgetFactory =
                (elementFactory, attr, x, y, dx, dy) -> parentType
                        .customWidgetFactory()
                        .generateWidget(
                                elementFactory, new TypeConvertAttrKeyValue<>(attr, factory, parentType), x, y, dx, dy);
        return new NBTType<>(
                "entryprimitivepairlist",
                factory.wrapCodecXmap(parentType.typeCodec()),
                widgetFactory,
                (EntryPrimitivePairList<T, W>)
                        new EntryPrimitivePairList<>("", "", BuiltInRegistries.BLOCK, NBTTypes.STRING_TYPE, List.of()));
    }

    public static final NBTType<EntryPrimitivePairList<Object, Object>> TYPE = createEntry();

    @Override
    public NBTType<PrimitivePairList<Holder<T>, W>> type() {
        return TYPE.cast();
    }

    @Override
    public boolean equals(Object object) {
        return this == object || (object instanceof EntryPrimitivePairList<?, ?> that && super.equals(that));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> Optional<PrimitivePairList<Holder<T>, W>> tryTypeConvert(Ref<R> ref) {
        if (ref instanceof NBTRef nbt
                && nbt.get() instanceof PrimitivePairList<?, ?> pairList
                && pairList.firstType() == firstType()
                && pairList.secondType() == secondType()) {
            List<Pair<Holder<T>, W>> pairs = (List<Pair<Holder<T>, W>>) (List<?>) pairList.list();
            return Optional.of(new EntryPrimitivePairList<>(
                    firstName(), secondName(), registry(), secondType(), defaultSecondPrimitive(), pairs));
        }
        return Optional.empty();
    }
}
