package com.ontadev.libs.installer;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HotLoadCommandsTest {
    @Test
    void refreshesEveryoneEvenWhenOnePlayerFails() {
        var first = mock(Player.class);
        var second = mock(Player.class);
        var logger = mock(Logger.class);
        var failure = new IllegalStateException("fixture");
        when(first.getName()).thenReturn("First");
        doThrow(failure).when(first).updateCommands();

        assertFalse(HotLoadCommands.refresh(List.of(first, second), logger));
        assertTrue(HotLoadCommands.refresh(List.of(), logger));

        verify(first).updateCommands();
        verify(second).updateCommands();
        verify(logger).log(eq(Level.WARNING), contains("First"), same(failure));
    }
}
