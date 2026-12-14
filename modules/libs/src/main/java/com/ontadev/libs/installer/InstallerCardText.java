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

    private static final String MAGNET_SKIN =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYWJhOGViYzRjNmE4MTczMDk0NzQ5OWJmN2UxZDVlNzNmZWQ2YzFiYjJjMDUxZTk2ZDM1ZWIxNmQyNDYxMGU3In19fQ==";

    private static final Map<String, Style> STYLES = Map.of(
            "ontadev_magnet", new Style("<#EF4444>Маг<#3B82F6>нит", Material.PLAYER_HEAD, MAGNET_SKIN,
                    List.of("Притягивает выпавшие предметы.")),
            "ontadev_shulkers", new Style(TITLE + "Шалкеры", Material.PURPLE_SHULKER_BOX,
                    "Открывает шалкеры из инвентаря."),
            "ontadev_xray", new Style(TITLE + "Рентген-лампа", Material.REDSTONE_LAMP,
                    "Лампа ищет руды поблизости.", "Список руд задаётся в конфиге."),
            "ontadev_kits", new Style(TITLE + "Наборы", Material.ARMOR_STAND,
                    "Выдаёт наборы из меню или по команде."),
            "ontadev_cases", new Style(TITLE + "Кейсы", Material.ENDER_CHEST,
                    "В одном сундуке несколько кейсов.", "У каждого свои ключи и награды."),
            "ontadev_quests", new Style(TITLE + "Квесты", Material.WRITABLE_BOOK,
                    "Игроки проходят задания по порядку", "и забирают награды."),
            "ontadev_libs", new Style(TITLE + "OntaDev Libs", Material.BOOKSHELF,
                    "Зависимость для плагинов OntaDev."),
            "ontadev_sanity", new Style(TITLE + "Sanity", Material.ENDER_EYE,
                    "Добавляет механику рассудка.")
    );

    private InstallerCardText() {
    }

    static Style style(String plugin, Material fallback) {
        Style style = STYLES.get(plugin.toLowerCase(Locale.ROOT));
        return style == null ? new Style(TITLE + plugin, fallback) : style;
    }

    static final class Style {
        final String title;
        final Material icon;
        final String texture;
        final List<String> description;

        private Style(String title, Material icon, String... description) {
            this(title, icon, "", List.of(description));
        }

        private Style(String title, Material icon, String texture, List<String> description) {
            this.title = title;
            this.icon = icon;
            this.texture = texture;
            this.description = description;
        }
    }
}
