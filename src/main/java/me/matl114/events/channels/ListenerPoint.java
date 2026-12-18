package me.matl114.events.channels;

public class ListenerPoint<W> extends EntryPoint<W> {
    @Override
    public boolean handleValue(W express) {
        // handlers may register or unregister handlers while it is walked
        try (Iter<W> it = iter()) {
            while (it.hasNext()) {
                dispatch(it.next(), express);
            }
        }
        return true;
    }
}
