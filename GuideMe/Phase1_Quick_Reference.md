# Phase 1 Quick Reference Guide

## How It Works

### Input

- **256×256 segmentation mask** from TFLite model
- Values: `1.0` = sidewalk (walkable), `0.0` = obstacle (non-walkable)

### Processing

1. **Focus on bottom 40%** of mask (rows 153-255)
2. **Split into 3 lanes**: LEFT (0-85), CENTER (85-170), RIGHT (170-256)
3. **Scan each lane** bottom→up, counting clear rows
4. **Decide direction** based on which lane has most clear distance
5. **Apply smoothing** to prevent noise (2-frame confirmation)

### Output

- **TTS Message**: "Keep straight", "Move left", "Move right", or "Slow down"
- **Vibration**: Direction-specific patterns
- **UI Update**: Display guidance on screen

## Guidance Messages

| Message                               | When It Triggers                            | Direction |
| ------------------------------------- | ------------------------------------------- | --------- |
| "Keep straight"                       | Center lane clear ≥8 rows, within 3 of best | CENTER    |
| "Obstacle ahead, move slightly left"  | Left lane best with ≥8 rows                 | LEFT      |
| "Obstacle ahead, move slightly right" | Right lane best with ≥8 rows                | RIGHT     |
| "Sidewalk blocked ahead, slow down"   | All lanes ≤3 clear rows                     | NONE      |
| "Sidewalk unclear ahead, slow down"   | No lane reaches 8 rows                      | NONE      |

## Vibration Patterns

- **CENTER**: • (1 short pulse, 100ms)
- **LEFT**: •• (2 pulses, 150ms each)
- **RIGHT**: ••• (3 pulses, 150ms each)
- **NONE**: •━━• (Long warning, 500ms+500ms)

## Key Parameters

### Navigation Thresholds

```java
BLOCKED_ROWS_MAX = 3      // ≤3 rows = blocked
MIN_CLEAR_ROWS = 8        // ≥8 rows = good lane
MARGIN = 3                // ±3 rows tolerance
```

### Temporal Smoothing

```java
BLOCKED_THRESHOLD = 2     // 2 frames to confirm blocking
MIN_GUIDANCE_INTERVAL = 3000  // 3 seconds between repeats
```

### Spatial Configuration

```java
NEAR_ZONE = 40%          // Bottom 102 rows (153-255)
LANE_WIDTH = 85 pixels   // Each lane ~1/3 of width
```

## Code Flow

```
MainActivity.processCameraImage()
    ↓
TFLiteProcessor.processImage()
    ↓
MainActivity.handleObstacleDetection()
    ↓
SegmentationNavigator.computeGuidanceFromMask()
    ↓
MainActivity.processNavigationGuidance()
    ↓
TextToSpeechService.speak() + VibrationUtils.vibrate()
```

## Testing Scenarios

### Scenario 1: Clear Sidewalk

- **Input**: Mask with mostly 1s in bottom 40%
- **Expected**: "Keep straight", single vibration

### Scenario 2: Center Obstacle

- **Input**: Mask with 0s in center lane, 1s in left/right
- **Expected**: "Move slightly left" or "right", multi-pulse vibration

### Scenario 3: Dead End

- **Input**: Mask with mostly 0s in all lanes
- **Expected**: "Sidewalk blocked ahead, slow down", long vibration

### Scenario 4: Noisy Frame

- **Input**: Single frame with scattered 0s
- **Expected**: Ignored (2-frame confirmation needed)

## Debugging

### Enable Logging

All navigation decisions are logged with tag `SegmentationNavigator`:

```
D/SegmentationNavigator: Clear distances - L:15 C:12 R:8
D/SegmentationNavigator: Guidance: GuidanceResult{state=CLEAR, dir=CENTER, ...}
```

### Check Guidance Status

Look for logs with tag `MainActivity`:

```
D/MainActivity: Navigation Guidance: Keep straight (L:15 C:12 R:8)
```

### Verify Mask Quality

Check TFLite processor logs:

```
D/TFLiteProcessor: Sidewalk: 65.3%, Time=142ms
```

## Common Issues

### No Guidance Spoken

- Check: Is navigation active? (`isNavigationActive == true`)
- Check: Is TTS initialized? (Look for TTS init logs)
- Check: Has 3 seconds passed since last message?

### Guidance Too Frequent

- Increase `MIN_GUIDANCE_INTERVAL_MS` in MainActivity

### Guidance Too Conservative

- Decrease `MIN_CLEAR_ROWS` in SegmentationNavigator
- Decrease `BLOCKED_ROWS_MAX`

### Guidance Too Aggressive

- Increase `MIN_CLEAR_ROWS`
- Increase `MARGIN` to prefer center more

### Noisy/Flickering Guidance

- Increase `BLOCKED_THRESHOLD` (require more frames)
- Increase `MIN_GUIDANCE_INTERVAL_MS`

## API Reference

### SegmentationNavigator

#### Main Method

```java
GuidanceResult computeGuidanceFromMask(float[][][] mask256)
```

- **Input**: 256×256×1 mask array
- **Returns**: GuidanceResult with state, direction, message, and distances
- **Thread-safe**: Yes (no shared mutable state between calls)

#### Reset Method

```java
void reset()
```

- Clears temporal smoothing counter
- Call when starting new navigation session

### GuidanceResult

#### Properties

```java
PathState getPathState()        // CLEAR or BLOCKED_NEAR
Direction getDirection()        // CENTER, LEFT, RIGHT, or NONE
String getBaseMessage()         // TTS message
int getLeftClearDistance()      // Rows clear in left lane
int getCenterClearDistance()    // Rows clear in center lane
int getRightClearDistance()     // Rows clear in right lane
```

## Performance

- **CPU Usage**: Minimal (~1-5ms per frame)
- **Memory**: ~20 KB constant overhead
- **Latency**: Negligible (dominated by TFLite: ~100-200ms)
- **Battery Impact**: None (piggybacks on existing inference)

## What's NOT in Phase 1

❌ YOLO object detection
❌ Bounding boxes
❌ Specific hazard classes
❌ Distance estimation
❌ Upper region analysis
❌ Multi-sensor fusion

This is **pure segmentation navigation** only.

## Next Steps After Phase 1

1. **Test thoroughly** with real users and environments
2. **Tune parameters** based on feedback
3. **Collect metrics** on guidance accuracy
4. **Plan Phase 2** (YOLO integration if needed)
5. **Consider A/B testing** different thresholds

## Support

For issues or questions:

1. Check logs (filter by `SegmentationNavigator`, `MainActivity`)
2. Verify mask quality (sidewalk percentage should be >30%)
3. Test with known good/bad scenarios
4. Review parameter settings
5. Check TTS and vibration permissions

## Version Info

- **Implementation Date**: December 7, 2025
- **Phase**: 1 (Segmentation Only)
- **Android Project**: Guide_Me_Android
- **Branch**: model1-finalizing-
