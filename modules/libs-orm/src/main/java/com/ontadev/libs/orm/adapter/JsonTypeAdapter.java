// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.orm.adapter;

import com.google.gson.Gson;
import org.jdbi.v3.core.argument.Argument;
import org.jdbi.v3.core.config.ConfigRegistry;
import org.jdbi.v3.core.mapper.ColumnMapper;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Хранит значения пользовательских типов в JSON через Gson.
 * Для таких полей укажите SQL-тип явно, например {@code @Column(type = "TEXT")}.
 */
public final class JsonTypeAdapter implements TypeAdapter {
    private static final Gson GSON = new Gson();

    @Override
    public Optional<Argument> build(Type type, Object value, ConfigRegistry config) {
        if (!isJsonType(type)) {
            return Optional.empty();
        }
        return Optional.of(new StringArgument(value == null ? null : GSON.toJson(value)));
    }

    @Override
    public Optional<ColumnMapper<?>> build(Type type, ConfigRegistry config) {
        if (!isJsonType(type)) {
            return Optional.empty();
        }
        return Optional.of(new JsonColumnMapper<>((Class<?>) type));
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isJsonType(Type type) {
        if (!(type instanceof Class<?>)) {
            return false;
        }
        return !isNativelySupported((Class<?>) type);
    }

    private static boolean isNativelySupported(Class<?> type) {
        return type.isPrimitive()
                || Enum.class.isAssignableFrom(type)
                || type == String.class
                || type == Boolean.class
                || type == Integer.class
                || type == Long.class
                || type == Double.class
                || type == Float.class
                || type == BigDecimal.class
                || type == UUID.class;
    }
}
