package com.ontadev.libs.installer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Locale;
import java.util.Map;

final class InstallerWebsite {
    private static final String CATALOG = "https://ontadev.site/products";
    private static final String SOURCE = "?utm_source=libs";
    private static final Map<String, Long> PRODUCTS = Map.of(
            "ontadev_libs", 2L,
            "ontadev_shulkers", 4L,
            "ontadev_magnet", 8L,
            "ontadev_sanity", 10L,
            "ontadev_kits", 12L,
            "ontadev_xray", 13L,
            "ontadev_quests", 14L,
            "ontadev_cases", 16L);

    private InstallerWebsite() {
    }

    static String url(String pluginName, long productId) {
        long id = productId > 0 ? productId : PRODUCTS.getOrDefault(pluginName.toLowerCase(Locale.ROOT), 0L);
        if (id == 15 && "OntaDev_Quests".equalsIgnoreCase(pluginName)) {
            id = 14;
        }
        return CATALOG + (id > 0 ? "/" + id : "") + SOURCE;
    }

    static Component page(String pluginName, long productId, Component title) {
        String address = url(pluginName, productId);
        return Component.empty()
                .append(Component.text("OntaDev", NamedTextColor.DARK_GRAY).decorate(TextDecoration.BOLD))
                .append(Component.text("\n\n"))
                .append(title)
                .append(Component.text("\n\n"))
                .append(Component.text("Перейти на сайт", NamedTextColor.BLUE)
                        .decorate(TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.openUrl(address))
                        .hoverEvent(HoverEvent.showText(Component.text(address))));
    }
}
