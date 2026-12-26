package io.github.saboooor.lumifollow;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SafeLocationsTest {
    private final World world = mock(World.class);
    private final Location origin = new Location(world, 0, 64, 0);

    @BeforeEach void setup() {
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
    }

    @Test void unloadedChunksAreNeverRead() {
        assertNull(SafeLocations.findNear(origin, 4, 8));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test void missingFloorsSkipBothClearanceLookups() {
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        Block air = mock(Block.class);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
        assertNull(SafeLocations.findNear(origin, 4, 8));
        verify(world, times(24 * 9)).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(world).getMinHeight();
        verify(world).getMaxHeight();
    }

    @Test void landingStillRequiresClearHeadroomAndBorderAccess() {
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        Block stone = mock(Block.class), air = mock(Block.class), head = mock(Block.class);
        when(stone.isSolid()).thenReturn(true);
        when(stone.getType()).thenReturn(Material.STONE);
        when(air.isPassable()).thenReturn(true);
        when(air.getType()).thenReturn(Material.AIR);
        when(head.isPassable()).thenReturn(true);
        when(head.getType()).thenReturn(Material.FIRE);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> switch ((int) call.getArgument(1)) {
            case 63 -> stone;
            case 65 -> head;
            default -> air;
        });
        WorldBorder border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        assertNull(SafeLocations.findNear(origin, 4, 8));
        verifyNoInteractions(border);
        when(head.getType()).thenReturn(Material.AIR);
        assertNull(SafeLocations.findNear(origin, 4, 8));
        when(border.isInside(any(Location.class))).thenReturn(true);
        Location result = SafeLocations.findNear(origin, 4, 8);
        assertNotNull(result);
        assertEquals(64, result.getBlockY());
        assertSame(world, result.getWorld());
    }
}
