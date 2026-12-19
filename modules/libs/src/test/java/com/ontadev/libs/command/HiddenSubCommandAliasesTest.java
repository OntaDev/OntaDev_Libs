package com.ontadev.libs.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HiddenSubCommandAliasesTest {
    private final CommandSender sender = mock(CommandSender.class);
    private final AbstractCommand command = new AbstractCommand() {
        @Override
        public @NotNull String getName() {
            return "plugins";
        }
    };

    @Test
    void hiddenAliasesAppearOnlyWhenTheirOwnPrefixIsTyped() {
        command.registerSubCommand(new Update());

        assertEquals(List.of("update", "upgrade"), complete(""));
        assertEquals(List.of("update", "upgrade"), complete("u"));
        assertEquals(List.of("force", "fresh"), complete("F"));
        assertEquals(List.of("force"), complete("Fo"));
        assertTrue(complete("x").isEmpty());
    }

    @Test
    void aliasesExecuteAndDelegateArgumentCompletion() {
        Update update = new Update();
        command.registerSubCommand(update);

        command.execute(sender, "plugins", new String[]{"FoRcE", "Magnet"});
        assertEquals("Magnet", update.executed);
        assertEquals(List.of("Magnet"), complete("FORCE", "m"));

        command.execute(sender, "plugins", new String[]{"UPGRADE", "Other"});
        assertEquals("Other", update.executed);
    }

    @Test
    void permissionDenialAlsoHidesArgumentSuggestionsAfterExactAliases() {
        Update update = new Update() {
            @Override
            public String getPermission(CommandSender sender, Command command, String label, String... args) {
                return label + ".update";
            }
        };
        command.registerSubCommand(update);

        assertTrue(complete("u").isEmpty());
        assertTrue(complete("f").isEmpty());
        assertTrue(complete("force", "").isEmpty());
        command.execute(sender, "plugins", new String[]{"force", "Magnet"});
        assertNull(update.executed);

        when(sender.hasPermission("plugins.update")).thenReturn(true);
        assertEquals(List.of("force", "fresh"), complete("F"));
        assertEquals(List.of("Magnet"), complete("force", "m"));
        command.execute(sender, "plugins", new String[]{"force", "Magnet"});
        assertEquals("Magnet", update.executed);
    }

    @Test
    void visibleCanonicalNameWinsOverAnAliasAndIsNeverHidden() {
        command.registerSubCommand(new Update());
        SubCommand force = new SubCommand("force") {
            @Override
            public List<String> complete(CommandSender sender, String... args) {
                return List.of("canonical-choice");
            }

            @Override
            public void sendUsage(CommandSender sender, Command command, String label, String... args) {
            }
        };
        command.registerSubCommand(force);

        assertTrue(complete("").contains("force"));
        assertEquals(List.of("canonical-choice"), complete("force", ""));
    }

    @Test
    void replacementRemovesOldAliasesAndEmptyInputDoesNotThrow() {
        command.registerSubCommand(new Update());
        command.registerSubCommand(new Update() {
            @Override
            public List<String> getHiddenAliases() {
                return List.of("quiet");
            }
        });

        assertTrue(complete().isEmpty());
        assertTrue(complete("f").isEmpty());
        assertEquals(List.of("quiet"), complete("Q"));
    }

    private List<String> complete(String... args) {
        return command.tabComplete(sender, "plugins", args);
    }

    private static class Update extends SubCommand {
        private String executed;

        Update() {
            super("update");
        }

        @Override
        public List<String> getAliases() {
            return List.of("upgrade");
        }

        @Override
        public List<String> getHiddenAliases() {
            return List.of("force", "fresh");
        }

        @Override
        public void execute(CommandSender sender, Command command, String label, String... args) {
            executed = args[0];
        }

        @Override
        public List<String> complete(CommandSender sender, String... args) {
            return List.of("Magnet", "Quests");
        }

        @Override
        public void sendUsage(CommandSender sender, Command command, String label, String... args) {
        }
    }
}
