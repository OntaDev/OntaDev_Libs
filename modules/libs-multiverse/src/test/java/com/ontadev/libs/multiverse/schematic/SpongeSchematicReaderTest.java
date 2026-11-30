package com.ontadev.libs.multiverse.schematic;

import com.ontadev.libs.multiverse.model.BlockPosition;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SpongeSchematicReaderTest {
    @TempDir Path directory;

    @Test
    void readsBlockPaletteAndDataVersionFromBothFormats() throws IOException {
        for (int version = 2; version <= 3; version++) {
            Schematic schematic = new SpongeSchematicReader().read(write(version, new byte[]{0, 1}));

            assertEquals(2586, schematic.getDataVersion(), "Sponge version " + version);
            assertEquals("minecraft:stone", schematic.getBlockState(1, 0, 0), "Sponge version " + version);
        }
    }

    @Test
    void convertsLocationsUsingTheSchematicOffset() throws IOException {
        Schematic schematic = new SpongeSchematicReader().read(write(3, new byte[]{0, 1}));
        World world = mock(World.class);
        Location anchor = new Location(world, -16, 64, -2);
        Location block = new Location(world, -15.2, 64, -1.1);

        Location minimum = schematic.minimumAt(anchor);
        BlockPosition local = schematic.toLocal(block, minimum).orElseThrow();

        assertEquals(new Location(world, -17, 64, -2), minimum);
        assertEquals(new BlockPosition(1, 0, 0), local);
        assertEquals(new Location(world, -16, 64, -2), schematic.toWorld(local, minimum));
        assertTrue(schematic.toLocal(new Location(world, -15, 64, -2), minimum).isEmpty());
        assertTrue(schematic.toLocal(new Location(mock(World.class), -16, 64, -2), minimum).isEmpty());
    }

    @Test
    void reusesCachedSchematic() throws Exception {
        Path file = write(3, new byte[]{0, 1});
        try (SchematicService service = new SchematicService()) {
            Schematic first = service.load(file).get();

            assertSame(first, service.load(file).get());
        }
    }

    @Test
    void preservesCachedSchematicAfterFailedReload() throws Exception {
        Path file = write(3, new byte[]{0, 1});
        try (SchematicService service = new SchematicService()) {
            Schematic original = service.load(file).get();
            write(3, new byte[]{0, (byte) 128});

            assertThrows(java.util.concurrent.ExecutionException.class, () -> service.reload(file).get());
            assertSame(original, service.load(file).get());
        }
    }

    private Path write(int version, byte[] data) throws IOException {
        Path file = directory.resolve("v" + version + ".schem");
        try (var stream = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            tag(stream, 10, version == 3 ? "" : "Schematic");
            if (version == 3) tag(stream, 10, "Schematic");
            tag(stream, 3, "Version");
            stream.writeInt(version);
            tag(stream, 3, "DataVersion");
            stream.writeInt(2586);
            tag(stream, 2, "Width");
            stream.writeShort(2);
            tag(stream, 2, "Height");
            stream.writeShort(1);
            tag(stream, 2, "Length");
            stream.writeShort(1);
            tag(stream, 11, "Offset");
            stream.writeInt(3);
            stream.writeInt(-1);
            stream.writeInt(0);
            stream.writeInt(0);
            if (version == 3) tag(stream, 10, "Blocks");
            tag(stream, 10, "Palette");
            tag(stream, 3, "minecraft:air");
            stream.writeInt(0);
            tag(stream, 3, "minecraft:stone");
            stream.writeInt(1);
            stream.writeByte(0);
            tag(stream, 7, version == 3 ? "Data" : "BlockData");
            stream.writeInt(data.length);
            stream.write(data);
            if (version == 3) {
                stream.writeByte(0);
                stream.writeByte(0);
            }
            stream.writeByte(0);
        }
        return file;
    }

    private static void tag(DataOutputStream stream, int type, String name) throws IOException {
        stream.writeByte(type);
        stream.writeUTF(name);
    }
}
