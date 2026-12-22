package com.aerocartography.render;

import org.joml.Quaterniondc;
import org.joml.Vector3dc;

/**
 * Immutable snapshot of a Sable sublevel's world pose used to detect
 * meaningful movement/rotation/scale changes between ticks.
 */
public record PoseSnapshot(
	double posX, double posY, double posZ,
	double rotX, double rotY, double rotZ, double rotW,
	double scaleX, double scaleY, double scaleZ,
	double pivotX, double pivotY, double pivotZ
) {
	private static final double SCALE_EPSILON = 1e-4;
	private static final double PIVOT_EPSILON_SQ = 1e-6;

	public static PoseSnapshot of(
		Vector3dc position,
		Quaterniondc orientation,
		Vector3dc scale,
		Vector3dc rotationPoint
	) {
		return new PoseSnapshot(
			position.x(), position.y(), position.z(),
			orientation.x(), orientation.y(), orientation.z(), orientation.w(),
			scale.x(), scale.y(), scale.z(),
			rotationPoint.x(), rotationPoint.y(), rotationPoint.z()
		);
	}

	public boolean differsSignificantlyFrom(PoseSnapshot other, double positionEpsilon, double rotationEpsilonDeg) {
		if (other == null) {
			return true;
		}
		double dx = this.posX - other.posX;
		double dy = this.posY - other.posY;
		double dz = this.posZ - other.posZ;
		if (dx * dx + dy * dy + dz * dz >= positionEpsilon * positionEpsilon) {
			return true;
		}

		double dpx = this.pivotX - other.pivotX;
		double dpy = this.pivotY - other.pivotY;
		double dpz = this.pivotZ - other.pivotZ;
		if (dpx * dpx + dpy * dpy + dpz * dpz >= PIVOT_EPSILON_SQ) {
			return true;
		}

		if (Math.abs(this.scaleX - other.scaleX) >= SCALE_EPSILON
			|| Math.abs(this.scaleY - other.scaleY) >= SCALE_EPSILON
			|| Math.abs(this.scaleZ - other.scaleZ) >= SCALE_EPSILON) {
			return true;
		}

		double dot = Math.abs(
			this.rotX * other.rotX
				+ this.rotY * other.rotY
				+ this.rotZ * other.rotZ
				+ this.rotW * other.rotW
		);
		if (dot > 1.0) {
			dot = 1.0;
		}
		double angleRad = 2.0 * Math.acos(dot);
		double thresholdRad = Math.toRadians(rotationEpsilonDeg);
		return angleRad >= thresholdRad;
	}
}
