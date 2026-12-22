package com.aerocartography.render;

import org.joml.Matrix4dc;
import org.joml.Vector3d;

import java.util.Arrays;

/**
 * Pure software top-down orthographic rasterizer that projects a {@link VoxelSurface}
 * through an arbitrary 3D affine transform (Sable pose matrix) into a world-aligned
 * ABGR pixel buffer suitable for JourneyMap {@code ImageOverlay}.
 */
public final class TopDownRasterizer {

	private static final double UV_EPSILON = 1e-4;
	private static final double NORMAL_VISIBLE_THRESHOLD = 1e-4;
	private static final double DET_EPSILON = 1e-7;

	private TopDownRasterizer() {
	}

	/**
	 * Rasterization output aligned to integer world block bounds {@code [nwBlockX, seBlockX] x [nwBlockZ, seBlockZ]}.
	 * Pixels are stored row-major (z * width + x) in ABGR32 format ({@code 0xAABBGGRR}) matching Minecraft's {@code NativeImage}.
	 */
	public record RasterResult(
		int nwBlockX,
		int nwBlockZ,
		int seBlockX,
		int seBlockZ,
		int width,
		int height,
		int[] abgrPixels
	) {
	}

	private record VisibleFace(
		int faceBit,
		boolean useTopColor,
		double shade,
		// Offset from voxel origin (bx, by, bz) to face origin in pixel/world-Y space
		double c0Px, double c0Pz, double c0Y,
		// Edge vectors in pixel/world-Y space
		double duPx, double duPz, double duY,
		double dvPx, double dvPz, double dvY,
		// Inverse 2x2 Jacobian mapping pixel delta -> (u, v)
		double uStepX, double uStepZ,
		double vStepX, double vStepZ,
		// Precomputed relative pixel AABB around (p0Px, p0Pz)
		double minRelPx, double maxRelPx,
		double minRelPz, double maxRelPz,
		// Relative center offset for sub-pixel splatting
		double centerRelPx, double centerRelPz, double centerRelY
	) {
	}

	public static RasterResult rasterize(
		VoxelSurface surface,
		Matrix4dc subToWorld,
		int pixelsPerBlock,
		int maxTextureSize,
		boolean heightShading
	) {
		if (surface == null || surface.isEmpty() || subToWorld == null) {
			return null;
		}
		int clampedPpb = Math.max(1, pixelsPerBlock);
		int clampedMaxSize = Math.max(16, maxTextureSize);

		// Compute world XZ bounds of the local voxel AABB [min, max + 1].
		double lx0 = surface.minX();
		double ly0 = surface.minY();
		double lz0 = surface.minZ();
		double lx1 = surface.maxX() + 1.0;
		double ly1 = surface.maxY() + 1.0;
		double lz1 = surface.maxZ() + 1.0;

		double worldMinX = Double.POSITIVE_INFINITY;
		double worldMaxX = Double.NEGATIVE_INFINITY;
		double worldMinZ = Double.POSITIVE_INFINITY;
		double worldMaxZ = Double.NEGATIVE_INFINITY;

		Vector3d tmp = new Vector3d();
		for (int mask = 0; mask < 8; mask++) {
			double cx = (mask & 1) == 0 ? lx0 : lx1;
			double cy = (mask & 2) == 0 ? ly0 : ly1;
			double cz = (mask & 4) == 0 ? lz0 : lz1;
			subToWorld.transformPosition(cx, cy, cz, tmp);
			if (!Double.isFinite(tmp.x) || !Double.isFinite(tmp.y) || !Double.isFinite(tmp.z)) {
				return null;
			}
			if (tmp.x < worldMinX) worldMinX = tmp.x;
			if (tmp.x > worldMaxX) worldMaxX = tmp.x;
			if (tmp.z < worldMinZ) worldMinZ = tmp.z;
			if (tmp.z > worldMaxZ) worldMaxZ = tmp.z;
		}

		int nwX = (int) Math.floor(worldMinX);
		int nwZ = (int) Math.floor(worldMinZ);
		int seX = (int) Math.ceil(worldMaxX);
		int seZ = (int) Math.ceil(worldMaxZ);
		if (seX <= nwX) seX = nwX + 1;
		if (seZ <= nwZ) seZ = nwZ + 1;

		int spanX = seX - nwX;
		int spanZ = seZ - nwZ;
		if (spanX <= 0 || spanZ <= 0 || spanX > 8192 || spanZ > 8192) {
			return null;
		}

		double desiredScale = clampedPpb;
		double scale = desiredScale;
		if (spanX * scale > clampedMaxSize || spanZ * scale > clampedMaxSize) {
			scale = Math.min((double) clampedMaxSize / spanX, (double) clampedMaxSize / spanZ);
		}

		int width = Math.max(1, Math.min(clampedMaxSize, (int) Math.round(spanX * scale)));
		int height = Math.max(1, Math.min(clampedMaxSize, (int) Math.round(spanZ * scale)));

		double pxPerWorldX = width / (double) spanX;
		double pzPerWorldZ = height / (double) spanZ;

		// Anchor affine basis at (minX, minY, minZ) so large Sable plot coordinates
		// (often millions of blocks from origin) never suffer floating-point cancellation.
		int refX = surface.minX();
		int refY = surface.minY();
		int refZ = surface.minZ();
		Vector3d origin = subToWorld.transformPosition(refX, refY, refZ, new Vector3d());
		Vector3d ex = subToWorld.transformDirection(1.0, 0.0, 0.0, new Vector3d());
		Vector3d ey = subToWorld.transformDirection(0.0, 1.0, 0.0, new Vector3d());
		Vector3d ez = subToWorld.transformDirection(0.0, 0.0, 1.0, new Vector3d());

		VisibleFace[] visibleFaces = computeVisibleFaces(ex, ey, ez, pxPerWorldX, pzPerWorldZ);
		if (visibleFaces.length == 0) {
			return null;
		}

		int pixelCount = width * height;
		int[] opaqueRgb = new int[pixelCount];
		float[] opaqueDepth = new float[pixelCount];
		Arrays.fill(opaqueDepth, -Float.MAX_VALUE);

		int[] transRgb = null;
		byte[] transAlpha = null;
		float[] transDepth = null;
		if (surface.hasTranslucent()) {
			transRgb = new int[pixelCount];
			transAlpha = new byte[pixelCount];
			transDepth = new float[pixelCount];
			Arrays.fill(transDepth, -Float.MAX_VALUE);
		}

		double originPx = (origin.x - nwX) * pxPerWorldX;
		double originPz = (origin.z - nwZ) * pzPerWorldZ;
		double originY = origin.y;

		double exPx = ex.x * pxPerWorldX;
		double exPz = ex.z * pzPerWorldZ;
		double exY = ex.y;
		double eyPx = ey.x * pxPerWorldX;
		double eyPz = ey.z * pzPerWorldZ;
		double eyY = ey.y;
		double ezPx = ez.x * pxPerWorldX;
		double ezPz = ez.z * pzPerWorldZ;
		double ezY = ez.y;

		int voxelCount = surface.count();
		for (int i = 0; i < voxelCount; i++) {
			int exposed = surface.exposedFaces(i);
			int alpha = surface.alpha(i);
			boolean isOpaque = alpha >= 255;

			int rx = surface.x(i) - refX;
			int ry = surface.y(i) - refY;
			int rz = surface.z(i) - refZ;

			double basePx = originPx + rx * exPx + ry * eyPx + rz * ezPx;
			double basePz = originPz + rx * exPz + ry * eyPz + rz * ezPz;
			double baseY = originY + rx * exY + ry * eyY + rz * ezY;

			for (VisibleFace face : visibleFaces) {
				if ((exposed & face.faceBit) == 0) {
					continue;
				}
				int baseRgb = face.useTopColor ? surface.topRgb(i) : surface.sideRgb(i);
				int shadedRgb = shadeRgb(baseRgb, face.shade);

				double p0Px = basePx + face.c0Px;
				double p0Pz = basePz + face.c0Pz;
				double p0Y = baseY + face.c0Y;

				int minIx = Math.max(0, (int) Math.floor(p0Px + face.minRelPx));
				int maxIx = Math.min(width - 1, (int) Math.floor(p0Px + face.maxRelPx));
				int minIz = Math.max(0, (int) Math.floor(p0Pz + face.minRelPz));
				int maxIz = Math.min(height - 1, (int) Math.floor(p0Pz + face.maxRelPz));

				if (minIx > maxIx || minIz > maxIz) {
					continue;
				}

				boolean hitAny = false;
				for (int iz = minIz; iz <= maxIz; iz++) {
					double dzPx = (iz + 0.5) - p0Pz;
					double dxPx0 = (minIx + 0.5) - p0Px;
					double u = dxPx0 * face.uStepX + dzPx * face.uStepZ;
					double v = dxPx0 * face.vStepX + dzPx * face.vStepZ;
					int rowOffset = iz * width;

					for (int ix = minIx; ix <= maxIx; ix++) {
						if (u >= -UV_EPSILON && u <= 1.0 + UV_EPSILON
							&& v >= -UV_EPSILON && v <= 1.0 + UV_EPSILON) {
							hitAny = true;
							float y = (float) (p0Y + u * face.duY + v * face.dvY);
							int idx = rowOffset + ix;
							if (isOpaque) {
								if (y > opaqueDepth[idx]) {
									opaqueDepth[idx] = y;
									opaqueRgb[idx] = shadedRgb;
								}
							} else {
								if (y > transDepth[idx]) {
									transDepth[idx] = y;
									transRgb[idx] = shadedRgb;
									transAlpha[idx] = (byte) alpha;
								}
							}
						}
						u += face.uStepX;
						v += face.vStepX;
					}
				}

				// Guarantee sub-pixel blocks still contribute at low resolution.
				if (!hitAny) {
					int cx = (int) Math.floor(p0Px + face.centerRelPx);
					int cz = (int) Math.floor(p0Pz + face.centerRelPz);
					if (cx >= 0 && cx < width && cz >= 0 && cz < height) {
						float y = (float) (p0Y + face.centerRelY);
						int idx = cz * width + cx;
						if (isOpaque) {
							if (y > opaqueDepth[idx]) {
								opaqueDepth[idx] = y;
								opaqueRgb[idx] = shadedRgb;
							}
						} else {
							if (y > transDepth[idx]) {
								transDepth[idx] = y;
								transRgb[idx] = shadedRgb;
								transAlpha[idx] = (byte) alpha;
							}
						}
					}
				}
			}
		}

		int[] abgrPixels = new int[pixelCount];
		boolean anyPixel = false;

		for (int iz = 0; iz < height; iz++) {
			int rowOffset = iz * width;
			for (int ix = 0; ix < width; ix++) {
				int idx = rowOffset + ix;
				float opDepth = opaqueDepth[idx];
				boolean hasOpaque = opDepth > -Float.MAX_VALUE * 0.5f;

				int finalRgb = 0;
				int finalAlpha = 0;

				if (hasOpaque) {
					int rgb = opaqueRgb[idx];
					if (heightShading) {
						double slope = 0.0;
						if (iz > 0 && opaqueDepth[idx - width] > -Float.MAX_VALUE * 0.5f) {
							slope += Math.max(-2.0, Math.min(2.0, opDepth - opaqueDepth[idx - width])) * 0.06;
						}
						if (ix > 0 && opaqueDepth[idx - 1] > -Float.MAX_VALUE * 0.5f) {
							slope += Math.max(-2.0, Math.min(2.0, opDepth - opaqueDepth[idx - 1])) * 0.04;
						}
						if (slope != 0.0) {
							double factor = Math.max(0.78, Math.min(1.16, 1.0 + slope));
							rgb = shadeRgb(rgb, factor);
						}
					}
					finalRgb = rgb;
					finalAlpha = 255;
				}

				if (transDepth != null) {
					float trDepth = transDepth[idx];
					if (trDepth > -Float.MAX_VALUE * 0.5f && (!hasOpaque || trDepth > opDepth)) {
						int ta = transAlpha[idx] & 0xFF;
						int trRgb = transRgb[idx];
						if (!hasOpaque) {
							finalRgb = trRgb;
							finalAlpha = ta;
						} else {
							finalRgb = blendOver(trRgb, ta, finalRgb);
							finalAlpha = 255;
						}
					}
				}

				if (finalAlpha > 0) {
					anyPixel = true;
					abgrPixels[idx] = rgbToAbgr(finalRgb, finalAlpha);
				}
			}
		}

		if (!anyPixel) {
			return null;
		}

		return new RasterResult(nwX, nwZ, seX, seZ, width, height, abgrPixels);
	}

	private static VisibleFace[] computeVisibleFaces(
		Vector3d ex, Vector3d ey, Vector3d ez,
		double pxPerWorldX, double pzPerWorldZ
	) {
		// Orientation sign handles reflected/negative-scale matrices cleanly.
		double det3 = ex.x * (ey.y * ez.z - ey.z * ez.y)
			- ex.y * (ey.x * ez.z - ey.z * ez.x)
			+ ex.z * (ey.x * ez.y - ey.y * ez.x);
		if (Math.abs(det3) < 1e-12) {
			return new VisibleFace[0];
		}
		double handedness = det3 >= 0.0 ? 1.0 : -1.0;

		VisibleFace[] buf = new VisibleFace[6];
		int count = 0;

		// +X face: origin = ex, du = ey, dv = ez, outward normal = handedness * (ey x ez)
		VisibleFace f;
		f = makeFaceIfVisible(VoxelSurface.FACE_POS_X, false, ex, ey, ez, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		// -X face: origin = 0, du = ez, dv = ey, outward normal = handedness * (ez x ey)
		f = makeFaceIfVisible(VoxelSurface.FACE_NEG_X, false, new Vector3d(0, 0, 0), ez, ey, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		// +Y face: origin = ey, du = ez, dv = ex, outward normal = handedness * (ez x ex)
		f = makeFaceIfVisible(VoxelSurface.FACE_POS_Y, true, ey, ez, ex, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		// -Y face: origin = 0, du = ex, dv = ez, outward normal = handedness * (ex x ez)
		f = makeFaceIfVisible(VoxelSurface.FACE_NEG_Y, false, new Vector3d(0, 0, 0), ex, ez, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		// +Z face: origin = ez, du = ex, dv = ey, outward normal = handedness * (ex x ey)
		f = makeFaceIfVisible(VoxelSurface.FACE_POS_Z, false, ez, ex, ey, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		// -Z face: origin = 0, du = ey, dv = ex, outward normal = handedness * (ey x ex)
		f = makeFaceIfVisible(VoxelSurface.FACE_NEG_Z, false, new Vector3d(0, 0, 0), ey, ex, handedness, pxPerWorldX, pzPerWorldZ);
		if (f != null) buf[count++] = f;

		return Arrays.copyOf(buf, count);
	}

	private static VisibleFace makeFaceIfVisible(
		int faceBit,
		boolean useTopColor,
		Vector3d c0,
		Vector3d du,
		Vector3d dv,
		double handedness,
		double pxPerWorldX,
		double pzPerWorldZ
	) {
		double nx = (du.y * dv.z - du.z * dv.y) * handedness;
		double ny = (du.z * dv.x - du.x * dv.z) * handedness;
		double nz = (du.x * dv.y - du.y * dv.x) * handedness;
		double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (len < 1e-12) {
			return null;
		}
		double normalY = ny / len;
		if (normalY <= NORMAL_VISIBLE_THRESHOLD) {
			return null;
		}

		double duPx = du.x * pxPerWorldX;
		double duPz = du.z * pzPerWorldZ;
		double dvPx = dv.x * pxPerWorldX;
		double dvPz = dv.z * pzPerWorldZ;

		double det = duPx * dvPz - duPz * dvPx;
		if (Math.abs(det) < DET_EPSILON) {
			return null;
		}
		double invDet = 1.0 / det;
		double uStepX = dvPz * invDet;
		double uStepZ = -dvPx * invDet;
		double vStepX = -duPz * invDet;
		double vStepZ = duPx * invDet;

		double minRelPx = Math.min(Math.min(0.0, duPx), Math.min(dvPx, duPx + dvPx));
		double maxRelPx = Math.max(Math.max(0.0, duPx), Math.max(dvPx, duPx + dvPx));
		double minRelPz = Math.min(Math.min(0.0, duPz), Math.min(dvPz, duPz + dvPz));
		double maxRelPz = Math.max(Math.max(0.0, duPz), Math.max(dvPz, duPz + dvPz));

		// Gentle directional shading: straight-up face = 1.0, steeply angled faces = ~0.75.
		double shade = 0.72 + 0.28 * normalY;

		return new VisibleFace(
			faceBit,
			useTopColor,
			shade,
			c0.x * pxPerWorldX, c0.z * pzPerWorldZ, c0.y,
			duPx, duPz, du.y,
			dvPx, dvPz, dv.y,
			uStepX, uStepZ,
			vStepX, vStepZ,
			minRelPx, maxRelPx,
			minRelPz, maxRelPz,
			0.5 * (duPx + dvPx), 0.5 * (duPz + dvPz), 0.5 * (du.y + dv.y)
		);
	}

	public static int shadeRgb(int rgb, double factor) {
		int r = (rgb >> 16) & 0xFF;
		int g = (rgb >> 8) & 0xFF;
		int b = rgb & 0xFF;
		r = clampByte((int) Math.round(r * factor));
		g = clampByte((int) Math.round(g * factor));
		b = clampByte((int) Math.round(b * factor));
		return (r << 16) | (g << 8) | b;
	}

	private static int blendOver(int srcRgb, int srcAlpha, int dstRgb) {
		int invA = 255 - srcAlpha;
		int sr = (srcRgb >> 16) & 0xFF;
		int sg = (srcRgb >> 8) & 0xFF;
		int sb = srcRgb & 0xFF;
		int dr = (dstRgb >> 16) & 0xFF;
		int dg = (dstRgb >> 8) & 0xFF;
		int db = dstRgb & 0xFF;
		int r = (sr * srcAlpha + dr * invA + 127) / 255;
		int g = (sg * srcAlpha + dg * invA + 127) / 255;
		int b = (sb * srcAlpha + db * invA + 127) / 255;
		return (r << 16) | (g << 8) | b;
	}

	public static int rgbToAbgr(int rgb, int alpha) {
		int r = (rgb >> 16) & 0xFF;
		int g = (rgb >> 8) & 0xFF;
		int b = rgb & 0xFF;
		return ((alpha & 0xFF) << 24) | (b << 16) | (g << 8) | r;
	}

	private static int clampByte(int value) {
		return value < 0 ? 0 : Math.min(255, value);
	}
}
