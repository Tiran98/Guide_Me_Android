package com.guideme.navigation.ml;

import android.content.Context;
import android.util.Log;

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
    private static final String TAG = "SegmentationNavigator";

    private final Context context;

    // Navigation constants
    private static final int MASK_SIZE = 256;
    private static final int CAMERA_CENTER_X = MASK_SIZE / 2; // x=128, camera's center point

    // Horizontal bands for multi-depth analysis - OPTIMIZED for pocket-forward orientation
    // Rows adjusted to focus on actual walking path ahead, not immediate ground
    private static final int ROW_NEAR = 220;  // ~1-2m ahead (moved up from 240)
    private static final int ROW_MID  = 190;  // ~2.5-3.5m ahead (moved up from 200)
    private static final int ROW_FAR  = 160;  // ~4-6m ahead (moved up from 170)

    // Center-of-mass detection thresholds - STRICTER for precision
    private static final float MIN_SIDEWALK_PIXELS = 15.0f; // increased from 10 - need more data
    private static final int CENTER_OFFSET_THRESHOLD = 35;  // increased from 25 - less sensitive
    private static final int CRITICAL_EDGE_THRESHOLD = 50;  // very close to edge - urgent warning
    
    // Sidewalk coverage thresholds for obstacle detection
    private static final float BLOCKED_COVERAGE_THRESHOLD = 0.15f;  // <15% sidewalk = blocked
    private static final float GOOD_COVERAGE_THRESHOLD = 0.40f;     // >40% sidewalk = clear path

    // Perspective distortion detection
    private static final float HIGH_DISTORTION_RATIO = 1.5f;  // Width ratio threshold for detecting chest-height angle

    // Multi-frame consistency checking - NEW
    private static final int EDGE_CONFIRMATION_FRAMES = 2;  // Reduced from 3 - faster edge warnings
    private static final int CENTER_CONFIRMATION_FRAMES = 3; // Keep center stable
    private static final int CRITICAL_CONFIRMATION_FRAMES = 1; // Immediate warning for critical edges
    private int leftEdgeCounter = 0;
    private int rightEdgeCounter = 0;
    private int centerCounter = 0;
    
    // Smoothing history for center position - NEW
    private static final int CENTER_HISTORY_SIZE = 5;
    private int[] centerHistory = new int[CENTER_HISTORY_SIZE];
    private int centerHistoryIndex = 0;
    private boolean centerHistoryFull = false;

    // Temporal smoothing for blocked state
    private int blockedCounter = 0;
    private static final int BLOCKED_THRESHOLD = 2; // Must be blocked for 2 frames to confirm

    // Last confirmed direction to prevent oscillation - NEW
    private Direction lastConfirmedDirection = Direction.CENTER;

    /**
     * Constructor
     * @param context Context for accessing string resources
     */
    public SegmentationNavigator(Context context) {
        this.context = context;
        // Initialize center history with camera center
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
            Log.e(TAG, "Invalid mask dimensions");
            return createResult(
                    PathState.BLOCKED_NEAR,
                    Direction.NONE,
                    "Error: Invalid mask",
                    0, 0, 0
            );
        }

        // STEP 1: Analyze sidewalk coverage at multiple depths to detect obstacles
        float coverageNear = analyzeSidewalkCoverage(mask256, ROW_NEAR);
        float coverageMid = analyzeSidewalkCoverage(mask256, ROW_MID);
        float coverageFar = analyzeSidewalkCoverage(mask256, ROW_FAR);
        
        float avgCoverage = (coverageNear + coverageMid + coverageFar) / 3.0f;

        Log.d(TAG, String.format("Sidewalk coverage - Near:%.2f Mid:%.2f Far:%.2f Avg:%.2f",
                coverageNear, coverageMid, coverageFar, avgCoverage));

        PathState pathState;
        Direction direction;
        String baseMessage;

        // STEP 2: Determine if path is blocked based on sidewalk coverage
        if (avgCoverage < BLOCKED_COVERAGE_THRESHOLD) {
            // Very little sidewalk visible → blocked
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk blocked ahead, slow down";
            
            // Try to suggest a direction if one side has more coverage
            if (coverageNear >= BLOCKED_COVERAGE_THRESHOLD) {
                // Check which side has more sidewalk
                int centerNear = computeSidewalkCenterX(mask256, ROW_NEAR);
                if (centerNear >= 0) {
                    if (centerNear < CAMERA_CENTER_X - 20) {
                        direction = Direction.LEFT;
                        baseMessage = "Obstacle ahead, move slightly left";
                    } else if (centerNear > CAMERA_CENTER_X + 20) {
                        direction = Direction.RIGHT;
                        baseMessage = "Obstacle ahead, move slightly right";
                    }
                }
            }
            
            // Reset centering counters when blocked
            resetCenteringCounters();
        }
        // STEP 3: Path appears clear, check centering with ENHANCED precision
        else if (avgCoverage >= GOOD_COVERAGE_THRESHOLD) {
            pathState = PathState.CLEAR;
            
            // Use smart center calculation with adaptive weighting
            int smartCenter = computeSmartSidewalkCenter(mask256);
            
            if (smartCenter >= 0) {
                // Add to smoothing history
                addToHistory(smartCenter);
                
                // Get smoothed center using moving average
                int smoothedCenter = getSmoothedCenter();
                
                // Also check consistency across all 3 depths for extra validation
                SidewalkAnalysis near = analyzeSidewalkAtRow(mask256, ROW_NEAR);
                SidewalkAnalysis mid = analyzeSidewalkAtRow(mask256, ROW_MID);
                SidewalkAnalysis far = analyzeSidewalkAtRow(mask256, ROW_FAR);
                
                boolean centersConsistent = areCentersConsistent(near, mid, far);
                
                int offset = smoothedCenter - CAMERA_CENTER_X;
                
                Log.d(TAG, String.format("Smoothed center: %d, Camera center: %d, Offset: %d, Consistent: %b",
                        smoothedCenter, CAMERA_CENTER_X, offset, centersConsistent));
                Log.d(TAG, String.format("Individual centers - Near:%d Mid:%d Far:%d",
                        near.centerX, mid.centerX, far.centerX));
                
                // Determine direction with stricter thresholds
                Direction currentFrameDirection;
                boolean isCritical = false;
                
                if (offset < -CRITICAL_EDGE_THRESHOLD && centersConsistent) {
                    // CRITICAL: Very close to right edge
                    currentFrameDirection = Direction.LEFT;
                    isCritical = true;
                    Log.d(TAG, "CRITICAL RIGHT EDGE detected! Offset: " + offset);
                } else if (offset > CRITICAL_EDGE_THRESHOLD && centersConsistent) {
                    // CRITICAL: Very close to left edge
                    currentFrameDirection = Direction.RIGHT;
                    isCritical = true;
                    Log.d(TAG, "CRITICAL LEFT EDGE detected! Offset: " + offset);
                } else if (offset < -CENTER_OFFSET_THRESHOLD && centersConsistent) {
                    // Near right edge
                    currentFrameDirection = Direction.LEFT;
                    Log.d(TAG, "Near RIGHT edge detected. Offset: " + offset);
                } else if (offset > CENTER_OFFSET_THRESHOLD && centersConsistent) {
                    // Near left edge  
                    currentFrameDirection = Direction.RIGHT;
                    Log.d(TAG, "Near LEFT edge detected. Offset: " + offset);
                } else {
                    // Well centered or inconsistent data
                    currentFrameDirection = Direction.CENTER;
                    if (!centersConsistent) {
                        Log.d(TAG, "Centers INCONSISTENT, staying centered. Offset: " + offset);
                    } else {
                        Log.d(TAG, "Well centered. Offset: " + offset);
                    }
                }
                
                // Multi-frame confirmation before changing guidance
                direction = confirmDirection(currentFrameDirection, isCritical);
                
                // Set message based on confirmed direction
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
                // Can't determine center reliably, stay with last confirmed direction
                direction = lastConfirmedDirection;
                if (direction == Direction.CENTER) {
                    baseMessage = "On track";
                } else {
                    baseMessage = "Path unclear, maintain position";
                }
            }
        }
        // STEP 4: Marginal coverage - treat as potentially blocked
        else {
            pathState = PathState.BLOCKED_NEAR;
            direction = Direction.NONE;
            baseMessage = "Sidewalk unclear ahead, slow down";
            resetCenteringCounters();
        }

        // STEP 5: Temporal smoothing for BLOCKED state (reduce noise)
        if (pathState == PathState.BLOCKED_NEAR) {
            blockedCounter++;
        } else {
            blockedCounter = 0;
        }

        if (pathState == PathState.BLOCKED_NEAR && blockedCounter < BLOCKED_THRESHOLD) {
            Log.d(TAG, String.format(
                    "Blocked state not confirmed yet (counter=%d/%d)",
                    blockedCounter, BLOCKED_THRESHOLD));

            // Temporarily treat as clear to avoid jumpy guidance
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

        Log.d(TAG, "Guidance: " + result.toString());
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

        // Calculate center of mass across the entire width
        for (int x = 0; x < MASK_SIZE; x++) {
            float sidewalkValue = mask256[rowY][x][0];
            if (sidewalkValue > 0.5f) {
                totalSidewalk += sidewalkValue;
                weightedSum += x * sidewalkValue;  // weighted by x-position
            }
        }

        // Need sufficient sidewalk to calculate meaningful center
        if (totalSidewalk < MIN_SIDEWALK_PIXELS) {
            return -1;
        }

        // Return center of mass position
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
            return false;  // Need all three to be confident
        }
        
        // Check if all centers agree on which side of camera center they are
        int nearOffset = near.centerX - CAMERA_CENTER_X;
        int midOffset = mid.centerX - CAMERA_CENTER_X;
        int farOffset = far.centerX - CAMERA_CENTER_X;
        
        Log.d(TAG, String.format("Raw offsets - Near:%d Mid:%d Far:%d",
                nearOffset, midOffset, farOffset));
        
        // All should have same sign (all left, all right, or all centered)
        // Reduced threshold from 15 to 12 for better edge sensitivity
        boolean nearLeft = nearOffset < -12;
        boolean midLeft = midOffset < -12;
        boolean farLeft = farOffset < -12;
        
        boolean nearRight = nearOffset > 12;
        boolean midRight = midOffset > 12;
        boolean farRight = farOffset > 12;
        
        // At least 2 out of 3 must agree
        int leftCount = (nearLeft ? 1 : 0) + (midLeft ? 1 : 0) + (farLeft ? 1 : 0);
        int rightCount = (nearRight ? 1 : 0) + (midRight ? 1 : 0) + (farRight ? 1 : 0);
        
        boolean consistent = (leftCount >= 2) || (rightCount >= 2) || 
                           (leftCount == 0 && rightCount == 0);  // All centered
        
        Log.d(TAG, String.format("Center consistency check - Left:%d Right:%d Consistent:%b",
                leftCount, rightCount, consistent));
        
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
        // Update counters based on current frame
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
        
        Log.d(TAG, String.format("Direction counters - Left:%d Right:%d Center:%d (Critical:%b)",
                leftEdgeCounter, rightEdgeCounter, centerCounter, isCritical));
        
        // Determine required confirmations based on situation
        int requiredLeftConfirm = isCritical ? CRITICAL_CONFIRMATION_FRAMES : EDGE_CONFIRMATION_FRAMES;
        int requiredRightConfirm = isCritical ? CRITICAL_CONFIRMATION_FRAMES : EDGE_CONFIRMATION_FRAMES;
        int requiredCenterConfirm = CENTER_CONFIRMATION_FRAMES;
        
        // Only change direction after consistent detection
        if (leftEdgeCounter >= requiredLeftConfirm) {
            lastConfirmedDirection = Direction.LEFT;
            Log.d(TAG, "LEFT direction CONFIRMED");
            return Direction.LEFT;
        } else if (rightEdgeCounter >= requiredRightConfirm) {
            lastConfirmedDirection = Direction.RIGHT;
            Log.d(TAG, "RIGHT direction CONFIRMED");
            return Direction.RIGHT;
        } else if (centerCounter >= requiredCenterConfirm) {
            lastConfirmedDirection = Direction.CENTER;
            Log.d(TAG, "CENTER direction CONFIRMED");
            return Direction.CENTER;
        }
        
        // Not enough confirmation, stick with last confirmed direction
        Log.d(TAG, "Not enough confirmation, using last confirmed: " + lastConfirmedDirection);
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
                if (leftEdge == -1) leftEdge = x;  // First sidewalk pixel from left
                rightEdge = x;  // Keep updating to find last sidewalk pixel
                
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
        // Analyze sidewalk at all three depths
        SidewalkAnalysis near = analyzeSidewalkAtRow(mask256, ROW_NEAR);
        SidewalkAnalysis mid = analyzeSidewalkAtRow(mask256, ROW_MID);
        SidewalkAnalysis far = analyzeSidewalkAtRow(mask256, ROW_FAR);
        
        Log.d(TAG, String.format("Sidewalk widths - Near:%d Mid:%d Far:%d",
                near.width, mid.width, far.width));
        
        // DETECT PERSPECTIVE DISTORTION from pocket angle
        // If near sidewalk appears significantly wider than far sidewalk,
        // camera is angled downward and showing distorted ground at bottom
        boolean highDistortion = false;
        if (near.valid && far.valid && far.width > 20) {
            float widthRatio = (float)near.width / far.width;
            if (widthRatio > HIGH_DISTORTION_RATIO) {
                highDistortion = true;
                Log.d(TAG, String.format("HIGH DISTORTION (pocket angle) - width ratio: %.2f", widthRatio));
            }
        }
        
        // ADAPTIVE WEIGHTING based on detected distortion
        float weightNear, weightMid, weightFar;
        
        if (highDistortion) {
            // Pocket with downward angle: De-emphasize near (distorted ground)
            weightNear = 0.10f;  // Minimal weight on distorted view
            weightMid = 0.45f;   // Primary guidance from mid-range
            weightFar = 0.45f;   // Equal weight on far path
            Log.d(TAG, "Using POCKET-ANGLE weights: Near=0.10 Mid=0.45 Far=0.45");
        } else {
            // More horizontal/balanced view: Balanced weighting
            weightNear = 0.25f;
            weightMid = 0.45f;   // Still prioritize mid-range (most reliable)
            weightFar = 0.30f;
            Log.d(TAG, "Using BALANCED weights: Near=0.25 Mid=0.45 Far=0.30");
        }
        
        // Calculate weighted average of sidewalk centers
        float totalWeight = 0;
        float weightedCenterSum = 0;
        
        if (near.valid) {
            weightedCenterSum += near.centerX * weightNear;
            totalWeight += weightNear;
            Log.d(TAG, String.format("Near center: %d (weight: %.2f)", near.centerX, weightNear));
        }
        if (mid.valid) {
            weightedCenterSum += mid.centerX * weightMid;
            totalWeight += weightMid;
            Log.d(TAG, String.format("Mid center: %d (weight: %.2f)", mid.centerX, weightMid));
        }
        if (far.valid) {
            weightedCenterSum += far.centerX * weightFar;
            totalWeight += weightFar;
            Log.d(TAG, String.format("Far center: %d (weight: %.2f)", far.centerX, weightFar));
        }
        
        if (totalWeight < 0.1f) {
            Log.w(TAG, "No valid sidewalk measurements for centering");
            return -1;
        }
        
        int smartCenter = (int)(weightedCenterSum / totalWeight);
        Log.d(TAG, String.format("Smart weighted center: %d (total weight: %.2f)", smartCenter, totalWeight));
        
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
        Log.d(TAG, "Navigator state reset");
    }
}
