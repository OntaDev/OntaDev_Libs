// OntaDev_Libs Plugin
// Авторские права (c) 2025 OntaDev
// Лицензия: MIT

package com.ontadev.libs.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.*;

@SuppressWarnings("unused")
public abstract class AbstractCommand extends Command {
    protected final Map<String, SubCommand> subCommands = new HashMap<>();

    private final Map<String, SubCommand> aliases = new LinkedHashMap<>();
    private final Map<String, SubCommand> hiddenAliases = new LinkedHashMap<>();

    public AbstractCommand() {
        super("temp");
    }


    public void registerSubCommand(SubCommand subCommand) {
        String name = normalize(subCommand.getName());
        SubCommand previous = subCommands.put(name, subCommand);
        if (previous != null) {
            aliases.values().removeIf(command -> command == previous);
            hiddenAliases.values().removeIf(command -> command == previous);
        }

        registerAliases(aliases, subCommand.getAliases(), subCommand);
        registerAliases(hiddenAliases, subCommand.getHiddenAliases(), subCommand);
    }

    private void registerAliases(Map<String, SubCommand> target, List<String> names, SubCommand subCommand) {
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                target.put(normalize(name), subCommand);
            }
        }
    }

    private SubCommand resolveSubCommand(String token) {
        String name = normalize(token);
        SubCommand subCommand = subCommands.get(name);
        if (subCommand != null) {
            return subCommand;
        }

        subCommand = aliases.get(name);
        return subCommand != null ? subCommand : hiddenAliases.get(name);
    }

    private static String normalize(String token) {
        return token.toLowerCase(Locale.ROOT);
    }

    public void register(Plugin plugin) {
        if (isRegistered()){
            throw new IllegalStateException("This command has already been registered");
        }

        this.setName(getName());
        this.setAliases(getAliases());

        Bukkit.getCommandMap().register(plugin.getName(), this);
    }


    public abstract @NotNull String getName();

    public @NotNull List<String> getAliases() {return Collections.emptyList();}

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String commandLabel, @NotNull String[] args) {
        if (args.length > 0 && !subCommands.isEmpty()) {
            SubCommand subCommand = resolveSubCommand(args[0]);
            if (subCommand != null) {
                String[] subArgs = Arrays.copyOfRange(args, 1, args.length);

                if (!subCommand.hasPermission(sender, this, commandLabel, subArgs)) {
                    subCommand.noPermission(sender, this, commandLabel, subArgs);
                    return true;
                }

                subCommand.execute(sender, this, commandLabel, subArgs);
                return true;
            }
        }
        handle(sender, this, commandLabel, args);
        return true;
    }

    protected void handle(CommandSender sender, Command command, String commandLabel, String[] args) {}

    private List<String> filter(List<String> strings, String... args) {
        List<String> filtered = new ArrayList<>();
        if (strings == null || strings.isEmpty() || args.length == 0) {
            return filtered;
        }

        String lastArg = normalize(args[args.length - 1].trim());
        for (String string : strings) {
            if (normalize(string).startsWith(lastArg)) {
                filtered.add(string);
            }
        }
        return filtered;
    }

    public List<String> complete(CommandSender sender, String label, String... args) {
        if (args.length == 1) {
            Set<String> names = new LinkedHashSet<>(subCommands.keySet());
            names.addAll(aliases.keySet());

            String prefix = normalize(args[0].trim());
            if (!prefix.isEmpty()) {
                for (String alias : hiddenAliases.keySet()) {
                    if (alias.startsWith(prefix)) {
                        names.add(alias);
                    }
                }
            }

            List<String> result = new ArrayList<>();
            for (String name : names) {
                SubCommand subCommand = resolveSubCommand(name);
                if (subCommand.hasPermission(sender, this, label)) {
                    result.add(name);
                }
            }
            return result;
        }

        if (args.length > 1) {
            SubCommand subCommand = resolveSubCommand(args[0]);
            String[] subArgs = Arrays.copyOfRange(args, 1, args.length);
            if (subCommand != null && subCommand.hasPermission(sender, this, label, subArgs)) {
                return subCommand.complete(sender, subArgs);
            }
        }
        return Collections.emptyList();
    }


    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String[] args) throws IllegalArgumentException {
        return filter(complete(sender, alias, args), args);
    }
}
