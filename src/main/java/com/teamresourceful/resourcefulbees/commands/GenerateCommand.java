package com.teamresourceful.resourcefulbees.commands;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.command.CommandException;
import net.minecraft.command.CommandResultStats;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

final class GenerateCommand {
    static final String NAME = "generate";
    private static final String USAGE = "/resourcefulbees generate (recipe (honeycomb|honey|breeder|chamber)|trade beekeeper|lang|loot)";
    private static final Logger LOGGER = LogManager.getLogger(ResourcefulBees.MOD_ID);

    private final Supplier<Path> resources;
    private final Supplier<GenerateContent> content;

    GenerateCommand() {
        this(GenerateCommand::resourcesDirectory, GenerateContent::fromGame);
    }

    static Path resourcesDirectory() {
        return Loader.instance().getConfigDir().toPath().resolve(ResourcefulBees.MOD_ID).resolve("resources");
    }

    GenerateCommand(Supplier<Path> resources, Supplier<GenerateContent> content) {
        this.resources = resources;
        this.content = content;
    }

    void execute(ICommandSender sender, String[] args) throws CommandException {
        Leaf leaf = null;
        for (Leaf candidate : Leaf.values()) {
            if (args.length == candidate.words.length + 1 && candidate.matches(args, candidate.words.length)) {
                leaf = candidate;
                break;
            }
        }
        if (leaf == null) throw new WrongUsageException(USAGE);
        ResourcefulBeesCommand.requireOperator(sender);

        if (leaf == Leaf.LANG) LOGGER.info("Generating English Lang...");
        Path output = resources.get();
        final int files;
        try {
            files = new GenerateFiles(output, content.get()).export(leaf);
        } catch (IOException | IllegalArgumentException failure) {
            LOGGER.error("Could not generate Resourceful Bees {} under {}", String.join(" ", leaf.words), output, failure);
            throw new CommandException("commands.generic.exception");
        }

        if (leaf == Leaf.LANG) {
            LOGGER.info("Language File Generated!");
        } else if (leaf == Leaf.LOOT) {
            // 1.12's dispatcher counts successful invocations, not the integer returned by a Brigadier leaf.
            sender.setCommandStat(CommandResultStats.Type.QUERY_RESULT, files);
            if (sender.sendCommandFeedback()) sender.sendMessage(new TextComponentString("Generated " + files + " Resourceful Bees loot tables."));
        } else if (leaf.success != null && sender.sendCommandFeedback()) {
            sender.sendMessage(new TextComponentString("Generated Resourceful Bees " + leaf.success + "."));
        }
    }

    static List<String> complete(ICommandSender sender, String[] args) {
        int word = args.length - 2;
        boolean operator = ResourcefulBeesCommand.isOperator(sender);
        Set<String> matches = new LinkedHashSet<>();
        for (Leaf leaf : Leaf.values()) {
            if (word < leaf.words.length && (operator || word < leaf.words.length - 1)
                    && leaf.matches(args, word) && leaf.words[word].startsWith(args[args.length - 1])) {
                matches.add(leaf.words[word]);
            }
        }
        return new ArrayList<>(matches);
    }

    enum Leaf {
        HONEYCOMB("honeycomb recipes", "recipe", "honeycomb"),
        HONEY("honey recipes", "recipe", "honey"),
        BREEDER(null, "recipe", "breeder"),
        CHAMBER("solidification chamber recipes", "recipe", "chamber"),
        BEEKEEPER("beekeeper trades", "trade", "beekeeper"),
        LANG(null, "lang"),
        LOOT(null, "loot");

        private final String success;
        private final String[] words;

        Leaf(String success, String... words) {
            this.success = success;
            this.words = words;
        }

        boolean matches(String[] args, int wordsToCompare) {
            for (int i = 0; i < wordsToCompare; i++) if (!words[i].equals(args[i + 1])) return false;
            return true;
        }
    }
}
