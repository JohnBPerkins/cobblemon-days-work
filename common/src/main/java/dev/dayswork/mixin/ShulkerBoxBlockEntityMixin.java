package dev.dayswork.mixin;

import dev.dayswork.station.WorkerHeldLid;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A worker at a shulker box counts as having it open, as a player with its screen up does, so it
 * does what it does for a player: opens, makes its sound and its game event. A shulker box counts
 * who has it open itself (not with a ContainerOpenersCounter, as a chest or barrel does: see
 * ContainerOpenersCounterMixin), up when a player opens its screen and down when they close it; the
 * worker is counted in the same way, and counted out by the clock as the box ticks, so it closes by
 * itself even if the worker is called away or recalled meanwhile. What vanilla's startOpen and
 * stopOpen do, without the player they take. Listed in dayswork-common.mixins.json.
 */
@Mixin(ShulkerBoxBlockEntity.class)
public abstract class ShulkerBoxBlockEntityMixin implements WorkerHeldLid {
    @Shadow
    private int openCount;

    @Unique
    private boolean dayswork$workerHasIt;

    @Unique
    private long dayswork$workerUntil;

    @Override
    public void dayswork$holdOpenUntil(long gameTime) {
        dayswork$workerUntil = Math.max(dayswork$workerUntil, gameTime);
        if (!dayswork$workerHasIt) {
            dayswork$workerHasIt = true;
            dayswork$changeOpeners(1);
        }
    }

    /** Every tick (from the box's ticker): the worker lets go once its time is up. */
    @Inject(method = "updateAnimation", at = @At("HEAD"))
    private void dayswork$letGo(Level level, BlockPos pos, BlockState state, CallbackInfo ci) {
        if (dayswork$workerHasIt && !level.isClientSide() && level.getGameTime() >= dayswork$workerUntil) {
            dayswork$workerHasIt = false;
            dayswork$changeOpeners(-1);
        }
    }

    @Unique
    private void dayswork$changeOpeners(int by) {
        BlockEntity self = (BlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || self.isRemoved()) {
            return;
        }
        BlockPos pos = self.getBlockPos();
        openCount = Math.max(openCount, 0) + by;
        level.blockEvent(pos, self.getBlockState().getBlock(), 1, openCount);
        boolean opened = by > 0 && openCount == 1;
        boolean closed = by < 0 && openCount <= 0;
        if (opened || closed) {
            level.gameEvent(null, opened ? GameEvent.CONTAINER_OPEN : GameEvent.CONTAINER_CLOSE, pos);
            level.playSound(
                    null,
                    pos,
                    opened ? SoundEvents.SHULKER_BOX_OPEN : SoundEvents.SHULKER_BOX_CLOSE,
                    SoundSource.BLOCKS,
                    0.5F,
                    level.random.nextFloat() * 0.1F + 0.9F);
        }
    }
}
