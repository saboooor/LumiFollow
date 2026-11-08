package io.github.saboooor.lumifollow;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SolicitationTest {
    @Test void requiresProximityAndSightAndLatchesArrival() {
        World world = mock(World.class);
        LivingEntity npc = mock(LivingEntity.class);
        Player player = mock(Player.class);
        when(npc.isValid()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(npc.getWorld()).thenReturn(world);
        when(player.getWorld()).thenReturn(world);
        when(npc.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(player.getLocation()).thenReturn(new Location(world, 4, 64, 0));
        when(npc.hasLineOfSight(player)).thenReturn(true);
        AtomicLong clock = new AtomicLong();
        Solicitation request = new Solicitation(3.5, 60, clock::get);
        assertEquals(Solicitation.State.APPROACHING, request.update(npc, player));
        when(player.getLocation()).thenReturn(new Location(world, 3, 64, 0));
        when(npc.hasLineOfSight(player)).thenReturn(false);
        assertEquals(Solicitation.State.APPROACHING, request.update(npc, player));
        when(player.getWorld()).thenReturn(mock(World.class));
        assertEquals(Solicitation.State.APPROACHING, request.update(npc, player));
        when(player.getWorld()).thenReturn(world);
        when(npc.hasLineOfSight(player)).thenReturn(true);
        assertEquals(Solicitation.State.READY, request.update(npc, player));
        clock.set(100_000_000_000L);
        assertEquals(Solicitation.State.READY, request.update(npc, player));
    }
    @Test void timeoutIsTerminalAndSettingsAreValidated() {
        AtomicLong clock = new AtomicLong();
        Solicitation request = new Solicitation(3.5, 60, clock::get);
        clock.set(60_000_000_000L);
        assertEquals(Solicitation.State.TIMED_OUT, request.update(null, null));
        clock.set(0);
        assertEquals(Solicitation.State.TIMED_OUT, request.update(null, null));
        assertThrows(IllegalArgumentException.class, () -> new Solicitation(Double.NaN, 60));
        assertThrows(IllegalArgumentException.class, () -> new Solicitation(3.5, 0));
    }
}
