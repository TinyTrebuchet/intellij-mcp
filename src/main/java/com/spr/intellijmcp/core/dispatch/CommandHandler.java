package com.spr.intellijmcp.core.dispatch;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.commands.IdeCommand;
import org.jetbrains.annotations.NotNull;

public interface CommandHandler<C extends IdeCommand> {
    @NotNull Class<C> commandType();

    @NotNull CommandTaskSnapshot handle(@NotNull C command);
}
