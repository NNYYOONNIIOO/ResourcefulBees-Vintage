package com.teamresourceful.resourcefulbees.commands;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaCommand;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;

/** The single Forge command entry point for Beepedia, data templates, and data exports. */
public final class ResourcefulBeesCommand extends CommandBase {
    private final GenerateCommand generate;

    public ResourcefulBeesCommand() { this(new GenerateCommand()); }
    ResourcefulBeesCommand(GenerateCommand generate) { this.generate = generate; }

    @Override public String getName() { return ResourcefulBees.MOD_ID; }
    @Override public String getUsage(ICommandSender sender) {
        return isOperator(sender) ? "/resourcefulbees (beepedia|template|generate)" : "/resourcefulbees generate";
    }

    // Upstream template and generate group literals are public; only the leaves are restricted.
    @Override public int getRequiredPermissionLevel() { return 0; }
    @Override public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
        // A non-op EntityPlayerMP can reject even canUseCommand(0, "resourcefulbees").
        return true;
    }

    static boolean isOperator(ICommandSender sender) {
        return sender.canUseCommand(2, ResourcefulBees.MOD_ID);
    }

    static void requireOperator(ICommandSender sender) throws CommandException {
        if (!isOperator(sender)) throw new CommandException("commands.generic.permission");
    }

    @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length > 0) {
            switch (args[0]) {
                case BeepediaCommand.NAME:
                    requireOperator(sender);
                    BeepediaCommand.execute(server, sender, args, this);
                    return;
                case TemplateCommand.NAME:
                    requireOperator(sender);
                    TemplateCommand.execute(sender, args, this);
                    return;
                case GenerateCommand.NAME:
                    generate.execute(sender, args);
                    return;
            }
        }
        throw new WrongUsageException(getUsage(sender));
    }

    @Override public boolean isUsernameIndex(String[] args, int index) {
        return index == 1 && args.length > 1 && BeepediaCommand.NAME.equals(args[0]);
    }

    @Override public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos pos) {
        if (args.length == 1) return isOperator(sender)
                ? getListOfStringsMatchingLastWord(args, BeepediaCommand.NAME, TemplateCommand.NAME, GenerateCommand.NAME)
                : getListOfStringsMatchingLastWord(args, TemplateCommand.NAME, GenerateCommand.NAME);
        if (args.length > 1) {
            if (GenerateCommand.NAME.equals(args[0])) return GenerateCommand.complete(sender, args);
            if (isOperator(sender)) {
                switch (args[0]) {
                    case BeepediaCommand.NAME: return BeepediaCommand.getTabCompletions(server, args);
                    case TemplateCommand.NAME: return TemplateCommand.getTabCompletions(args);
                }
            }
        }
        return Collections.emptyList();
    }
}
