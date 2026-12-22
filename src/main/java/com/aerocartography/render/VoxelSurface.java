package com.aerocartography.render;

import java.util.Arrays;

/**
 * Compact primitive-array snapshot of the exposed blocks in a Sable sublevel.
 * Designed for zero-allocation iteration during real-time top-down rasterization.
 */
public final class VoxelSurface {

	public static final int FACE_POS_X = 1 << 0;
	public static final int FACE_NEG_X = 1 << 1;
	public static final int FACE_POS_Y = 1 << 2;
	public static final int FACE_NEG_Y = 1 << 3;
	public static final int FACE_POS_Z = 1 << 4;
	public static final int FACE_NEG_Z = 1 << 5;
	public static final int ALL_FACES = 0x3F;

	public static final VoxelSurface EMPTY = new VoxelSurface(
		0,
		new int[0],
		new int[0],
		new int[0],
		new byte[0],
		new int[0],
		new int[0],
		new byte[0],
		false,
		0, 0, 0,
		0, 0, 0
	);

	private final int count;
	private final int[] x;
	private final int[] y;
	private final int[] z;
	private final byte[] exposedFaces;
	private final int[] topRgb;
	private final int[] sideRgb;
	private final byte[] alpha;
	private final boolean hasTranslucent;

	private final int minX;
	private final int minY;
	private final int minZ;
	private final int maxX;
	private final int maxY;
	private final int maxZ;

	private VoxelSurface(
		int count,
		int[] x,
		int[] y,
		int[] z,
		byte[] exposedFaces,
		int[] topRgb,
		int[] sideRgb,
		byte[] alpha,
		boolean hasTranslucent,
		int minX,
		int minY,
		int minZ,
		int maxX,
		int maxY,
		int maxZ
	) {
		this.count = count;
		this.x = x;
		this.y = y;
		this.z = z;
		this.exposedFaces = exposedFaces;
		this.topRgb = topRgb;
		this.sideRgb = sideRgb;
		this.alpha = alpha;
		this.hasTranslucent = hasTranslucent;
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.maxX = maxX;
		this.maxY = maxY;
		this.maxZ = maxZ;
	}

	public int count() {
		return count;
	}

	public boolean isEmpty() {
		return count == 0;
	}

	public boolean hasTranslucent() {
		return hasTranslucent;
	}

	public int x(int index) {
		return x[index];
	}

	public int y(int index) {
		return y[index];
	}

	public int z(int index) {
		return z[index];
	}

	public int exposedFaces(int index) {
		return exposedFaces[index] & 0x3F;
	}

	public int topRgb(int index) {
		return topRgb[index];
	}

	public int sideRgb(int index) {
		return sideRgb[index];
	}

	public int alpha(int index) {
		return alpha[index] & 0xFF;
	}

	public int minX() {
		return minX;
	}

	public int minY() {
		return minY;
	}

	public int minZ() {
		return minZ;
	}

	public int maxX() {
		return maxX;
	}

	public int maxY() {
		return maxY;
	}

	public int maxZ() {
		return maxZ;
	}

	public static Builder builder(int initialCapacity) {
		return new Builder(Math.max(16, initialCapacity));
	}

	public static final class Builder {
		private int count;
		private int[] x;
		private int[] y;
		private int[] z;
		private byte[] exposedFaces;
		private int[] topRgb;
		private int[] sideRgb;
		private byte[] alpha;
		private boolean hasTranslucent;

		private int minX = Integer.MAX_VALUE;
		private int minY = Integer.MAX_VALUE;
		private int minZ = Integer.MAX_VALUE;
		private int maxX = Integer.MIN_VALUE;
		private int maxY = Integer.MIN_VALUE;
		private int maxZ = Integer.MIN_VALUE;

		private Builder(int capacity) {
			this.x = new int[capacity];
			this.y = new int[capacity];
			this.z = new int[capacity];
			this.exposedFaces = new byte[capacity];
			this.topRgb = new int[capacity];
			this.sideRgb = new int[capacity];
			this.alpha = new byte[capacity];
		}

		public void add(int bx, int by, int bz, int faceMask, int topColorRgb, int sideColorRgb, int alphaByte) {
			int maskedFaces = faceMask & ALL_FACES;
			int clampedAlpha = Math.max(0, Math.min(255, alphaByte));
			if (maskedFaces == 0 || clampedAlpha == 0) {
				return;
			}
			ensureCapacity(count + 1);
			x[count] = bx;
			y[count] = by;
			z[count] = bz;
			exposedFaces[count] = (byte) maskedFaces;
			topRgb[count] = topColorRgb & 0xFFFFFF;
			sideRgb[count] = sideColorRgb & 0xFFFFFF;
			alpha[count] = (byte) clampedAlpha;
			if (clampedAlpha < 255) {
				hasTranslucent = true;
			}
			if (bx < minX) minX = bx;
			if (by < minY) minY = by;
			if (bz < minZ) minZ = bz;
			if (bx > maxX) maxX = bx;
			if (by > maxY) maxY = by;
			if (bz > maxZ) maxZ = bz;
			count++;
		}

		public VoxelSurface build() {
			if (count == 0) {
				return EMPTY;
			}
			return new VoxelSurface(
				count,
				Arrays.copyOf(x, count),
				Arrays.copyOf(y, count),
				Arrays.copyOf(z, count),
				Arrays.copyOf(exposedFaces, count),
				Arrays.copyOf(topRgb, count),
				Arrays.copyOf(sideRgb, count),
				Arrays.copyOf(alpha, count),
				hasTranslucent,
				minX, minY, minZ,
				maxX, maxY, maxZ
			);
		}

		private void ensureCapacity(int required) {
			if (required <= x.length) {
				return;
			}
			int next = Math.max(required, x.length + (x.length >> 1));
			x = Arrays.copyOf(x, next);
			y = Arrays.copyOf(y, next);
			z = Arrays.copyOf(z, next);
			exposedFaces = Arrays.copyOf(exposedFaces, next);
			topRgb = Arrays.copyOf(topRgb, next);
			sideRgb = Arrays.copyOf(sideRgb, next);
			alpha = Arrays.copyOf(alpha, next);
		}
	}
}
