package com.ontadev.libs.multiverse.schematic;

import com.ontadev.libs.multiverse.model.BlockPosition;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Читает блоки из файлов Sponge .schem версий 2 и 3. */
public final class SpongeSchematicReader {
    private static final int MAX_NBT_BYTES = 32 * 1024 * 1024;
    private static final int MAX_BLOCKS = 4 * 1024 * 1024;

    public Schematic read(Path path) throws IOException {
        try (var file = Files.newInputStream(path);
             var gzip = new GZIPInputStream(new BufferedInputStream(file))) {
            byte[] payload = gzip.readNBytes(MAX_NBT_BYTES + 1);
            if (payload.length > MAX_NBT_BYTES) throw new IOException("Schematic NBT is too large");
            var input = new DataInputStream(new ByteArrayInputStream(payload));
            if (input.readUnsignedByte() != 10) throw new IOException("Expected root compound");
            input.readUTF();
            Map<String, Object> root = compound(input, 0);
            if (input.read() != -1) throw new IOException("Unexpected NBT data after root compound");
            return decode(root);
        }
    }

    private Schematic decode(Map<String, Object> root) throws IOException {
        boolean wrapped = root.containsKey("Schematic");
        Map<String, Object> schematic = wrapped ? nested(root, "Schematic") : root;
        int version = field(schematic, "Version", Integer.class);
        if (version != (wrapped ? 3 : 2)) throw new IOException("Unsupported Sponge version: " + version);
        int dataVersion = field(schematic, "DataVersion", Integer.class);
        int width = Short.toUnsignedInt(field(schematic, "Width", Short.class));
        int height = Short.toUnsignedInt(field(schematic, "Height", Short.class));
        int length = Short.toUnsignedInt(field(schematic, "Length", Short.class));
        long volume = (long) width * height * length;
        if (volume == 0 || volume > MAX_BLOCKS) throw new IOException("Invalid schematic volume: " + volume);
        int[] offset = schematic.containsKey("Offset") ? field(schematic, "Offset", int[].class) : new int[3];
        if (offset.length != 3) throw new IOException("Invalid schematic Offset");
        Map<String, Object> blocks = wrapped ? nested(schematic, "Blocks") : schematic;
        rejectContent(schematic, "Entities");
        rejectContent(blocks, "BlockEntities");

        Map<String, Object> palette = nested(blocks, "Palette");
        if (palette.isEmpty() || palette.size() > 65536) throw new IOException("Invalid palette size");
        var states = new ArrayList<String>(palette.size());
        var indices = new HashMap<Integer, Integer>();
        for (String state : palette.keySet()) {
            int index = field(palette, state, Integer.class);
            if (state.isBlank() || index < 0 || indices.putIfAbsent(index, states.size()) != null) {
                throw new IOException("Invalid palette entry: " + state);
            }
            states.add(state);
        }
        byte[] data = field(blocks, wrapped ? "Data" : "BlockData", byte[].class);
        return new Schematic(dataVersion, new BlockPosition(offset[0], offset[1], offset[2]),
                width, height, length, states, unpack(data, (int) volume, indices));
    }

    private int[] unpack(byte[] data, int volume, Map<Integer, Integer> indices) throws IOException {
        int[] blocks = new int[volume];
        int cursor = 0;
        for (int block = 0; block < volume; block++) {
            int index = 0;
            for (int shift = 0; ; shift += 7) {
                if (cursor == data.length || shift > 28) throw new IOException("Invalid block VarInt");
                int next = Byte.toUnsignedInt(data[cursor++]);
                if (shift == 28 && next > 7) throw new IOException("Invalid block VarInt");
                index |= (next & 127) << shift;
                if ((next & 128) == 0) break;
            }
            Integer denseIndex = indices.get(index);
            if (denseIndex == null) throw new IOException("Unknown palette index: " + index);
            blocks[block] = denseIndex;
        }
        if (cursor != data.length) throw new IOException("Unexpected block data after schematic volume");
        return blocks;
    }

    private static void rejectContent(Map<String, Object> data, String name) throws IOException {
        if (data.containsKey(name) && field(data, name, ListLength.class).count != 0) {
            throw new IOException("Schematic contains unsupported " + name);
        }
    }

    private static <T> T field(Map<String, Object> tags, String name, Class<T> type) throws IOException {
        Object value = tags.get(name);
        if (!type.isInstance(value)) throw new IOException("Missing or invalid NBT tag: " + name);
        return type.cast(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nested(Map<String, Object> tags, String name) throws IOException {
        return field(tags, name, Map.class);
    }

    private static Map<String, Object> compound(DataInputStream input, int depth) throws IOException {
        Map<String, Object> tags = new HashMap<>();
        for (int type; (type = input.readUnsignedByte()) != 0; ) {
            if (tags.size() >= 65536) throw new IOException("Too many NBT tags");
            String name = input.readUTF();
            if (tags.putIfAbsent(name, value(input, type, depth + 1)) != null) {
                throw new IOException("Duplicate NBT tag: " + name);
            }
        }
        return tags;
    }

    private static Object value(DataInputStream input, int type, int depth) throws IOException {
        if (depth > 24) throw new IOException("NBT nesting limit exceeded");
        switch (type) {
            case 1: return input.readByte();
            case 2: return input.readShort();
            case 3: return input.readInt();
            case 4: return input.readLong();
            case 5: return input.readFloat();
            case 6: return input.readDouble();
            case 7:
                byte[] bytes = new byte[boundedLength(input, 1)];
                input.readFully(bytes);
                return bytes;
            case 8: return input.readUTF();
            case 9:
                int element = input.readUnsignedByte();
                int count = boundedLength(input, 1);
                if (element > 12 || element == 0 && count != 0) throw new IOException("Invalid NBT list type");
                for (int index = 0; index < count; index++) value(input, element, depth + 1);
                return new ListLength(count);
            case 10: return compound(input, depth);
            case 11:
                int[] ints = new int[boundedLength(input, Integer.BYTES)];
                for (int index = 0; index < ints.length; index++) ints[index] = input.readInt();
                return ints;
            case 12:
                input.skipBytes(boundedLength(input, Long.BYTES) * Long.BYTES);
                return Boolean.TRUE;
            default: throw new IOException("Unknown NBT type: " + type);
        }
    }

    private static int boundedLength(DataInputStream input, int bytesPerElement) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > input.available() / bytesPerElement) throw new IOException("Invalid NBT array or list length");
        return size;
    }

    private static final class ListLength {
        private final int count;

        private ListLength(int count) {
            this.count = count;
        }
    }
}
