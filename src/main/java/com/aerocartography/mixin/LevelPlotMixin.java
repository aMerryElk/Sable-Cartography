package com.aerocartography.mixin;

import com.aerocartography.AeroCartography;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.ClientLevelPlot;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Flags a client Sable sublevel for immediate top-down rescan whenever a block inside its plot changes.
 *
 * Sable 2.0.6 only publishes {@code SableCommonEvents.handleBlockChange} on {@code ServerLevel} (never
 * on the client) and exposes no client block-change listener, dirty flag, or revision counter on
 * {@code ClientSubLevel}/{@code ClientLevelPlot}. NeoForge also doesn't fire a client-side block
 * mutation event, so mixin it is!
 */
@Mixin(value = LevelPlot.class, remap = false)
public abstract class LevelPlotMixin {

	@Shadow
	public abstract SubLevel getSubLevel();

	@Inject(method = "onBlockChange", at = @At("TAIL"))
	private void aerocartography$onBlockChange(BlockPos pos, BlockState state, CallbackInfo ci) {
		if ((Object) this instanceof ClientLevelPlot) {
			SubLevel subLevel = this.getSubLevel();
			if (subLevel != null) {
				AeroCartography.getTracker().markSubLevelDirty(subLevel.getUniqueId());
			}
		}
	}
}
