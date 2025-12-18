package com.guideme.navigation.ml;

import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

import com.guideme.navigation.models.Direction;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.PathState;

/**
 * Unit tests for SegmentationNavigator
 * 
 * Run these tests to verify the navigation logic works correctly
 */
public class SegmentationNavigatorTest {

    private SegmentationNavigator navigator;
    private static final int MASK_SIZE = 256;

    @Before
    public void setUp() {
        navigator = new SegmentationNavigator(androidx.test.core.app.ApplicationProvider.getApplicationContext());
    }

    /**
     * Helper to create a test mask filled with a value
     */
    private float[][][] createMask(float value) {
        float[][][] mask = new float[MASK_SIZE][MASK_SIZE][1];
        for (int y = 0; y < MASK_SIZE; y++) {
            for (int x = 0; x < MASK_SIZE; x++) {
                mask[y][x][0] = value;
            }
        }
        return mask;
    }

    /**
     * Helper to set a region of the mask
     */
    private void setRegion(float[][][] mask, int yStart, int yEnd, int xStart, int xEnd, float value) {
        for (int y = yStart; y < yEnd && y < MASK_SIZE; y++) {
            for (int x = xStart; x < xEnd && x < MASK_SIZE; x++) {
                mask[y][x][0] = value;
            }
        }
    }

    @Test
    public void testAllClear_shouldKeepStraight() {
        // Create mask with all sidewalk
        float[][][] mask = createMask(1.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        assertEquals(PathState.CLEAR, result.getPathState());
        assertEquals(Direction.CENTER, result.getDirection());
        assertTrue(result.getBaseMessage().contains("straight"));
    }

    @Test
    public void testAllBlocked_shouldSlowDown() {
        // Create mask with all obstacles
        float[][][] mask = createMask(0.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        assertEquals(PathState.BLOCKED_NEAR, result.getPathState());
        assertEquals(Direction.NONE, result.getDirection());
        assertTrue(result.getBaseMessage().contains("blocked") || 
                   result.getBaseMessage().contains("slow down"));
    }

    @Test
    public void testCenterBlocked_shouldMoveLeft() {
        // Create mask with center blocked but left clear
        float[][][] mask = createMask(1.0f);
        
        // Block center lane in bottom 40%
        int nearStart = (int)(0.6 * MASK_SIZE); // ~153
        setRegion(mask, nearStart, MASK_SIZE, 85, 170, 0.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Should recommend moving left
        assertEquals(Direction.LEFT, result.getDirection());
        assertTrue(result.getBaseMessage().contains("left"));
        assertTrue(result.getLeftClearDistance() > result.getCenterClearDistance());
    }

    @Test
    public void testCenterBlocked_shouldMoveRight() {
        // Create mask with center and left blocked but right clear
        float[][][] mask = createMask(1.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        setRegion(mask, nearStart, MASK_SIZE, 0, 170, 0.0f);  // Block left and center

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        assertEquals(Direction.RIGHT, result.getDirection());
        assertTrue(result.getBaseMessage().contains("right"));
        assertTrue(result.getRightClearDistance() > result.getCenterClearDistance());
    }

    @Test
    public void testPartialBlockage_shouldProvideGuidance() {
        // Create mask with partial blockage in all lanes
        float[][][] mask = createMask(1.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        
        // Block lower portions of each lane differently
        // Left: block 50 rows
        setRegion(mask, MASK_SIZE - 50, MASK_SIZE, 0, 85, 0.0f);
        
        // Center: block 70 rows
        setRegion(mask, MASK_SIZE - 70, MASK_SIZE, 85, 170, 0.0f);
        
        // Right: block 60 rows
        setRegion(mask, MASK_SIZE - 60, MASK_SIZE, 170, MASK_SIZE, 0.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Left should be best (least blocked)
        assertTrue(result.getLeftClearDistance() > result.getCenterClearDistance());
        assertTrue(result.getLeftClearDistance() > result.getRightClearDistance());
    }

    @Test
    public void testTemporalSmoothing_singleBlockedFrame() {
        // First frame: all clear
        float[][][] clearMask = createMask(1.0f);
        GuidanceResult result1 = navigator.computeGuidanceFromMask(clearMask);
        assertEquals(PathState.CLEAR, result1.getPathState());

        // Second frame: blocked (should not immediately trigger blocked state)
        float[][][] blockedMask = createMask(0.0f);
        GuidanceResult result2 = navigator.computeGuidanceFromMask(blockedMask);
        // Due to temporal smoothing, might still show clear
        // (depends on internal counter state)
        
        // Third frame: still blocked (should now confirm blocking)
        GuidanceResult result3 = navigator.computeGuidanceFromMask(blockedMask);
        assertEquals(PathState.BLOCKED_NEAR, result3.getPathState());
    }

    @Test
    public void testReset_clearsState() {
        // Create blocked state
        float[][][] blockedMask = createMask(0.0f);
        navigator.computeGuidanceFromMask(blockedMask);
        navigator.computeGuidanceFromMask(blockedMask);

        // Reset and check with clear mask
        navigator.reset();
        float[][][] clearMask = createMask(1.0f);
        GuidanceResult result = navigator.computeGuidanceFromMask(clearMask);

        assertEquals(PathState.CLEAR, result.getPathState());
    }

    @Test
    public void testNearZoneOnly_upperRegionIgnored() {
        // Create mask with upper region blocked but lower region clear
        float[][][] mask = createMask(1.0f);
        
        // Block upper 60% (should be ignored)
        setRegion(mask, 0, (int)(0.6 * MASK_SIZE), 0, MASK_SIZE, 0.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Should still report clear since lower 40% is clear
        assertEquals(PathState.CLEAR, result.getPathState());
        assertEquals(Direction.CENTER, result.getDirection());
    }

    @Test
    public void testLaneBoundaries_correctSplitting() {
        // Create mask with only middle lane clear
        float[][][] mask = createMask(0.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        // Clear only center lane
        setRegion(mask, nearStart, MASK_SIZE, 85, 170, 1.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Center should have high clear distance
        assertTrue(result.getCenterClearDistance() > 0);
        assertEquals(0, result.getLeftClearDistance());
        assertEquals(0, result.getRightClearDistance());
    }

    @Test
    public void testHalfClearRows_shouldCount() {
        // Create mask where exactly 50% of each row is clear
        float[][][] mask = createMask(0.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        
        // For center lane, make half the pixels clear
        for (int y = nearStart; y < MASK_SIZE; y++) {
            for (int x = 85; x < 127; x++) {  // First half of center lane
                mask[y][x][0] = 1.0f;
            }
        }

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Should count rows where ≥50% is clear
        assertTrue(result.getCenterClearDistance() > 0);
    }

    @Test
    public void testInvalidMask_handlesGracefully() {
        // Test with null
        GuidanceResult result1 = navigator.computeGuidanceFromMask(null);
        assertNotNull(result1);
        assertEquals(PathState.BLOCKED_NEAR, result1.getPathState());

        // Test with wrong dimensions
        float[][][] wrongMask = new float[128][128][1];
        GuidanceResult result2 = navigator.computeGuidanceFromMask(wrongMask);
        assertNotNull(result2);
        assertEquals(PathState.BLOCKED_NEAR, result2.getPathState());
    }

    @Test
    public void testMarginTolerance_prefersCenter() {
        // Create scenario where left is slightly better than center
        float[][][] mask = createMask(1.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        
        // Block center a bit more than left (but within margin)
        setRegion(mask, MASK_SIZE - 50, MASK_SIZE, 85, 170, 0.0f);  // Center: 50 clear
        setRegion(mask, MASK_SIZE - 52, MASK_SIZE, 0, 85, 0.0f);    // Left: 52 clear

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Should prefer center due to margin tolerance
        assertEquals(Direction.CENTER, result.getDirection());
    }

    @Test
    public void testRealWorldScenario_sidewalkWithObstacle() {
        // Simulate real scenario: mostly clear sidewalk with obstacle in center
        float[][][] mask = createMask(1.0f);
        
        int nearStart = (int)(0.6 * MASK_SIZE);
        
        // Place obstacle in center (10 rows blocked)
        setRegion(mask, MASK_SIZE - 10, MASK_SIZE, 100, 155, 0.0f);

        GuidanceResult result = navigator.computeGuidanceFromMask(mask);

        // Should detect obstacle and suggest moving left or right
        assertTrue(result.getDirection() == Direction.LEFT || 
                   result.getDirection() == Direction.RIGHT);
    }
}
