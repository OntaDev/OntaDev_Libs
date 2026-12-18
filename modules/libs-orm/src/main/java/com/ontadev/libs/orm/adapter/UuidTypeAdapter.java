// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.orm.adapter;

import org.jdbi.v3.core.argument.Argument;
import org.jdbi.v3.core.config.ConfigRegistry;
import org.jdbi.v3.core.mapper.ColumnMapper;

import java.lang.reflect.Type;
import java.util.Optional;
import java.util.UUID;

/**
 * Читает и записывает UUID как строку. Генератор схемы использует {@code VARCHAR(36)}
 * для всех поддерживаемых диалектов.
 */
public final class UuidTypeAdapter implements TypeAdapter {

    @Override
    public Optional<Argument> build(Type type, Object value, ConfigRegistry config) {
        if (type != UUID.class) {
            return Optional.empty();
        }
        return Optional.of(new StringArgument(value == null ? null : value.toString()));
    }

    @Override
    public Optional<ColumnMapper<?>> build(Type type, ConfigRegistry config) {
        if (type != UUID.class) {
            return Optional.empty();
        }
        return Optional.of((ColumnMapper<UUID>) (rs, columnNumber, ctx) -> {
            String raw = rs.getString(columnNumber);
            return raw == null ? null : UUID.fromString(raw);
        });
    }
}
