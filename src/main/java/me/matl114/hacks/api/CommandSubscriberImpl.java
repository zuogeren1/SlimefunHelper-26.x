package me.matl114.hacks.api;

import java.util.function.Consumer;
import me.matl114.managers.command.MainCommand;

public class CommandSubscriberImpl extends SubScriberImpl implements CommandSubscriber {

    @Override
    public void registerCommandBootstrap(Consumer<MainCommand> handler) {
        MainCommand.Bootstrap bootstrap = registerReason(handler::accept, REASON_COMMAND);
        MainCommand.registerCommandBootstrap(bootstrap);
    }

    @Override
    public void registerAll() {}

    @Override
    public void unregisterAll() {
        MainCommand.unregisterCommandBootstrap(this::isOwner);
    }
}
