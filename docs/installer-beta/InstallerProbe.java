package com.ontadev.fixture;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class InstallerProbe extends JavaPlugin {
    private boolean loaded;

    @Override
    public void onLoad() {
        loaded = true;
    }

    @Override
    public void onEnable() {
        if (!loaded || getName().endsWith("Broken")) {
            throw new IllegalStateException("INSTALLER_PROBE_ENABLE_FAILURE");
        }
        getLogger().info("INSTALLER_PROBE_READY");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] arguments) {
        sender.sendMessage("INSTALLER_PROBE_OK");
        return true;
    }
}
