package com.aerocartography.render;

import journeymap.api.services.Services;
import journeymap.client.JourneymapClient;
import journeymap.client.cartography.color.ColorManager;
import journeymap.client.cartography.color.ColorPalette;
import journeymap.client.cartography.color.RGB;
import journeymap.client.model.block.BiomeMD;
import journeymap.client.model.block.BlockFlag;
import journeymap.client.model.block.BlockMD;
import journeymap.client.properties.CoreProperties;
import journeymap.client.world.BiomeColors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;

import javax.annotation.Nullable;

/**
 * Samples representative RGB colors and alpha for Minecraft {@link BlockState}s directly from
 * JourneyMap's active color palette ({@link ColorManager} / {@link BlockMD}), matching JourneyMap's
 * own foliage, grass, water, fluid, and {@link BlockColors} tinting while evaluating biomes and
 * block tints against Sable's sublevel {@link BlockAndTintGetter}. Falls back to {@link MapColor}
 * if a block has no valid JourneyMap palette entry.
 */
public final class BlockColorSampler {

	private static final int DEFAULT_TRANSLUCENT_ALPHA = 102;
	private static final int DEFAULT_WATER_ALPHA = 64;
	private static final int DEFAULT_WATER_RGB = 0x3F76E4;
	private static final int DEFAULT_LAVA_RGB = 0xD45A12;
	private static final int FALLBACK_GRAY_RGB = 0x888888;
	private static final float FOLIAGE_BRIGHTNESS_FACTOR = 0.8f;

	private ColorPalette lastDefaultPalette;
	private ColorPalette lastGlobalPalette;
	private ColorPalette lastWorldPalette;
	private boolean lastMapWaterBiomeColors = true;
	private boolean lastMapBlendGrass = true;
	private boolean lastMapBlendFoliage = true;
	private boolean lastMapBlendWater = true;
	private boolean paletteStampInitialized;

	public record SampledColor(int topRgb, int sideRgb, int alpha) {
	}

	public void clearCache() {
		paletteStampInitialized = false;
		lastDefaultPalette = null;
		lastGlobalPalette = null;
		lastWorldPalette = null;
	}

	/**
	 * Detects whether JourneyMap replaced any of its active color palettes or biome-blending
	 * color settings since the previous check, so tracked contraptions can re-scan automatically.
	 */
	public boolean checkPaletteChanged() {
		try {
			ColorPalette def = ColorManager.INSTANCE.getDefaultPalette();
			ColorPalette global = ColorManager.INSTANCE.getGlobalPalette();
			ColorPalette world = ColorManager.INSTANCE.getWorldPalette();

			CoreProperties core = getCoreProperties();
			boolean waterBiome = readBool(core != null ? core.mapWaterBiomeColors : null, true);
			boolean blendGrass = readBool(core != null ? core.mapBlendGrass : null, true);
			boolean blendFoliage = readBool(core != null ? core.mapBlendFoliage : null, true);
			boolean blendWater = readBool(core != null ? core.mapBlendWater : null, true);

			boolean changed = !paletteStampInitialized
				|| def != lastDefaultPalette
				|| global != lastGlobalPalette
				|| world != lastWorldPalette
				|| waterBiome != lastMapWaterBiomeColors
				|| blendGrass != lastMapBlendGrass
				|| blendFoliage != lastMapBlendFoliage
				|| blendWater != lastMapBlendWater;

			if (changed) {
				paletteStampInitialized = true;
				lastDefaultPalette = def;
				lastGlobalPalette = global;
				lastWorldPalette = world;
				lastMapWaterBiomeColors = waterBiome;
				lastMapBlendGrass = blendGrass;
				lastMapBlendFoliage = blendFoliage;
				lastMapBlendWater = blendWater;
			}
			return changed;
		} catch (Throwable ignored) {
			return false;
		}
	}

	public SampledColor sample(BlockAndTintGetter level, BlockPos pos, BlockState state) {
		BlockMD blockMD = null;
		try {
			if (ColorManager.INSTANCE.getDefaultPalette() == null) {
				ColorManager.INSTANCE.loadPalettes();
			}

			blockMD = BlockMD.get(state);
			if (blockMD != null) {
				SampledColor jmColor = sampleFromJourneyMap(level, pos, state, blockMD);
				if (jmColor != null) {
					return jmColor;
				}
			}
		} catch (Throwable ignored) {
			// Fall back to Minecraft MapColor if JourneyMap's palette is unavailable.
		}
		return sampleFallback(level, pos, state, blockMD);
	}

	@Nullable
	private SampledColor sampleFromJourneyMap(
		BlockAndTintGetter level,
		BlockPos pos,
		BlockState state,
		BlockMD blockMD
	) {
		int color = blockMD.getTextureColor();
		// JourneyMap returns 0xFFRRGGBB (so pure white is -1 / 0xFFFFFFFF and pure black is 0xFF000000);
		// 0 means no palette color was resolved.
		if (color == 0 || (blockMD.hasFlag(BlockFlag.Error) && (color & 0xFFFFFF) == 0)) {
			return null;
		}

		int alpha = resolveAlpha(blockMD);

		CoreProperties core = getCoreProperties();
		boolean mapWaterBiomeColors = readBool(core != null ? core.mapWaterBiomeColors : null, true);
		boolean mapBlendGrass = readBool(core != null ? core.mapBlendGrass : null, true);
		boolean mapBlendFoliage = readBool(core != null ? core.mapBlendFoliage : null, true);
		boolean mapBlendWater = readBool(core != null ? core.mapBlendWater : null, true);

		if (blockMD.isFoliage()) {
			color = RGB.adjustBrightness(color, FOLIAGE_BRIGHTNESS_FACTOR);
		} else if (blockMD.isFluid() && (!blockMD.isWater() || !mapWaterBiomeColors)) {
			int fluidTint = resolveFluidTint(blockMD);
			color = multiplyIfNeeded(color, fluidTint);
			int rgb = color & 0xFFFFFF;
			return new SampledColor(rgb, rgb, alpha);
		}

		int multiplier = resolveColorMultiplier(
			level,
			pos,
			state,
			blockMD,
			mapBlendGrass,
			mapBlendFoliage,
			mapBlendWater
		);
		color = multiplyIfNeeded(color, multiplier);
		int rgb = color & 0xFFFFFF;
		return new SampledColor(rgb, rgb, alpha);
	}

	private static int resolveColorMultiplier(
		BlockAndTintGetter level,
		BlockPos pos,
		BlockState state,
		BlockMD blockMD,
		boolean mapBlendGrass,
		boolean mapBlendFoliage,
		boolean mapBlendWater
	) {
		try {
			if (blockMD.isGrass()) {
				if (!mapBlendGrass) {
					BiomeMD biomeMD = getBiomeMD(level, pos);
					if (biomeMD != null) {
						return biomeMD.getGrassColor(pos.getX(), pos.getZ());
					}
				}
				return BiomeColors.getAverageGrassColor(level, pos);
			}
			if (blockMD.isFoliage()) {
				if (!mapBlendFoliage) {
					BiomeMD biomeMD = getBiomeMD(level, pos);
					if (biomeMD != null) {
						return biomeMD.getFoliageColor();
					}
				}
				return BiomeColors.getAverageFoliageColor(level, pos);
			}
			if (blockMD.isWater()) {
				if (!mapBlendWater) {
					BiomeMD biomeMD = getBiomeMD(level, pos);
					if (biomeMD != null) {
						return biomeMD.getWaterColor();
					}
				}
				return BiomeColors.getAverageWaterColor(level, pos);
			}

			Minecraft mc = Minecraft.getInstance();
			if (mc == null) {
				return -1;
			}
			BlockColors blockColors = mc.getBlockColors();
			if (blockColors == null) {
				return -1;
			}
			return blockColors.getColor(state, level, pos, state.getRenderShape().ordinal());
		} catch (Throwable ignored) {
			return -1;
		}
	}

	private static int resolveFluidTint(BlockMD blockMD) {
		if (Services.CLIENT_SERVICE == null) {
			return -1;
		}
		try {
			return Services.CLIENT_SERVICE.getFluidTint(blockMD);
		} catch (Throwable ignored) {
			return -1;
		}
	}

	private static boolean readBool(@Nullable journeymap.common.properties.config.BooleanField field, boolean fallback) {
		if (field == null) {
			return fallback;
		}
		Boolean val = field.get();
		return val != null ? val : fallback;
	}

	@Nullable
	private static BiomeMD getBiomeMD(BlockAndTintGetter level, BlockPos pos) {
		if (level instanceof LevelReader reader) {
			Biome biome = reader.getBiome(pos).value();
			if (biome != null) {
				return BiomeMD.get(biome);
			}
		}
		return null;
	}

	private static int multiplyIfNeeded(int baseColor, int multiplier) {
		if (multiplier == -1 || (multiplier & 0xFFFFFF) == 0xFFFFFF) {
			return baseColor;
		}
		return RGB.multiply(baseColor, multiplier);
	}

	private static int resolveAlpha(BlockMD blockMD) {
		if (!blockMD.hasTransparency()) {
			return 255;
		}
		float alphaFloat = blockMD.getAlpha();
		if (alphaFloat <= 0.0f) {
			return blockMD.isWater() ? DEFAULT_WATER_ALPHA : DEFAULT_TRANSLUCENT_ALPHA;
		}
		return Math.max(1, Math.min(254, Math.round(alphaFloat * 255.0f)));
	}

	private static SampledColor sampleFallback(
		BlockAndTintGetter level,
		BlockPos pos,
		BlockState state,
		@Nullable BlockMD blockMD
	) {
		FluidState fluidState = state.getFluidState();
		if (!fluidState.isEmpty() && !state.canOcclude()) {
			if (fluidState.is(Fluids.LAVA) || fluidState.is(Fluids.FLOWING_LAVA)) {
				return new SampledColor(DEFAULT_LAVA_RGB, DEFAULT_LAVA_RGB, 255);
			}
			return new SampledColor(DEFAULT_WATER_RGB, DEFAULT_WATER_RGB, DEFAULT_WATER_ALPHA);
		}

		int mapCol = state.getMapColor(level, pos).col;
		if (mapCol == 0) {
			mapCol = FALLBACK_GRAY_RGB;
		}
		int alpha = blockMD != null ? resolveAlpha(blockMD) : 255;
		return new SampledColor(mapCol, mapCol, alpha);
	}

	@Nullable
	private static CoreProperties getCoreProperties() {
		JourneymapClient client = JourneymapClient.getInstance();
		return client != null ? client.getCoreProperties() : null;
	}
}
