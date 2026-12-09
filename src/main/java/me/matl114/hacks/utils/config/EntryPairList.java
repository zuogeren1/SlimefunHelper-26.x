package me.matl114.hacks.utils.config;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.config.Ref;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.WrapperFactory;
import me.matl114.utils.config.kv.TypeConvertAttrKeyValue;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

public class EntryPairList<T, W> extends PrimitivePairList<Holder<T>, Holder<W>> {
    private List<Pair<T, W>> internalEntryList;
    private Map<T, List<W>> internalSecondsByFirst;

    public static <T, W> Class<EntryPairList<T, W>> entryParameter() {
        return (Class<EntryPairList<T, W>>) (Class) EntryPairList.class;
    }

    public EntryPairList(
            String firstName,
            String secondName,
            Registry<T> firstRegistry,
            Registry<W> secondRegistry,
            List<Pair<T, W>> list) {
        this(
                firstName,
                secondName,
                entryListToHolderList(firstRegistry, secondRegistry, list),
                createDefaultPrimitive(firstRegistry),
                createDefaultPrimitive(secondRegistry));
    }

    public EntryPairList(
            String firstName,
            String secondName,
            Registry<T> firstRegistry,
            Registry<W> secondRegistry,
            Collection<Pair<Holder<T>, Holder<W>>> list) {
        this(
                firstName,
                secondName,
                new ArrayList<>(list),
                createDefaultPrimitive(firstRegistry),
                createDefaultPrimitive(secondRegistry));
    }

    private EntryPairList(
            String firstName,
            String secondName,
            List<Pair<Holder<T>, Holder<W>>> list,
            Optional<Primitive<Holder<T>>> defaultFirstPrimitive,
            Optional<Primitive<Holder<W>>> defaultSecondPrimitive) {
        super(
                firstName,
                secondName,
                Holder.TYPE.<Holder<T>>cast(),
                Holder.TYPE.<Holder<W>>cast(),
                list,
                defaultFirstPrimitive,
                defaultSecondPrimitive);
    }

    private static <T> Optional<Primitive<Holder<T>>> createDefaultPrimitive(Registry<T> registry) {
        return Optional.of(Primitive.of(Holder.TYPE.<Holder<T>>cast(), Holder.of(registry, null)));
    }

    private static <T, W> List<Pair<Holder<T>, Holder<W>>> entryListToHolderList(
            Registry<T> firstRegistry, Registry<W> secondRegistry, List<Pair<T, W>> list) {
        List<Pair<Holder<T>, Holder<W>>> result = new ArrayList<>(list.size());
        for (Pair<T, W> entry : list) {
            result.add(
                    Pair.of(Holder.of(firstRegistry, entry.getFirst()), Holder.of(secondRegistry, entry.getSecond())));
        }
        return result;
    }

    private static <T, W> EntryPairList<T, W> fromPrimitivePairList(PrimitivePairList<Holder<T>, Holder<W>> pairList) {
        Optional<Primitive<Holder<T>>> defaultFirstPrimitive = pairList.defaultFirstPrimitive();
        Optional<Primitive<Holder<W>>> defaultSecondPrimitive = pairList.defaultSecondPrimitive();
        defaultFirstPrimitive.orElseThrow();
        defaultSecondPrimitive.orElseThrow();
        return new EntryPairList<>(
                pairList.firstName(),
                pairList.secondName(),
                pairList.list(),
                defaultFirstPrimitive,
                defaultSecondPrimitive);
    }

    private static <T, W>
            WrapperFactory<PrimitivePairList<Holder<T>, Holder<W>>, EntryPairList<T, W>> wrapperFactory() {
        return WrapperFactory.of(EntryPairList::fromPrimitivePairList, pairList -> pairList);
    }

    public Registry<T> firstRegistry() {
        return defaultFirstPrimitive()
                .map(Primitive::value)
                .map(Holder::registry)
                .orElse(null);
    }

    public Registry<W> secondRegistry() {
        return defaultSecondPrimitive()
                .map(Primitive::value)
                .map(Holder::registry)
                .orElse(null);
    }

    public List<Pair<T, W>> entryList() {
        if (internalEntryList == null) {
            List<Pair<T, W>> entries = new ArrayList<>();
            for (Pair<Holder<T>, Holder<W>> pair : list()) {
                Holder<T> first = pair.getFirst();
                Holder<W> second = pair.getSecond();
                if (first != null && first.entry() != null && second != null && second.entry() != null) {
                    entries.add(Pair.of(first.entry(), second.entry()));
                }
            }
            internalEntryList = List.copyOf(entries);
        }
        return internalEntryList;
    }

    public List<W> getSeconds(T first) {
        if (internalSecondsByFirst == null) {
            Map<T, List<W>> secondsByFirst = new LinkedHashMap<>();
            for (Pair<T, W> pair : entryList()) {
                secondsByFirst
                        .computeIfAbsent(pair.getFirst(), ignored -> new ArrayList<>())
                        .add(pair.getSecond());
            }
            Map<T, List<W>> immutableSecondsByFirst = new LinkedHashMap<>();
            secondsByFirst.forEach((key, value) -> immutableSecondsByFirst.put(key, List.copyOf(value)));
            internalSecondsByFirst = Collections.unmodifiableMap(immutableSecondsByFirst);
        }
        return internalSecondsByFirst.getOrDefault(first, List.of());
    }

    public boolean containsFirst(T first) {
        if (first == null) {
            return false;
        }
        for (Pair<Holder<T>, Holder<W>> pair : list()) {
            Holder<T> holder = pair.getFirst();
            if (holder != null && first.equals(holder.entry())) {
                return true;
            }
        }
        return false;
    }

    public static <T, W> NBTType<EntryPairList<T, W>> createEntry() {
        WrapperFactory<PrimitivePairList<Holder<T>, Holder<W>>, EntryPairList<T, W>> factory = wrapperFactory();
        NBTType<PrimitivePairList<Holder<T>, Holder<W>>> parentType = PrimitivePairList.TYPE.cast();
        AttrKeyValue.CustomWidgetGenerator<EntryPairList<T, W>> widgetFactory =
                (elementFactory, attr, x, y, dx, dy) -> parentType
                        .customWidgetFactory()
                        .generateWidget(
                                elementFactory, new TypeConvertAttrKeyValue<>(attr, factory, parentType), x, y, dx, dy);
        return new NBTType<>(
                "entrypairlist",
                factory.wrapCodecXmap(parentType.typeCodec()),
                widgetFactory,
                (EntryPairList<T, W>)
                        new EntryPairList<>("", "", BuiltInRegistries.BLOCK, BuiltInRegistries.BLOCK, List.<Pair<Block, Block>>of()));
    }

    public static final NBTType<EntryPairList<Object, Object>> TYPE = createEntry();

    @Override
    public NBTType<PrimitivePairList<Holder<T>, Holder<W>>> type() {
        return TYPE.cast();
    }

    @Override
    public boolean equals(Object object) {
        return this == object || (object instanceof EntryPairList<?, ?> that && super.equals(that));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> Optional<PrimitivePairList<Holder<T>, Holder<W>>> tryTypeConvert(Ref<R> ref) {
        if (ref instanceof NBTRef nbt
                && nbt.get() instanceof PrimitivePairList<?, ?> pairList
                && pairList.firstType() == firstType()
                && pairList.secondType() == secondType()) {
            List<Pair<Holder<T>, Holder<W>>> pairs = (List<Pair<Holder<T>, Holder<W>>>) (List<?>) pairList.list();
            return Optional.of(new EntryPairList<>(
                    firstName(), secondName(), pairs, defaultFirstPrimitive(), defaultSecondPrimitive()));
        }
        return Optional.empty();
    }
}
