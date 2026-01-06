package com.guideme.navigation.ml;

import android.content.Context;

import com.guideme.navigation.R;
import com.guideme.navigation.models.Direction;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.PathState;

/**
 * Segmentation-based navigation using center-of-mass detection.
 * OPTIMIZED FOR: Device in pocket with camera pointing forward (typical chest pocket orientation)
 *
 * This class analyzes a 256x256 segmentation mask (1 = sidewalk, 0 = obstacle) and:
 * - Analyzes multiple horizontal bands at different depths (near, mid, far)
 * - Computes sidewalk center-of-mass position in each band
 * - Uses adaptive weighting to handle perspective distortion from pocket angle
 * - Compares sidewalk center with camera center (x=128) to determine alignment
 * - Detects obstacles by analyzing sidewalk coverage
 * - Provides guidance messages with temporal smoothing
 */
public class SegmentationNavigator {

    private final Context context;

    private static final int MASK_SIZE = 256;
    private static final int CAMERA_CENTER_X = MASK_SIZE / 2;

    private static final int ROW_NEAR = 220;
    private static final int ROW_MID  = 190;
    private static final int ROW_FAR  = 160;

    private static final float MIN_SIDEWALK_PIXELS = 15.0f;
    private static final int CENTER_OFFSET_THRESHOLD = 35;
    private static final int CRITICAL_EDGE_THRESHOLD = 50;
    
    private static final float BLOCKED_COVERAGE_THRESHOLD = 0.15f;
    private static final float GOOD_COVERAGE_THRESHOLD = 0.40f;

    private static final float HIGH_DISTORTION_RATIO = 1.5f;

    private static final int EDGE_CONFIRMATION_FRAMES = 2;
    private static final int CENTER_CONFIRMATION_FRAMES = 3;
    private static final int CRITICAL_CONFIRMATION_FRAMES = 1;
    private int leftEdgeCounter = 0;
    private int rightEdgeCounter = 0;
    private int centerCounter = 0;
    
    private static final int CENTER_HISTORY_SIZE = 5;
    private int[] centerHistory = new int[CENTER_HISTORY_SIZE];
    private int centerHistoryIndex = 0;
    private boolean centerHistoryFull = false;

    private int blockedCounter = 0;
    private static final int BLOCKED_THRESHOLD = 2;

    private Direction lastConfirmedDirection = Direction.CENTER;

    /**
     * Constructor
     * @param context Context for accessing string resources
     */
    public SegmentationNavigator(Context context) {
        this.context = context;

        for (int i = 0; i < CENTER_HISTORY_SIZE; i++) {
            centerHistory[i] = CAMERA_CENTER_X;
        }
    }

    /**
     * Compute navigation guidance from a 256x256 segmentation mask using center-of-mass detection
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
            return createResult(
                    PathState.BLOCKED_NEAR,
                    Direction.NONE,
                    "Error: Invalid mask",
                    0, 0, 0
            );
        }

        float coverageNear = analyzeSidewalkCoverage(mask256, ROW_NEAR);
        float coverageMid = analyzeSidewalkCoverage(mask256, ROW_MID);
        float coverageFar = analyzeSidewalkCoverage(mask256, ROW_FAR);
        
        float avgCoverage = (coverageNear + coverageMid + coverageFar) / 3.0f;

        PathState pathState;
        Direction direction;
        String baseMessage;

        if (avgCoverage < BLOCKED_COVERAGE_THRESHOLD) {

            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk blocked ahead, slow down";

            // Check all rows, prioritize furthest for earliest warning
            int centerFar = computeSidewalkCenterX(mask256, ROW_FAR);    // ~8-12 feet
            int centerMid = computeSidewalkCenterX(mask256, ROW_MID);    // ~4-6 feet
            int centerNear = computeSidewalkCenterX(mask256, ROW_NEAR);  // ~1-3 feet

            // Use the furthest available sidewalk detection
            int guidanceCenter = -1;
            if (centerFar >= 0) {
                guidanceCenter = centerFar;  // Best: far detection available
            } else if (centerMid >= 0) {
                guidanceCenter = centerMid;  // Medium: mid detection available
            } else if (centerNear >= 0) {
                guidanceCenter = centerNear; // Last resort: near detection
            }

            // Provide directional guidance if any sidewalk detected
            if (guidanceCenter >= 0) {
                if (guidanceCenter < CAMERA_CENTER_X - 20) {
                    direction = Direction.LEFT;
                    baseMessage = "Obstacle ahead, move slightly left";
                } else if (guidanceCenter > CAMERA_CENTER_X + 20) {
                    direction = Direction.RIGHT;
                    baseMessage = "Obstacle ahead, move slightly right";
                }
            }
            
            resetCenteringCounters();
        }

        else if (avgCoverage >= GOOD_COVERAGE_THRESHOLD) {
            pathState = PathState.CLEAR;
            
            int smartCenter = computeSmartSidewalkCenter(mask256);
            
            if (smartCenter >= 0) {

                addToHistory(smartCenter);
                
                int smoothedCenter = getSmoothedCenter();
                
                SidewalkAnalysis near = analyzeSidewalkAtRow(mask256, ROW_NEAR);
                SidewalkAnalysis mid = analyzeSidewalkAtRow(mask256, ROW_MID);
                SidewalkAnalysis far = analyzeSidewalkAtRow(mask256, ROW_FAR);
                
                boolean centersConsistent = areCentersConsistent(near, mid, far);
                
                int offset = smoothedCenter - CAMERA_CENTER_X;
                
                Direction currentFrameDirection;
                boolean isCritical = false;
                
                if (offset < -CRITICAL_EDGE_THRESHOLD && centersConsistent) {

                    currentFrameDirection = Direction.LEFT;
                    isCritical = true;
                } else if (offset > CRITICAL_EDGE_THRESHOLD && centersConsistent) {

                    currentFrameDirection = Direction.RIGHT;
                    isCritical = true;
                } else if (offset < -CENTER_OFFSET_THRESHOLD && centersConsistent) {

                    currentFrameDirection = Direction.LEFT;
                } else if (offset > CENTER_OFFSET_THRESHOLD && centersConsistent) {

                    currentFrameDirection = Direction.RIGHT;
                } else {
                    currentFrameDirection = Direction.CENTER;
                }
                
                direction = confirmDirection(currentFrameDirection, isCritical);
                
                if (direction == Direction.LEFT) {
                    if (offset < -CRITICAL_EDGE_THRESHOLD) {
                        baseMessage = "WARNING: " + context.getString(R.string.near_right_edge);
                    } else {
                        baseMessage = context.getString(R.string.near_right_edge);
                    }
                } else if (direction == Direction.RIGHT) {
                    if (offset > CRITICAL_EDGE_THRESHOLD) {
                        baseMessage = "WARNING: " + context.getString(R.string.near_left_edge);
                    } else {
                        baseMessage = context.getString(R.string.near_left_edge);
                    }
                } else {
                    baseMessage = "On track";
                }
                
            } else {

                direction = lastConfirmedDirection;
                if (direction == Direction.CENTER) {
                    baseMessage = "On track";
                } else {
                    baseMessage = "Path unclear, maintain position";
                }
            }
        }

        else {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk unclear ahead, slow down";
            // Check all rows for directional guidance even in middle zone
            int centerFar = computeSidewalkCenterX(mask256, ROW_FAR);
            int centerMid = computeSidewalkCenterX(mask256, ROW_MID);
            int centerNear = computeSidewalkCenterX(mask256, ROW_NEAR);

            int guidanceCenter = -1;
            if (centerFar >= 0) {
                guidanceCenter = centerFar;
            } else if (centerMid >= 0) {
                guidanceCenter = centerMid;
            } else if (centerNear >= 0) {
                guidanceCenter = centerNear;
            }

            if (guidanceCenter >= 0) {
                if (guidanceCenter < CAMERA_CENTER_X - 20) {
                    direction = Direction.LEFT;
                    baseMessage = "Obstacle ahead, move slightly left";
                } else if (guidanceCenter > CAMERA_CENTER_X + 20) {
                    direction = Direction.RIGHT;
                    baseMessage = "Obstacle ahead, move slightly right";
                }
            }
            resetCenteringCounters();
        }

        if (pathState == PathState.BLOCKED_NEAR) {
            blockedCounter++;
        } else {
            blockedCounter = 0;
        }

        if (pathState == PathState.BLOCKED_NEAR && blockedCounter < BLOCKED_THRESHOLD) {
            pathState = PathState.CLEAR;
            direction = lastConfirmedDirection;
            baseMessage = direction == Direction.CENTER ? "On track" : "Maintain position";
        }

        GuidanceResult result = createResult(
                pathState,
                direction,
                baseMessage,
                (int)(coverageNear * 100),
                (int)(coverageMid * 100),
                (int)(coverageFar * 100)
        );

        return result;
    }

    /**
     * Compute the horizontal center-of-mass of the sidewalk at a specific row.
     * This finds where the sidewalk center actually is, regardless of perspective.
     *
     * @param mask256 The segmentation mask
     * @param rowY The row (y-coordinate) to analyze
     * @return X-coordinate of sidewalk center, or -1 if insufficient sidewalk detected
     */
    private int computeSidewalkCenterX(float[][][] mask256, int rowY) {
        if (rowY < 0 || rowY >= MASK_SIZE) {
            return -1;
        }

        float totalSidewalk = 0;
        float weightedSum = 0;

        for (int x = 0; x < MASK_SIZE; x++) {
            float sidewalkValue = mask256[rowY][x][0];
            if (sidewalkValue > 0.5f) {
                totalSidewalk += sidewalkValue;
                weightedSum += x * sidewalkValue;
            }
        }

        if (totalSidewalk < MIN_SIDEWALK_PIXELS) {
            return -1;
        }

        return (int)(weightedSum / totalSidewalk);
    }

    /**
     * Analyze what percentage of a row is sidewalk (coverage ratio).
     * This helps detect obstacles - low coverage = blocked path.
     *
     * @param mask256 The segmentation mask
     * @param rowY The row (y-coordinate) to analyze
     * @return Ratio of sidewalk pixels (0.0 to 1.0)
     */
    private float analyzeSidewalkCoverage(float[][][] mask256, int rowY) {
        if (rowY < 0 || rowY >= MASK_SIZE) {
            return 0.0f;
        }

        int sidewalkPixels = 0;

        for (int x = 0; x < MASK_SIZE; x++) {
            if (mask256[rowY][x][0] > 0.5f) {
                sidewalkPixels++;
            }
        }

        return (float) sidewalkPixels / MASK_SIZE;
    }

    /**
     * Add center position to smoothing history
     */
    private void addToHistory(int center) {
        centerHistory[centerHistoryIndex] = center;
        centerHistoryIndex = (centerHistoryIndex + 1) % CENTER_HISTORY_SIZE;
        if (!centerHistoryFull && centerHistoryIndex == 0) {
            centerHistoryFull = true;
        }
    }

    /**
     * Get smoothed center using moving average of recent measurements
     */
    private int getSmoothedCenter() {
        int sum = 0;
        int count = centerHistoryFull ? CENTER_HISTORY_SIZE : centerHistoryIndex;
        
        for (int i = 0; i < count; i++) {
            sum += centerHistory[i];
        }
        
        return count > 0 ? sum / count : CAMERA_CENTER_X;
    }

    /**
     * Check if centers at all 3 depths are consistent (pointing same direction)
     * This prevents false warnings from noise in single row
     */
    private boolean areCentersConsistent(SidewalkAnalysis near, SidewalkAnalysis mid, SidewalkAnalysis far) {
        if (!near.valid || !mid.valid || !far.valid) {
            return false;
        }
        
        int nearOffset = near.centerX - CAMERA_CENTER_X;
        int midOffset = mid.centerX - CAMERA_CENTER_X;
        int farOffset = far.centerX - CAMERA_CENTER_X;
        
        boolean nearLeft = nearOffset < -12;
        boolean midLeft = midOffset < -12;
        boolean farLeft = farOffset < -12;
        
        boolean nearRight = nearOffset > 12;
        boolean midRight = midOffset > 12;
        boolean farRight = farOffset > 12;
        
        int leftCount = (nearLeft ? 1 : 0) + (midLeft ? 1 : 0) + (farLeft ? 1 : 0);
        int rightCount = (nearRight ? 1 : 0) + (midRight ? 1 : 0) + (farRight ? 1 : 0);
        
        boolean consistent = (leftCount >= 2) || (rightCount >= 2) || 
                           (leftCount == 0 && rightCount == 0);
        
        return consistent;
    }

    /**
     * Confirm direction change only after seeing it consistently for multiple frames
     * This prevents oscillation and false warnings when standing still
     * 
     * @param currentFrameDirection The direction detected in current frame
     * @param isCritical True if this is a critical edge situation (faster response)
     */
    private Direction confirmDirection(Direction currentFrameDirection, boolean isCritical) {

        if (currentFrameDirection == Direction.LEFT) {
            leftEdgeCounter++;
            rightEdgeCounter = 0;
            centerCounter = 0;
        } else if (currentFrameDirection == Direction.RIGHT) {
            rightEdgeCounter++;
            leftEdgeCounter = 0;
            centerCounter = 0;
        } else {
            centerCounter++;
            leftEdgeCounter = 0;
            rightEdgeCounter = 0;
        }
        

        int requiredLeftConfirm = isCritical ? CRITICAL_CONFIRMATION_FRAMES : EDGE_CONFIRMATION_FRAMES;
        int requiredRightConfirm = isCritical ? CRITICAL_CONFIRMATION_FRAMES : EDGE_CONFIRMATION_FRAMES;
        int requiredCenterConfirm = CENTER_CONFIRMATION_FRAMES;
        
        if (leftEdgeCounter >= requiredLeftConfirm) {
            lastConfirmedDirection = Direction.LEFT;
            return Direction.LEFT;
        } else if (rightEdgeCounter >= requiredRightConfirm) {
            lastConfirmedDirection = Direction.RIGHT;
            return Direction.RIGHT;
        } else if (centerCounter >= requiredCenterConfirm) {
            lastConfirmedDirection = Direction.CENTER;
            return Direction.CENTER;
        }
        
        return lastConfirmedDirection;
    }

    /**
     * Reset all centering counters
     */
    private void resetCenteringCounters() {
        leftEdgeCounter = 0;
        rightEdgeCounter = 0;
        centerCounter = 0;
    }

    /**
     * Enhanced sidewalk analysis that includes edge detection and width measurement.
     * Used for detecting perspective distortion and adaptive weighting.
     */
    private static class SidewalkAnalysis {
        int centerX;
        int leftEdge;
        int rightEdge;
        int width;
        float coverage;
        boolean valid;
        
        SidewalkAnalysis(int centerX, int leftEdge, int rightEdge, float coverage) {
            this.centerX = centerX;
            this.leftEdge = leftEdge;
            this.rightEdge = rightEdge;
            this.width = (leftEdge >= 0 && rightEdge >= 0) ? rightEdge - leftEdge : 0;
            this.coverage = coverage;
            this.valid = centerX >= 0 && width > 0;
        }
    }

    /**
     * Analyze sidewalk at a specific row, including edges, width, and center-of-mass.
     * This comprehensive analysis enables perspective distortion detection.
     *
     * @param mask256 The segmentation mask
     * @param rowY The row to analyze
     * @return SidewalkAnalysis containing all measurements
     */
    private SidewalkAnalysis analyzeSidewalkAtRow(float[][][] mask256, int rowY) {
        if (rowY < 0 || rowY >= MASK_SIZE) {
            return new SidewalkAnalysis(-1, -1, -1, 0);
        }

        float totalSidewalk = 0;
        float weightedSum = 0;
        int leftEdge = -1;
        int rightEdge = -1;
        int sidewalkPixels = 0;

        for (int x = 0; x < MASK_SIZE; x++) {
            float sidewalkValue = mask256[rowY][x][0];
            if (sidewalkValue > 0.5f) {
                if (leftEdge == -1) leftEdge = x;
                rightEdge = x;
                
                totalSidewalk += sidewalkValue;
                weightedSum += x * sidewalkValue;
                sidewalkPixels++;
            }
        }

        float coverage = (float)sidewalkPixels / MASK_SIZE;
        
        if (totalSidewalk < MIN_SIDEWALK_PIXELS) {
            return new SidewalkAnalysis(-1, leftEdge, rightEdge, coverage);
        }

        int centerX = (int)(weightedSum / totalSidewalk);
        return new SidewalkAnalysis(centerX, leftEdge, rightEdge, coverage);
    }

    /**
     * Compute smart sidewalk center with adaptive weighting based on perspective distortion.
     * 
     * POCKET-FORWARD OPTIMIZATION:
     * - Detects when camera is angled downward (typical pocket orientation)
     * - Reduces weight of nearest row which shows distorted ground
     * - Increases weight of farther rows that show actual walking path
     * - Result: Stable centering guidance regardless of exact pocket angle
     *
     * @param mask256 The segmentation mask
     * @return X-coordinate of weighted sidewalk center, or -1 if cannot determine
     */
    private int computeSmartSidewalkCenter(float[][][] mask256) {

        SidewalkAnalysis near = analyzeSidewalkAtRow(mask256, ROW_NEAR);
        SidewalkAnalysis mid = analyzeSidewalkAtRow(mask256, ROW_MID);
        SidewalkAnalysis far = analyzeSidewalkAtRow(mask256, ROW_FAR);
        
        boolean highDistortion = false;
        if (near.valid && far.valid && far.width > 20) {
            float widthRatio = (float)near.width / far.width;
            if (widthRatio > HIGH_DISTORTION_RATIO) {
                highDistortion = true;
            }
        }
        
        float weightNear, weightMid, weightFar;
        
        if (highDistortion) {

            weightNear = 0.10f;
            weightMid = 0.45f;
            weightFar = 0.45f;
        } else {

            weightNear = 0.25f;
            weightMid = 0.45f;
            weightFar = 0.30f;
        }
        
        float totalWeight = 0;
        float weightedCenterSum = 0;
        
        if (near.valid) {
            weightedCenterSum += near.centerX * weightNear;
            totalWeight += weightNear;
        }
        if (mid.valid) {
            weightedCenterSum += mid.centerX * weightMid;
            totalWeight += weightMid;
        }
        if (far.valid) {
            weightedCenterSum += far.centerX * weightFar;
            totalWeight += weightFar;
        }
        
        if (totalWeight < 0.1f) {
            return -1;
        }
        
        int smartCenter = (int)(weightedCenterSum / totalWeight);

        return smartCenter;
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
        resetCenteringCounters();
        lastConfirmedDirection = Direction.CENTER;
        centerHistoryIndex = 0;
        centerHistoryFull = false;
        for (int i = 0; i < CENTER_HISTORY_SIZE; i++) {
            centerHistory[i] = CAMERA_CENTER_X;
        }
    }
}
