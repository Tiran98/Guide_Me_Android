# Phase 2 Quick Reference

## 🎯 What Phase 2 Does

**Adds YOLO hazard detection to detect dogs and vehicles on/near the sidewalk.**

- Runs YOLOv8n model periodically (~900ms intervals)
- Detects: dogs, bicycles, cars, motorcycles
- Filters by sidewalk overlap (≥10%)
- Classifies into NEAR/FAR zones
- **Just logs hazards - doesn't change navigation yet**

---

## 🔑 Key Classes

### 1. HazardFlags (Data Model)

```java
HazardFlags flags = new HazardFlags(dogNear, dogFar, vehicleNear, vehicleFar);

// Check hazards
if (flags.isDogNear()) { ... }
if (flags.isVehicleNear()) { ... }
if (flags.hasAnyHazard()) { ... }
```

### 2. YoloHazardDetector (Detection Engine)

```java
YoloHazardDetector detector = new YoloHazardDetector(context);
detector.loadModel("yolov8n_float16.tflite");

HazardFlags hazards = detector.detectHazards(frameBitmap, mask256);
```

---

## 📊 How It Works

```
Camera Frame
    ↓
Segmentation (Phase 1) → Navigation Guidance
    ↓
Store frame + mask
    ↓
Every 900ms: YOLO Detection
    ↓
HazardFlags → Log to console
```

---

## 🎛️ Configuration

**Constants in YoloHazardDetector:**

- `YOLO_INPUT_SIZE = 320` - YOLO input dimensions
- `CONFIDENCE_THRESHOLD = 0.45f` - Min detection confidence
- `OVERLAP_THRESHOLD = 0.10f` - Min sidewalk overlap (10%)

**Constants in MainActivity:**

- `YOLO_INTERVAL_MS = 900` - Run YOLO every 900ms
- `YOLO_MODEL_PATH = "yolov8n_float16.tflite"`

**Zone Boundaries (in 256×256 mask):**

- NEAR zone: y ≥ 153 (bottom 40%)
- MID zone: 100 ≤ y < 153

---

## 🧪 Quick Test

1. **Build and run** the app
2. **Check logcat** for:
   ```
   YOLO model loaded successfully: yolov8n_float16.tflite
   ```
3. **Walk around** with phone at pocket level
4. **Show objects** (dogs, cars, etc.)
5. **Watch logcat** for hazard detection logs:
   ```
   ========== PHASE 2: HAZARD DETECTION ==========
   ⚠️ Hazard detected!
     → Dog NEAR
   ==============================================
   ```

---

## 🔍 Debug Tips

**YOLO not running?**

- Check: `yolov8n_float16.tflite` exists in `app/src/main/assets/`
- Check logcat for "YOLO model loaded successfully"
- Verify: `yoloHazardDetector.isReady()` returns true

**No detections?**

- Lower `CONFIDENCE_THRESHOLD` (e.g., 0.30f)
- Lower `OVERLAP_THRESHOLD` (e.g., 0.05f)
- Check object is in frame center (not edges)
- Ensure object is on/near sidewalk in segmentation

**Too many false positives?**

- Raise `CONFIDENCE_THRESHOLD` (e.g., 0.55f)
- Raise `OVERLAP_THRESHOLD` (e.g., 0.15f)

**Performance issues?**

- Increase `YOLO_INTERVAL_MS` (e.g., 1200ms)
- Check YOLO runs on separate thread (yoloExecutor)

---

## 📦 Files Modified

### Created:

- `HazardFlags.java`
- `YoloHazardDetector.java`
- `Phase2_Implementation_Complete.md` (this file)

### Modified:

- `MainActivity.java` - YOLO integration
- `TensorFlowLiteProcessor.java` - Added processedBitmap to result

---

## ⏭️ Ready for Phase 3

Phase 2 provides **hazard detection infrastructure**.

Phase 3 will:

- Create `GuidanceFusion` class
- Merge segmentation guidance + hazard flags
- Generate enhanced messages
- Speak/vibrate based on combined info

**Current State:**

- ✅ Phase 1: Segmentation navigation working
- ✅ Phase 2: YOLO hazard detection working (logged only)
- ⏳ Phase 3: Fusion (not started)
