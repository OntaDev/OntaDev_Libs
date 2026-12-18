// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.ioc.handlers;

import com.ontadev.libs.ioc.IoCContainer;

/** Обрабатывает интерфейсы с заданным маркером при сканировании IoC. */
public interface InterfaceHandler<I> {

    /** Возвращает маркер, по которому IoC отбирает интерфейсы. */
    Class<I> getMarkerInterface();

    /**
     * Вызывается, когда найден класс, реализующий {@code iface}.
     *
     * @return готовый экземпляр или {@code null}, чтобы IoC создал экземпляр {@code implementation}
     */
    default Object onImplementationFound(IoCContainer container, Class<?> iface, Class<?> implementation) {
        return null;
    }

    /**
     * Создаёт экземпляр, например прокси, для интерфейса без класса-реализации.
     *
     * @return готовый экземпляр или {@code null}, если интерфейс нужно пропустить
     */
    <T> T createRealization(IoCContainer container, Class<T> iface);
}