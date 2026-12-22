package com.aerocartography.render;

import com.google.common.cache.LoadingCache;
import journeymap.client.JourneymapClient;
import journeymap.client.cartography.color.ColorManager;
import journeymap.client.cartography.color.ColorPalette;
import journeymap.client.cartography.color.RGB;
import journeymap.client.data.DataCache;
import journeymap.client.model.block.BlockFlag;
import journeymap.client.model.block.BlockMD;
import journeymap.client.properties.CoreProperties;
import journeymap.client.world.BiomeColors;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import javax.annotation.Nullable;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BlockColorSamplerTest {

	private static Field jmClientInstanceField;
	private static JourneymapClient prevJmClientInstance;
	private static Field defaultPaletteField;
	private static Field globalPaletteField;
	private static Field worldPaletteField;
	private static Field blockMetadataField;
	private static Constructor<BlockMD> blockMdCtor;

	private ColorPalette prevDefaultPalette;
	private ColorPalette prevGlobalPalette;
	private ColorPalette prevWorldPalette;
	private ColorPalette testPalette;

	@BeforeAll
	static void bootstrapAndReflectJourneyMap() throws Exception {
		if (LoadingModList.get() == null) {
			LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
		}
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();

		Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
		unsafeField.setAccessible(true);
		Unsafe unsafe = (Unsafe) unsafeField.get(null);

		jmClientInstanceField = JourneymapClient.class.getDeclaredField("instance");
		jmClientInstanceField.setAccessible(true);
		prevJmClientInstance = (JourneymapClient) jmClientInstanceField.get(null);
		if (prevJmClientInstance == null) {
			JourneymapClient stubClient = (JourneymapClient) unsafe.allocateInstance(JourneymapClient.class);
			Field corePropsField = JourneymapClient.class.getDeclaredField("coreProperties");
			corePropsField.setAccessible(true);
			corePropsField.set(stubClient, new CoreProperties());
			jmClientInstanceField.set(null, stubClient);
		}

		defaultPaletteField = ColorManager.class.getDeclaredField("defaultPalette");
		defaultPaletteField.setAccessible(true);
		globalPaletteField = ColorManager.class.getDeclaredField("globalPalette");
		globalPaletteField.setAccessible(true);
		worldPaletteField = ColorManager.class.getDeclaredField("worldPalette");
		worldPaletteField.setAccessible(true);

		blockMetadataField = DataCache.class.getDeclaredField("blockMetadata");
		blockMetadataField.setAccessible(true);

		blockMdCtor = BlockMD.class.getDeclaredConstructor(
			BlockState.class,
			String.class,
			String.class,
			String.class,
			Float.class,
			EnumSet.class,
			boolean.class,
			boolean.class
		);
		blockMdCtor.setAccessible(true);
	}

	@AfterAll
	static void restoreJourneyMapClient() throws Exception {
		if (jmClientInstanceField != null) {
			jmClientInstanceField.set(null, prevJmClientInstance);
		}
	}

	@BeforeEach
	void setUp() throws Exception {
		prevDefaultPalette = (ColorPalette) defaultPaletteField.get(ColorManager.INSTANCE);
		prevGlobalPalette = (ColorPalette) globalPaletteField.get(ColorManager.INSTANCE);
		prevWorldPalette = (ColorPalette) worldPaletteField.get(ColorManager.INSTANCE);

		testPalette = ColorPalette.create(ColorPalette.Type.Default);
		defaultPaletteField.set(ColorManager.INSTANCE, testPalette);
		globalPaletteField.set(ColorManager.INSTANCE, null);
		worldPaletteField.set(ColorManager.INSTANCE, null);

		getBlockMetadataCache().invalidateAll();
	}

	@AfterEach
	void tearDown() throws Exception {
		getBlockMetadataCache().invalidateAll();
		defaultPaletteField.set(ColorManager.INSTANCE, prevDefaultPalette);
		globalPaletteField.set(ColorManager.INSTANCE, prevGlobalPalette);
		worldPaletteField.set(ColorManager.INSTANCE, prevWorldPalette);
	}

	@Test
	void samplesBlockColorFromJourneyMapPaletteInsteadOfMapColor() throws Exception {
		BlockState stone = Blocks.STONE.defaultBlockState();
		int paletteRgb = 0x34A853;
		assertNotEquals(paletteRgb, MapColor.STONE.col, "Test palette color must differ from vanilla MapColor");

		registerPaletteEntry(stone, "minecraft:stone", paletteRgb, 1.0f, EnumSet.noneOf(BlockFlag.class));

		BlockColorSampler sampler = new BlockColorSampler();
		BlockColorSampler.SampledColor result = sampler.sample(stubLevel(Map.of()), BlockPos.ZERO, stone);

		assertEquals(paletteRgb, result.topRgb());
		assertEquals(paletteRgb, result.sideRgb());
		assertEquals(255, result.alpha());
	}

	@Test
	void samplesPureWhiteAndPureBlackFromJourneyMapPalette() throws Exception {
		BlockState whiteBlock = Blocks.WHITE_CONCRETE.defaultBlockState();
		BlockState blackBlock = Blocks.BLACK_CONCRETE.defaultBlockState();

		registerPaletteEntry(whiteBlock, "minecraft:white_concrete", 0xFFFFFF, 1.0f, EnumSet.noneOf(BlockFlag.class));
		registerPaletteEntry(blackBlock, "minecraft:black_concrete", 0x000000, 1.0f, EnumSet.noneOf(BlockFlag.class));

		BlockColorSampler sampler = new BlockColorSampler();
		BlockAndTintGetter level = stubLevel(Map.of());

		BlockColorSampler.SampledColor whiteResult = sampler.sample(level, BlockPos.ZERO, whiteBlock);
		assertEquals(0xFFFFFF, whiteResult.topRgb());
		assertEquals(255, whiteResult.alpha());

		BlockColorSampler.SampledColor blackResult = sampler.sample(level, BlockPos.ZERO, blackBlock);
		assertEquals(0x000000, blackResult.topRgb());
		assertEquals(255, blackResult.alpha());
	}

	@Test
	void appliesFoliageBrightnessAndBiomeTintToJourneyMapPaletteColor() throws Exception {
		BlockState oakLeaves = Blocks.OAK_LEAVES.defaultBlockState();
		int basePaletteRgb = 0xA0A0A0;
		int biomeFoliageTint = 0x48B518;

		registerPaletteEntry(oakLeaves, "minecraft:oak_leaves", basePaletteRgb, 1.0f, EnumSet.of(BlockFlag.Foliage));

		BlockAndTintGetter level = stubLevel(Map.of(BiomeColors.FOLIAGE_COLOR_RESOLVER, biomeFoliageTint));
		BlockColorSampler sampler = new BlockColorSampler();
		BlockColorSampler.SampledColor result = sampler.sample(level, BlockPos.ZERO, oakLeaves);

		int darkened = RGB.adjustBrightness(0xFF000000 | basePaletteRgb, 0.8f);
		int expectedRgb = RGB.multiply(darkened, biomeFoliageTint) & 0xFFFFFF;
		assertEquals(expectedRgb, result.topRgb());
		assertEquals(255, result.alpha());
	}

	@Test
	void appliesGrassBiomeTintToJourneyMapPaletteColor() throws Exception {
		BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
		int basePaletteRgb = 0x909090;
		int biomeGrassTint = 0x7CBD6B;

		registerPaletteEntry(grass, "minecraft:grass_block", basePaletteRgb, 1.0f, EnumSet.of(BlockFlag.Grass));

		BlockAndTintGetter level = stubLevel(Map.of(BiomeColors.GRASS_COLOR_RESOLVER, biomeGrassTint));
		BlockColorSampler sampler = new BlockColorSampler();
		BlockColorSampler.SampledColor result = sampler.sample(level, BlockPos.ZERO, grass);

		int expectedRgb = RGB.multiply(0xFF000000 | basePaletteRgb, biomeGrassTint) & 0xFFFFFF;
		assertEquals(expectedRgb, result.topRgb());
		assertEquals(255, result.alpha());
	}

	@Test
	void preservesTransparencyAlphaFromJourneyMapPalette() throws Exception {
		BlockState glass = Blocks.GLASS.defaultBlockState();
		int paletteRgb = 0xAABBCC;
		float paletteAlpha = 0.4f;

		registerPaletteEntry(glass, "minecraft:glass", paletteRgb, paletteAlpha, EnumSet.of(BlockFlag.Transparency));

		BlockColorSampler sampler = new BlockColorSampler();
		BlockColorSampler.SampledColor result = sampler.sample(stubLevel(Map.of()), BlockPos.ZERO, glass);

		assertEquals(paletteRgb, result.topRgb());
		assertEquals(Math.round(paletteAlpha * 255.0f), result.alpha());
	}

	@Test
	void fallsBackToMapColorWhenJourneyMapHasNoPaletteColor() throws Exception {
		BlockState oakPlanks = Blocks.OAK_PLANKS.defaultBlockState();
		BlockMD erroredMd = blockMdCtor.newInstance(
			oakPlanks,
			"minecraft:oak_planks",
			"",
			"Oak Planks",
			1.0f,
			EnumSet.of(BlockFlag.Error),
			false,
			false
		);
		erroredMd.setColor(0);
		getBlockMetadataCache().put(oakPlanks, erroredMd);

		BlockAndTintGetter level = stubLevel(Map.of());
		BlockColorSampler sampler = new BlockColorSampler();
		BlockColorSampler.SampledColor result = sampler.sample(level, BlockPos.ZERO, oakPlanks);

		assertEquals(MapColor.WOOD.col, result.topRgb());
		assertEquals(255, result.alpha());
	}

	@Test
	void checkPaletteChangedDetectsJourneyMapPaletteReplacement() throws Exception {
		BlockColorSampler sampler = new BlockColorSampler();

		assertTrue(sampler.checkPaletteChanged(), "First check should initialize stamp and report changed");
		assertFalse(sampler.checkPaletteChanged(), "Repeated check with same palette should report unchanged");

		ColorPalette replacement = ColorPalette.create(ColorPalette.Type.Default);
		defaultPaletteField.set(ColorManager.INSTANCE, replacement);

		assertTrue(sampler.checkPaletteChanged(), "Replacing JourneyMap palette should report changed");
		assertFalse(sampler.checkPaletteChanged(), "Subsequent check after replacement should report unchanged");
	}

	private void registerPaletteEntry(
		BlockState state,
		String blockId,
		int rgb,
		float alpha,
		EnumSet<BlockFlag> flags
	) throws Exception {
		String stateId = "";
		testPalette.setBlockStateColor(blockId, stateId, 0xFF000000 | rgb, alpha, flags);

		BlockMD blockMD = blockMdCtor.newInstance(
			state,
			blockId,
			stateId,
			blockId,
			1.0f,
			EnumSet.noneOf(BlockFlag.class),
			false,
			false
		);
		testPalette.applyColor(blockMD);
		getBlockMetadataCache().put(state, blockMD);
	}

	@SuppressWarnings("unchecked")
	private static LoadingCache<BlockState, BlockMD> getBlockMetadataCache() throws IllegalAccessException {
		return (LoadingCache<BlockState, BlockMD>) blockMetadataField.get(DataCache.INSTANCE);
	}

	private static BlockAndTintGetter stubLevel(Map<ColorResolver, Integer> tints) {
		return new BlockAndTintGetter() {
			@Override
			public float getShade(Direction direction, boolean shade) {
				return 1.0f;
			}

			@Override
			public LevelLightEngine getLightEngine() {
				return null;
			}

			@Override
			public int getBlockTint(BlockPos pos, ColorResolver resolver) {
				return tints.getOrDefault(resolver, -1);
			}

			@Nullable
			@Override
			public BlockEntity getBlockEntity(BlockPos pos) {
				return null;
			}

			@Override
			public BlockState getBlockState(BlockPos pos) {
				return Blocks.AIR.defaultBlockState();
			}

			@Override
			public FluidState getFluidState(BlockPos pos) {
				return Blocks.AIR.defaultBlockState().getFluidState();
			}

			@Override
			public int getHeight() {
				return 256;
			}

			@Override
			public int getMinBuildHeight() {
				return 0;
			}
		};
	}
}
