package dev.dayswork.job;

import dev.dayswork.DaysWork;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * Data-driven block tags used by job detection.
 *
 * <p>Backed by datapack tag files under {@code data/dayswork/tags/block/}. Modpacks and addons
 * can extend what counts as work simply by adding blocks to these tags — no code change needed.
 * (Logs are intentionally not duplicated here; tree detection uses
 * {@link dev.dayswork.tree.TreeDetector#isLog} which already keys off {@code #minecraft:logs}.)
 */
public final class JobBlockTags {
    private JobBlockTags() {}

    /**
     * Furnaces a KINDLING worker lights for {@link JobType#FUEL_FURNACE}. Each must have a furnace
     * block entity ({@code AbstractFurnaceBlockEntity}); any other block in the tag is ignored.
     */
    public static final TagKey<Block> FURNACES = TagKey.create(Registries.BLOCK, DaysWork.id("furnaces"));

    /**
     * Brewing stands a KINDLING worker lights for {@link JobType#FUEL_BREWING_STAND}. Each must have
     * a brewing stand block entity ({@code BrewingStandBlockEntity}); any other block in the tag is
     * ignored.
     */
    public static final TagKey<Block> BREWING_STANDS = TagKey.create(Registries.BLOCK, DaysWork.id("brewing_stands"));

    /**
     * Storage transporters deliver to and take seeds and trough food from: chests, trapped chests,
     * barrels, shulker boxes, and other mods' chests and barrels (the shared {@code #c:chests/wooden}
     * and {@code #c:barrels}; not ender chests, which hold each player's own things). Each must have
     * a block entity that's a {@code Container}; any other block in the tag is ignored.
     */
    public static final TagKey<Block> STORAGE = TagKey.create(Registries.BLOCK, DaysWork.id("storage"));

    /**
     * Ores a MINING worker mines for {@link JobType#MINE_ORE} where they're open to the air (see
     * {@link dev.dayswork.ore.WildOre}): vanilla's, and every ore in {@code #c:ores}, so modded ores
     * count too.
     */
    public static final TagKey<Block> ORES = TagKey.create(Registries.BLOCK, DaysWork.id("ores"));

    /** The ores of {@link #ORES} that are Nether work as well as Mining, as Nether trees are. */
    public static final TagKey<Block> NETHER_ORES = TagKey.create(Registries.BLOCK, DaysWork.id("nether_ores"));
}
