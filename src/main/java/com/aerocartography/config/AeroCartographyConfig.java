package com.aerocartography.config;

import net.neoforged.neoforge.common.ModConfigSpec;
import com.aerocartography.journeymap.AeroCartographyJMOptions;

public final class AeroCartographyConfig {

	public static final ModConfigSpec SPEC;

	public static final ModConfigSpec.BooleanValue ENABLED;
	public static final ModConfigSpec.IntValue UPDATE_INTERVAL_TICKS;
	public static final ModConfigSpec.IntValue PIXELS_PER_BLOCK;
	public static final ModConfigSpec.IntValue MAX_TEXTURE_SIZE;
	public static final ModConfigSpec.IntValue BLOCK_RESCAN_INTERVAL_TICKS;
	public static final ModConfigSpec.DoubleValue OPACITY;
	public static final ModConfigSpec.BooleanValue HEIGHT_SHADING;
	public static final ModConfigSpec.BooleanValue REQUIRE_FRUSTUM_VISIBLE;
	public static final ModConfigSpec.DoubleValue POSE_POSITION_EPSILON;
	public static final ModConfigSpec.DoubleValue POSE_ROTATION_EPSILON_DEG;

	static {
		ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

		builder.push("general");
		ENABLED = builder
			.comment("Enable real-time top-down Sable / Create Aeronautics contraption overlays on JourneyMap.")
			.define("enabled", true);

		UPDATE_INTERVAL_TICKS = builder
			.comment("Minimum client ticks between pose/overlay updates per contraption (1 = 20 Hz, 2 = 10 Hz).")
			.defineInRange("updateIntervalTicks", 2, 1, 40);

		PIXELS_PER_BLOCK = builder
			.comment("Target resolution in pixels per world block when rasterizing contraptions.")
			.defineInRange("pixelsPerBlock", 4, 1, 8);

		MAX_TEXTURE_SIZE = builder
			.comment("Maximum width/height in pixels for any single contraption overlay texture.")
			.defineInRange("maxTextureSize", 512, 64, 1024);

		BLOCK_RESCAN_INTERVAL_TICKS = builder
			.comment("Fallback interval in ticks for rescanning block changes in case a mutation bypassed hooks.")
			.defineInRange("blockRescanIntervalTicks", 100, 10, 600);
		builder.pop();

		builder.push("visuals");
		OPACITY = builder
			.comment("Opacity of contraption overlays on JourneyMap (0.1 to 1.0).")
			.defineInRange("opacity", 1.0, 0.1, 1.0);

		HEIGHT_SHADING = builder
			.comment("Apply subtle topographic elevation shading to contraption top-down renders.")
			.define("heightShading", true);

		REQUIRE_FRUSTUM_VISIBLE = builder
			.comment("If true, hide contraptions unless at least one section is currently in the camera frustum. If false, show all contraptions currently loaded/rendered by the client.")
			.define("requireFrustumVisible", false);
		builder.pop();

		builder.push("thresholds");
		POSE_POSITION_EPSILON = builder
			.comment("Minimum world-space movement (in blocks) required to trigger re-rasterization.")
			.defineInRange("posePositionEpsilon", 0.08, 0.01, 2.0);

		POSE_ROTATION_EPSILON_DEG = builder
			.comment("Minimum angular rotation change (in degrees) required to trigger re-rasterization.")
			.defineInRange("poseRotationEpsilonDeg", 0.5, 0.05, 15.0);
		builder.pop();

		SPEC = builder.build();
	}

	public static boolean isFullscreenEnabled() {
		return ENABLED.get() && AeroCartographyJMOptions.isShowOnFullscreen();
	}

	public static boolean isMinimapEnabled() {
		return ENABLED.get() && AeroCartographyJMOptions.isShowOnMinimap();
	}

	public static void setShowOnFullscreen(boolean enabled) {
		AeroCartographyJMOptions.setShowOnFullscreen(enabled);
		if (enabled && !ENABLED.get()) {
			ENABLED.set(true);
			saveQuietly();
		}
	}

	public static void setShowOnMinimap(boolean enabled) {
		AeroCartographyJMOptions.setShowOnMinimap(enabled);
		if (enabled && !ENABLED.get()) {
			ENABLED.set(true);
			saveQuietly();
		}
	}

	public static boolean isShowFullscreenLabels() {
		return AeroCartographyJMOptions.isShowFullscreenLabels();
	}

	public static boolean isShowMinimapLabels() {
		return AeroCartographyJMOptions.isShowMinimapLabels();
	}

	public static void setShowFullscreenLabels(boolean show) {
		AeroCartographyJMOptions.setShowFullscreenLabels(show);
	}

	public static void setShowMinimapLabels(boolean show) {
		AeroCartographyJMOptions.setShowMinimapLabels(show);
	}

	private static void saveQuietly() {
		try {
			if (SPEC.isLoaded()) {
				SPEC.save();
			}
		} catch (Throwable ignored) {
		}
	}

	private AeroCartographyConfig() {
	}
}
