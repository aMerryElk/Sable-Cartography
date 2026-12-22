package com.aerocartography.journeymap;

import com.aerocartography.AeroCartography;
import com.aerocartography.render.TopDownRasterizer;
import com.mojang.blaze3d.platform.NativeImage;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.Context;
import journeymap.api.v2.client.display.ImageOverlay;
import journeymap.api.v2.client.model.MapImage;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages JourneyMap {@link ImageOverlay} instances for rendered Sable contraptions.
 * Reuses a stable {@link ImageOverlay} per contraption UUID and swaps its {@link MapImage}
 * in place so JourneyMap atomically updates its GPU texture lease without flicker or leaks.
 */
public final class JourneyMapBridge {

	private static final Logger LOGGER = LoggerFactory.getLogger(JourneyMapBridge.class);
	private static final int OVERLAY_DISPLAY_ORDER = 2000;

	private final Map<UUID, ImageOverlay> activeOverlays = new ConcurrentHashMap<>();
	private final Map<UUID, String> overlayNames = new ConcurrentHashMap<>();
	private volatile IClientAPI clientApi;
	private volatile boolean mappingActive;
	private boolean loggedErrorOnce;

	public void attachApi(IClientAPI api) {
		this.clientApi = api;
		this.loggedErrorOnce = false;
	}

	public void setMappingActive(boolean active) {
		this.mappingActive = active;
		if (!active) {
			clearAll();
		}
	}

	public boolean isReady() {
		return clientApi != null && mappingActive;
	}

	public void updateOverlay(
		UUID subLevelId,
		@Nullable String displayName,
		ResourceKey<Level> dimension,
		TopDownRasterizer.RasterResult raster,
		float opacity,
		boolean showOnFullscreen,
		boolean showOnMinimap,
		boolean showFullscreenLabels,
		boolean showMinimapLabels
	) {
		IClientAPI api = this.clientApi;
		if (api == null || !mappingActive || raster == null) {
			return;
		}

		Context.UI[] activeUIs = computeActiveUIs(showOnFullscreen, showOnMinimap);
		if (activeUIs.length == 0) {
			removeOverlay(subLevelId);
			return;
		}
		NativeImage nativeImage = new NativeImage(NativeImage.Format.RGBA, raster.width(), raster.height(), false);
		int[] pixels = raster.abgrPixels();
		int width = raster.width();
		int height = raster.height();
		for (int z = 0; z < height; z++) {
			int rowOffset = z * width;
			for (int x = 0; x < width; x++) {
				nativeImage.setPixelRGBA(x, z, pixels[rowOffset + x]);
			}
		}

		MapImage mapImage = new MapImage(nativeImage)
			.setOpacity(Math.max(0.1f, Math.min(1.0f, opacity)))
			.setBlur(false);

		BlockPos nw = new BlockPos(raster.nwBlockX(), 0, raster.nwBlockZ());
		BlockPos se = new BlockPos(raster.seBlockX(), 0, raster.seBlockZ());

		String groupName = Component.translatable("aerocartography.overlay.group").getString();
		String title = formatLabel(subLevelId, displayName);
		ImageOverlay overlay = activeOverlays.get(subLevelId);
		boolean isNew = (overlay == null);
		if (isNew) {
			overlay = new ImageOverlay(AeroCartography.MOD_ID, nw, se, mapImage);
			overlay.setOverlayGroupName(groupName);
			overlay.setDisplayOrder(OVERLAY_DISPLAY_ORDER);
			overlay.setActiveMapTypes(Context.MapType.all());
		} else {
			overlay.setNorthWestPoint(nw);
			overlay.setSouthEastPoint(se);
			overlay.setImage(mapImage);
		}

		overlay.setDimension(dimension);
		overlay.setTitle(title);
		applyOverlayVisibilityAndLabel(
			overlay,
			title,
			activeUIs,
			showOnFullscreen,
			showOnMinimap,
			showFullscreenLabels,
			showMinimapLabels
		);
		overlay.flagForRerender();

		try {
			api.show(overlay);
			overlayNames.put(subLevelId, title);
			if (isNew) {
				activeOverlays.put(subLevelId, overlay);
			}
		} catch (Throwable t) {
			// If JourneyMap rejected the overlay before taking ownership, release native memory.
			try {
				nativeImage.close();
			} catch (Throwable ignored) {
			}
			if (!loggedErrorOnce) {
				loggedErrorOnce = true;
				LOGGER.warn("Failed to push contraption overlay {} to JourneyMap", subLevelId, t);
			}
		}
	}

	public void applyDisplaySettings(
		boolean showOnFullscreen,
		boolean showOnMinimap,
		boolean showFullscreenLabels,
		boolean showMinimapLabels
	) {
		IClientAPI api = this.clientApi;
		if (api == null || !mappingActive) {
			return;
		}
		Context.UI[] activeUIs = computeActiveUIs(showOnFullscreen, showOnMinimap);
		if (activeUIs.length == 0) {
			clearAll();
			return;
		}
		for (Map.Entry<UUID, ImageOverlay> entry : activeOverlays.entrySet()) {
			ImageOverlay overlay = entry.getValue();
			String title = overlayNames.getOrDefault(entry.getKey(), overlay.getTitle());
			applyOverlayVisibilityAndLabel(
				overlay,
				title,
				activeUIs,
				showOnFullscreen,
				showOnMinimap,
				showFullscreenLabels,
				showMinimapLabels
			);
			overlay.flagForRerender();
			try {
				api.show(overlay);
			} catch (Throwable t) {
				LOGGER.debug("Failed to update display settings for overlay {}", entry.getKey(), t);
			}
		}
	}

	private static void applyOverlayVisibilityAndLabel(
		ImageOverlay overlay,
		String title,
		Context.UI[] activeUIs,
		boolean showOnFullscreen,
		boolean showOnMinimap,
		boolean showFullscreenLabels,
		boolean showMinimapLabels
	) {
		// Overlay.setActiveUIs also resets TextProperties.activeUIs, so configure text UIs afterward.
		overlay.setActiveUIs(activeUIs);
		Context.UI[] labelUIs = computeActiveUIs(
			showOnFullscreen && showFullscreenLabels,
			showOnMinimap && showMinimapLabels
		);
		if (labelUIs.length > 0) {
			overlay.setLabel(title);
			overlay.getTextProperties().setActiveUIs(labelUIs);
		} else {
			overlay.setLabel(null);
			overlay.getTextProperties().setActiveUIs(activeUIs);
		}
	}

	public void removeOverlay(UUID subLevelId) {
		ImageOverlay overlay = activeOverlays.remove(subLevelId);
		overlayNames.remove(subLevelId);
		IClientAPI api = this.clientApi;
		if (overlay != null && api != null) {
			try {
				api.remove(overlay);
			} catch (Throwable t) {
				LOGGER.debug("Failed to remove contraption overlay {}", subLevelId, t);
			}
		}
	}

	public void clearAll() {
		activeOverlays.clear();
		overlayNames.clear();
		IClientAPI api = this.clientApi;
		if (api != null) {
			try {
				api.removeAll(AeroCartography.MOD_ID);
			} catch (Throwable t) {
				LOGGER.debug("Failed to clear Aero Cartography overlays from JourneyMap", t);
			}
		}
	}

	private static Context.UI[] computeActiveUIs(boolean showOnFullscreen, boolean showOnMinimap) {
		if (showOnFullscreen && showOnMinimap) {
			return Context.UI.all();
		}
		if (showOnFullscreen) {
			return new Context.UI[]{Context.UI.Fullscreen, Context.UI.Webmap};
		}
		if (showOnMinimap) {
			return new Context.UI[]{Context.UI.Minimap};
		}
		return new Context.UI[0];
	}

	public int activeOverlayCount() {
		return activeOverlays.size();
	}

	private static String formatLabel(UUID subLevelId, @Nullable String displayName) {
		if (displayName != null && !displayName.isBlank()) {
			return displayName;
		}
		String fallback = Component.translatable("aerocartography.overlay.unnamed").getString();
		return fallback + " #" + subLevelId.toString().substring(0, 6);
	}
}
