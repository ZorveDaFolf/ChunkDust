package dev.zorve.chunkdust.testutil;

import static dev.zorve.chunkdust.testutil.NbtWriter.compound;
import static dev.zorve.chunkdust.testutil.NbtWriter.compoundList;
import static dev.zorve.chunkdust.testutil.NbtWriter.doubleList;
import static dev.zorve.chunkdust.testutil.NbtWriter.emptyList;
import static dev.zorve.chunkdust.testutil.NbtWriter.floatList;
import static dev.zorve.chunkdust.testutil.NbtWriter.shortList;
import static dev.zorve.chunkdust.testutil.NbtWriter.stringList;

import dev.zorve.chunkdust.testutil.NbtWriter.Compound;
import dev.zorve.chunkdust.testutil.NbtWriter.ListTag;
import dev.zorve.chunkdust.testutil.NbtWriter.Tag;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Builds uncompressed chunk NBT that looks like what the game writes, with knobs for broken or unusual data.
 *
 * <p>Two layouts: {@link Layout#MODERN} (1.18+, fields at the root) and {@link Layout#LEGACY} (before 1.18,
 * fields inside a {@code Level} compound, DataVersion at the root). Filler data is deterministic: the same
 * inputs always give the same bytes.
 */
public final class TestChunks {

    public static final int DATA_VERSION_1_16_5 = 2586;
    public static final int DATA_VERSION_1_17_1 = 2730;
    public static final int DATA_VERSION_1_20_6 = 3839;
    public static final int DATA_VERSION_1_21_1 = 3955;

    public static final String FULL = "minecraft:full";

    public enum Layout { MODERN, LEGACY }

    /** The fields ChunkDust reads. Each can be left out with {@link Spec#omit(Field...)}. */
    public enum Field { DATA_VERSION, X_POS, Z_POS, INHABITED_TIME, STATUS, BLOCK_ENTITIES }

    /** Where the fields ChunkDust reads go among the filler entries. */
    public enum Order {
        /**
         * Fields spread out the way a real file might have them: InhabitedTime, Status, block entities and
         * zPos come after the big sections list. Legacy chunks also get DataVersion after Level.
         */
        MIXED,
        /** All read fields before any filler. */
        FIELDS_FIRST,
        /** All filler (including the big sections list) before the read fields. */
        FIELDS_LAST
    }

    private TestChunks() {
    }

    /** A 1.18+ chunk with every field present and realistic filler. */
    public static byte[] modern(int chunkX, int chunkZ, long inhabitedTime, String status, int dataVersion,
                                String... blockEntityIds) {
        return modernSpec(chunkX, chunkZ, inhabitedTime, status, dataVersion, blockEntityIds).toBytes();
    }

    /** A pre-1.18 chunk (everything inside "Level", TileEntities, Sections, ...) with realistic filler. */
    public static byte[] legacy(int chunkX, int chunkZ, long inhabitedTime, String status, int dataVersion,
                                String... blockEntityIds) {
        return legacySpec(chunkX, chunkZ, inhabitedTime, status, dataVersion, blockEntityIds).toBytes();
    }

    /** Options for a 1.18+ chunk. A null status leaves Status out. */
    public static Spec modernSpec(int chunkX, int chunkZ, long inhabitedTime, String status, int dataVersion,
                                  String... blockEntityIds) {
        return new Spec(Layout.MODERN, chunkX, chunkZ, inhabitedTime, status, dataVersion, blockEntityIds);
    }

    /** Options for a pre-1.18 chunk. A null status leaves Status out. */
    public static Spec legacySpec(int chunkX, int chunkZ, long inhabitedTime, String status, int dataVersion,
                                  String... blockEntityIds) {
        return new Spec(Layout.LEGACY, chunkX, chunkZ, inhabitedTime, status, dataVersion, blockEntityIds);
    }

    /** Shorthand for a plain, fully generated 1.21 chunk without block entities. */
    public static byte[] simple(int chunkX, int chunkZ, long inhabitedTime) {
        return modern(chunkX, chunkZ, inhabitedTime, FULL, DATA_VERSION_1_21_1);
    }

    /** Options for one chunk. All setters return this. */
    public static final class Spec {
        private final Layout layout;
        private final int chunkX;
        private final int chunkZ;
        private final long inhabitedTime;
        private final String status;
        private final int dataVersion;
        private final List<String> blockEntityIds;

        private final Set<Field> omitted = EnumSet.noneOf(Field.class);
        private final List<Named> extraEntries = new ArrayList<>();
        private int inhabitedTimeType = NbtWriter.LONG;
        private int sectionCount = 8;
        private int largeBytes;
        private Order order = Order.MIXED;
        private Long shuffleSeed;
        private boolean emptyBlockEntitiesAsCompoundList;
        private byte[] garbageAfterFields;

        private Spec(Layout layout, int chunkX, int chunkZ, long inhabitedTime, String status, int dataVersion,
                     String... blockEntityIds) {
            this.layout = layout;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.inhabitedTime = inhabitedTime;
            this.status = status;
            this.dataVersion = dataVersion;
            this.blockEntityIds = List.of(blockEntityIds);
        }

        /** Leaves these fields out completely. */
        public Spec omit(Field... fields) {
            omitted.addAll(Arrays.asList(fields));
            return this;
        }

        /**
         * Tag type used for InhabitedTime: {@link NbtWriter#LONG} (normal), BYTE, SHORT or INT (value is
         * narrowed), or FLOAT, DOUBLE or STRING to write a value of the wrong kind.
         */
        public Spec inhabitedTimeAs(int tagType) {
            this.inhabitedTimeType = tagType;
            return this;
        }

        /** Number of normal sections (default 8). */
        public Spec sections(int count) {
            this.sectionCount = count;
            return this;
        }

        /**
         * Adds sections holding random (incompressible) long arrays until the chunk is at least this many
         * bytes larger. Use a couple of MB to get a chunk that needs an external {@code .mcc} file.
         */
        public Spec large(int extraBytes) {
            this.largeBytes = extraBytes;
            return this;
        }

        public Spec order(Order order) {
            this.order = order;
            this.shuffleSeed = null;
            return this;
        }

        /** Puts the entries of the root (and of Level for legacy chunks) in a random order. */
        public Spec shuffle(long seed) {
            this.shuffleSeed = seed;
            return this;
        }

        /**
         * With no block entity ids, write the empty list with element type COMPOUND instead of END.
         * Both happen in real files.
         */
        public Spec emptyBlockEntitiesAsCompoundList() {
            this.emptyBlockEntitiesAsCompoundList = true;
            return this;
        }

        /**
         * Writes only the read fields (in {@link Order#FIELDS_FIRST} order), then these bytes in place of the
         * rest of the compound, with no closing END. For legacy chunks the root starts with DataVersion and
         * the garbage ends the Level compound. Used to prove a reader stops once it has what it needs.
         */
        public Spec garbageAfterFields(byte[] garbage) {
            this.garbageAfterFields = garbage.clone();
            return this;
        }

        /** Adds an extra entry after the read fields, in the compound that holds them (root or Level). */
        public Spec extra(String name, Tag tag) {
            extraEntries.add(new Named(name, tag));
            return this;
        }

        public byte[] toBytes() {
            return NbtWriter.toBytes(toCompound());
        }

        public Compound toCompound() {
            return layout == Layout.MODERN ? buildModern() : buildLegacy();
        }

        // ---- modern (1.18+) ----

        private Compound buildModern() {
            SplittableRandom random = random();
            List<Named> fields = new ArrayList<>();
            addField(fields, Field.DATA_VERSION, "DataVersion", NbtWriter.ofInt(dataVersion));
            addField(fields, Field.X_POS, "xPos", NbtWriter.ofInt(chunkX));
            addField(fields, Field.INHABITED_TIME, "InhabitedTime", inhabitedTimeTag());
            addField(fields, Field.STATUS, "Status", status == null ? null : NbtWriter.ofString(status));
            addField(fields, Field.BLOCK_ENTITIES, "block_entities", blockEntities(random));
            addField(fields, Field.Z_POS, "zPos", NbtWriter.ofInt(chunkZ));
            fields.addAll(extraEntries);

            Compound root = compound();
            if (garbageAfterFields != null) {
                fields.forEach(n -> root.put(n.name, n.tag));
                return root.rawBytes(garbageAfterFields).withoutEnd();
            }

            List<Named> filler = new ArrayList<>();
            filler.add(new Named("yPos", NbtWriter.ofInt(-4)));
            filler.add(new Named("LastUpdate", NbtWriter.ofLong(123_456L + chunkX * 31L + chunkZ)));
            filler.add(new Named("sections", modernSections(random)));
            filler.add(new Named("Heightmaps", heightmaps(random)));
            filler.add(new Named("isLightOn", NbtWriter.ofByte(1)));
            filler.add(new Named("block_ticks", emptyList()));
            filler.add(new Named("structures", modernStructures(random)));
            filler.add(new Named("fluid_ticks", fluidTicks()));
            filler.add(new Named("PostProcessing", postProcessing(24)));
            filler.add(new Named("blending_data", compound()
                    .putInt("min_section", -4).putInt("max_section", 20)
                    .put("heights", doubleList(63.0, 64.0, 65.5))));
            filler.add(new Named("UpgradeData", compound().putCompound("Indices", compound())
                    .putList("neighbor_block_ticks", emptyList())));

            List<String> mixed = List.of("DataVersion", "xPos", "yPos", "LastUpdate", "sections", "InhabitedTime",
                    "Heightmaps", "isLightOn", "block_ticks", "Status", "structures", "block_entities",
                    "fluid_ticks", "zPos", "PostProcessing", "blending_data", "UpgradeData");
            arrange(fields, filler, mixed, 0).forEach(n -> root.put(n.name, n.tag));
            return root;
        }

        private ListTag modernSections(SplittableRandom random) {
            ListTag sections = NbtWriter.list(NbtWriter.COMPOUND);
            int y = -4;
            for (int i = 0; i < sectionCount; i++, y++) {
                Compound blockStates = compound()
                        .putList("palette", compoundList(
                                compound().putString("Name", "minecraft:stone"),
                                compound().putString("Name", "minecraft:oak_stairs").putCompound("Properties",
                                        compound().putString("facing", "north").putString("half", "bottom")
                                                .putString("shape", "straight")
                                                .putString("waterlogged", "false")),
                                compound().putString("Name", "minecraft:air")))
                        .putLongArray("data", randomLongs(random, 256));
                Compound biomes = compound()
                        .put("palette", stringList("minecraft:plains", "minecraft:river"))
                        .putLongArray("data", randomLongs(random, 1));
                sections.add(compound()
                        .putByte("Y", y)
                        .putCompound("block_states", blockStates)
                        .putCompound("biomes", biomes)
                        .putByteArray("BlockLight", randomBytes(random, 2048))
                        .putByteArray("SkyLight", randomBytes(random, 2048)));
            }
            for (Compound big : largeSections(random, y)) {
                sections.add(big);
            }
            return sections;
        }

        private Compound modernStructures(SplittableRandom random) {
            return compound()
                    .putCompound("References", compound()
                            .putLongArray("minecraft:village_plains", randomLongs(random, 3))
                            .putLongArray("minecraft:mineshaft", randomLongs(random, 1)))
                    .putCompound("starts", compound()
                            .putCompound("minecraft:mineshaft", compound()
                                    .putString("id", "minecraft:mineshaft")
                                    .putInt("ChunkX", chunkX).putInt("ChunkZ", chunkZ)
                                    .putInt("references", 0)
                                    .putList("Children", compoundList(compound()
                                            .putString("id", "minecraft:mscorridor")
                                            .putIntArray("BB", 1, 2, 3, 4, 5, 6)
                                            .putInt("GD", 0)))));
        }

        private ListTag fluidTicks() {
            return compoundList(
                    compound().putString("i", "minecraft:water").putInt("x", chunkX * 16).putInt("y", 62)
                            .putInt("z", chunkZ * 16).putInt("t", 5).putInt("p", 0),
                    compound().putString("i", "minecraft:lava").putInt("x", chunkX * 16 + 3).putInt("y", -50)
                            .putInt("z", chunkZ * 16 + 9).putInt("t", 30).putInt("p", 0));
        }

        // ---- legacy (before 1.18) ----

        private Compound buildLegacy() {
            SplittableRandom random = random();
            List<Named> fields = new ArrayList<>();
            addField(fields, Field.X_POS, "xPos", NbtWriter.ofInt(chunkX));
            addField(fields, Field.INHABITED_TIME, "InhabitedTime", inhabitedTimeTag());
            addField(fields, Field.STATUS, "Status", status == null ? null : NbtWriter.ofString(status));
            addField(fields, Field.BLOCK_ENTITIES, "TileEntities", blockEntities(random));
            addField(fields, Field.Z_POS, "zPos", NbtWriter.ofInt(chunkZ));
            fields.addAll(extraEntries);

            boolean hasDataVersion = !omitted.contains(Field.DATA_VERSION);
            Compound level = compound();
            Compound root = compound();

            if (garbageAfterFields != null) {
                if (hasDataVersion) {
                    root.putInt("DataVersion", dataVersion);
                }
                fields.forEach(n -> level.put(n.name, n.tag));
                level.rawBytes(garbageAfterFields).withoutEnd();
                return root.putCompound("Level", level).withoutEnd();
            }

            List<Named> filler = new ArrayList<>();
            filler.add(new Named("LastUpdate", NbtWriter.ofLong(98_765L + chunkX * 17L + chunkZ)));
            filler.add(new Named("Sections", legacySections(random)));
            int[] biomes = new int[1024];
            Arrays.fill(biomes, 1);
            filler.add(new Named("Biomes", NbtWriter.ofIntArray(biomes)));
            filler.add(new Named("Heightmaps", heightmaps(random)));
            filler.add(new Named("isLightOn", NbtWriter.ofByte(1)));
            filler.add(new Named("Entities", legacyEntities()));
            filler.add(new Named("Structures", legacyStructures(random)));
            filler.add(new Named("LiquidTicks", emptyList()));
            filler.add(new Named("TileTicks", compoundList(compound().putString("i", "minecraft:water")
                    .putInt("x", chunkX * 16).putInt("y", 62).putInt("z", chunkZ * 16).putInt("t", 3).putInt("p", 0))));
            filler.add(new Named("PostProcessing", postProcessing(16)));
            filler.add(new Named("ToBeTicked", postProcessing(16)));
            filler.add(new Named("CarvingMasks", compound().putByteArray("AIR", new byte[64])
                    .putByteArray("LIQUID", new byte[64])));

            List<String> mixed = List.of("xPos", "LastUpdate", "Sections", "InhabitedTime", "Biomes", "Heightmaps",
                    "Status", "isLightOn", "TileEntities", "Entities", "zPos", "Structures", "LiquidTicks",
                    "TileTicks", "PostProcessing", "ToBeTicked", "CarvingMasks");
            arrange(fields, filler, mixed, 1).forEach(n -> level.put(n.name, n.tag));

            List<Named> rootEntries = new ArrayList<>();
            if (hasDataVersion) {
                rootEntries.add(new Named("DataVersion", NbtWriter.ofInt(dataVersion)));
            }
            rootEntries.add(new Named("Level", level));
            if (shuffleSeed != null) {
                Collections.shuffle(rootEntries, new Random(shuffleSeed));
            } else if (order != Order.FIELDS_FIRST) {
                // DataVersion after Level, so a reader has to come back to the root after Level.
                Collections.reverse(rootEntries);
            }
            rootEntries.forEach(n -> root.put(n.name, n.tag));
            return root;
        }

        private ListTag legacySections(SplittableRandom random) {
            ListTag sections = NbtWriter.list(NbtWriter.COMPOUND);
            int y = 0;
            for (int i = 0; i < sectionCount; i++, y++) {
                sections.add(compound()
                        .putByte("Y", y)
                        .putList("Palette", compoundList(
                                compound().putString("Name", "minecraft:stone"),
                                compound().putString("Name", "minecraft:grass_block")
                                        .putCompound("Properties", compound().putString("snowy", "false")),
                                compound().putString("Name", "minecraft:air")))
                        .putLongArray("BlockStates", randomLongs(random, 256))
                        .putByteArray("BlockLight", randomBytes(random, 2048))
                        .putByteArray("SkyLight", randomBytes(random, 2048)));
            }
            for (Compound big : largeSections(random, y)) {
                sections.add(big);
            }
            return sections;
        }

        private ListTag legacyEntities() {
            return compoundList(compound()
                    .putString("id", "minecraft:cow")
                    .put("Pos", doubleList(chunkX * 16 + 0.5, 70.0, chunkZ * 16 + 0.5))
                    .put("Motion", doubleList(0.0, -0.0784, 0.0))
                    .put("Rotation", floatList(90.0f, 0.0f))
                    .putIntArray("UUID", 1, 2, 3, 4)
                    .putShort("Air", 300)
                    .putFloat("Health", 10.0f)
                    .putList("Attributes", compoundList(compound()
                            .putString("Name", "minecraft:generic.max_health").putDouble("Base", 10.0))));
        }

        private Compound legacyStructures(SplittableRandom random) {
            return compound()
                    .putCompound("References", compound().putLongArray("Village", randomLongs(random, 2)))
                    .putCompound("Starts", compound()
                            .putCompound("Village", compound().putString("id", "INVALID"))
                            .putCompound("Mineshaft", compound().putString("id", "INVALID")));
        }

        // ---- shared ----

        private SplittableRandom random() {
            return new SplittableRandom(chunkX * 341_873_128_712L + chunkZ * 132_897_987_541L + layout.ordinal());
        }

        private void addField(List<Named> fields, Field field, String name, Tag tag) {
            if (!omitted.contains(field) && tag != null) {
                fields.add(new Named(name, tag));
            }
        }

        private List<Named> arrange(List<Named> fields, List<Named> filler, List<String> mixed, int salt) {
            List<Named> all = new ArrayList<>();
            if (shuffleSeed != null) {
                all.addAll(fields);
                all.addAll(filler);
                Collections.shuffle(all, new Random(shuffleSeed * 31 + salt));
                return all;
            }
            switch (order) {
                case FIELDS_FIRST -> {
                    all.addAll(fields);
                    all.addAll(filler);
                }
                case FIELDS_LAST -> {
                    all.addAll(filler);
                    all.addAll(fields);
                }
                case MIXED -> {
                    Map<String, Named> byName = new LinkedHashMap<>();
                    filler.forEach(n -> byName.put(n.name, n));
                    List<Named> extras = new ArrayList<>();
                    for (Named n : fields) {
                        if (mixed.contains(n.name) && !byName.containsKey(n.name)) {
                            byName.put(n.name, n);
                        } else {
                            extras.add(n);
                        }
                    }
                    for (String name : mixed) {
                        Named n = byName.get(name);
                        if (n != null) {
                            all.add(n);
                        }
                    }
                    all.addAll(extras);
                }
            }
            return all;
        }

        private Tag inhabitedTimeTag() {
            return switch (inhabitedTimeType) {
                case NbtWriter.BYTE -> NbtWriter.ofByte((int) inhabitedTime);
                case NbtWriter.SHORT -> NbtWriter.ofShort((int) inhabitedTime);
                case NbtWriter.INT -> NbtWriter.ofInt((int) inhabitedTime);
                case NbtWriter.LONG -> NbtWriter.ofLong(inhabitedTime);
                case NbtWriter.FLOAT -> NbtWriter.ofFloat(inhabitedTime);
                case NbtWriter.DOUBLE -> NbtWriter.ofDouble(inhabitedTime);
                case NbtWriter.STRING -> NbtWriter.ofString(Long.toString(inhabitedTime));
                default -> throw new IllegalArgumentException("Unsupported InhabitedTime type " + inhabitedTimeType);
            };
        }

        private ListTag blockEntities(SplittableRandom random) {
            if (blockEntityIds.isEmpty()) {
                return emptyBlockEntitiesAsCompoundList ? NbtWriter.list(NbtWriter.COMPOUND) : emptyList();
            }
            ListTag list = NbtWriter.list(NbtWriter.COMPOUND);
            for (int i = 0; i < blockEntityIds.size(); i++) {
                int x = chunkX * 16 + random.nextInt(16);
                int y = random.nextInt(-64, 320);
                int z = chunkZ * 16 + random.nextInt(16);
                // Items carry their own nested "id" fields, which must not be mistaken for block entity ids.
                ListTag items = compoundList(
                        compound().putByte("Slot", 0).putString("id", "minecraft:diamond").putInt("count", 3),
                        compound().putByte("Slot", 5).putString("id", "minecraft:oak_log").putInt("count", 64)
                                .putCompound("components", compound()
                                        .putString("minecraft:custom_name", "\"not a block entity\"")));
                Compound be = compound();
                if (i % 2 == 0) {
                    be.putString("id", blockEntityIds.get(i));
                    be.putInt("x", x).putInt("y", y).putInt("z", z).putBoolean("keepPacked", false);
                    be.putList("Items", items);
                } else {
                    // id after the nested data, so a reader has to skip Items first.
                    be.putInt("x", x).putInt("y", y).putInt("z", z);
                    be.putList("Items", items);
                    be.putCompound("components", compound().putString("id", "minecraft:nested"));
                    be.putString("id", blockEntityIds.get(i));
                    be.putBoolean("keepPacked", false);
                }
                list.add(be);
            }
            return list;
        }

        private Compound heightmaps(SplittableRandom random) {
            return compound()
                    .putLongArray("MOTION_BLOCKING", randomLongs(random, 37))
                    .putLongArray("MOTION_BLOCKING_NO_LEAVES", randomLongs(random, 37))
                    .putLongArray("OCEAN_FLOOR", randomLongs(random, 37))
                    .putLongArray("WORLD_SURFACE", randomLongs(random, 37));
        }

        private List<Compound> largeSections(SplittableRandom random, int firstY) {
            List<Compound> result = new ArrayList<>();
            int longsPerSection = 4096; // 32 KiB each
            long remaining = largeBytes;
            int y = firstY;
            while (remaining > 0) {
                result.add(compound()
                        .putByte("Y", y++)
                        .putCompound(layout == Layout.MODERN ? "block_states" : "Extra", compound()
                                .put("palette", stringList("minecraft:stone", "minecraft:dirt"))
                                .putLongArray("data", randomLongs(random, longsPerSection))));
                remaining -= longsPerSection * 8L;
            }
            return result;
        }
    }

    private record Named(String name, Tag tag) {}

    private static ListTag postProcessing(int sections) {
        ListTag outer = NbtWriter.list(NbtWriter.LIST);
        for (int i = 0; i < sections; i++) {
            outer.add(i % 5 == 2 ? shortList(17, 290, 4095) : emptyList());
        }
        return outer;
    }

    private static long[] randomLongs(SplittableRandom random, int count) {
        long[] values = new long[count];
        for (int i = 0; i < count; i++) {
            values[i] = random.nextLong();
        }
        return values;
    }

    private static byte[] randomBytes(SplittableRandom random, int count) {
        byte[] values = new byte[count];
        random.nextBytes(values);
        return values;
    }
}
