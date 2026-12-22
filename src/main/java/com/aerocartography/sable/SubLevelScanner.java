package com.aerocartography.sable;

import com.aerocartography.render.BlockColorSampler;
import com.aerocartography.render.VoxelSurface;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.plot.ClientLevelPlot;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.Collection;

/**
 * Extracts a compact {@link VoxelSurface} of exposed visible blocks from a {@link ClientSubLevel}.
 * Uses direct {@link LevelChunkSection} iteration and 6-neighbor solid-cube culling so solid hulls
 * produce minimal voxel counts for real-time top-down projection.
 */
public final class SubLevelScanner {

	private SubLevelScanner() {
	}

	public static VoxelSurface scan(ClientSubLevel subLevel, BlockColorSampler colorSampler) {
		ClientLevelPlot plot = subLevel.getPlot();
		if (plot == null) {
			return VoxelSurface.EMPTY;
		}
		Collection<PlotChunkHolder> holders = plot.getLoadedChunks();
		if (holders == null || holders.isEmpty()) {
			return VoxelSurface.EMPTY;
		}

		ClientLevel level = subLevel.getLevel();
		VoxelSurface.Builder builder = VoxelSurface.builder(Math.max(64, holders.size() * 128));
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos neighborCursor = new BlockPos.MutableBlockPos();

		for (PlotChunkHolder holder : holders) {
			if (holder == null) {
				continue;
			}
			LevelChunk chunk = holder.getChunk();
			if (chunk == null) {
				continue;
			}

			ChunkPos chunkPos = chunk.getPos();
			int chunkMinX = chunkPos.getMinBlockX();
			int chunkMinZ = chunkPos.getMinBlockZ();
			LevelChunkSection[] sections = chunk.getSections();
			int minSectionY = chunk.getMinSection();

			LevelChunk chunkPosX = plot.getChunk(new ChunkPos(chunkPos.x + 1, chunkPos.z));
			LevelChunk chunkNegX = plot.getChunk(new ChunkPos(chunkPos.x - 1, chunkPos.z));
			LevelChunk chunkPosZ = plot.getChunk(new ChunkPos(chunkPos.x, chunkPos.z + 1));
			LevelChunk chunkNegZ = plot.getChunk(new ChunkPos(chunkPos.x, chunkPos.z - 1));

			for (int sectionIdx = 0; sectionIdx < sections.length; sectionIdx++) {
				LevelChunkSection section = sections[sectionIdx];
				if (section == null || section.hasOnlyAir()) {
					continue;
				}

				int sectionBaseY = (minSectionY + sectionIdx) << 4;
				LevelChunkSection sectionAbove = (sectionIdx + 1 < sections.length) ? sections[sectionIdx + 1] : null;
				LevelChunkSection sectionBelow = (sectionIdx - 1 >= 0) ? sections[sectionIdx - 1] : null;

				for (int ly = 0; ly < 16; ly++) {
					int by = sectionBaseY + ly;
					for (int lz = 0; lz < 16; lz++) {
						int bz = chunkMinZ + lz;
						for (int lx = 0; lx < 16; lx++) {
							BlockState state = section.getBlockState(lx, ly, lz);
							if (!isRenderable(state)) {
								continue;
							}

							int bx = chunkMinX + lx;
							cursor.set(bx, by, bz);

							int faceMask = computeExposedFaces(
								level,
								neighborCursor,
								section, sectionAbove, sectionBelow,
								chunkPosX, chunkNegX, chunkPosZ, chunkNegZ,
								sectionIdx, lx, ly, lz,
								bx, by, bz,
								state
							);
							if (faceMask == 0) {
								continue;
							}

							BlockColorSampler.SampledColor color = colorSampler.sample(level, cursor, state);
							builder.add(bx, by, bz, faceMask, color.topRgb(), color.sideRgb(), color.alpha());
						}
					}
				}
			}
		}

		return builder.build();
	}

	private static boolean isRenderable(BlockState state) {
		if (state.isAir()) {
			return false;
		}
		if (!state.getFluidState().isEmpty()) {
			return true;
		}
		return state.getRenderShape() != RenderShape.INVISIBLE;
	}

	private static int computeExposedFaces(
		ClientLevel level,
		BlockPos.MutableBlockPos neighborPos,
		LevelChunkSection section,
		LevelChunkSection sectionAbove,
		LevelChunkSection sectionBelow,
		LevelChunk chunkPosX,
		LevelChunk chunkNegX,
		LevelChunk chunkPosZ,
		LevelChunk chunkNegZ,
		int sectionIdx,
		int lx, int ly, int lz,
		int bx, int by, int bz,
		BlockState selfState
	) {
		int mask = 0;

		// +Y
		BlockState up = (ly < 15)
			? section.getBlockState(lx, ly + 1, lz)
			: (sectionAbove != null && !sectionAbove.hasOnlyAir() ? sectionAbove.getBlockState(lx, 0, lz) : null);
		if (!occludesNeighbor(level, neighborPos.set(bx, by + 1, bz), selfState, up)) {
			mask |= VoxelSurface.FACE_POS_Y;
		}

		// -Y
		BlockState down = (ly > 0)
			? section.getBlockState(lx, ly - 1, lz)
			: (sectionBelow != null && !sectionBelow.hasOnlyAir() ? sectionBelow.getBlockState(lx, 15, lz) : null);
		if (!occludesNeighbor(level, neighborPos.set(bx, by - 1, bz), selfState, down)) {
			mask |= VoxelSurface.FACE_NEG_Y;
		}

		// +X
		BlockState posX = (lx < 15)
			? section.getBlockState(lx + 1, ly, lz)
			: getCrossChunkState(chunkPosX, sectionIdx, 0, ly, lz);
		if (!occludesNeighbor(level, neighborPos.set(bx + 1, by, bz), selfState, posX)) {
			mask |= VoxelSurface.FACE_POS_X;
		}

		// -X
		BlockState negX = (lx > 0)
			? section.getBlockState(lx - 1, ly, lz)
			: getCrossChunkState(chunkNegX, sectionIdx, 15, ly, lz);
		if (!occludesNeighbor(level, neighborPos.set(bx - 1, by, bz), selfState, negX)) {
			mask |= VoxelSurface.FACE_NEG_X;
		}

		// +Z
		BlockState posZ = (lz < 15)
			? section.getBlockState(lx, ly, lz + 1)
			: getCrossChunkState(chunkPosZ, sectionIdx, lx, ly, 0);
		if (!occludesNeighbor(level, neighborPos.set(bx, by, bz + 1), selfState, posZ)) {
			mask |= VoxelSurface.FACE_POS_Z;
		}

		// -Z
		BlockState negZ = (lz > 0)
			? section.getBlockState(lx, ly, lz - 1)
			: getCrossChunkState(chunkNegZ, sectionIdx, lx, ly, 15);
		if (!occludesNeighbor(level, neighborPos.set(bx, by, bz - 1), selfState, negZ)) {
			mask |= VoxelSurface.FACE_NEG_Z;
		}

		return mask;
	}

	private static BlockState getCrossChunkState(LevelChunk chunk, int sectionIdx, int lx, int ly, int lz) {
		if (chunk == null) {
			return null;
		}
		LevelChunkSection[] sections = chunk.getSections();
		if (sectionIdx < 0 || sectionIdx >= sections.length) {
			return null;
		}
		LevelChunkSection neighborSection = sections[sectionIdx];
		if (neighborSection == null || neighborSection.hasOnlyAir()) {
			return null;
		}
		return neighborSection.getBlockState(lx, ly, lz);
	}

	private static boolean occludesNeighbor(ClientLevel level, BlockPos pos, BlockState selfState, BlockState neighbor) {
		if (neighbor == null || neighbor.isAir()) {
			return false;
		}
		if (neighbor.canOcclude() && neighbor.isSolidRender(level, pos)) {
			return true;
		}
		// Hide internal shared faces between identical translucent/fluid blocks (e.g. glass panels, water volumes).
		return !selfState.canOcclude() && neighbor.getBlock() == selfState.getBlock();
	}
}
