package com.aerocartography.journeymap;

import com.aerocartography.AeroCartography;
import journeymap.api.client.impl.OptionsDisplayFactory;
import journeymap.api.v2.client.option.BooleanOption;
import journeymap.api.v2.client.option.OptionCategory;
import journeymap.client.properties.AddonProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


@SuppressWarnings({"removal"})
public final class AeroCartographyJMOptions {

	private static final Logger LOGGER = LoggerFactory.getLogger(AeroCartographyJMOptions.class);

	private static final boolean DEFAULT_SHOW_ON_FULLSCREEN = true;
	private static final boolean DEFAULT_SHOW_FULLSCREEN_LABELS = false;
	private static final boolean DEFAULT_SHOW_ON_MINIMAP = true;
	private static final boolean DEFAULT_SHOW_MINIMAP_LABELS = false;

	private static volatile boolean registered = false;
	private static BooleanOption showOnFullscreen;
	private static BooleanOption showFullscreenLabels;
	private static BooleanOption showOnMinimap;
	private static BooleanOption showMinimapLabels;

	private AeroCartographyJMOptions() {
	}

	public static void register() {
		if (registered) {
			return;
		}
		registered = true;

		OptionCategory category = new OptionCategory(
			AeroCartography.MOD_ID,
			"aerocartography.jm.options.category"
		);

		showOnFullscreen = new BooleanOption(
			category,
			"showOnFullscreen",
			"aerocartography.jm.option.show_on_fullscreen",
			DEFAULT_SHOW_ON_FULLSCREEN
		);
		showOnFullscreen.setSortOrder(1);

		showFullscreenLabels = new BooleanOption(
			category,
			"showFullscreenLabels",
			"aerocartography.jm.option.show_fullscreen_labels",
			DEFAULT_SHOW_FULLSCREEN_LABELS
		);
		showFullscreenLabels.setSortOrder(2);

		showOnMinimap = new BooleanOption(
			category,
			"showOnMinimap",
			"aerocartography.jm.option.show_on_minimap",
			DEFAULT_SHOW_ON_MINIMAP
		);
		showOnMinimap.setSortOrder(3);

		showMinimapLabels = new BooleanOption(
			category,
			"showMinimapLabels",
			"aerocartography.jm.option.show_minimap_labels",
			DEFAULT_SHOW_MINIMAP_LABELS
		);
		showMinimapLabels.setSortOrder(4);

		LOGGER.info("Registered Aero Cartography JourneyMap addon options");
	}

	public static boolean isShowOnFullscreen() {
		return getOrDefault(showOnFullscreen, DEFAULT_SHOW_ON_FULLSCREEN);
	}

	public static boolean isShowFullscreenLabels() {
		return getOrDefault(showFullscreenLabels, DEFAULT_SHOW_FULLSCREEN_LABELS);
	}

	public static boolean isShowOnMinimap() {
		return getOrDefault(showOnMinimap, DEFAULT_SHOW_ON_MINIMAP);
	}

	public static boolean isShowMinimapLabels() {
		return getOrDefault(showMinimapLabels, DEFAULT_SHOW_MINIMAP_LABELS);
	}

	public static void setShowOnFullscreen(boolean value) {
		setAndSave(showOnFullscreen, value);
	}

	public static void setShowFullscreenLabels(boolean value) {
		setAndSave(showFullscreenLabels, value);
	}

	public static void setShowOnMinimap(boolean value) {
		setAndSave(showOnMinimap, value);
	}

	public static void setShowMinimapLabels(boolean value) {
		setAndSave(showMinimapLabels, value);
	}

	private static boolean getOrDefault(BooleanOption option, boolean fallback) {
		if (option == null) {
			return fallback;
		}
		try {
			Boolean value = option.get();
			return value != null ? value : fallback;
		} catch (NullPointerException ignored) {
			// Option config field is injected by JourneyMap after OptionsRegistryEvent completes.
			return fallback;
		}
	}

	private static void setAndSave(BooleanOption option, boolean value) {
		if (option == null) {
			return;
		}
		try {
			option.set(value);
			AddonProperties props = OptionsDisplayFactory.PROPERTIES_REGISTRY.get(AeroCartography.MOD_ID);
			if (props != null) {
				props.save();
			}
		} catch (Throwable t) {
			LOGGER.debug("Unable to persist JourneyMap addon option {}", option.getFieldName(), t);
		}
	}
}
