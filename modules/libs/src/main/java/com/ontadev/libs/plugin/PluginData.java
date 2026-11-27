package com.ontadev.libs.plugin;

import lombok.Getter;
import org.bukkit.plugin.PluginDescriptionFile;

/** Метаданные плагина, прочитанные Bukkit при загрузке. */
@Getter
public final class PluginData {
    /** Полный дескриптор, включая зависимости, команды и права. */
    private final PluginDescriptionFile description;

    PluginData(PluginDescriptionFile description) {
        this.description = description;
    }

    /** @return имя плагина по данным Bukkit */
    public String getName() {
        return description.getName();
    }

    /** @return версия из plugin.yml */
    public String getVersion() {
        return description.getVersion();
    }
}
