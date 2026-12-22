package com.aerocartography.sable;

import com.aerocartography.config.AeroCartographyConfig;
import com.aerocartography.journeymap.JourneyMapBridge;
import com.aerocartography.render.BlockColorSampler;
import com.aerocartography.render.PoseSnapshot;
import com.aerocartography.render.TopDownRasterizer;
import com.aerocartography.render.VoxelSurface;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.ClientLevelPlot;
import dev.ryanhcode.sable.sublevel.render.SubLevelRenderData;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Matrix4d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks all client-rendered Sable sublevels (including Create Aeronautics airships/contraptions),
 * keeps their exposed-block snapshots fresh, and pushes real-time top-down renders to JourneyMap.
 */
public final class SableSubLevelTracker {

	private static final Logger LOGGER = LoggerFactory.getLogger(SableSubLevelTracker.class);

	private final BlockColorSampler colorSampler = new BlockColorSampler();
	private final Map<UUID, TrackedSubLevel> tracked = new HashMap<>();
	private final Set<UUID> dirtySubLevels = ConcurrentHashMap.newKeySet();
	private final Matrix4d scratchMatrix = new Matrix4d();

	private ResourceKey<Level> lastDimension;
	private long clientTickCounter;
	private volatile boolean fullRefreshRequested;

	private static final class TrackedSubLevel {
		VoxelSurface surface = VoxelSurface.EMPTY;
		PoseSnapshot lastRenderedPose;
		long lastScanTick = Long.MIN_VALUE;
		long lastRenderTick = Long.MIN_VALUE;
		boolean overlayVisible;
		ResourceKey<Level> lastOverlayDimension;
		int lastPixelsPerBlock;
		int lastMaxTextureSize;
		boolean lastHeightShading;
		float lastOpacity;
		boolean lastShowFullscreenLabels;
		boolean lastShowMinimapLabels;
		boolean lastShowOnFullscreen;
		boolean lastShowOnMinimap;
	}

	public void markSubLevelDirty(UUID subLevelId) {
		if (subLevelId != null) {
			dirtySubLevels.add(subLevelId);
		}
	}

	public void onSubLevelRemoved(UUID subLevelId, JourneyMapBridge bridge) {
		if (subLevelId == null) {
			return;
		}
		dirtySubLevels.remove(subLevelId);
		TrackedSubLevel removed = tracked.remove(subLevelId);
		if (removed != null && removed.overlayVisible) {
			bridge.removeOverlay(subLevelId);
		}
	}

	public void requestFullRefresh() {
		fullRefreshRequested = true;
	}

	public void onResourceReload() {
		colorSampler.clearCache();
		fullRefreshRequested = true;
	}

	public void clearStateOnly() {
		tracked.clear();
		dirtySubLevels.clear();
		lastDimension = null;
		fullRefreshRequested = false;
	}

	public void clearAll(JourneyMapBridge bridge) {
		clearStateOnly();
		bridge.clearAll();
	}

	public void onClientTick(ClientLevel level, JourneyMapBridge bridge) {
		clientTickCounter++;

		boolean showOnFullscreen = AeroCartographyConfig.isFullscreenEnabled();
		boolean showOnMinimap = AeroCartographyConfig.isMinimapEnabled();
		if (level == null || (!showOnFullscreen && !showOnMinimap)) {
			if (!tracked.isEmpty() || bridge.activeOverlayCount() > 0) {
				clearAll(bridge);
			}
			return;
		}

		if (!bridge.isReady()) {
			return;
		}

		ResourceKey<Level> dimension = level.dimension();
		if (lastDimension != null && !lastDimension.equals(dimension)) {
			clearAll(bridge);
		}
		lastDimension = dimension;

		ClientSubLevelContainer container;
		try {
			container = SubLevelContainer.getContainer(level);
		} catch (Throwable t) {
			LOGGER.debug("Unable to fetch Sable ClientSubLevelContainer for {}", dimension.location(), t);
			return;
		}

		if (container == null) {
			if (!tracked.isEmpty()) {
				clearAll(bridge);
			}
			return;
		}

		boolean requireFrustum = AeroCartographyConfig.REQUIRE_FRUSTUM_VISIBLE.get();
		int updateInterval = AeroCartographyConfig.UPDATE_INTERVAL_TICKS.get();
		int rescanInterval = AeroCartographyConfig.BLOCK_RESCAN_INTERVAL_TICKS.get();
		int pixelsPerBlock = AeroCartographyConfig.PIXELS_PER_BLOCK.get();
		int maxTextureSize = AeroCartographyConfig.MAX_TEXTURE_SIZE.get();
		boolean heightShading = AeroCartographyConfig.HEIGHT_SHADING.get();
		float opacity = AeroCartographyConfig.OPACITY.get().floatValue();
		boolean showFullscreenLabels = AeroCartographyConfig.isShowFullscreenLabels();
		boolean showMinimapLabels = AeroCartographyConfig.isShowMinimapLabels();
		double posEpsilon = AeroCartographyConfig.POSE_POSITION_EPSILON.get();
		double rotEpsilonDeg = AeroCartographyConfig.POSE_ROTATION_EPSILON_DEG.get();

		boolean paletteChanged = colorSampler.checkPaletteChanged();
		boolean forceRefresh = fullRefreshRequested || paletteChanged;
		fullRefreshRequested = false;
		List<? extends SubLevel> allSubLevels = container.getAllSubLevels();
		Set<UUID> activeRenderedIds = new HashSet<>();

		for (SubLevel raw : allSubLevels) {
			if (!(raw instanceof ClientSubLevel subLevel)) {
				continue;
			}
			if (!isClientRendered(subLevel, requireFrustum)) {
				continue;
			}

			UUID id = subLevel.getUniqueId();
			if (id == null) {
				continue;
			}
			activeRenderedIds.add(id);

			TrackedSubLevel entry = tracked.computeIfAbsent(id, k -> new TrackedSubLevel());
			boolean dirty = dirtySubLevels.remove(id)
				|| forceRefresh
				|| entry.lastScanTick == Long.MIN_VALUE
				|| (clientTickCounter - entry.lastScanTick) >= rescanInterval;

			boolean surfaceUpdated = false;
			if (dirty) {
				entry.surface = SubLevelScanner.scan(subLevel, colorSampler);
				entry.lastScanTick = clientTickCounter;
				surfaceUpdated = true;
			}

			if (entry.surface.isEmpty()) {
				if (entry.overlayVisible) {
					bridge.removeOverlay(id);
					entry.overlayVisible = false;
				}
				continue;
			}

			Pose3dc pose = subLevel.renderPose();
			if (pose == null) {
				pose = subLevel.logicalPose();
			}
			if (pose == null) {
				continue;
			}

			PoseSnapshot currentPose = PoseSnapshot.of(
				pose.position(),
				pose.orientation(),
				pose.scale(),
				pose.rotationPoint()
			);

			boolean visualsChanged = !entry.overlayVisible
				|| !dimension.equals(entry.lastOverlayDimension)
				|| entry.lastPixelsPerBlock != pixelsPerBlock
				|| entry.lastMaxTextureSize != maxTextureSize
				|| entry.lastHeightShading != heightShading
				|| Math.abs(entry.lastOpacity - opacity) > 1e-3f
				|| entry.lastShowFullscreenLabels != showFullscreenLabels
				|| entry.lastShowMinimapLabels != showMinimapLabels
				|| entry.lastShowOnFullscreen != showOnFullscreen
				|| entry.lastShowOnMinimap != showOnMinimap;

			boolean intervalElapsed = (clientTickCounter - entry.lastRenderTick) >= updateInterval;
			boolean poseMoved = currentPose.differsSignificantlyFrom(entry.lastRenderedPose, posEpsilon, rotEpsilonDeg);

			boolean shouldRasterize = surfaceUpdated || visualsChanged || (intervalElapsed && poseMoved);
			if (!shouldRasterize) {
				continue;
			}

			pose.bakeIntoMatrix(scratchMatrix);
			TopDownRasterizer.RasterResult raster = TopDownRasterizer.rasterize(
				entry.surface,
				scratchMatrix,
				pixelsPerBlock,
				maxTextureSize,
				heightShading
			);

			if (raster == null) {
				if (entry.overlayVisible) {
					bridge.removeOverlay(id);
					entry.overlayVisible = false;
				}
				continue;
			}

			bridge.updateOverlay(
				id,
				subLevel.getName(),
				dimension,
				raster,
				opacity,
				showOnFullscreen,
				showOnMinimap,
				showFullscreenLabels,
				showMinimapLabels
			);
			entry.lastRenderedPose = currentPose;
			entry.lastRenderTick = clientTickCounter;
			entry.overlayVisible = true;
			entry.lastOverlayDimension = dimension;
			entry.lastPixelsPerBlock = pixelsPerBlock;
			entry.lastMaxTextureSize = maxTextureSize;
			entry.lastHeightShading = heightShading;
			entry.lastOpacity = opacity;
			entry.lastShowFullscreenLabels = showFullscreenLabels;
			entry.lastShowMinimapLabels = showMinimapLabels;
			entry.lastShowOnFullscreen = showOnFullscreen;
			entry.lastShowOnMinimap = showOnMinimap;
		}

		// Remove overlays for contraptions no longer rendered by the client.
		Iterator<Map.Entry<UUID, TrackedSubLevel>> it = tracked.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, TrackedSubLevel> pair = it.next();
			if (!activeRenderedIds.contains(pair.getKey())) {
				if (pair.getValue().overlayVisible) {
					bridge.removeOverlay(pair.getKey());
				}
				dirtySubLevels.remove(pair.getKey());
				it.remove();
			}
		}
	}

	private static boolean isClientRendered(ClientSubLevel subLevel, boolean requireFrustumVisible) {
		if (subLevel.isRemoved() || !subLevel.isFinalized()) {
			return false;
		}
		SubLevelRenderData renderData = subLevel.getRenderData();
		if (renderData == null) {
			return false;
		}
		ClientLevelPlot plot = subLevel.getPlot();
		if (plot == null || plot.getLoadedChunks().isEmpty()) {
			return false;
		}
		if (requireFrustumVisible && renderData.getVisibleSectionCount() <= 0) {
			return false;
		}
		return true;
	}
}
