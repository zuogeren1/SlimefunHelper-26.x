package me.matl114.managers.config;

import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.managers.input.SimpleInputManager;
import me.matl114.utils.config.BaseAttrKeyValue;
import me.matl114.utils.config.kv.KeyBindAttrKeyValue;

public class KeyBindRef extends ObjectRef<MultiKeyBind> {
    public static final Class<MultiKeyBind> TYPE = MultiKeyBind.class;

    public KeyBindRef(MultiKeyBind object) {
        super(object);
    }

    @Override
    public Object getAsPrimitive() {
        return get().asString();
    }

    @Override
    public <W> boolean isSameTypeWith(Ref<W> ref) {
        return ref instanceof KeyBindRef;
    }

    @Override
    public <W> boolean copyValueFrom(Ref<W> otherRef) {
        if (otherRef instanceof KeyBindRef stringRef) {
            set(stringRef.get());
            return true;
        }
        return false;
    }

    @Override
    public BaseAttrKeyValue<MultiKeyBind> _createKeyValue0(String key) {
        SimpleHotKey hotKey1 = SimpleInputManager.getInstance().getHotkeys().stream()
                .filter(s -> s instanceof SimpleHotKey)
                .map(SimpleHotKey.class::cast)
                .filter(s -> s.getKeyCodeReference() == this)
                .findFirst()
                .orElse(null);
        return new KeyBindAttrKeyValue(key, this.get(), hotKey1);
    }

    @Override
    protected MultiKeyBind validateAndCast(Object val) {
        return (MultiKeyBind) val;
    }

    public static KeyBindRef fromString(String val) {
        if (val.startsWith("hotkey:")) {
            try {
                return new KeyBindRef(new MultiKeyBind(val));
            } catch (Throwable e) {
            }
        }
        return null;
    }
}
