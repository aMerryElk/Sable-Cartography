package com.aerocartography;

import com.aerocartography.config.AeroCartographyConfig;
import com.aerocartography.journeymap.JourneyMapBridge;
import com.aerocartography.sable.SableSubLevelTracker;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.neoforge.event.ForgeSableSubLevelContainerReadyEvent;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = AeroCartography.MOD_ID, dist = Dist.CLIENT)
public final class AeroCartography {

	public static final String MOD_ID = "aerocartography";
	private static final Logger LOGGER = LoggerFactory.getLogger(AeroCartography.class);

	private static final JourneyMapBridge JOURNEYMAP_BRIDGE = new JourneyMapBridge();
	private static final SableSubLevelTracker TRACKER = new SableSubLevelTracker();

	public AeroCartography(IEventBus modEventBus, ModContainer modContainer) {
		modContainer.registerConfig(ModConfig.Type.CLIENT, AeroCartographyConfig.SPEC);
		modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

		modEventBus.addListener(this::onRegisterClientReloadListeners);

		NeoForge.EVENT_BUS.addListener(this::onClientTickPost);
		NeoForge.EVENT_BUS.addListener(this::onLevelUnload);
		NeoForge.EVENT_BUS.addListener(this::onClientLogout);
		NeoForge.EVENT_BUS.addListener(this::onSubLevelContainerReady);
		NeoForge.EVENT_BUS.addListener(this::onChunkLoad);

		LOGGER.info("Aero Cartography initialized");
	}

	public static JourneyMapBridge getJourneyMapBridge() {
		return JOURNEYMAP_BRIDGE;
	}

	public static SableSubLevelTracker getTracker() {
		return TRACKER;
	}

	public static void onDisplaySettingsChanged() {
		boolean showFullscreen = AeroCartographyConfig.isFullscreenEnabled();
		boolean showMinimap = AeroCartographyConfig.isMinimapEnabled();
		boolean showFullscreenLabels = AeroCartographyConfig.isShowFullscreenLabels();
		boolean showMinimapLabels = AeroCartographyConfig.isShowMinimapLabels();
		JOURNEYMAP_BRIDGE.applyDisplaySettings(
			showFullscreen,
			showMinimap,
			showFullscreenLabels,
			showMinimapLabels
		);
		if (showFullscreen || showMinimap) {
			TRACKER.requestFullRefresh();
		}
	}

	private void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
		event.registerReloadListener((ResourceManagerReloadListener) resourceManager -> TRACKER.onResourceReload());
	}

	private void onClientTickPost(ClientTickEvent.Post event) {
		Minecraft mc = Minecraft.getInstance();
		TRACKER.onClientTick(mc.level, JOURNEYMAP_BRIDGE);
	}

	private void onLevelUnload(LevelEvent.Unload event) {
		if (event.getLevel().isClientSide()) {
			TRACKER.clearAll(JOURNEYMAP_BRIDGE);
		}
	}

	private void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
		TRACKER.clearAll(JOURNEYMAP_BRIDGE);
	}

	private void onSubLevelContainerReady(ForgeSableSubLevelContainerReadyEvent event) {
		if (!event.getLevel().isClientSide()) {
			return;
		}
		event.getContainer().addObserver(new SubLevelObserver() {
			@Override
			public void onSubLevelAdded(SubLevel subLevel) {
				TRACKER.markSubLevelDirty(subLevel.getUniqueId());
			}

			@Override
			public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
				TRACKER.onSubLevelRemoved(subLevel.getUniqueId(), JOURNEYMAP_BRIDGE);
			}
		});
	}

	private void onChunkLoad(ChunkEvent.Load event) {
		if (!(event.getLevel() instanceof ClientLevel clientLevel)) {
			return;
		}
		ClientSubLevelContainer container = SubLevelContainer.getContainer(clientLevel);
		if (container == null) {
			return;
		}
		ChunkPos chunkPos = event.getChunk().getPos();
		if (!container.inBounds(chunkPos)) {
			return;
		}
		LevelPlot plot = container.getPlot(chunkPos);
		if (plot != null && plot.getSubLevel() != null) {
			TRACKER.markSubLevelDirty(plot.getSubLevel().getUniqueId());
		}
	}
}
