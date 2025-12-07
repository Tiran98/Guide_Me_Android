package com.guideme.navigation.ml;

import android.util.Log;

import com.guideme.navigation.models.Direction;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.PathState;

/**
 * Phase 1: Segmentation-based navigation using "clear distance" row-scanning logic.
 * 
 * This class analyzes a 256x256 segmentation mask (1 = sidewalk, 0 = obstacle) and:
 * - Focuses on the bottom 40% of the mask (nearest area to user)
 * - Splits that region into LEFT, CENTER, RIGHT lanes
 * - Computes a "clear distance" for each lane by scanning bottom → upwards
 * - Decides the best walking direction
 * - Provides guidance messages with temporal smoothing
 */
public class SegmentationNavigator {
    private static final String TAG = "SegmentationNavigator";

    // Navigation constants
    private static final int MASK_SIZE = 256;
    
    // Define near zone: bottom 40% of mask (~102 rows from y=153 to y=255)
    private static final float NEAR_ZONE_FRACTION = 0.4f;
    private static final int NEAR_START_Y = (int) ((1.0f - NEAR_ZONE_FRACTION) * MASK_SIZE); // ~153
    
    // Lane boundaries (divide width into 3 equal parts)
    private static final int LEFT_START = 0;
    private static final int LEFT_END = MASK_SIZE / 3;           // 0-85
    private static final int CENTER_START = MASK_SIZE / 3;
    private static final int CENTER_END = (MASK_SIZE * 2) / 3;   // 85-170
    private static final int RIGHT_START = (MASK_SIZE * 2) / 3;
    private static final int RIGHT_END = MASK_SIZE;              // 170-256
    
    // Decision thresholds
    private static final int BLOCKED_ROWS_MAX = 3;     // If all lanes have <= 3 clear rows, treat as blocked
    private static final int MIN_CLEAR_ROWS = 8;       // Minimum rows to consider a lane "good"
    private static final int MARGIN = 3;                // Acceptable difference between center and best lane
    
    // Temporal smoothing
    private int blockedCounter = 0;
    private static final int BLOCKED_THRESHOLD = 2;     // Must be blocked for 2 frames to confirm

    /**
     * Compute navigation guidance from a 256x256 segmentation mask
     * 
     * @param mask256 2D array where mask[y][x] represents the segmentation:
     *                1.0 = sidewalk/walkable, 0.0 = obstacle/non-walkable
     * @return GuidanceResult with path state, direction, and message
     */
    public GuidanceResult computeGuidanceFromMask(float[][][] mask256) {
        if (mask256 == null || mask256.length != MASK_SIZE || 
            mask256[0].length != MASK_SIZE || mask256[0][0].length != 1) {
            Log.e(TAG, "Invalid mask dimensions");
            return createResult(PathState.BLOCKED_NEAR, Direction.NONE, 
                "Error: Invalid mask", 0, 0, 0);
        }

        // Extract near zone and compute clear distances for each lane
        int distLeft = computeLaneClearDistance(mask256, LEFT_START, LEFT_END);
        int distCenter = computeLaneClearDistance(mask256, CENTER_START, CENTER_END);
        int distRight = computeLaneClearDistance(mask256, RIGHT_START, RIGHT_END);

        Log.d(TAG, String.format("Clear distances - L:%d C:%d R:%d", distLeft, distCenter, distRight));

        // Find maximum clear distance
        int maxDist = Math.max(distLeft, Math.max(distCenter, distRight));

        // Apply decision logic
        PathState pathState;
        Direction direction;
        String baseMessage;

        // Case A: Completely blocked (all lanes very short)
        if (maxDist <= BLOCKED_ROWS_MAX) {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk blocked ahead, slow down";
        }
        // Case B: Center is good enough
        else if (distCenter >= MIN_CLEAR_ROWS && (maxDist - distCenter) <= MARGIN) {
            pathState = PathState.CLEAR;
            direction = Direction.CENTER;
            baseMessage = "Keep straight";
        }
        // Case C: Left lane is best
        else if (distLeft == maxDist && distLeft >= MIN_CLEAR_ROWS) {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.LEFT;
            baseMessage = "Obstacle ahead, move slightly left";
        }
        // Case D: Right lane is best
        else if (distRight == maxDist && distRight >= MIN_CLEAR_ROWS) {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.RIGHT;
            baseMessage = "Obstacle ahead, move slightly right";
        }
        // Case E: Best lane still too short
        else {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk unclear ahead, slow down";
        }

        // Apply temporal smoothing
        if (pathState == PathState.BLOCKED_NEAR) {
            blockedCounter++;
        } else {
            blockedCounter = 0;
        }

        // Only treat as blocked if persistent
        if (pathState == PathState.BLOCKED_NEAR && blockedCounter < BLOCKED_THRESHOLD) {
            Log.d(TAG, String.format("Blocked state not confirmed yet (counter=%d/%d)", 
                blockedCounter, BLOCKED_THRESHOLD));
            // Keep previous clear state temporarily
            pathState = PathState.CLEAR;
            direction = Direction.CENTER;
            baseMessage = "Keep straight";
        }

        GuidanceResult result = createResult(pathState, direction, baseMessage, 
            distLeft, distCenter, distRight);
        
        Log.d(TAG, "Guidance: " + result.toString());
        return result;
    }

    /**
     * Compute clear distance for a specific lane by scanning bottom → upwards
     * 
     * @param mask256 The segmentation mask
     * @param laneStart Starting x coordinate of the lane
     * @param laneEnd Ending x coordinate of the lane (exclusive)
     * @return Number of consecutive clear rows from the bottom
     */
    private int computeLaneClearDistance(float[][][] mask256, int laneStart, int laneEnd) {
        int laneWidth = laneEnd - laneStart;
        int clearRows = 0;

        // Scan from bottom (y=255) upwards to nearStartY (~153)
        for (int y = MASK_SIZE - 1; y >= NEAR_START_Y; y--) {
            int sidewalkPixels = 0;

            // Count sidewalk pixels in this row for this lane
            for (int x = laneStart; x < laneEnd; x++) {
                float pixelValue = mask256[y][x][0];
                if (pixelValue > 0.5f) { // Threshold to classify as sidewalk
                    sidewalkPixels++;
                }
            }

            // Check if >= 50% of lane width is sidewalk
            float sidewalkRatio = (float) sidewalkPixels / laneWidth;
            if (sidewalkRatio >= 0.5f) {
                clearRows++;
            } else {
                // Row is blocked, stop scanning
                break;
            }
        }

        return clearRows;
    }

    /**
     * Helper to create a GuidanceResult
     */
    private GuidanceResult createResult(PathState pathState, Direction direction, String baseMessage,
                                       int distLeft, int distCenter, int distRight) {
        return new GuidanceResult(pathState, direction, baseMessage, 
            distLeft, distCenter, distRight);
    }

    /**
     * Reset the navigator state (useful when starting a new navigation session)
     */
    public void reset() {
        blockedCounter = 0;
        Log.d(TAG, "Navigator state reset");
    }
}
