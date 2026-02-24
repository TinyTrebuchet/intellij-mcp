package com.spr.intellijmcp.core.dispatch;

import com.spr.intellijmcp.core.commands.IdeCommand;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class HandlerRegistry {
    private final Map<Class<? extends IdeCommand>, CommandHandler<?>> handlersByType;

    public HandlerRegistry(@NotNull List<CommandHandler<?>> handlers) {
        this.handlersByType = new HashMap<>();
        for (CommandHandler<?> handler : handlers) {
            handlersByType.put(handler.commandType(), handler);
        }
    }

    public @NotNull CommandHandler<?> requireHandler(@NotNull Class<? extends IdeCommand> commandType) {
        CommandHandler<?> handler = handlersByType.get(commandType);
        if (handler == null) {
            throw new IllegalStateException("No handler registered for command type: " + commandType.getName());
        }
        return handler;
    }
}
