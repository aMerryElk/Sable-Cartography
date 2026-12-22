package com.aerocartography.journeymap;

import com.aerocartography.AeroCartography;
import com.aerocartography.config.AeroCartographyConfig;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.client.event.MappingEvent;
import journeymap.api.v2.client.fullscreen.ThemeButtonDisplay;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.event.ClientEventRegistry;
import journeymap.api.v2.common.event.FullscreenEventRegistry;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


@JourneyMapPlugin(apiVersion = "2.0.0")
public final class AeroCartographyJMPlugin implements IClientPlugin {

	private static final Logger LOGGER = LoggerFactory.getLogger(AeroCartographyJMPlugin.class);
	private static final ResourceLocation OVERLAY_BUTTON_ICON = ResourceLocation.fromNamespaceAndPath(
		AeroCartography.MOD_ID,
		"textures/gui/contraption_overlay_icon.png"
	);

	public AeroCartographyJMPlugin() {
	}

	@Override
	public String getModId() {
		return AeroCartography.MOD_ID;
	}

	@Override
	public void initialize(IClientAPI jmClientApi) {
		LOGGER.info("Initializing Aero Cartography JourneyMap plugin");
		JourneyMapBridge bridge = AeroCartography.getJourneyMapBridge();
		bridge.attachApi(jmClientApi);

		ClientEventRegistry.OPTIONS_REGISTRY_EVENT.subscribe(AeroCartography.MOD_ID, event ->
			AeroCartographyJMOptions.register()
		);

		ClientEventRegistry.MAPPING_EVENT.subscribe(AeroCartography.MOD_ID, event -> {
			if (event.getStage() == MappingEvent.Stage.MAPPING_STARTED) {
				bridge.setMappingActive(true);
				AeroCartography.getTracker().requestFullRefresh();
			} else if (event.getStage() == MappingEvent.Stage.MAPPING_STOPPED) {
				bridge.setMappingActive(false);
				AeroCartography.getTracker().clearStateOnly();
			}
		});

		FullscreenEventRegistry.ADDON_BUTTON_DISPLAY_EVENT.subscribe(AeroCartography.MOD_ID, event -> {
			ThemeButtonDisplay buttonDisplay = event.getThemeButtonDisplay();
			buttonDisplay.addThemeToggleButton(
				"aerocartography.jm.button.contraptions.on",
				"aerocartography.jm.button.contraptions.off",
				OVERLAY_BUTTON_ICON,
				AeroCartographyConfig.isFullscreenEnabled(),
				button -> {
					boolean next = !AeroCartographyConfig.isFullscreenEnabled();
					AeroCartographyConfig.setShowOnFullscreen(next);
					button.setToggled(next);
					AeroCartography.onDisplaySettingsChanged();
				}
			);
		});
	}
}
