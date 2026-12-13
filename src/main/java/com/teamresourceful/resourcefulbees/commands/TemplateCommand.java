package com.teamresourceful.resourcefulbees.commands;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static net.minecraft.command.CommandBase.getListOfStringsMatchingLastWord;
import static net.minecraft.command.CommandBase.notifyCommandListener;

final class TemplateCommand {
    static final String NAME = "template";
    private static final String KEY_PREFIX = "command.resourcefulbees.template.";
    private static final String RESOURCE_PREFIX = "/assets/resourcefulbees/commands/templates/";
    private static final List<String> TYPES = Arrays.asList("bee", "honeycomb", "honey", "trait");
    private static final Logger LOGGER = LogManager.getLogger(ResourcefulBees.MOD_ID);

    private TemplateCommand() {}

    static void execute(ICommandSender sender, String[] args, ICommand root) throws CommandException {
        if (args.length != 2 || !TYPES.contains(args[1])) throw new WrongUsageException(KEY_PREFIX + "usage");
        String type = args[1];
        String path = RESOURCE_PREFIX + type + ".json";
        final String json;
        // The documents are captured from the fixed 26.3 Dummy* + Codec, not read from active legacy data.
        try (InputStream stream = TemplateCommand.class.getResourceAsStream(path)) {
            if (stream == null) throw new FileNotFoundException(path);
            json = IOUtils.toString(stream, StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
        } catch (IOException failure) {
            LOGGER.error("Failed to load " + type + " template", failure);
            throw new CommandException(KEY_PREFIX + "error", type);
        }
        LOGGER.info("{}", json);
        notifyCommandListener(sender, root, KEY_PREFIX + type);
    }

    static List<String> getTabCompletions(String[] args) {
        return args.length == 2 ? getListOfStringsMatchingLastWord(args, TYPES) : Collections.emptyList();
    }
}
