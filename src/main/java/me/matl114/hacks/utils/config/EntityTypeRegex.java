package me.matl114.hacks.utils.config;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.managers.config.*;
import me.matl114.utils.ChatUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MobCategory;

public class EntityTypeRegex extends RegistryRegex<EntityType<?>>
        implements Predicate<EntityType<?>>, NBTParsable<RegistryRegex<EntityType<?>>> {

    public EntityTypeRegex(Regex regex) {
        super(regex, BuiltInRegistries.ENTITY_TYPE);
    }

    public static final NBTType<EntityTypeRegex> TYPE = new NBTType<>(
            "entitytyperegex",
            Regex.TYPE.typeCodec().xmap(EntityTypeRegex::new, EntityTypeRegex::getParent),
            RegistryRegex::createTextEditWidget,
            new EntityTypeRegex(Regex.EMPTY));

    @Override
    public <W extends RegistryRegex<EntityType<?>>> W withParent(Regex parent) {
        return (W) new EntityTypeRegex(parent);
    }

    @Override
    public NBTType<RegistryRegex<EntityType<?>>> type() {
        return TYPE.cast();
    }

    public Set<EntityType<?>> getFilterValue() {
        if (filterEntry == null) {
            filterEntry = new LinkedHashSet<>();
            parseEntityWhiteList(parent.regex(), filterEntry);
        }
        return filterEntry;
    }

    private static void parseEntityWhiteList(String value, Set<EntityType<?>> collection) {
        collection.clear();
        try {
            for (net.minecraft.world.entity.EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                if (Pattern.matches(
                        value, BuiltInRegistries.ENTITY_TYPE.getKey(entityType).getPath())) {
                    collection.add(entityType);
                }
            }
            if (Pattern.matches(value, "animal")) {
                for (net.minecraft.world.entity.EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                    if (entityType.getCategory() == MobCategory.CREATURE) {
                        collection.add(entityType);
                    }
                }
            }
            if (Pattern.matches(value, "monster")) {
                for (net.minecraft.world.entity.EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                    if (entityType.getCategory() == MobCategory.MONSTER) {
                        if (!(entityType == EntityTypes.ZOMBIFIED_PIGLIN)
                                && !(entityType == net.minecraft.world.entity.EntityTypes.ENDERMAN)) {
                            collection.add(entityType);
                        }
                    }
                }
            }
            // feat: add spawn group flag
            for (MobCategory group : MobCategory.values()) {
                if (group != MobCategory.MONSTER && Pattern.matches(value, group.getName())) {
                    for (net.minecraft.world.entity.EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                        if (entityType.getCategory() == group) {
                            collection.add(entityType);
                        }
                    }
                }
            }
            if (Pattern.matches(value, "living_entity")) {
                for (EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                    if (entityType.getCategory() != MobCategory.MISC) {
                        collection.add(entityType);
                    }
                }
            }
            var iter = collection.iterator();
            while (iter.hasNext()) {
                EntityType<?> entityType = iter.next();
                if (!Pattern.matches(
                                value, BuiltInRegistries.ENTITY_TYPE.getKey(entityType).getPath())
                        && Pattern.matches(
                                value,
                                "!" + BuiltInRegistries.ENTITY_TYPE.getKey(entityType).getPath())) {
                    iter.remove();
                }
            }
        } catch (Throwable valuePatternError) {
            collection.clear();
        }
        // Debug.info("Using whitelist",set);

    }

    @Override
    public <W> Optional<RegistryRegex<EntityType<?>>> tryTypeConvert(Ref<W> ref) {
        if (ref instanceof NBTRef<?> nbtType) {
            String nbtTypeName = nbtType.enumType;
            if (Objects.equals(nbtTypeName, RegistryRegex.TYPE.typeName())) {
                NBTParsable.registerNBTType(RegistryRegex.TYPE);
                var regex = nbtType.get();
                if (regex instanceof RegistryRegex regg && regg.registry == BuiltInRegistries.ENTITY_TYPE) {
                    return Optional.of(new EntityTypeRegex(regg.parent));
                }
            } else {
                return Optional.empty();
            }
        } else if (ref instanceof StringRef stringRef) {
            var regex = this.parent.tryTypeConvert(stringRef);
            if (regex.isPresent()) {
                return Optional.of(new EntityTypeRegex(regex.get()));
            }
        }
        return super.tryTypeConvert(ref);
    }

    @Override
    public List<Component> getRules() {
        return ChatUtils.parseTooltipsTranslation("widget.nbt-parsable.entity-type-regex.rules.tooltips", "");
    }
}
