/*
 * Copyright (C) 2014 Gerd Petermann
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3 or
 * version 2 as published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * General Public License for more details.
 */
package uk.me.parabola.util;


import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import uk.me.parabola.imgfmt.app.Coord;


/**
 * A kd-tree (2D) implementation to solve the nearest neighbor problem.
 * The tree is not explicitly balanced unless built via {@link #buildBalanced(List)}.
 * 
 * @author Gerd Petermann
 *
 */
public class KdTree <T extends Locatable> {
	private static final boolean ROOT_NODE_USES_LONGITUDE = false;
	private static final double DEG_PER_HP = 360.0 / (1L << 30);
	private static final double HP_PER_DEG = (1L << 30) / 360.0;
	
	private class KdNode {
		T point;
		final int hpLat;
		final int hpLon;
		KdNode left;
		KdNode right;

		KdNode(T p) {
			point = p;
			Coord c = p.getLocation();
			hpLat = c.getHighPrecLat();
			hpLon = c.getHighPrecLon();
		}
	}
	// the tree root
    private KdNode root;
    // number of saved objects  
    private int size;

    // helpers for findNextPoint / findClosePoints
    private T nextPoint;
    private double minDist;
    private double maxDist;
    private double maxDistLo;
    private double maxDistHi;
    private int queryHpLat;
    private int queryHpLon;
    private int maxLatHp;
    private int maxLonHp;
    private int maxLonHpOuter;
    private double queryLatDeg;
    private double queryLonDeg;
    private double queryCosLat;
    private double queryMinCosLat;
    private double queryMinCosLatSq;
    private double queryMaxCosLatSq;
    private Collection<T> resultCollection;

    /**
     *  create an empty tree
     */
	public KdTree() {
		root = null;
	}

	public long size()
	{
		return size;
	}

	
	/**
	 * Add a point to the tree.
	 * @param toAdd
	 */
	public void add(T toAdd) {
		size++;
		root = add(toAdd, root, ROOT_NODE_USES_LONGITUDE);
	}

	/**
	 * Build a balanced kd-tree from the given list of points (replaces any existing nodes).
	 * The input list is reordered in place.
	 * @param points points to insert
	 */
	public void buildBalanced(List<T> points) {
		size = points.size();
		if (size == 0) {
			root = null;
			return;
		}
		@SuppressWarnings("unchecked")
		T[] arr = (T[]) points.toArray(new Locatable[size]);
		root = buildSubtree(arr, 0, size - 1, ROOT_NODE_USES_LONGITUDE);
	}

	private KdNode buildSubtree(T[] arr, int lo, int hi, boolean useLongitude) {
		if (lo > hi)
			return null;
		if (lo == hi)
			return new KdNode(arr[lo]);
		int mid = (lo + hi) >>> 1;
		quickSelect(arr, lo, hi, mid, useLongitude);
		KdNode node = new KdNode(arr[mid]);
		node.left = buildSubtree(arr, lo, mid - 1, !useLongitude);
		node.right = buildSubtree(arr, mid + 1, hi, !useLongitude);
		return node;
	}

	private static <T extends Locatable> int axisCoord(T item, boolean useLongitude) {
		Coord c = item.getLocation();
		return useLongitude ? c.getHighPrecLon() : c.getHighPrecLat();
	}

	private static <T extends Locatable> void quickSelect(T[] arr, int lo, int hi, int k, boolean useLongitude) {
		while (lo < hi) {
			// median-of-three pivot selection to avoid worst-case O(n^2)
			int mid = (lo + hi) >>> 1;
			int a = axisCoord(arr[lo], useLongitude);
			int b = axisCoord(arr[mid], useLongitude);
			int c = axisCoord(arr[hi], useLongitude);
			int pivotIdx;
			if (a < b) {
				pivotIdx = (b < c) ? mid : (a < c ? hi : lo);
			} else {
				pivotIdx = (a < c) ? lo : (b < c ? hi : mid);
			}
			int pivotVal = axisCoord(arr[pivotIdx], useLongitude);
			// 3-way Dutch National Flag partition handles duplicate coordinates in O(n)
			int lt = lo;
			int i = lo;
			int gt = hi;
			while (i <= gt) {
				int v = axisCoord(arr[i], useLongitude);
				if (v < pivotVal) {
					T tmp = arr[lt];
					arr[lt] = arr[i];
					arr[i] = tmp;
					lt++;
					i++;
				} else if (v > pivotVal) {
					T tmp = arr[i];
					arr[i] = arr[gt];
					arr[gt] = tmp;
					gt--;
				} else {
					i++;
				}
			}
			if (k < lt) {
				hi = lt - 1;
			} else if (k > gt) {
				lo = gt + 1;
			} else {
				return;
			}
		}
	}

	/**
	 * Compares the given axis of both points. 
	 * @param longitude <code>true</code>: compare longitude; <code>false</code> compare latitude
	 * @param c1 a point
	 * @param c2 another point
	 * @return <code>true</code> the axis value of c1 is smaller than c2; 
	 * 		<code>false</code> the axis value of c1 is equal or larger than c2
	 */
	private boolean isSmaller(boolean longitude, Coord c1, Coord c2) {
		if (longitude) {
			return c1.getHighPrecLon() < c2.getHighPrecLon();
		} else {
			return c1.getHighPrecLat() < c2.getHighPrecLat();
		}
	}
	
	/**
	 * Recursive routine to find the right place for inserting a point into the tree.  
	 * @param toAdd the point to add
	 * @param tree the subtree root node where to add (maybe <code>null</code>)
	 * @param useLongitude <code>true</code> the tree node uses longitude for comparison; 
	 * 		<code>false</code> the tree node uses latitude for comparison
	 * @return the subtree root node after insertion
	 */
	private KdNode add(T toAdd, KdNode tree, boolean useLongitude) {
		if (tree == null) {
			tree = new KdNode(toAdd);
		} else {
			if (isSmaller(useLongitude, toAdd.getLocation(), tree.point.getLocation())) {
				tree.left = add(toAdd, tree.left, !useLongitude);
			} else {
				tree.right = add(toAdd, tree.right, !useLongitude);
			}
		}
		return tree;
	}
    
	/**
	 * Searches for the point that has smallest distance to the given point.
	 * @param p the given point
	 * @return the point with shortest distance to <var>p</var>
	 */
	public T findNextPoint(Locatable p) {
		// reset 
		minDist = Double.MAX_VALUE;
		maxDist = -1; 
		resultCollection = null;
		nextPoint = null;
		Coord c = p.getLocation();
		queryLatDeg = c.getLatDegrees();
		queryLonDeg = c.getLonDegrees();
		queryCosLat = Math.cos(Math.PI / 180 * Math.abs(queryLatDeg));
		
		findNextPoint(c, root, ROOT_NODE_USES_LONGITUDE);
		return nextPoint;
	}

	/**
	 * Searches for the points that have at most <var>maxDist</var> distance to the given point.  
	 * @param p the given point
	 * @param maxDist the allowed distance in metres
	 * @return the points within distance <var>maxDist</var> to <var>p</var>
	 */
	public Set<T> findClosePoints(Locatable p, double maxDist) {
		Set<T> set = new LinkedHashSet<>();
		findClosePoints(p, maxDist, set);
		return set;
	}

	/**
	 * Searches for the points that have at most <var>maxDist</var> distance to the given point,
	 * adding them to <var>out</var>.
	 * @param p the given point
	 * @param maxDist the allowed distance in metres
	 * @param out collection receiving matching points
	 */
	public void findClosePoints(Locatable p, double maxDist, Collection<T> out) {
		if (root == null)
			return;
		double maxDistDeg = maxDist * 360 / Coord.U;
		this.maxDist = maxDistDeg * maxDistDeg; // convert maxDist in meter to distanceInDegreesSquared
		this.resultCollection = out;
		Coord c = p.getLocation();
		queryHpLat = c.getHighPrecLat();
		queryHpLon = c.getHighPrecLon();
		queryLatDeg = c.getLatDegrees();
		queryLonDeg = c.getLonDegrees();
		double absLat = Math.abs(queryLatDeg);
		queryCosLat = Math.cos(Math.PI / 180 * absLat);
		double maxLat = absLat + maxDistDeg;
		queryMinCosLat = maxLat >= 90.0 ? 0.0 : Math.cos(Math.PI / 180 * maxLat);
		if (absLat < 89.0 && maxDistDeg < 1.0 && Math.abs(queryLonDeg) < 178.0 && queryMinCosLat > 1e-6) {
			double minLat = Math.max(0.0, absLat - maxDistDeg);
			double maxCosLat = Math.cos(Math.PI / 180 * minLat);
			queryMinCosLatSq = queryMinCosLat * queryMinCosLat;
			queryMaxCosLatSq = maxCosLat * maxCosLat;
			maxDistLo = this.maxDist * (1.0 - 1e-9);
			maxDistHi = this.maxDist * (1.0 + 1e-9);
			maxLatHp = (int) Math.ceil(maxDistDeg * HP_PER_DEG) + 2;
			maxLonHp = (int) Math.ceil((maxDistDeg / queryCosLat) * HP_PER_DEG) + 2;
			maxLonHpOuter = (int) Math.ceil((maxDistDeg / queryMinCosLat) * HP_PER_DEG) + 2;
			findClosePointsFast(c, root, ROOT_NODE_USES_LONGITUDE);
		} else {
			findClosePointsRecursive(c, root, ROOT_NODE_USES_LONGITUDE);
		}
		this.resultCollection = null;
	}

	private void findClosePointsFast(Coord p, KdNode tree, boolean useLongitude) {
		if (tree == null)
			return;
		if (tree.left == null && tree.right == null) {
			checkCloseNodeFast(tree, p);
			return;
		}
		int diff = useLongitude ? (queryHpLon - tree.hpLon) : (queryHpLat - tree.hpLat);
		boolean smaller = diff < 0;
		findClosePointsFast(p, smaller ? tree.left : tree.right, !useLongitude);

		checkCloseNodeFast(tree, p);

		int absDiff = smaller ? -diff : diff;
		int limit = useLongitude ? maxLonHp : maxLatHp;
		if (absDiff <= limit) {
			findClosePointsFast(p, smaller ? tree.right : tree.left, !useLongitude);
		}
	}

	private void checkCloseNodeFast(KdNode tree, Coord p) {
		int dLatHp = tree.hpLat - queryHpLat;
		if (dLatHp < 0)
			dLatHp = -dLatHp;
		if (dLatHp > maxLatHp)
			return;
		int dLonHp = tree.hpLon - queryHpLon;
		if (dLonHp < 0)
			dLonHp = -dLonHp;
		if (dLonHp > maxLonHpOuter)
			return;
		double dLatDeg = dLatHp * DEG_PER_HP;
		double dLatSq = dLatDeg * dLatDeg;
		if (dLatSq > maxDistHi)
			return;
		double dLonDeg = dLonHp * DEG_PER_HP;
		double dLonSq = dLonDeg * dLonDeg;
		if (dLatSq + dLonSq * queryMinCosLatSq > maxDistHi)
			return;
		if (dLatSq + dLonSq * queryMaxCosLatSq <= maxDistLo) {
			resultCollection.add(tree.point);
			return;
		}
		if (tree.point.getLocation().distanceInDegreesSquared(p) <= maxDist) {
			resultCollection.add(tree.point);
		}
	}

	private double axisDistSq(Coord nodeLoc, boolean useLongitude) {
		if (useLongitude) {
			double lonDiff = Math.abs(queryLonDeg - nodeLoc.getLonDegrees());
			if (lonDiff > 180)
				lonDiff -= 360;
			lonDiff *= queryCosLat;
			return lonDiff * lonDiff;
		} else {
			double latDiff = Math.abs(queryLatDeg - nodeLoc.getLatDegrees());
			if (latDiff > 90)
				latDiff -= 180;
			return latDiff * latDiff;
		}
	}

	/**
	 * Recursive routine to find all elements within maxDist of p.
	 */
	private void findClosePointsRecursive(Coord p, KdNode tree, boolean useLongitude) {
		if (tree == null)
			return;

		Coord nodeLoc = tree.point.getLocation();
		if (tree.left == null && tree.right == null) {
			checkCloseNode(tree.point, nodeLoc, p);
			return;
		}

		boolean smaller = isSmaller(useLongitude, p, nodeLoc);
		findClosePointsRecursive(p, smaller ? tree.left : tree.right, !useLongitude);

		checkCloseNode(tree.point, nodeLoc, p);

		// do we have to search the other part of the tree?
		if (axisDistSq(nodeLoc, useLongitude) <= maxDist) {
			findClosePointsRecursive(p, smaller ? tree.right : tree.left, !useLongitude);
		}
	}

	private void checkCloseNode(T point, Coord nodeLoc, Coord p) {
		double latDiff = Math.abs(nodeLoc.getLatDegrees() - queryLatDeg);
		if (latDiff > 90)
			latDiff -= 180;
		double latDiffSq = latDiff * latDiff;
		if (latDiffSq > maxDist)
			return;
		if (queryMinCosLat > 0.0) {
			double lonDiff = Math.abs(nodeLoc.getLonDegrees() - queryLonDeg);
			if (lonDiff > 180)
				lonDiff -= 360;
			double minLonDiff = lonDiff * queryMinCosLat;
			if (latDiffSq + minLonDiff * minLonDiff > maxDist)
				return;
		}
		if (nodeLoc.distanceInDegreesSquared(p) <= maxDist) {
			resultCollection.add(point);
		}
	}

	/**
	 * Recursive routine to find the closest point.
	 * Closest point is in field nextPoint.
	 * 
	 * @param p the location of the given point
	 * @param tree the sub tree
	 * @param useLongitude gives the dimension to search in
	 */
	private void findNextPoint(Coord p, KdNode tree, boolean useLongitude) {
		if (tree == null)
			return;
		
		Coord nodeLoc = tree.point.getLocation();
		if (tree.left == null && tree.right == null) {
			processNode(tree, nodeLoc, p);
			return;
		}
		boolean smaller = isSmaller(useLongitude, p, nodeLoc);
		findNextPoint(p, smaller ? tree.left : tree.right, !useLongitude);

		processNode(tree, nodeLoc, p);
		// do we have to search the other part of the tree?
		if (axisDistSq(nodeLoc, useLongitude) < minDist) {
			findNextPoint(p, smaller ? tree.right : tree.left, !useLongitude);
		}
	}
	
	private void processNode(KdNode node, Coord nodeLoc, Coord p) {
		double dist = nodeLoc.distanceInDegreesSquared(p);
		if (dist < minDist) {
			nextPoint = node.point;
			minDist = dist;
		}
	}
} 
