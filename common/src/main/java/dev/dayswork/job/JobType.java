package dev.dayswork.job;

import dev.dayswork.suitability.Suitability;
import java.util.Locale;
import org.jetbrains.annotations.Nullable;

/**
 * Represents what needs doing NOW.
 * Separate from Suitability to allow flexible job definitions. Only jobs a worker can actually do
 * are listed; add a value together with its handler (JobHandlerRegistry) and how it's found
 * (JobScanner, or JobAssigner for jobs made per worker, like deliveries).
 */
public enum JobType {
    // Priorities: 0-10, higher is taken first (see JobAssigner's job scoring)

    // Kindling
    FUEL_FURNACE(Suitability.KINDLING, 7),
    // A brewing stand lit in place of blaze powder: vanilla potions and Cobblemon medicine alike
    FUEL_BREWING_STAND(Suitability.KINDLING, 7),

    // Planting
    PLANT_SEEDS(Suitability.PLANTING, 5),
    // Take seeds a transporter (or a player) left for it off the ground: only the planter they were
    // left for (see SeedRequests). Nether wart is Nether work.
    TAKE_SEEDS(Suitability.PLANTING, 10),

    // Gathering
    HARVEST_CROPS(Suitability.GATHERING, 8),
    // Plants that grow a block at a time from one that stays (see dev.dayswork.crop.TallPlants):
    // everything above it is cut once it has a second block. Gathering for now (nether vines are
    // Nether work, as wart is), but each will probably become a skill of its own, held by particular
    // species (a Tropius for bamboo...), which is why each has its own job type: then only its skill
    // here changes.
    HARVEST_SUGAR_CANE(Suitability.GATHERING, 8),
    HARVEST_CACTUS(Suitability.GATHERING, 8),
    HARVEST_BAMBOO(Suitability.GATHERING, 8),
    HARVEST_KELP(Suitability.GATHERING, 8),
    HARVEST_NETHER_VINES(Suitability.NETHER, 8), // weeping and twisting vines

    // Watering: upkeep, never urgent, so a worker that does other work too does that first
    WATER_CROPS(Suitability.WATERING, 3),

    // Lumbering
    CHOP_TREE(Suitability.LUMBERING, 4),

    // Mining: crystals that grow back (see dev.dayswork.crystal.CrystalAdapter)
    MINE_CRYSTAL(Suitability.MINING, 7),
    // Mining: a block of a boulder Unearthing raised (see dev.dayswork.boulder.Boulders), mined
    // from its top down
    MINE_BOULDER(Suitability.MINING, 7),
    // Mining: ore in the world open to the air, in a cave or on a cliff (see
    // dev.dayswork.ore.WildOre): only the ore, never the stone round it. Nether ores are Nether
    // work too
    MINE_ORE(Suitability.MINING, 7),

    // Unearthing: raise a boulder for miners on open ground, one standing at a time for each
    // worker (see dev.dayswork.boulder). Made for the worker as it's handed out (JobAssigner), with
    // the boulder rolled and a site found for it; after its other work, like watering
    SUMMON_BOULDER(Suitability.UNEARTHING, 4),

    // Transporting
    COLLECT_DROPS(Suitability.TRANSPORTING, 9), // Pick up dropped items from the ground
    DELIVER_ITEMS(Suitability.TRANSPORTING, 10), // Deliver carried items to a chest: before anything else
    // Fetch food from a chest for a trough running low (then delivered there like any cargo)
    FETCH_FOOD(Suitability.TRANSPORTING, 9),
    // Take seeds from a chest: for a planter that asked for them (only transporters take things
    // out of chests), or to plant itself, for a transporter that plants too (see JobAssigner)
    GET_SEEDS(Suitability.TRANSPORTING, 6),
    // Bring seeds taken from a chest to the planter that asked for them, and throw them to its feet
    BRING_SEEDS(Suitability.TRANSPORTING, 10),

    // Not work: a hungry worker eats from a trough (see dev.dayswork.hunger.Hunger). Any worker
    // does it, whatever its skills, and before any work (JobAssigner hands it out first).
    EAT_FOOD(null, 10),

    // Not work either: a pastured worker goes to a bed to sleep at its bedtime (see
    // dev.dayswork.sleep.Sleep). JobAssigner hands it out, and nothing else, at bedtime.
    SLEEP(null, 10);

    @Nullable
    private final Suitability requiredSuitability;

    private final int priority;

    JobType(@Nullable Suitability requiredSuitability, int priority) {
        this.requiredSuitability = requiredSuitability;
        this.priority = priority;
    }

    /** How soon a worker takes this job over others: 0-10, higher first. */
    public int priority() {
        return priority;
    }

    /** Whether it's work, not something a worker does for itself: eating and sleeping aren't. */
    public boolean isWork() {
        return this != EAT_FOOD && this != SLEEP;
    }

    /** The work skill this job needs, or null for one it doesn't decide alone (eating, sleeping, seeds). */
    @Nullable
    public Suitability getRequiredSuitability() {
        return requiredSuitability;
    }

    /** The work skills this job needs: its own, or none. */
    public java.util.Set<Suitability> requiredSuitabilities() {
        return requiredSuitability == null
                ? java.util.EnumSet.noneOf(Suitability.class)
                : java.util.EnumSet.of(requiredSuitability);
    }

    public String getId() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Whether Day's Work has any work for this skill yet: some job needs it. A skill without
     * (Cooling, Handiwork...) is given by the datapacks for the work to come, but until then it
     * makes no Pokémon a worker, and the game doesn't show it.
     */
    public static boolean hasWork(Suitability skill) {
        for (JobType type : values()) {
            if (type.requiredSuitability == skill) {
                return true;
            }
        }
        return false;
    }
}
