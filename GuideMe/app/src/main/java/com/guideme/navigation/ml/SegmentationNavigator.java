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
 * - Provides guidance messages with temporal smoothing + centering
 */
public class SegmentationNavigator {
    private static final String TAG = "SegmentationNavigator";

    // Navigation constants
    private static final int MASK_SIZE = 256;

    // Define near zone: bottom 40% of mask (~102 rows from y=153 to y=255)
    private static final float NEAR_ZONE_FRACTION = 0.4f;
    private static final int NEAR_START_Y =
            (int) ((1.0f - NEAR_ZONE_FRACTION) * MASK_SIZE); // ~153

    // Robustness tuning for row scanning
    private static final int IGNORE_BOTTOM_ROWS = 2;      // skip very bottom 2 rows
    private static final float ROW_CLEAR_THRESHOLD = 0.4f; // 40% of lane must be sidewalk
    private static final int MAX_FAILED_ROWS = 2;         // allow up to 2 bad rows in a row

    // Biased lanes for left-pocket carry
    // LEFT:   0      → 0.30W  (~0–77)
    // CENTER: 0.30W  → 0.75W  (~77–192)  <-- main walking corridor
    // RIGHT:  0.75W  → W      (~192–256)
    private static final int LEFT_START   = 0;
    private static final int LEFT_END     = (int) (MASK_SIZE * 0.30f);

    private static final int CENTER_START = LEFT_END;
    private static final int CENTER_END   = (int) (MASK_SIZE * 0.75f);

    private static final int RIGHT_START  = CENTER_END;
    private static final int RIGHT_END    = MASK_SIZE;

    // Decision thresholds for obstacle guidance
    private static final int BLOCKED_ROWS_MAX = 3;   // all lanes <= 3 rows → blocked near
    private static final int MIN_CLEAR_ROWS   = 13;  // min rows to consider a lane "good"
    private static final int MARGIN           = 3;   // how much better another lane can be

    // Centering sensitivity: how many rows difference between left & right
    // before we say "you are near left/right edge"
    private static final int SIDE_MARGIN_ROWS = 5;

    // Temporal smoothing
    private int blockedCounter = 0;
    private static final int BLOCKED_THRESHOLD = 2; // Must be blocked for 2 frames to confirm

    /**
     * Compute navigation guidance from a 256x256 segmentation mask
     *
     * @param mask256 3D array [H][W][1] where:
     *                1.0 = sidewalk/walkable, 0.0 = obstacle/non-walkable
     * @return GuidanceResult with path state, direction, and message
     */
    public GuidanceResult computeGuidanceFromMask(float[][][] mask256) {
        if (mask256 == null
                || mask256.length != MASK_SIZE
                || mask256[0].length != MASK_SIZE
                || mask256[0][0].length != 1) {
            Log.e(TAG, "Invalid mask dimensions");
            return createResult(
                    PathState.BLOCKED_NEAR,
                    Direction.NONE,
                    "Error: Invalid mask",
                    0, 0, 0
            );
        }

        // 1) Compute clear distances for each lane
        int distLeft   = computeLaneClearDistance(mask256, LEFT_START,   LEFT_END);
        int distCenter = computeLaneClearDistance(mask256, CENTER_START, CENTER_END);
        int distRight  = computeLaneClearDistance(mask256, RIGHT_START,  RIGHT_END);

        Log.d(TAG, String.format("Clear distances - L:%d C:%d R:%d",
                distLeft, distCenter, distRight));

        // 2) Base decision: blocked vs which side to avoid
        int maxDist = Math.max(distLeft, Math.max(distCenter, distRight));

        PathState pathState;
        Direction direction;
        String baseMessage;

        // Case A: Completely blocked (all lanes very short)
        if (maxDist <= BLOCKED_ROWS_MAX) {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk blocked ahead, slow down";
        }
        // Case B: Center is good enough → treat path as clear
        else if (distCenter >= MIN_CLEAR_ROWS && (maxDist - distCenter) <= MARGIN) {
            pathState = PathState.CLEAR;
            direction = Direction.CENTER;
            baseMessage = "Keep straight";
        }
        // Case C: Left lane is best → obstacle blocking center/right
        else if (distLeft == maxDist && distLeft >= MIN_CLEAR_ROWS) {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.LEFT;
            baseMessage = "Obstacle ahead, move slightly left";
        }
        // Case D: Right lane is best → obstacle blocking center/left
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

        // 3) Centering logic (only when path is generally CLEAR)
        if (pathState == PathState.CLEAR) {
            int diffRightLeft = distRight - distLeft; // >0 → right lane longer

            if (diffRightLeft > SIDE_MARGIN_ROWS) {
                // Right side has much more free space → user near left edge (road side)
                direction = Direction.RIGHT;
                baseMessage = "You are near the left edge, move slightly right.";
            } else if (diffRightLeft < -SIDE_MARGIN_ROWS) {
                // Left side has much more free space → user near right edge (building/grass)
                direction = Direction.LEFT;
                baseMessage = "You are near the right edge, move slightly left.";
            } else {
                // Roughly centered
                direction = Direction.CENTER;
                baseMessage = "Keep straight.";
            }
        }

        // 4) Temporal smoothing for BLOCKED state (to ignore single noisy frames)
        if (pathState == PathState.BLOCKED_NEAR) {
            blockedCounter++;
        } else {
            blockedCounter = 0;
        }

        if (pathState == PathState.BLOCKED_NEAR && blockedCounter < BLOCKED_THRESHOLD) {
            Log.d(TAG, String.format(
                    "Blocked state not confirmed yet (counter=%d/%d)",
                    blockedCounter, BLOCKED_THRESHOLD));

            // soften: temporarily treat as clear & keep user going straight
            pathState = PathState.CLEAR;
            direction = Direction.CENTER;
            baseMessage = "Keep straight";
        }

        GuidanceResult result = createResult(
                pathState,
                direction,
                baseMessage,
                distLeft,
                distCenter,
                distRight
        );

        Log.d(TAG, "Guidance: " + result.toString());
        return result;
    }

    /**
     * More robust lane distance:
     * - Skips the very bottom rows (often noisy).
     * - A row is CLEAR if sidewalkRatio >= ROW_CLEAR_THRESHOLD.
     * - We only stop after MAX_FAILED_ROWS consecutive bad rows.
     */
    private int computeLaneClearDistance(float[][][] mask256, int laneStart, int laneEnd) {
        int laneWidth = laneEnd - laneStart;  // laneEnd is exclusive
        int clearRows = 0;
        int failedRows = 0;

        // Scan from bottom-IGNORE_BOTTOM_ROWS upwards to NEAR_START_Y
        for (int y = MASK_SIZE - 1 - IGNORE_BOTTOM_ROWS; y >= NEAR_START_Y; y--) {
            int sidewalkPixels = 0;

            for (int x = laneStart; x < laneEnd; x++) {
                float pixelValue = mask256[y][x][0];
                if (pixelValue > 0.5f) { // classify pixel as sidewalk
                    sidewalkPixels++;
                }
            }

            float sidewalkRatio = (float) sidewalkPixels / laneWidth;

            if (sidewalkRatio >= ROW_CLEAR_THRESHOLD) {
                clearRows++;
                failedRows = 0;  // reset on a clear row
            } else {
                failedRows++;
                if (failedRows >= MAX_FAILED_ROWS) {
                    // consecutive bad rows → treat lane as blocked from here
                    break;
                }
            }
        }

        return clearRows;
    }

    /** Helper to create a GuidanceResult */
    private GuidanceResult createResult(
            PathState pathState,
            Direction direction,
            String baseMessage,
            int distLeft,
            int distCenter,
            int distRight
    ) {
        return new GuidanceResult(
                pathState,
                direction,
                baseMessage,
                distLeft,
                distCenter,
                distRight
        );
    }

    /** Reset the navigator state (useful when starting a new navigation session) */
    public void reset() {
        blockedCounter = 0;
        Log.d(TAG, "Navigator state reset");
    }
}
