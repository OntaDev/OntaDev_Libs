package com.ontadev.libs.installer;

import org.bukkit.Material;

import java.util.List;
import java.util.Locale;
import java.util.Map;

final class InstallerCardText {
    static final String TITLE = "<#E2E8F0>";
    static final String DESCRIPTION = "<#A78BFA>";
    static final String LABEL = "<#94A3B8>";
    static final String VALUE = "<#FBBF24>";
    static final String OK = "<#86EFAC>";
    static final String WARN = "<#FCD34D>";
    static final String ERROR = "<#FCA5A5>";
    static final String DIVIDER = "<#475569><strikethrough>                </strikethrough>";

    private static final Map<String, Style> STYLES = Map.of(
            "ontadev_magnet", new Style("<#EF4444>Маг<#3B82F6>нит", Material.IRON_INGOT,
                    "Притягивает выпавшие предметы", "к игроку."),
            "ontadev_shulkers", new Style(TITLE + "Шалкеры", Material.SHULKER_BOX,
                    "Открывает шалкеры из инвентаря.", "Ставить их на землю не нужно."),
            "ontadev_xray", new Style(TITLE + "Рентген-лампа", Material.REDSTONE_LAMP,
                    "Ищет настроенные руды поблизости."),
            "ontadev_kits", new Style(TITLE + "Наборы", Material.CHEST,
                    "Выдаёт игрокам наборы предметов.", "Наборы можно настроить в игре."),
            "ontadev_cases", new Style(TITLE + "Кейсы", Material.ENDER_CHEST,
                    "Открывает кейсы за ключи.", "В одном сундуке может быть несколько кейсов."),
            "ontadev_quests", new Style(TITLE + "Квесты", Material.WRITABLE_BOOK,
                    "Игроки проходят задания по порядку", "и получают награды."),
            "ontadev_libs", new Style(TITLE + "OntaDev Libs", Material.BOOK,
                    "Общая библиотека для плагинов OntaDev."),
            "ontadev_sanity", new Style(TITLE + "Sanity", Material.ENDER_EYE,
                    "Добавляет механику рассудка.")
    );

    private InstallerCardText() {
    }

    static Style style(String plugin, Material fallback) {
        return STYLES.getOrDefault(plugin.toLowerCase(Locale.ROOT), new Style(TITLE + plugin, fallback));
    }

    static final class Style {
        final String title;
        final Material icon;
        final List<String> description;

        private Style(String title, Material icon, String... description) {
            this.title = title;
            this.icon = icon;
            this.description = List.of(description);
        }
    }
}
