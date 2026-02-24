package com.spr.intellijmcp.core.dispatch;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.commands.IdeCommand;
import org.jetbrains.annotations.NotNull;

public final class CommandDispatcher {
    private final HandlerRegistry handlerRegistry;

    public CommandDispatcher(@NotNull HandlerRegistry handlerRegistry) {
        this.handlerRegistry = handlerRegistry;
    }

    public @NotNull CommandTaskSnapshot dispatch(@NotNull IdeCommand command) {
        return dispatchTyped(command);
    }

    @SuppressWarnings("unchecked")
    private <C extends IdeCommand> @NotNull CommandTaskSnapshot dispatchTyped(@NotNull C command) {
        CommandHandler<C> handler = (CommandHandler<C>) handlerRegistry.requireHandler(command.getClass());
        return handler.handle(command);
    }
}
