package com.ontadev.libs.lifecycle;

/** Плагин, который умеет перечитать настройки без выгрузки и замены JAR. */
public interface ReloadablePlugin {

    /**
     * Общий обработчик для собственной команды и команды Libs.
     * Вызывается в основном потоке. Ошибочная конфигурация не должна заменить рабочую.
     */
    void reloadPlugin() throws Exception;
}
