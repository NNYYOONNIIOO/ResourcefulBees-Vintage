package com.teamresourceful.resourcefulbees.commands;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Uses the Forge command dispatcher with a console-like sender, without a world or client. */
public class ResourcefulBeesCommandTest {
    private final ResourcefulBeesCommand root = new ResourcefulBeesCommand();
    private final CommandHandler manager = new CommandHandler() {
        @Override protected MinecraftServer getServer() { return null; }
    };
    private final Sender operator = new Sender(2);
    private final Sender player = new Sender(1);
    private final List<Feedback> feedback = new ArrayList<>();
    private final List<String> logs = new ArrayList<>();
    private final Logger logger = (Logger) LogManager.getLogger("resourcefulbees");
    private final AbstractAppender logCapture = new AbstractAppender("ResourcefulBeesTemplateTest", null, null) {
        @Override public void append(LogEvent event) {
            if (event.getLevel() == Level.INFO) logs.add(event.getMessage().getFormattedMessage());
        }
    };
    private Level previousLevel;

    @Before public void setUp() {
        manager.registerCommand(root);
        CommandBase.setCommandListener((sender, command, flags, key, args) -> feedback.add(new Feedback(sender, command, flags, key)));
        previousLevel = logger.getLevel();
        logCapture.start();
        logger.addAppender(logCapture);
        logger.setLevel(Level.INFO);
    }

    @After public void tearDown() {
        logger.removeAppender(logCapture);
        logger.setLevel(previousLevel);
        logCapture.stop();
        CommandBase.setCommandListener(null);
    }

    @Test public void templateUsesOneRootAndSameOperatorGuardAsBeepedia() {
        assertEquals(Collections.singletonMap("resourcefulbees", root), manager.getCommands());
        for (String branch : Arrays.asList("template bee", "template honeycomb", "template honey", "template trait", "beepedia Steve add *")) {
            assertEquals(0, manager.executeCommand(player, "/resourcefulbees " + branch));
            assertEquals("commands.generic.permission", player.lastMessage().getKey());
        }
        assertTrue(logs.isEmpty());
        assertTrue(feedback.isEmpty());
    }

    @Test public void nonOperatorsCanCompleteTheTemplateParentButNotItsLeaves() {
        assertEquals(Arrays.asList("template", "generate"), manager.getTabCompletions(player, "resourcefulbees ", BlockPos.ORIGIN));
        assertEquals(Collections.singletonList("template"), manager.getTabCompletions(player, "resourcefulbees tem", BlockPos.ORIGIN));
        assertTrue(manager.getTabCompletions(player, "resourcefulbees template ", BlockPos.ORIGIN).isEmpty());
        assertTrue(manager.getTabCompletions(player, "resourcefulbees template hon", BlockPos.ORIGIN).isEmpty());
    }

    @Test public void completionsOfferSiblingBranchesAndOnlyExactTemplateLiterals() {
        assertEquals(Arrays.asList("beepedia", "template", "generate"), complete("resourcefulbees "));
        assertEquals(Arrays.asList("bee", "honeycomb", "honey", "trait"), complete("resourcefulbees template "));
        assertEquals(Arrays.asList("honeycomb", "honey"), complete("resourcefulbees template hon"));
        assertEquals(Collections.singletonList("trait"), complete("resourcefulbees template tr"));
        assertTrue(complete("resourcefulbees template bee ").isEmpty());
        assertTrue(complete("resourcefulbees unknown ").isEmpty());
        assertEquals(Arrays.asList("add", "remove"), complete("resourcefulbees beepedia Steve "));
        assertTrue(complete("resourcefulbees beepedia Steve add ").contains("*"));
        assertTrue(root.isUsernameIndex(new String[] {"beepedia", "@a", "add", "*"}, 1));
        assertFalse(root.isUsernameIndex(new String[] {"template", "@a"}, 1));
    }

    @Test public void missingUnknownAndTrailingArgumentsFailWithoutLogging() {
        assertUsage("resourcefulbees", "/resourcefulbees (beepedia|template|generate)");
        assertUsage("resourcefulbees unknown", "/resourcefulbees (beepedia|template|generate)");
        assertUsage("resourcefulbees template", "command.resourcefulbees.template.usage");
        assertUsage("resourcefulbees template Bee", "command.resourcefulbees.template.usage");
        assertUsage("resourcefulbees template @a", "command.resourcefulbees.template.usage");
        assertUsage("resourcefulbees template ../bee", "command.resourcefulbees.template.usage");
        assertUsage("resourcefulbees template bee trailing", "command.resourcefulbees.template.usage");
        assertUsage("resourcefulbees beepedia Steve invalid *", "/resourcefulbees beepedia <player> (add|remove) <bee|*>");
        assertTrue(logs.isEmpty());
        assertTrue(feedback.isEmpty());
    }

    @Test public void logsEachCaptured26CodecDocumentAndUsesOriginalTranslatedOperatorFeedback() throws Exception {
        // SHA-256 of the independent, pretty-printed 26.3 Codec capture (LF + final newline).
        checkTemplate("bee", "3483002fa772cb83c927bdc20bddfda24997fe32ad8ab7f0065dd539fe07b7b5");
        checkTemplate("honeycomb", "1455fc342399ed09fb75f06adb06e056da236e7c8fc0fa5d0c0401c33d249c10");
        checkTemplate("honey", "f824aad46b0f493ff93c408f3b82dfc659eb01198e928a4bf0b2028f10afe075");
        checkTemplate("trait", "3063758e047125cff21103f2ab3c8ca9044354bf327c8613728debbed1561849");
        assertTrue(operator.messages.isEmpty()); // No JSON sent to the command sender.
    }

    private void checkTemplate(String type, String digest) throws Exception {
        int before = logs.size();
        assertEquals(type, 1, manager.executeCommand(operator, "/resourcefulbees template " + type));
        assertEquals(before + 1, logs.size());
        assertEquals(before + 1, feedback.size());
        assertEquals(type, digest, sha256(logs.get(before) + '\n'));
        Feedback receipt = feedback.get(before);
        assertSame(operator, receipt.sender);
        assertSame(root, receipt.command);
        assertEquals(0, receipt.flags); // Do not suppress sender/admin feedback.
        assertEquals("command.resourcefulbees.template." + type, receipt.key);
    }

    private List<String> complete(String input) {
        return manager.getTabCompletions(operator, input, BlockPos.ORIGIN);
    }

    private void assertUsage(String input, String translationKey) {
        assertEquals(input, 0, manager.executeCommand(operator, input));
        TextComponentTranslation message = operator.lastMessage();
        assertEquals("commands.generic.usage", message.getKey());
        assertEquals(translationKey, ((TextComponentTranslation) message.getFormatArgs()[0]).getKey());
    }

    private static String sha256(String document) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(document.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte value : hash) hex.append(String.format("%02x", value & 0xff));
        return hex.toString();
    }

    private static final class Sender implements ICommandSender {
        private final int permission;
        private final List<ITextComponent> messages = new ArrayList<>();

        private Sender(int permission) { this.permission = permission; }
        @Override public String getName() { return "template-test"; }
        @Override public boolean canUseCommand(int level, String name) { return permission >= level; }
        @Override public World getEntityWorld() { return null; }
        @Override public MinecraftServer getServer() { return null; }
        @Override public void sendMessage(ITextComponent component) { messages.add(component); }
        private TextComponentTranslation lastMessage() { return (TextComponentTranslation) messages.get(messages.size() - 1); }
    }

    private static final class Feedback {
        private final ICommandSender sender;
        private final ICommand command;
        private final int flags;
        private final String key;

        private Feedback(ICommandSender sender, ICommand command, int flags, String key) {
            this.sender = sender;
            this.command = command;
            this.flags = flags;
            this.key = key;
        }
    }
}
