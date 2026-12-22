package com.aerocartography.render;

import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TopDownRasterizerTest {

	@Test
	void singleBlockIdentityTransformProducesExactBoundsAndColor() {
		VoxelSurface.Builder b = VoxelSurface.builder(4);
		b.add(10, 64, -5, VoxelSurface.ALL_FACES, 0xCC4422, 0x882211, 255);
		VoxelSurface surface = b.build();

		Matrix4d identity = new Matrix4d().identity();
		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, identity, 4, 512, false);

		assertNotNull(res);
		assertEquals(10, res.nwBlockX());
		assertEquals(-5, res.nwBlockZ());
		assertEquals(11, res.seBlockX());
		assertEquals(-4, res.seBlockZ());
		assertEquals(4, res.width());
		assertEquals(4, res.height());

		int expectedAbgr = TopDownRasterizer.rgbToAbgr(0xCC4422, 255);
		for (int pixel : res.abgrPixels()) {
			assertEquals(expectedAbgr, pixel);
		}
	}

	@Test
	void largeSablePlotCoordinatesStayPreciseWhenTranslatedToWorldOrigin() {
		int plotX = 16_777_216;
		int plotY = 128;
		int plotZ = 16_777_216;

		VoxelSurface.Builder b = VoxelSurface.builder(4);
		b.add(plotX, plotY, plotZ, VoxelSurface.ALL_FACES, 0x33AA55, 0x226633, 255);
		b.add(plotX + 2, plotY, plotZ + 1, VoxelSurface.ALL_FACES, 0x2255EE, 0x1133AA, 255);
		VoxelSurface surface = b.build();

		// Mirrors Sable Pose3dc.bakeIntoMatrix: translate(pos) * rotate(q) * scale(s) * translate(-rotPoint)
		Matrix4d poseMatrix = new Matrix4d()
			.translate(100.0, 80.0, -40.0)
			.rotate(new Quaterniond())
			.scale(1.0, 1.0, 1.0)
			.translate(-plotX, -plotY, -plotZ);

		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, poseMatrix, 4, 512, false);

		assertNotNull(res);
		assertEquals(100, res.nwBlockX());
		assertEquals(-40, res.nwBlockZ());
		assertEquals(103, res.seBlockX());
		assertEquals(-38, res.seBlockZ());
		assertEquals(12, res.width());
		assertEquals(8, res.height());

		// Block 1 at local (0,0) -> pixels [0..3] x [0..3]
		assertEquals(TopDownRasterizer.rgbToAbgr(0x33AA55, 255), res.abgrPixels()[1 * res.width() + 1]);
		// Empty gap at local (1,0) -> transparent
		assertEquals(0, res.abgrPixels()[1 * res.width() + 5]);
		// Block 2 at local (2,1) -> pixels [8..11] x [4..7]
		assertEquals(TopDownRasterizer.rgbToAbgr(0x2255EE, 255), res.abgrPixels()[5 * res.width() + 9]);
	}

	@Test
	void higherWorldYOccludesLowerBlock() {
		VoxelSurface.Builder b = VoxelSurface.builder(4);
		b.add(0, 0, 0, VoxelSurface.ALL_FACES, 0xFF0000, 0xAA0000, 255);
		b.add(0, 5, 0, VoxelSurface.ALL_FACES, 0x00FF00, 0x00AA00, 255);
		VoxelSurface surface = b.build();

		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, new Matrix4d(), 4, 512, false);
		assertNotNull(res);
		assertEquals(TopDownRasterizer.rgbToAbgr(0x00FF00, 255), res.abgrPixels()[0]);

		// Flip upside down (180 degrees around X): block at local y=0 is now above y=5 and shows its -Y (side) color.
		Matrix4d flipped = new Matrix4d().rotateX(Math.PI);
		TopDownRasterizer.RasterResult flippedRes = TopDownRasterizer.rasterize(surface, flipped, 4, 512, false);
		assertNotNull(flippedRes);
		assertEquals(TopDownRasterizer.rgbToAbgr(0xAA0000, 255), flippedRes.abgrPixels()[0]);
	}

	@Test
	void ninetyDegreeRollExposesSideFaceTopDown() {
		VoxelSurface.Builder b = VoxelSurface.builder(4);
		// Only +X face exposed on a single voxel
		b.add(0, 0, 0, VoxelSurface.FACE_POS_X, 0xFFFFFF, 0x4488CC, 255);
		VoxelSurface surface = b.build();

		// Upright: +X face is vertical, should produce no top-down pixels.
		assertNull(TopDownRasterizer.rasterize(surface, new Matrix4d(), 4, 512, false));

		// Rotate +90 deg around Z: local +X maps to world +Y (facing straight up!)
		Matrix4d rolled = new Matrix4d().rotateZ(Math.PI / 2.0);
		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, rolled, 4, 512, false);
		assertNotNull(res);
		assertEquals(TopDownRasterizer.rgbToAbgr(0x4488CC, 255), res.abgrPixels()[0]);
	}

	@Test
	void diagonalYawRotationHasNoInternalSeamsBetweenAdjacentBlocks() {
		VoxelSurface.Builder b = VoxelSurface.builder(16);
		for (int x = 0; x < 4; x++) {
			for (int z = 0; z < 4; z++) {
				b.add(x, 0, z, VoxelSurface.FACE_POS_Y, 0xDDAA44, 0x996622, 255);
			}
		}
		VoxelSurface surface = b.build();

		Matrix4d yaw45 = new Matrix4d().rotateY(Math.PI / 4.0);
		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, yaw45, 4, 512, false);
		assertNotNull(res);

		// Center of the rotated 4x4 square must be solidly filled.
		int centerIdx = (res.height() / 2) * res.width() + (res.width() / 2);
		assertNotEquals(0, res.abgrPixels()[centerIdx], "Center of rotated deck should be opaque");

		// Total filled pixels should closely match the area of 16 blocks at 4x4 px/block = 256 px.
		int filled = 0;
		for (int p : res.abgrPixels()) {
			if ((p >>> 24) > 0) filled++;
		}
		assertTrue(filled >= 230 && filled <= 280, "Expected ~256 filled pixels, got " + filled);
	}

	@Test
	void translucentBlockBlendsOverOpaqueAndPreservesAlphaOverEmpty() {
		VoxelSurface.Builder b = VoxelSurface.builder(4);
		// Opaque red beneath translucent blue at (0, *, 0)
		b.add(0, 0, 0, VoxelSurface.FACE_POS_Y, 0xFF0000, 0xFF0000, 255);
		b.add(0, 1, 0, VoxelSurface.FACE_POS_Y, 0x0000FF, 0x0000FF, 128);
		// Standalone translucent green at (1, 1, 0)
		b.add(1, 1, 0, VoxelSurface.FACE_POS_Y, 0x00FF00, 0x00FF00, 128);
		VoxelSurface surface = b.build();

		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, new Matrix4d(), 2, 512, false);
		assertNotNull(res);

		// Blended pixel at (0,0): opaque alpha 255, mixed red + blue
		int blended = res.abgrPixels()[0];
		assertEquals(255, (blended >>> 24) & 0xFF);
		int blendedR = blended & 0xFF;
		int blendedB = (blended >>> 16) & 0xFF;
		assertTrue(blendedR > 100 && blendedR < 155, "Expected ~127 red, got " + blendedR);
		assertTrue(blendedB > 100 && blendedB < 155, "Expected ~128 blue, got " + blendedB);

		// Standalone translucent pixel at x=2, z=0: alpha 128, pure green
		int standalone = res.abgrPixels()[2];
		assertEquals(128, (standalone >>> 24) & 0xFF);
		assertEquals(255, (standalone >>> 8) & 0xFF);
	}

	@Test
	void maxTextureSizeClampsLargeContraptionsAndPreservesThinSpars() {
		VoxelSurface.Builder b = VoxelSurface.builder(128);
		// 1-block-wide 200-block-long spar along X
		for (int x = 0; x < 200; x++) {
			b.add(x, 0, 0, VoxelSurface.FACE_POS_Y, 0xEEEEEE, 0xCCCCCC, 255);
		}
		VoxelSurface surface = b.build();

		TopDownRasterizer.RasterResult res = TopDownRasterizer.rasterize(surface, new Matrix4d(), 4, 64, false);
		assertNotNull(res);
		assertTrue(res.width() <= 64);
		assertTrue(res.height() <= 64);

		int filled = 0;
		for (int p : res.abgrPixels()) {
			if ((p >>> 24) > 0) filled++;
		}
		assertTrue(filled >= 32, "Thin downscaled spar must remain visible, got " + filled + " pixels");
	}

	@Test
	void poseSnapshotDetectsMovementRotationAndQuaternionDoubleCover() {
		Vector3d pos = new Vector3d(10, 64, 20);
		Quaterniond q = new Quaterniond().rotateY(Math.toRadians(30.0));
		Quaterniond negQ = new Quaterniond(-q.x, -q.y, -q.z, -q.w);
		Vector3d scale = new Vector3d(1, 1, 1);
		Vector3d pivot = new Vector3d(0, 0, 0);

		PoseSnapshot a = PoseSnapshot.of(pos, q, scale, pivot);
		PoseSnapshot aNeg = PoseSnapshot.of(pos, negQ, scale, pivot);
		assertFalse(a.differsSignificantlyFrom(aNeg, 0.08, 0.5), "q and -q represent the same orientation");

		PoseSnapshot tinyMove = PoseSnapshot.of(new Vector3d(10.02, 64, 20), q, scale, pivot);
		assertFalse(tinyMove.differsSignificantlyFrom(a, 0.08, 0.5));

		PoseSnapshot bigMove = PoseSnapshot.of(new Vector3d(10.2, 64, 20), q, scale, pivot);
		assertTrue(bigMove.differsSignificantlyFrom(a, 0.08, 0.5));

		PoseSnapshot rotated = PoseSnapshot.of(pos, new Quaterniond().rotateY(Math.toRadians(31.5)), scale, pivot);
		assertTrue(rotated.differsSignificantlyFrom(a, 0.08, 0.5));
	}
}
