// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.ioc.handlers.impl;

import com.ontadev.libs.ioc.IoCContainer;
import com.ontadev.libs.ioc.annotation.menu.Menu;
import com.ontadev.libs.ioc.handlers.ClassAnnotationHandler;
import com.ontadev.libs.menu.AbstractMenu;
import com.ontadev.libs.menu.manager.MenuManager;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

@Slf4j
public class MenuHandler implements ClassAnnotationHandler<Menu> {
    private final List<AbstractMenu> menus = new ArrayList<>();

    @Override
    public Class<Menu> getAnnotation() {
        return Menu.class;
    }

    @Override
    public Object preCreate(IoCContainer container, Class<?> clazz, Menu annotation) {

        if (!AbstractMenu.class.isAssignableFrom(clazz)) {
            throwError(clazz.getName());
            return null;
        }

        return ClassAnnotationHandler.super.preCreate(container, clazz, annotation);
    }

    @Override
    public void handle(IoCContainer container, Class<?> clazz, Menu annotation) {
        int priority = annotation.priority();

        container.registerComponent(clazz, priority, annotation.annotationType());
    }


    @Override
    public void postCreate(IoCContainer container, Object instance, Menu annotation) {
        if (!(instance instanceof AbstractMenu)) {
            throwError(instance.getClass().getName());
            return;
        }

        AbstractMenu menu = (AbstractMenu) instance;
        container.get(MenuManager.class).registerMenu(menu);
        menus.add(menu);
    }

    public void restoreMenus(IoCContainer container) {
        if (menus.isEmpty()) {
            return;
        }

        MenuManager manager = container.get(MenuManager.class);
        for (AbstractMenu menu : menus) {
            if (manager.getMenu(menu.id()) != menu) {
                manager.registerMenu(menu);
            }
        }
    }

    private void throwError(String className){
        log.error("Class {} doesn't extend AbstractMenu", className);
        throw new RuntimeException(String.format("Class %s doesn't extend AbstaractMenu", className));
    }
}
