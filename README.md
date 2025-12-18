# GuideMe Navigation - Complete Feature Documentation

## Overview
GuideMe Navigation is an Android application designed to assist visually impaired users with safe navigation using real-time AI-powered obstacle detection, voice guidance, and haptic feedback. The app uses a phone's camera (typically positioned in a chest pocket) to detect walkable paths and hazards.

---

## 1. Language Selection

### Purpose
Provides multilingual support for the application, allowing users to select their preferred language before accessing other features.

### Supported Languages
- **English** (en)
- **Sinhala** (si-LK)

### How It Works

#### Initial Setup
- The **LanguageSelectionActivity** is the launcher activity (first screen users see)
- On first launch, users must select a language before proceeding
- Once selected, the language preference is saved using `SharedPreferences`
- On subsequent app launches, if a language is already saved, the app automatically proceeds to the next screen

#### Selection Methods
1. **Voice Command**
   - Users can say "English" or "Sinhala"
   - The app uses Google Speech Recognition API via `VoiceCommandService`
   - Multiple variations are recognized (e.g., "English", "Sinhala", "සිංහල", "Cingala")
   - Text-to-Speech provides audio prompts: "Welcome to GuideMe. Please select your preferred language. Say English or Sinhala."

2. **Touch Interface**
   - Two buttons are provided: "English" and "Sinhala"
   - Users can tap to select their preferred language
   - Visual feedback is provided through UI updates

#### Language Application
- Selected language is saved to `PreferenceManager` with key `selected_language`
- Locale is updated using `LocaleUtils.updateLocale()` which:
  - Sets the system locale using `Locale.setDefault()`
  - Updates app resources configuration
  - Applies to all Activities via `attachBaseContext()` override
- All UI strings are loaded from language-specific resource files (`values/strings.xml` and `values-si/strings.xml`)
- Text-to-Speech engine switches to the selected language's locale

#### Technical Implementation
```java
// Language is stored as:
public enum Language {
    ENGLISH("en", "English"),
    SINHALA("si", "Sinhala");
}

// Applied via:
@Override
protected void attachBaseContext(Context newBase) {
    LanguagePreference.Language selectedLanguage = prefManager.getSelectedLanguage();
    if (selectedLanguage != null) {
        super.attachBaseContext(LocaleUtils.updateLocale(newBase, selectedLanguage));
    }
}
```

---

## 2. Onboarding Process

### Purpose
Educates first-time users about the app's features, voice commands, and proper phone positioning for optimal performance.

### When It Triggers
- Only on the first app launch after language selection
- Skipped on subsequent launches (tracked via `SharedPreferences` key: `onboarding_completed`)
- Can be skipped by saying "skip" or tapping the skip button

### Onboarding Steps

#### Step 1: Welcome
**Message**: "Welcome to GuideMe. I will guide you through how to use this app."
- Introduces the app to the user
- Sets expectations for the tutorial

#### Step 2: Voice Commands
**Message**: "You can control this app using voice commands. Say start guide to begin navigation, stop guide to end, and next to continue."
- Explains the primary voice commands:
  - `"start guide"` - Begins navigation
  - `"stop guide"` - Ends navigation
  - `"next"` - Continues to the next onboarding step

#### Step 3: Guidance Method
**Message**: "The app will provide guidance through voice and vibrations while you walk."
- Explains the two feedback mechanisms:
  - **Voice**: Text-to-Speech announcements about obstacles and directions
  - **Vibrations**: Haptic patterns for different situations

#### Step 4: Phone Position
**Message**: "Please keep your phone in your shirt pocket with the camera facing forward during use."
- Critical for proper operation
- The ML models are optimized for chest-level camera positioning
- Ensures the camera has a clear forward view of the path

### Navigation Flow
- Each step is announced via Text-to-Speech
- Users must say "next" to advance (or tap the "Next" button)
- Command recognition is displayed on screen: "Listening..." indicator
- Invalid commands show: "Command not recognized. Please say next to continue."
- After completion, shows: "Onboarding Complete! Ready to Navigate"
- Automatically proceeds to MainActivity after 2 seconds

### Technical Implementation
```java
// Onboarding steps array
private String[] onboardingSteps = {
    getString(R.string.onboarding_welcome),
    getString(R.string.onboarding_voice_commands),
    getString(R.string.onboarding_guidance),
    getString(R.string.onboarding_phone_position)
};

// Saved state
preferenceManager.setOnboardingCompleted(true);
```

---

## 3. Modal Implementation (Dialog System)

### Overview
While the app doesn't use traditional Android Dialogs, it implements modal-like behavior through:
1. Text-to-Speech (TTS) blocking states
2. Voice command listening states
3. Navigation state management

### TTS Modal Behavior

#### Blocking Speech
When TTS is speaking, the app prevents:
- New voice recognition from starting
- Multiple TTS announcements from overlapping
- User interactions that depend on audio feedback

**Implementation**:
```java
private boolean isTTSSpeaking() {
    return textToSpeechService != null && textToSpeechService.isSpeaking();
}

private void startVoiceRecognitionSafely() {
    if (!isTTSSpeaking() && voiceCommandService != null) {
        voiceCommandService.startListening();
    }
}
```

#### TTS Queuing System
- **QUEUE_FLUSH**: Interrupts current speech and starts new message
- **QUEUE_ADD**: Waits for current speech to finish before speaking
- Used strategically to ensure critical messages are heard

**Example**:
```java
textToSpeechService.speak(errorMessage, TextToSpeech.QUEUE_FLUSH);
textToSpeechService.speak(retryPrompt, TextToSpeech.QUEUE_ADD);
```

### Voice Recognition Modal States

#### Listening State
When voice recognition is active:
- Shows "Listening..." indicator on screen
- Microphone icon or animation displayed
- Blocks new listening sessions until current one completes

#### State Transitions
```
IDLE → TTS Speaking → TTS Complete → Listening → Command Recognized → IDLE
```

### Navigation Modal States

#### Active Navigation State
When navigation is running:
- Prevents starting a new navigation session
- Continuously processes camera frames
- Provides ongoing guidance
- Shows "Navigation Active" status

**State Check**:
```java
if (isNavigationActive) {
    textToSpeechService.speak("Navigation already active");
    return;
}
```

### Callback-Based Modal Coordination

#### TTS Listener Interface
```java
public interface TTSListener {
    void onSpeechStarted();
    void onSpeechCompleted();
    void onSpeechError();
}
```

**Usage Pattern**:
```java
textToSpeechService.setTTSListener(new TTSListener() {
    @Override
    public void onSpeechCompleted() {
        // Resume voice recognition after speech
        startVoiceRecognitionSafely();
    }
});
```

---

## 4. Segmentation and YOLO Object Detection

### Two-Stage AI Pipeline

The app uses a sophisticated dual-model approach for navigation:

### Stage 1: Semantic Segmentation (Primary Navigation)

#### Model: QPULM Refined TensorFlow Lite
- **Input**: 256×256 RGB image from camera
- **Output**: 256×256 segmentation mask where:
  - `1.0` = Walkable surface (sidewalk)
  - `0.0` = Obstacle/non-walkable area

#### Processing (`TensorFlowLiteProcessor`)
1. **Image Capture**: CameraX ImageAnalysis provides YUV_420_888 frames
2. **Preprocessing**:
   - Convert YUV to RGB Bitmap
   - Rotate based on device orientation
   - Resize to 256×256
   - Normalize pixels to [0, 1] range
3. **Inference**: Run TFLite model on GPU/CPU
4. **Post-processing**: Extract segmentation mask from output buffer
5. **Performance**: ~50-100ms per frame

**Code Flow**:
```java
tfliteProcessor.processImage(imageProxy, new InferenceCallback() {
    @Override
    public void onInferenceResult(InferenceResult result) {
        float[][][] mask = result.getSegmentationMask();
        GuidanceResult guidance = segmentationNavigator.computeGuidanceFromMask(mask);
        processNavigationGuidance(guidance);
    }
});
```

#### Navigation Analysis (`SegmentationNavigator`)

Analyzes the segmentation mask to determine safe walking direction:

**1. Multi-Band Analysis**
- Divides image into depth zones:
  - **NEAR** (row 220): Bottom section, closest to user
  - **MID** (row 190): Middle section
  - **FAR** (row 160): Top section, furthest away
- Computes sidewalk coverage in each zone

**2. Center-of-Mass Detection**
For each horizontal band:
```java
// Calculate sidewalk center position
int sidewalkCenter = computeWeightedCenter(sidewalkPixels);
int offset = sidewalkCenter - CAMERA_CENTER_X; // Camera center = 128

if (Math.abs(offset) < CENTER_OFFSET_THRESHOLD) {
    direction = Direction.CENTER; // "Keep straight"
} else if (offset < 0) {
    direction = Direction.LEFT; // "Move slightly left"
} else {
    direction = Direction.RIGHT; // "Move slightly right"
}
```

**3. Path State Determination**
```java
float avgCoverage = (coverageNear + coverageMid + coverageFar) / 3.0f;

if (avgCoverage < BLOCKED_COVERAGE_THRESHOLD) {
    pathState = PathState.BLOCKED_NEAR; // Obstacle detected
} else if (avgCoverage > GOOD_COVERAGE_THRESHOLD) {
    pathState = PathState.CLEAR; // Path is clear
}
```

**4. Temporal Smoothing**
- Maintains history of recent center positions
- Requires multiple consecutive frames to confirm direction changes
- Reduces jittery guidance from frame-to-frame variations

**Outputs**:
- **PathState**: CLEAR or BLOCKED_NEAR
- **Direction**: CENTER, LEFT, RIGHT, or NONE
- **BaseMessage**: Human-readable guidance string
- **Clear distances**: Left, center, right path clearance metrics

### Stage 2: YOLO Object Detection (Hazard Enhancement)

#### Model: YOLOv8n Float32
- **Purpose**: Detect specific hazards (dogs, vehicles) on/near the sidewalk
- **Input**: 320×320 RGB image
- **Classes Detected**:
  - Class 1: Bicycle
  - Class 2: Car
  - Class 3: Motorcycle
  - Class 16: Dog

#### Processing (`YoloHazardDetector`)

**1. Frame Preparation**
```java
Bitmap resized = Bitmap.createScaledBitmap(frame, 320, 320, true);
```

**2. YOLO Inference**
- Runs every 900ms (throttled to reduce CPU usage)
- Detects objects with confidence > 0.45
- Returns bounding boxes: [x_center, y_center, width, height]

**3. Hazard Zoning**
Using the segmentation mask to verify hazards are on the sidewalk:
```java
// Split frame into depth zones
NEAR_ZONE: Bottom 40% of image (rows 154-256 in 256px mask)
FAR_ZONE: Middle 20% of image (rows 102-154 in 256px mask)

// Check if detection overlaps with sidewalk pixels
boolean isOnSidewalk = checkOverlapWithSidewalk(bbox, mask256);
```

**4. Hazard Flags Output**
```java
public class HazardFlags {
    boolean dogNear, dogFar;
    boolean carNear, carFar;
    boolean bicycleNear, bicycleFar;
    boolean motorcycleNear, motorcycleFar;
}
```

### Stage 3: Guidance Fusion (`GuidanceFusion`)

Combines segmentation navigation with YOLO hazard detection:

#### Fusion Rules

**1. Blocked Path with Direction** (BLOCKED_NEAR + LEFT/RIGHT)
```
If hazard present:
  → "Dog ahead, move slightly left"
  → "Vehicle ahead, move slightly right"
Else:
  → Use base segmentation message
```

**2. Blocked Path without Direction** (BLOCKED_NEAR + NONE)
```
If dog/vehicle detected:
  → "Dog ahead on the path, slow down"
Else:
  → "Sidewalk blocked ahead, slow down"
```

**3. Clear Path** (CLEAR)
```
If hazard present:
  → "Dog ahead, be cautious"
  → "Vehicle ahead, be cautious"
Else:
  → "Path clear, continue straight"
```

#### Example Fusion Flow
```java
GuidanceResult navigation = segmentationNavigator.computeGuidanceFromMask(mask);
// → PathState=BLOCKED_NEAR, Direction=LEFT, Message="Move slightly left"

HazardFlags hazards = yoloHazardDetector.detectHazards(frame, mask);
// → dogNear=true, vehicleNear=false

String finalMessage = GuidanceFusion.fuse(navigation, hazards);
// → "Dog ahead, move slightly left"
```

### Performance Optimization

#### Dual-Threading
- **Segmentation**: Runs on `cameraExecutor` (single thread)
  - Continuous processing at camera frame rate
  - Critical for real-time navigation
- **YOLO**: Runs on `yoloExecutor` (single thread)
  - Throttled to 900ms intervals
  - Asynchronous to avoid blocking segmentation

#### Memory Management
```java
// Deep copy mask for YOLO processing to avoid race conditions
final float[][][] maskCopy = copyMask(lastSegmentationMask);
yoloExecutor.execute(() -> {
    HazardFlags hazards = yoloHazardDetector.detectHazards(frameCopy, maskCopy);
    synchronized (hazardFlagsLock) {
        latestHazardFlags = hazards;
    }
});
```

---

## 5. Vibration System

### Purpose
Provides tactile feedback to complement voice guidance, especially useful in noisy environments or when audio privacy is needed.

### Vibration Patterns

All patterns are defined as arrays: `{delay, vibrate, pause, vibrate, ...}`

#### 1. Obstacle Detected
```java
PATTERN_OBSTACLE_DETECTED = {0, 300, 100, 300, 100, 300}
```
- Three medium-strength pulses
- Used when segmentation detects a blocked path
- Total duration: ~900ms
- Triggered via: `vibrationUtils.vibrateForObstacle()`

#### 2. Sidewalk Deviation
```java
PATTERN_SIDEWALK_DEVIATION = {0, 500, 200, 500}
```
- Two long pulses
- Used when user is drifting off the sidewalk edge
- More urgent than obstacle pattern
- Total duration: ~1.2 seconds

#### 3. Navigation Start
```java
PATTERN_NAVIGATION_START = {0, 100}
```
- Single short pulse
- Confirms navigation has started
- Total duration: 100ms

#### 4. Navigation Stop
```java
PATTERN_NAVIGATION_STOP = {0, 200, 100, 200}
```
- Two medium pulses
- Confirms navigation has stopped
- Total duration: ~500ms

#### 5. Command Recognized
```java
PATTERN_COMMAND_RECOGNIZED = {0, 50}
```
- Very short single pulse
- Haptic click for voice command recognition
- Total duration: 50ms

#### 6. Error
```java
PATTERN_ERROR = {0, 100, 50, 100, 50, 100}
```
- Three rapid pulses
- Indicates an error or invalid action
- Total duration: ~400ms

### Directional Vibration (Navigation Guidance)

#### Center/Straight
```java
vibrationUtils.vibrate(100); // Single short pulse
```
- Indicates "keep straight" or "on track"

#### Turn Left
```java
vibrationUtils.vibrate(new long[]{0, 150, 100, 150}); // Two pulses
```
- Two pulses = move left
- Pattern distinct from right turn

#### Turn Right
```java
vibrationUtils.vibrate(new long[]{0, 150, 100, 150, 100, 150}); // Three pulses
```
- Three pulses = move right
- More pulses than left to differentiate

#### Blocked/No Direction
```java
vibrationUtils.vibrate(new long[]{0, 500, 200, 500}); // Long urgent pulses
```
- Long strong pulses indicate danger/stop

### Implementation Details

#### Platform Compatibility
```java
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    // Android 8.0+: Use VibrationEffect API
    vibrator.vibrate(VibrationEffect.createWaveform(pattern, repeat));
} else {
    // Legacy: Direct vibration API
    vibrator.vibrate(pattern, repeat);
}
```

#### User Control
- Vibration can be disabled via `PreferenceManager`
- Setting stored as: `vibration_enabled` (boolean)
- Check before each vibration:
```java
if (!preferenceManager.isVibrationEnabled()) {
    return; // Skip vibration
}
```

#### Vibration Service
```java
public class VibrationUtils {
    private final Vibrator vibrator;
    private final PreferenceManager preferenceManager;
    
    // Public methods
    public void vibrate(long milliseconds);
    public void vibrate(long[] pattern);
    public void vibrateForObstacle();
    public void vibrateForNavigationStart();
    public void stopVibration();
}
```

### Usage in Navigation Flow
```java
// When obstacle detected
if (pathState == PathState.BLOCKED_NEAR) {
    vibrationUtils.vibrateForObstacle();
    textToSpeechService.speak("Obstacle detected ahead");
}

// When user turns
switch (direction) {
    case LEFT:
        vibrationUtils.vibrate(new long[]{0, 150, 100, 150});
        break;
    case RIGHT:
        vibrationUtils.vibrate(new long[]{0, 150, 100, 150, 100, 150});
        break;
}
```

---

## 6. Output System

### Voice Guidance (Text-to-Speech)

#### TTS Engine
- Uses Android's built-in `TextToSpeech` class
- Supports multiple languages via locale switching
- Configuration:
  - Speech rate: 0.8× (slightly slower for clarity)
  - Pitch: 1.0× (normal)

#### Announcement Types

**1. Navigation Guidance**
Real-time path directions based on AI analysis:
- "Path clear, continue straight"
- "Obstacle detected ahead, move slightly left"
- "Obstacle detected ahead, move slightly right"
- "Sidewalk blocked ahead, slow down"

**2. Hazard Warnings** (Enhanced with YOLO)
- "Dog ahead, move slightly left"
- "Vehicle ahead, move slightly right"
- "Dog ahead, be cautious"
- "Vehicle ahead on the path, slow down"

**3. System Status**
- "Navigation started. Keep your phone in your pocket and walk safely."
- "Navigation stopped."
- "Camera permission denied."
- "Text-to-speech not available."

**4. Edge Warnings**
- "You are near the left edge, move slightly right."
- "You are near the right edge, move slightly left."

#### Announcement Throttling

To prevent overwhelming the user with repetitive messages:

```java
// Minimum time between guidance announcements
private static final long MIN_GUIDANCE_INTERVAL_MS = 3000; // 3 seconds

// Check before speaking
long currentTime = System.currentTimeMillis();
if (currentTime - lastGuidanceTime < MIN_GUIDANCE_INTERVAL_MS) {
    return; // Skip announcement
}
```

**Smart Announcement Logic**:
- New obstacle: Announce immediately
- Same direction: Announce every 3 seconds
- Direction change: Announce immediately
- Persistent obstacle: Remind every 3 seconds

#### Queue Management
```java
// Critical messages (flush queue)
textToSpeechService.speak(criticalMessage, TextToSpeech.QUEUE_FLUSH);

// Non-critical messages (add to queue)
textToSpeechService.speak(infoMessage, TextToSpeech.QUEUE_ADD);
```

### Visual Feedback

#### On-Screen Display Elements

**1. Navigation Status**
```xml
<TextView android:id="@+id/tvNavigationStatus" />
```
- Shows: "Navigation Active" or "Say 'start guide' to begin"
- Color-coded: Green when active, gray when inactive

**2. Real-time Guidance Text**
```xml
<TextView android:id="@+id/tvStatus" />
```
- Displays the last spoken guidance message
- Updates in real-time as AI detects changes
- Examples:
  - "Path clear, continue straight"
  - "Obstacle ahead, move left"

**3. Listening Indicator**
```xml
<TextView android:id="@+id/tvListeningIndicator" />
```
- Shows "Listening..." when voice recognition is active
- Hidden when not listening
- Helps user know when to speak commands

**4. Segmentation Overlay** (Debug/Development)
```xml
<ImageView android:id="@+id/ivSegmentationOverlay" />
```
- Displays color-coded segmentation mask
- Green = walkable, Red = obstacle
- Can be hidden in production builds

**5. Camera Preview**
```xml
<androidx.camera.view.PreviewView android:id="@+id/cameraPreview" />
```
- Live camera feed (optional, can be hidden to save battery)
- Shows what the AI "sees"

### Notification System

#### Foreground Service Notification

When navigation is active, a persistent notification is shown:

**Purpose**:
- Keeps the app running in the background
- Required for foreground service (camera access)
- Allows quick access to stop navigation

**Notification Content**:
```
Title: "GuideMe Navigation Active"
Text: "Providing navigation guidance"
Channel: "Navigation Service"
Priority: HIGH (heads-up notification)
```

**Actions**:
- Tap notification: Returns to app
- Swipe away: Not allowed (persistent)
- Stop via app: Removes notification

**Implementation**:
```java
NotificationChannel channel = new NotificationChannel(
    CHANNEL_ID,
    "Navigation Channel",
    NotificationManager.IMPORTANCE_HIGH
);

Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
    .setContentTitle("GuideMe Navigation Active")
    .setContentText("Providing navigation guidance")
    .setSmallIcon(R.drawable.ic_navigation)
    .build();

startForeground(NOTIFICATION_ID, notification);
```

### Data Output (Internal)

#### Navigation Metrics

**GuidanceResult Object**:
```java
public class GuidanceResult {
    PathState pathState;        // CLEAR or BLOCKED_NEAR
    Direction direction;        // CENTER, LEFT, RIGHT, NONE
    String baseMessage;         // Human-readable guidance
    int leftClearDistance;      // Pixels of clear space on left
    int centerClearDistance;    // Pixels of clear space in center
    int rightClearDistance;     // Pixels of clear space on right
}
```

**HazardFlags Object**:
```java
public class HazardFlags {
    boolean dogNear, dogFar;
    boolean carNear, carFar;
    boolean bicycleNear, bicycleFar;
    boolean motorcycleNear, motorcycleFar;
}
```

#### Logging Output

Debug logs provide detailed insights for development:

```java
Log.d("TFLite", "Inference time: " + result.getInferenceTime() + "ms");
Log.d("Navigator", "Coverage: Near=" + coverageNear + " Mid=" + coverageMid);
Log.d("YOLO", "Detections: " + detections.size() + " hazards found");
Log.d("Guidance", "Direction=" + direction + " Message=" + message);
```

### Output Coordination

#### Multi-Modal Feedback Synchronization

When an obstacle is detected, all output channels activate simultaneously:

```java
private void processNavigationGuidance(GuidanceResult guidance) {
    // 1. Determine message (with hazard fusion)
    String message = GuidanceFusion.fuse(guidance, latestHazardFlags);
    
    // 2. Visual output
    runOnUiThread(() -> {
        tvStatus.setText(message);
        tvNavigationStatus.setText("Navigation Active");
    });
    
    // 3. Voice output
    if (shouldAnnounce(guidance)) {
        textToSpeechService.speak(message);
    }
    
    // 4. Haptic output
    triggerNavigationVibration(guidance.getDirection());
}
```

**Output Priority**:
1. **Haptic** (immediate, non-blocking)
2. **Visual** (immediate, always on)
3. **Voice** (throttled, intelligent queuing)

---

## Technical Architecture

### Activity Flow
```
App Launch → LanguageSelectionActivity
    ↓ (if language saved, auto-proceed)
    ↓
OnboardingActivity (first launch only)
    ↓
MainActivity (Navigation Interface)
```

### Services
- **VoiceCommandService**: Speech recognition and command processing
- **TextToSpeechService**: Voice guidance and announcements
- **NavigationService**: Background foreground service for continuous navigation

### ML Pipeline
```
Camera Frame (640×480 YUV)
    ↓
TensorFlowLiteProcessor (resize to 256×256, normalize)
    ↓
QPULM Model Inference → Segmentation Mask (256×256)
    ↓
SegmentationNavigator → GuidanceResult (direction, state, message)
    ↓
[Parallel] YoloHazardDetector (every 900ms)
    ↓
YOLO Model Inference → HazardFlags (dog/vehicle detection)
    ↓
GuidanceFusion → Enhanced Guidance Message
    ↓
Multi-Modal Output (Voice + Haptic + Visual)
```

### Threading Model
- **Main Thread (UI)**: User interaction, display updates
- **cameraExecutor**: Camera frame analysis, segmentation
- **yoloExecutor**: YOLO hazard detection (throttled)
- **TTS Thread**: Text-to-speech operations
- **Voice Thread**: Speech recognition

### Permissions Required
- `CAMERA`: Obstacle detection
- `RECORD_AUDIO`: Voice commands
- `VIBRATE`: Haptic feedback
- `INTERNET`: (Future: cloud updates)
- `WAKE_LOCK`: Keep screen active during navigation
- `FOREGROUND_SERVICE`: Background navigation service
- `FOREGROUND_SERVICE_CAMERA`: Camera access in background

---

## Key Innovations

1. **Pocket-Optimized ML**: Models calibrated for chest-level camera angle
2. **Dual AI System**: Segmentation for navigation + YOLO for hazard awareness
3. **Temporal Smoothing**: Reduces jitter from frame-to-frame variations
4. **Multi-Modal Feedback**: Voice, haptic, and visual outputs work together
5. **Accessibility-First Design**: Voice control throughout the entire app
6. **Intelligent Throttling**: Prevents overwhelming users with too many announcements
7. **Hazard Zone Detection**: Uses segmentation mask to verify YOLO detections are actually on the sidewalk

---

## User Experience Flow

### First-Time User
1. Launch app → Select language (voice or touch)
2. Complete onboarding (learn voice commands and phone positioning)
3. Say "start guide" → Navigation begins
4. Walk with phone in pocket → Receive real-time guidance
5. Say "stop guide" → Navigation ends

### Returning User
1. Launch app → Auto-proceeds to MainActivity (language already set, onboarding completed)
2. Say "start guide" → Navigation begins immediately
3. Walk → Receive guidance
4. Say "stop guide" → Done

---

## Version Information

- **App Name**: GuideMe Navigation
- **Package**: com.guideme.navigation
- **Target SDK**: 33 (Android 13)
- **Min SDK**: 26 (Android 8.0)
- **Primary Models**:
  - Segmentation: `qpulm_refined_256_fp32.tflite`
  - Object Detection: `yolov8n_float32.tflite`
