/*
 * Copyright (C) 2007 Steve Ratcliffe
 * 
 *  This program is free software; you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License version 2 as
 *  published by the Free Software Foundation.
 * 
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 * 
 */
package uk.me.parabola.mkgmap.filters;

import java.util.ArrayList;
import java.util.List;

import uk.me.parabola.imgfmt.app.Coord;
import uk.me.parabola.mkgmap.general.MapElement;
import uk.me.parabola.mkgmap.general.MapLine;

/**
 * This is a filter that smooths out lines at low resolutions. If the element
 * has no size at all at the given resolution, then it is not passed on down
 * the chain at all is excluded from the map at that resolution.
 */
public class DouglasPeuckerFilter implements MapFilter {

	//private static final double ERROR_DISTANCE = 5.4 / 2;	//One unit is 5.4 m, so error dist is 2.6m
															//Can be increased more, but may lead to artifacts on T-crossings
	private final double filterDistance;
	private double maxErrorDistance;
	private int resolution;

	public DouglasPeuckerFilter(double filterDistance) {
		this.filterDistance = filterDistance;
	}

	@Override
	public void init(FilterConfig config) {
		this.resolution = config.getResolution();
		this.maxErrorDistance = filterDistance * (1<< config.getShift());
	}

	/**
	 * This applies to both lines and polygons.  We are going to smooth out
	 * the points in the line so that you do not get jaggies. 
	 *
	 * @param element A map element that will be a line or a polygon.
	 * @param next This is used to pass the possibly transformed element onward.
	 */
	@Override
	public void doFilter(MapElement element, MapFilterChain next) {
		// First off we don't touch things if at the highest level of detail
		if (resolution == 24) {
			// XXX 24 is not necessarily the highest level.
			next.doFilter(element);
			return;
		}

		MapLine line = (MapLine) element;

		List<Coord> points = line.getPoints();

		// Create a new list to rewrite the points into. Don't alter the original one
		List<Coord> coords = new ArrayList<>(points.size());
		coords.addAll(points);
		// Loop runs downwards, as the list length gets modified while running
		int endIndex = coords.size()-1;
		for(int i = endIndex-1; i > 0; i--) {
			Coord p = coords.get(i);
			if (p.preserved()) {
				// point is "preserved", don't remove it
				douglasPeucker(coords, i, endIndex, maxErrorDistance);
				endIndex = i;
			}
		}
		// Simplify the rest
		douglasPeucker(coords, 0, endIndex, maxErrorDistance);
		if (coords.size() == points.size())
			next.doFilter(line); // nothing changed, no need to copy 
		else {
			MapLine newline = line.copy();
			newline.setPoints(coords);
			next.doFilter(newline);
		}
	}

	private static final double METERS_PER_DEG = Coord.U / 360.0;
	private static final double DEG_PER_METER = 360.0 / Coord.U;
	private static final double MAX_FLAT_DIST_M = 9999.0;
	private static final double MAX_FLAT_DEG_SQ = (MAX_FLAT_DIST_M * DEG_PER_METER) * (MAX_FLAT_DIST_M * DEG_PER_METER);

	/**
	 * Reduces point density by Douglas-Peucker algorithm
	 *
	 * @param points The list of points to simplify.
	 * @param startIndex First index of segment. The point with this index will not be changed
	 * @param endIndex Last index of segment. The point with this index will not be changed
	 * @param allowedError Maximal allowed error to be introduced by simplification. 
	 */
	public static void douglasPeucker(List<Coord> points, int startIndex, int endIndex, double allowedError)
	{
		int span = endIndex - startIndex;
		if (span <= 1) {
			return;
		}

		Coord a = points.get(startIndex);
		Coord b = points.get(endIndex);

		double maxDistance = allowedError;
		int maxIndex = -1;

		double aLatDeg = a.getLatDegrees();
		double bLatDeg = b.getLatDegrees();
		double aLonDeg = a.getLonDegrees();
		double bLonDeg = b.getLonDegrees();

		boolean useFastPath = span >= 4
				&& Math.abs(aLatDeg) < 85.0 && Math.abs(bLatDeg) < 85.0
				&& Math.abs(bLatDeg - aLatDeg) < 0.5
				&& Math.abs(bLonDeg - aLonDeg) < 0.5;

		if (useFastPath) {
			double abDegSq = a.distanceInDegreesSquared(b);
			double ab = METERS_PER_DEG * Math.sqrt(abDegSq);
			if (ab < MAX_FLAT_DIST_M) {
				int aLatHp = a.getHighPrecLat();
				int aLonHp = a.getHighPrecLon();
				int bLatHp = b.getHighPrecLat();
				int bLonHp = b.getHighPrecLon();
				double dLatHp = bLatHp - aLatHp;
				double dLonHp = bLonHp - aLonHp;
				boolean zeroSeg = (dLonHp == 0.0 && dLatHp == 0.0);

				double midLatDeg = 0.5 * (aLatDeg + bLatDeg);
				double halfSegLatDeg = 0.5 * Math.abs(aLatDeg - bLatDeg);
				double absMidLatRad = (Math.PI / 180.0) * Math.abs(midLatDeg);
				double cosMid = Math.cos(absMidLatRad);
				double sinUpper = Math.sin(Math.min(Math.PI / 2.0, absMidLatRad + 0.05));

				double maxDistDeg = maxDistance * DEG_PER_METER;
				double maxDistDegSq = maxDistDeg * maxDistDeg;
				double maxDistDegSqSafe = maxDistDegSq * (1.0 - 1e-9);

				for (int i = endIndex - 1; i > startIndex; i--) {
					Coord p = points.get(i);
					if (p == a || p == b || p.highPrecEquals(a) || p.highPrecEquals(b)) {
						continue;
					}
					double pLatDeg = p.getLatDegrees();
					double pLonDeg = p.getLonDegrees();
					double dLatMid = Math.abs(pLatDeg - midLatDeg);
					if (dLatMid >= 1.0 || Math.abs(pLonDeg - aLonDeg) >= 1.0) {
						double distance = p.shortestDistToLineSegment(a, b);
						if (distance > maxDistance) {
							maxDistance = distance;
							maxIndex = i;
							maxDistDeg = maxDistance * DEG_PER_METER;
							maxDistDegSq = maxDistDeg * maxDistDeg;
							maxDistDegSqSafe = maxDistDegSq * (1.0 - 1e-9);
						}
						continue;
					}

					double deltaLatRad = (dLatMid + halfSegLatDeg) * (Math.PI / 180.0) + 1e-12;
					double cosErr = sinUpper * deltaLatRad + 1e-12;
					double cosMin = Math.max(0.0, cosMid - cosErr);
					double cosMax = Math.min(1.0, cosMid + cosErr);
					double cosMinSq = cosMin * cosMin;
					double cosMaxSq = cosMax * cosMax;

					// Determine frac zone: -1 (<=0), +1 (>=1), 0 (strictly between), 2 (ambiguous)
					int zone;
					if (zeroSeg) {
						zone = -1;
					} else {
						int pLatHp = p.getHighPrecLat();
						int pLonHp = p.getHighPrecLon();
						double lonTermA = (pLonHp - aLonHp) * dLonHp;
						double latTermA = (pLatHp - aLatHp) * dLatHp;
						double numAMin = (lonTermA >= 0 ? cosMinSq : cosMaxSq) * lonTermA + latTermA;
						double numAMax = (lonTermA >= 0 ? cosMaxSq : cosMinSq) * lonTermA + latTermA;
						if (numAMax <= 0.0) {
							zone = -1;
						} else if (numAMin > 0.0) {
							double lonTermB = (pLonHp - bLonHp) * dLonHp;
							double latTermB = (pLatHp - bLatHp) * dLatHp;
							double numBMin = (lonTermB >= 0 ? cosMinSq : cosMaxSq) * lonTermB + latTermB;
							double numBMax = (lonTermB >= 0 ? cosMaxSq : cosMinSq) * lonTermB + latTermB;
							if (numBMax < 0.0) {
								zone = 0;
							} else if (numBMin >= 0.0) {
								zone = 1;
							} else {
								zone = 2;
							}
						} else {
							zone = 2;
						}
					}

					if (zone == 2) {
						double scale = Math.cos(Coord.hpToRadians((aLatHp + bLatHp + p.getHighPrecLat()) / 3));
						double sDeltaLon = scale * dLonHp;
						if (sDeltaLon == 0.0 && dLatHp == 0.0) {
							zone = -1;
						} else {
							double frac = (scale * (p.getHighPrecLon() - aLonHp) * sDeltaLon
									+ (p.getHighPrecLat() - aLatHp) * dLatHp)
									/ (sDeltaLon * sDeltaLon + dLatHp * dLatHp);
							zone = (frac <= 0.0) ? -1 : (frac >= 1.0 ? 1 : 0);
						}
					}

					double distance;
					if (zone == -1) {
						double dLatA = pLatDeg - aLatDeg;
						double dLonA = pLonDeg - aLonDeg;
						double apMaxSq = dLatA * dLatA + dLonA * dLonA * cosMaxSq;
						if (apMaxSq < MAX_FLAT_DEG_SQ && apMaxSq <= maxDistDegSqSafe) {
							continue;
						}
						distance = a.distance(p);
					} else if (zone == 1) {
						double dLatB = pLatDeg - bLatDeg;
						double dLonB = pLonDeg - bLonDeg;
						double bpMaxSq = dLatB * dLatB + dLonB * dLonB * cosMaxSq;
						if (bpMaxSq < MAX_FLAT_DEG_SQ && bpMaxSq <= maxDistDegSqSafe) {
							continue;
						}
						distance = b.distance(p);
					} else {
						double dLatA = pLatDeg - aLatDeg;
						double dLonA = pLonDeg - aLonDeg;
						double dLatASq = dLatA * dLatA;
						double dLonASq = dLonA * dLonA;
						double apMaxSq = dLatASq + dLonASq * cosMaxSq;
						if (apMaxSq < MAX_FLAT_DEG_SQ && apMaxSq <= maxDistDegSqSafe) {
							continue;
						}
						double dLatB = pLatDeg - bLatDeg;
						double dLonB = pLonDeg - bLonDeg;
						double dLatBSq = dLatB * dLatB;
						double dLonBSq = dLonB * dLonB;
						double bpMaxSq = dLatBSq + dLonBSq * cosMaxSq;
						if (bpMaxSq < MAX_FLAT_DEG_SQ && bpMaxSq <= maxDistDegSqSafe) {
							continue;
						}
						if (abDegSq > 0.0 && apMaxSq < MAX_FLAT_DEG_SQ && bpMaxSq < MAX_FLAT_DEG_SQ) {
							double apMinSq = dLatASq + dLonASq * cosMinSq;
							double bpMinSq = dLatBSq + dLonBSq * cosMinSq;
							double diffLo = abDegSq + apMinSq - bpMaxSq;
							double diffHi = abDegSq + apMaxSq - bpMinSq;
							double maxAbsDiff = Math.max(Math.abs(diffLo), Math.abs(diffHi));
							if (maxAbsDiff * maxAbsDiff < 4.0 * abDegSq * apMinSq) {
								double minAbsDiff = diffLo > 0.0 ? diffLo : (diffHi < 0.0 ? -diffHi : 0.0);
								double hUpperSq = apMaxSq - (minAbsDiff * minAbsDiff) / (4.0 * abDegSq);
								if (hUpperSq <= maxDistDegSqSafe) {
									continue;
								}
							}
						}
						distance = p.distToLineSegment(a, b, ab);
					}

					if (distance > maxDistance) {
						maxDistance = distance;
						maxIndex = i;
						maxDistDeg = maxDistance * DEG_PER_METER;
						maxDistDegSq = maxDistDeg * maxDistDeg;
						maxDistDegSqSafe = maxDistDegSq * (1.0 - 1e-9);
					}
				}
			} else {
				useFastPath = false;
			}
		}

		if (!useFastPath) {
			// Fallback for very long or near-polar segments
			for (int i = endIndex - 1; i > startIndex; i--) {
				Coord p = points.get(i);
				double distance = p.shortestDistToLineSegment(a, b);
				if (distance > maxDistance) {
					maxDistance = distance;
					maxIndex = i;
				}
			}
		}

		if (maxIndex != -1) {
			// Call recursive for both parts
			douglasPeucker(points, maxIndex, endIndex, allowedError);
			douglasPeucker(points, startIndex, maxIndex, allowedError);
		}
		else {
			// All points in tolerance, delete all of them.
			if (span > 4) {
				// faster than many repeated remove actions
				points.subList(startIndex + 1, endIndex).clear();
			} else {
				for (int i = endIndex - 1; i > startIndex; i--) {
					points.remove(i);
				}
			}
		}
	}
}
