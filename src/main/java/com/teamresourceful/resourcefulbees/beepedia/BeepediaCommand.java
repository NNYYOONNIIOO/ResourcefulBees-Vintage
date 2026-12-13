package com.teamresourceful.resourcefulbees.beepedia;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static net.minecraft.command.CommandBase.getListOfStringsMatchingLastWord;
import static net.minecraft.command.CommandBase.getPlayer;
import static net.minecraft.command.CommandBase.notifyCommandListener;

/** The operator-only discovery subcommand, with the upstream player/action/species order. */
public final class BeepediaCommand {
    public static final String NAME = "beepedia";
    private static final String USAGE = "/resourcefulbees beepedia <player> (add|remove) <bee|*>";

    private BeepediaCommand() {}

    public static void execute(MinecraftServer server, ICommandSender sender, String[] args, ICommand root) throws CommandException {
        if (args.length != 4 || !("add".equals(args[2]) || "remove".equals(args[2]))) {
            throw new WrongUsageException(USAGE);
        }
        EntityPlayerMP player = getPlayer(server, sender, args[1]);
        boolean all = "*".equals(args[3]);
        boolean add = "add".equals(args[2]);
        ResourceLocation bee = all ? null : findBee(args[3]);
        boolean changed;
        String prefix;
        if (add) {
            changed = all ? BeepediaDiscovery.add(player, species()) : BeepediaDiscovery.discover(player, bee);
            if (changed) prefix = all ? "Discovered all bees for " : "Discovered " + bee + " for ";
            else prefix = all ? "All bees are already discovered for " : "Bee is already discovered: " + bee + " for ";
        } else {
            changed = all ? BeepediaDiscovery.clear(player) : BeepediaDiscovery.remove(player, bee);
            if (changed) prefix = all ? "Removed all bee discoveries for " : "Removed discovery of " + bee + " for ";
            else prefix = all ? "No bee discoveries to remove for " : "Bee was not discovered: " + bee + " for ";
        }
        // Both legacy dispatch paths wrap their arguments in a TextComponentTranslation.
        // Pass the message as a component so the target's hover, click and style survive that wrapper.
        ITextComponent message = new TextComponentString(prefix).appendSibling(player.getDisplayName());
        if (!changed) throw new CommandException("%s", message);
        notifyCommandListener(sender, root, "%s", message);
    }

    private static ResourceLocation findBee(String name) throws CommandException {
        for (ResourceLocation id : species()) if (id.toString().equals(name)) return id;
        throw new CommandException("Unknown bee: " + name);
    }

    private static List<ResourceLocation> species() {
        return BeeContent.definitions().stream().map(BeeDefinition::id).collect(Collectors.toList());
    }

    public static List<String> getTabCompletions(MinecraftServer server, String[] args) {
        if (args.length == 2) return getListOfStringsMatchingLastWord(args, server.getOnlinePlayerNames());
        if (args.length == 3) return getListOfStringsMatchingLastWord(args, "add", "remove");
        if (args.length == 4 && ("add".equals(args[2]) || "remove".equals(args[2]))) {
            List<String> names = species().stream().map(ResourceLocation::toString).collect(Collectors.toList());
            names.add("*");
            return getListOfStringsMatchingLastWord(args, names);
        }
        return Collections.emptyList();
    }
}
