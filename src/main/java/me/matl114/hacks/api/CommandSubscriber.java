package me.matl114.hacks.api;

import java.util.function.Consumer;
import java.util.function.Supplier;
import me.matl114.managers.command.MainCommand;
import me.matl114.utils.commands.commandGroup.AbstractMainCommand;

public interface CommandSubscriber extends Subscriber {
    public void registerCommandBootstrap(Consumer<MainCommand> handler);

    default void registerCommand(Supplier<AbstractMainCommand> factory) {
        registerCommandBootstrap(s -> s.registerAsCommand(factory.get()));
    }

    default void registerAsSubCommand(String name, Supplier<AbstractMainCommand> factory) {
        registerCommandBootstrap(s -> s.registerAsSubCommand(name, factory.get()));
    }
}
