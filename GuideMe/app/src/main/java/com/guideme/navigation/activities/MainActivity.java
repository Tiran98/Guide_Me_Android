package com.guideme.navigation.activities;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.util.Size;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.guideme.navigation.R;
import com.guideme.navigation.models.LanguagePreference;
import com.guideme.navigation.models.NavigationState;
import com.guideme.navigation.models.ObstacleDetectionResult;
import com.guideme.navigation.services.NavigationService;
import com.guideme.navigation.services.TextToSpeechService;
import com.guideme.navigation.services.VoiceCommandService;
import com.guideme.navigation.utils.LocaleUtils;
import com.guideme.navigation.utils.PermissionUtils;
import com.guideme.navigation.utils.PreferenceManager;
import com.guideme.navigation.utils.VibrationUtils;
import com.guideme.navigation.ml.TensorFlowLiteProcessor;
import com.guideme.navigation.ml.SegmentationNavigator;
import com.guideme.navigation.ml.YoloHazardDetector;
import com.guideme.navigation.ml.GuidanceFusion;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.Direction;
import com.guideme.navigation.models.PathState;
import com.guideme.navigation.models.HazardFlags;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main activity for navigation guidance
 */
public class MainActivity extends AppCompatActivity
        implements VoiceCommandService.VoiceCommandListener, NavigationService.NavigationServiceListener {

    private static final String TAG = "MainActivity";

    // 🔇 Turn OFF voice commands for now (no "say guide" needed)
    private static final boolean USE_VOICE_COMMANDS = false;

    private PreviewView cameraPreview;
    private ImageView ivSegmentationOverlay;
    private TextView tvWelcomeMessage;

    private TextView tvStatus;
    private TextView tvNavigationStatus;
    private TextView tvListeningIndicator;

    private VoiceCommandService voiceCommandService;
    private TextToSpeechService textToSpeechService;
    private NavigationService navigationService;
    private PreferenceManager preferenceManager;
    private VibrationUtils vibrationUtils;

    private ProcessCameraProvider cameraProvider;
    private ExecutorService cameraExecutor;
    private TensorFlowLiteProcessor tfliteProcessor;
    private SegmentationNavigator segmentationNavigator;
    private ImageAnalysis imageAnalysis;
    private Preview preview;

    // ========== PHASE 2: YOLO HAZARD DETECTION ==========
    private YoloHazardDetector yoloHazardDetector;
    private static final String YOLO_MODEL_PATH = "yolov8n_float16.tflite";
    private Bitmap lastFrameBitmap; // Store frame for YOLO processing
    private float[][][] lastSegmentationMask; // Store mask for YOLO overlap checking
    private long lastYoloRunTime = 0;
    private static final long YOLO_INTERVAL_MS = 900; // Run YOLO every 900ms
    private ExecutorService yoloExecutor; // Dedicated thread for YOLO
    
    // ========== PHASE 3: FUSION ==========
    private HazardFlags latestHazardFlags = HazardFlags.empty(); // Latest hazard detection results
    private final Object hazardFlagsLock = new Object(); // Thread-safe access to hazard flags
    
    private boolean isNavigationActive = false;
    
    // For temporal smoothing of guidance messages
    private String lastGuidanceMessage = "";
    private long lastGuidanceTime = 0;
    private static final long MIN_GUIDANCE_INTERVAL_MS = 3000; // Speak guidance every 3 seconds
    private boolean isServiceBound = false;
    private boolean isCameraActive = false;
    private static final String MODEL_PATH = "qpulm_refined_256_fp32.tflite"; // Add your model file to assets
    
    // Enhanced guidance state tracking
    private Direction lastAnnouncedDirection = Direction.CENTER;
    private PathState lastAnnouncedPathState = PathState.CLEAR;
    private long lastKeepStraightTime = 0;
    private static final long KEEP_STRAIGHT_INTERVAL_MS = 10000; // Only announce "keep straight" every 10 seconds
    private static final long OBSTACLE_REMINDER_INTERVAL_MS = 5000; // Remind about obstacles every 5 seconds
    private int consecutiveCenterFrames = 0;
    private int consecutiveObstacleFrames = 0;
    private static final int CONFIRMATION_FRAMES = 3; // Need 3 frames to confirm a state change

    // Volume button control - long press Volume Up to toggle navigation
    private boolean volumeUpPressed = false;
    private boolean volumeUpLongPressTriggered = false;
    private static final long LONG_PRESS_DURATION = 800; // 800ms hold to trigger
    private android.os.Handler volumeButtonHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable volumeLongPressRunnable;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "Navigation service connected");
            NavigationService.NavigationBinder binder = (NavigationService.NavigationBinder) service;
            navigationService = binder.getService();
            navigationService.setServiceListener(MainActivity.this);
            isServiceBound = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.d(TAG, "Navigation service disconnected");
            navigationService = null;
            isServiceBound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initializeViews();
        initializeServices();

        if (PermissionUtils.areAllPermissionsGranted(this)) {
            // Initialize camera executor first
            if (cameraExecutor == null || cameraExecutor.isShutdown()) {
                cameraExecutor = Executors.newSingleThreadExecutor();
            }
            setupCamera();

            // 🚀 For demo: automatically start navigation (camera + overlay)
            //if you want to go back with the offline test, you ccan comment this
            startNavigation(); // commented this for the offline testing, that is gonna happen in a bit
        } else {
            PermissionUtils.requestAllPermissions(this);
        }
    }

    private void initializeViews() {
        cameraPreview = findViewById(R.id.cameraPreview);
        ivSegmentationOverlay = findViewById(R.id.ivSegmentationOverlay);
        tvWelcomeMessage = findViewById(R.id.tvWelcomeMessage);
        tvStatus = findViewById(R.id.tvStatus);
        tvNavigationStatus = findViewById(R.id.tvNavigationStatus);
        tvListeningIndicator = findViewById(R.id.tvListeningIndicator);

        // Set focus for accessibility
        // tvWelcomeMessage.requestFocus();

        // Optional: allow tap to (re)start navigation if needed
        // tvWelcomeMessage.setOnClickListener(v -> {
        //    if (!isNavigationActive) {
        //        startNavigation();
        //    } else {
        //        stopNavigation();
        //    }
        // });
        tvWelcomeMessage.setVisibility(View.GONE);
        tvStatus.setVisibility(View.VISIBLE);
        tvNavigationStatus.setVisibility(View.GONE);
        tvListeningIndicator.setVisibility(View.GONE);
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);

        // Apply language settings
        LanguagePreference.Language selectedLanguage = preferenceManager.getSelectedLanguage();
        if (selectedLanguage != null) {
            applyLanguageChange(selectedLanguage);
        }

        vibrationUtils = new VibrationUtils(this);
        textToSpeechService = new TextToSpeechService(this);

        if (USE_VOICE_COMMANDS) {
            voiceCommandService = new VoiceCommandService(this);
            voiceCommandService.setCommandListener(this);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();
        yoloExecutor = Executors.newSingleThreadExecutor(); // Dedicated thread for YOLO

        // Initialize segmentation navigator
        segmentationNavigator = new SegmentationNavigator(this);
        Log.d(TAG, "SegmentationNavigator initialized");
        
        // ========== PHASE 2: Initialize YOLO Hazard Detector ==========
        try {
            yoloHazardDetector = new YoloHazardDetector(this);
            Log.d(TAG, "YoloHazardDetector initialized");
            
            // Load YOLO model in background
            new Thread(() -> {
                try {
                    boolean yoloLoaded = yoloHazardDetector.loadModel(YOLO_MODEL_PATH);
                    runOnUiThread(() -> {
                        if (yoloLoaded) {
                            Log.d(TAG, "YOLO model loaded successfully: " + YOLO_MODEL_PATH);
                        } else {
                            Log.e(TAG, "Failed to load YOLO model: " + YOLO_MODEL_PATH);
                            yoloHazardDetector = null;
                        }
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Error loading YOLO model", e);
                    runOnUiThread(() -> yoloHazardDetector = null);
                }
            }).start();
        } catch (Exception e) {
            Log.e(TAG, "Error initializing YOLO detector", e);
            yoloHazardDetector = null;
        }

        // Initialize TensorFlow Lite processor with comprehensive error handling
        try {
            Log.d(TAG, "Initializing TensorFlow Lite processor...");
            tfliteProcessor = new TensorFlowLiteProcessor(this);

            // Check if model file exists before loading
            try {
                java.io.InputStream modelStream = getAssets().open(MODEL_PATH);
                modelStream.close();
                Log.d(TAG, "Model file verified: " + MODEL_PATH);

                // Load model with error handling in background thread
                new Thread(() -> {
                    try {
                        boolean modelLoaded = tfliteProcessor.loadModel(MODEL_PATH);
                        runOnUiThread(() -> {
                            if (modelLoaded) {
                                Log.d(TAG, "TensorFlow Lite model loaded successfully in background");
                                // ✅ OFFLINE TEST REMOVED – no testModelOnAssetImage() call here anymore
                            } else {
                                Log.e(TAG, "Failed to load TensorFlow Lite model: " + MODEL_PATH);
                                tfliteProcessor = null; // Disable TensorFlow Lite
                                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                    textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                                }
                            }
                        });
                    } catch (Exception e) {
                        Log.e(TAG, "Error loading model in background", e);
                        runOnUiThread(() -> {
                            tfliteProcessor = null;
                            if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                            }
                        });
                    }
                }).start();

            } catch (java.io.IOException e) {
                Log.e(TAG, "Model file not found: " + MODEL_PATH + ". App will run without TensorFlow Lite.", e);
                tfliteProcessor = null;
                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                    textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error initializing TensorFlow Lite processor", e);
            tfliteProcessor = null;
        }

        // Bind to navigation service
        Intent serviceIntent = new Intent(this, NavigationService.class);
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);

        // 🔇 Do NOT start voice recognition automatically when voice commands are disabled
        if (USE_VOICE_COMMANDS) {
            new android.os.Handler(getMainLooper()).postDelayed(this::startVoiceRecognitionWithTTS, 1000);
        }
    }

    private void setupCamera() {
        if (!PermissionUtils.isCameraPermissionGranted(this)) {
            Log.w(TAG, "Camera permission not granted, cannot setup camera");
            return;
        }

        try {
            ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
                    ProcessCameraProvider.getInstance(this);

            cameraProviderFuture.addListener(() -> {
                try {
                    cameraProvider = cameraProviderFuture.get();
                    if (cameraProvider != null) {
                        bindCameraPreview();
                        Log.d(TAG, "Camera setup completed");
                    } else {
                        Log.e(TAG, "Camera provider is null");
                        handleCameraError("Camera provider initialization failed");
                    }
                } catch (ExecutionException | InterruptedException e) {
                    Log.e(TAG, "Error setting up camera", e);
                    handleCameraError("Camera setup failed: " + e.getMessage());
                } catch (Exception e) {
                    Log.e(TAG, "Unexpected camera error", e);
                    handleCameraError("Unexpected camera error occurred");
                }
            }, ContextCompat.getMainExecutor(this));
        } catch (Exception e) {
            Log.e(TAG, "Error getting camera provider", e);
            handleCameraError("Failed to get camera provider");
        }
    }

    private void handleCameraError(String errorMessage) {
        Log.e(TAG, "Camera error: " + errorMessage);
        runOnUiThread(() -> {
            if (textToSpeechService != null) {
                textToSpeechService.speak(getString(R.string.camera_initialization_failed));
            }
            vibrationUtils.vibrateForError();
        });
    }

    /**
     * Start camera analysis for TensorFlow Lite processing
     */
    private void startCameraAnalysis() {
        if (cameraProvider == null || imageAnalysis == null) {
            Log.w(TAG, "Cannot start camera analysis - components not ready");
            return;
        }

        try {
            // Rebind with analysis included
            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
            );

            Log.d(TAG, "Camera analysis started for TensorFlow Lite processing");

        } catch (Exception e) {
            Log.e(TAG, "Error starting camera analysis", e);
            handleCameraError("Failed to start camera analysis");
        }
    }

    /**
     * Stop camera analysis to save battery when not navigating
     */
    private void stopCameraAnalysis() {
        if (cameraProvider == null || preview == null) {
            return;
        }

        try {
            // Rebind with only preview (no analysis)
            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview
            );

            Log.d(TAG, "Camera analysis stopped");

        } catch (Exception e) {
            Log.e(TAG, "Error stopping camera analysis", e);
        }
    }

    /**
     * Process camera image with TensorFlow Lite
     */
    private void processCameraImage(ImageProxy imageProxy) {
        try {
            if (tfliteProcessor == null || !tfliteProcessor.isReady()) {
                Log.d(TAG, "TensorFlow Lite processor not ready, skipping frame");
                imageProxy.close();
                return;
            }

            // Process image asynchronously with QPULM
            tfliteProcessor.processImage(imageProxy, new TensorFlowLiteProcessor.InferenceCallback() {
                @Override
                public void onInferenceResult(TensorFlowLiteProcessor.InferenceResult result) {
                    try {
                        // Handle segmentation result
                        if (result != null && result.hasSidewalk()) {
                            handleObstacleDetection(result);
                        }

                        // Log segmentation stats
                        if (result != null) {
                            Log.d(TAG, String.format("QPULM: %.1f%% sidewalk in %dms",
                                    result.getSidewalkPercentage() * 100,
                                    result.getInferenceTime()));
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error handling inference result", e);
                    } finally {
                        imageProxy.close();
                    }
                }

                @Override
                public void onInferenceError(String error) {
                    Log.e(TAG, "QPULM inference error: " + error);
                    imageProxy.close();
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Error in processCameraImage", e);
            imageProxy.close();
        }
    }

    /**
     * Handle segmentation results from QPULM TensorFlow Lite
     */
    private void handleObstacleDetection(TensorFlowLiteProcessor.InferenceResult result) {
        Log.d(TAG, "handleObstacleDetection called, sidewalk=" +
                (result.getSidewalkPercentage() * 100f) + "%");
        try {
            // ========== PHASE 1: SEGMENTATION NAVIGATION ==========
            // Get the 256x256 mask and compute navigation guidance
            float[][][] mask = result.getSegmentationMask();
            if (mask != null && segmentationNavigator != null) {
                GuidanceResult guidance = segmentationNavigator.computeGuidanceFromMask(mask);
                
                // Process guidance result
                processNavigationGuidance(guidance);
            }
            
            // ========== PHASE 2: YOLO HAZARD DETECTION (PERIODIC) ==========
            // Store latest frame and mask for YOLO processing
            if (result.getProcessedBitmap() != null && mask != null) {
                // Recycle old bitmap if exists
                if (lastFrameBitmap != null) {
                    lastFrameBitmap.recycle();
                }
                // Store new frame (make a copy to avoid recycling issues)
                lastFrameBitmap = result.getProcessedBitmap().copy(
                        result.getProcessedBitmap().getConfig(), false);
                lastSegmentationMask = mask;
                
                // Run YOLO periodically (every ~900ms)
                long currentTime = System.currentTimeMillis();
                if (yoloHazardDetector != null && yoloHazardDetector.isReady() &&
                    (currentTime - lastYoloRunTime) >= YOLO_INTERVAL_MS) {
                    
                    lastYoloRunTime = currentTime;
                    
                    // Run YOLO in background thread
                    final Bitmap frameCopy = lastFrameBitmap.copy(lastFrameBitmap.getConfig(), false);
                    final float[][][] maskCopy = copyMask(lastSegmentationMask);
                    
                    yoloExecutor.execute(() -> {
                        try {
                            HazardFlags hazards = yoloHazardDetector.detectHazards(frameCopy, maskCopy);
                            
                            // ========== PHASE 3: Store hazard flags for fusion ==========
                            synchronized (hazardFlagsLock) {
                                latestHazardFlags = hazards;
                            }
                            
                            // Log hazards for debugging
                            Log.d(TAG, "========== YOLO HAZARD DETECTION ==========");
                            Log.d(TAG, "Hazards: " + hazards.toString());
                            if (hazards.hasAnyHazard()) {
                                Log.d(TAG, "⚠️ Hazard detected!");
                                if (hazards.isDogNear()) Log.d(TAG, "  → Dog NEAR");
                                if (hazards.isDogFar()) Log.d(TAG, "  → Dog FAR");
                                if (hazards.isVehicleNear()) Log.d(TAG, "  → Vehicle NEAR");
                                if (hazards.isVehicleFar()) Log.d(TAG, "  → Vehicle FAR");
                            } else {
                                Log.d(TAG, "✓ No hazards detected");
                            }
                            Log.d(TAG, "==========================================");
                            
                        } catch (Exception e) {
                            Log.e(TAG, "Error in YOLO hazard detection", e);
                        } finally {
                            frameCopy.recycle();
                        }
                    });
                }
            }
            
            runOnUiThread(() -> {
                try {
                    // Overlay mask logic (unchanged)
                    if (result.getOverlayBitmap() != null && ivSegmentationOverlay != null && cameraPreview != null) {
                        if (cameraPreview.getWidth() > 0 && cameraPreview.getHeight() > 0) {
                            Bitmap scaledOverlay = Bitmap.createScaledBitmap(
                                    result.getOverlayBitmap(),
                                    cameraPreview.getWidth(),
                                    cameraPreview.getHeight(),
                                    true
                            );

                            ivSegmentationOverlay.setImageBitmap(scaledOverlay);
                            ivSegmentationOverlay.setVisibility(View.VISIBLE);

                            Log.d(TAG, String.format("Overlay scaled: 256x256 → %dx%d and displayed",
                                    cameraPreview.getWidth(), cameraPreview.getHeight()));
                        } else {
                            Log.w(TAG, "Camera preview dimensions not ready: " +
                                    cameraPreview.getWidth() + "x" + cameraPreview.getHeight());
                        }
                    } else {
                        Log.w(TAG, "Overlay components not ready - overlay:" + (result.getOverlayBitmap() != null) +
                                ", imageView:" + (ivSegmentationOverlay != null) +
                                ", preview:" + (cameraPreview != null));
                    }

                    // Update status with segmentation info
                    if (tvStatus != null) {
                        tvStatus.setText(String.format("Sidewalk: %.1f%%",
                                result.getSidewalkPercentage() * 100));
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error updating UI with segmentation result", e);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Error handling obstacle detection", e);
        }
    }
    
    /**
     * Process navigation guidance from segmentation analysis with intelligent announcement logic
     * Phase 3: Enhanced with YOLO hazard detection fusion
     */
    private void processNavigationGuidance(GuidanceResult guidance) {
        if (guidance == null) return;
        
        long currentTime = System.currentTimeMillis();
        Direction currentDirection = guidance.getDirection();
        PathState currentPathState = guidance.getPathState();
        
        // ========== PHASE 3: FUSION - Combine segmentation + YOLO ==========
        HazardFlags currentHazards;
        synchronized (hazardFlagsLock) {
            currentHazards = latestHazardFlags;
        }
        
        // Use fusion to get enhanced message
        String fusedMessage = GuidanceFusion.fuse(guidance, currentHazards);
        
        // Log fusion result (optional debug info)
        if (currentHazards.hasAnyHazard()) {
            Log.d(TAG, GuidanceFusion.getFusionDebugInfo(guidance, currentHazards));
        }
        
        // Log guidance result
        Log.d(TAG, String.format("Navigation Guidance: %s (L:%d C:%d R:%d) State:%s Dir:%s",
                fusedMessage, guidance.getLeftClearDistance(), 
                guidance.getCenterClearDistance(), guidance.getRightClearDistance(),
                currentPathState, currentDirection));
        
        // Track consecutive frames for the current state
        if (currentDirection == Direction.CENTER && currentPathState == PathState.CLEAR) {
            consecutiveCenterFrames++;
            consecutiveObstacleFrames = 0;
        } else {
            consecutiveObstacleFrames++;
            consecutiveCenterFrames = 0;
        }
        
        boolean shouldSpeak = false;
        String announcementMessage = fusedMessage; // Use fused message with hazard info
        
        // Decision logic for announcements
        if (currentPathState == PathState.BLOCKED_NEAR || 
            (currentDirection != Direction.CENTER && currentPathState != PathState.CLEAR)) {
            
            // CASE 1: Obstacle detected or need to change direction
            
            if (lastAnnouncedPathState == PathState.CLEAR && consecutiveObstacleFrames >= CONFIRMATION_FRAMES) {
                // Transition from clear → obstacle (NEW obstacle)
                shouldSpeak = true;
                announcementMessage = getObstacleMessage(currentDirection, guidance, currentHazards);
                consecutiveObstacleFrames = 0; // Reset after announcing
                
            } else if (lastAnnouncedPathState != PathState.CLEAR && 
                       currentDirection != lastAnnouncedDirection &&
                       consecutiveObstacleFrames >= CONFIRMATION_FRAMES) {
                // Direction change while already navigating around obstacles
                shouldSpeak = true;
                announcementMessage = getDirectionChangeMessage(currentDirection, currentHazards);
                consecutiveObstacleFrames = 0;
                
            } else if (currentTime - lastGuidanceTime >= OBSTACLE_REMINDER_INTERVAL_MS) {
                // Periodic reminder while obstacle persists (but less frequent)
                shouldSpeak = true;
                announcementMessage = getObstacleReminderMessage(currentDirection, currentHazards);
            }
            
        } else if (currentDirection == Direction.LEFT || currentDirection == Direction.RIGHT) {
            
            // CASE 2: Sidewalk edge detection - user is near left or right edge (path is CLEAR)
            
            if (currentDirection != lastAnnouncedDirection || 
                currentTime - lastGuidanceTime >= OBSTACLE_REMINDER_INTERVAL_MS) {
                // Announce edge warning with direction to correct
                shouldSpeak = true;
                // Use proper string resources based on direction instead of baseMessage
                if (currentDirection == Direction.LEFT) {
                    announcementMessage = getString(R.string.near_right_edge);
                } else {
                    announcementMessage = getString(R.string.near_left_edge);
                }
                
                // Add vibration for sidewalk deviation
                if (vibrationUtils != null) {
                    vibrationUtils.vibrateForSidewalkDeviation();
                }
            }
            
        } else if (currentDirection == Direction.CENTER && currentPathState == PathState.CLEAR) {
            
            // CASE 3: Clear path ahead, going straight and centered
            
            if (lastAnnouncedPathState != PathState.CLEAR && consecutiveCenterFrames >= CONFIRMATION_FRAMES) {
                // Transition from obstacle → clear (obstacle cleared)
                shouldSpeak = true;
                announcementMessage = getString(R.string.path_clear_continue_straight);
                consecutiveCenterFrames = 0;
                
            } else if (currentTime - lastKeepStraightTime >= KEEP_STRAIGHT_INTERVAL_MS) {
                // Occasional "keep straight" reminder (very infrequent)
                shouldSpeak = true;
                announcementMessage = getString(R.string.on_track);
                lastKeepStraightTime = currentTime;
            }
            // Otherwise: SILENCE - user is already going straight, no need to announce
        }
        
        // Execute the announcement
        if (shouldSpeak && isNavigationActive) {
            // Create final copy for lambda
            final String finalAnnouncementMessage = announcementMessage;
            
            // Speak the message
            if (textToSpeechService != null) {
                textToSpeechService.speak(finalAnnouncementMessage);
            }
            
            // Trigger vibration based on direction
            if (vibrationUtils != null) {
                triggerNavigationVibration(currentDirection);
            }
            
            // Update state tracking
            lastAnnouncedDirection = currentDirection;
            lastAnnouncedPathState = currentPathState;
            lastGuidanceTime = currentTime;
            lastGuidanceMessage = finalAnnouncementMessage;
            
            // Update navigation status UI
            runOnUiThread(() -> {
                if (tvNavigationStatus != null) {
                    tvNavigationStatus.setText(finalAnnouncementMessage);
                    tvNavigationStatus.setVisibility(View.VISIBLE);
                }
            });
            
            Log.d(TAG, "📢 ANNOUNCED: " + finalAnnouncementMessage);
        } else {
            Log.d(TAG, "🔇 SILENT: No announcement needed");
        }
    }
    
    /**
     * Get appropriate message for new obstacle detection
     * Phase 3: Enhanced with hazard information
     */
    private String getObstacleMessage(Direction direction, GuidanceResult guidance, HazardFlags hazards) {
        // Check for hazards and use proper string resources
        if (hazards != null && hazards.hasAnyHazard()) {
            // Check for dog hazards
            if (hazards.isDogNear()) {
                switch (direction) {
                    case LEFT:
                        return getString(R.string.dog_ahead_move_left);
                    case RIGHT:
                        return getString(R.string.dog_ahead_move_right);
                    default:
                        return getString(R.string.dog_ahead_be_cautious);
                }
            }
            // Check for vehicle hazards
            else if (hazards.hasAnyVehicleNear()) {
                String vehicleType = hazards.getNearVehicleType();
                String hazardType = vehicleType != null ? 
                    vehicleType.substring(0, 1).toUpperCase() + vehicleType.substring(1) : getString(R.string.vehicle);
                switch (direction) {
                    case LEFT:
                        return getString(R.string.vehicle_ahead_move_left, hazardType);
                    case RIGHT:
                        return getString(R.string.vehicle_ahead_move_right, hazardType);
                    default:
                        return getString(R.string.vehicle_ahead_be_cautious, hazardType);
                }
            }
        }
        
        // No hazards or far hazards only - use standard obstacle messages
        switch (direction) {
            case LEFT:
                return getString(R.string.obstacle_detected_move_left);
            case RIGHT:
                return getString(R.string.obstacle_detected_move_right);
            case NONE:
                return getString(R.string.obstacle_ahead_slow_down);
            default:
                return getString(R.string.obstacle_detected);
        }
    }
    
    /**
     * Get message for direction change while navigating around obstacles
     * Phase 3: Enhanced with hazard information
     */
    private String getDirectionChangeMessage(Direction direction, HazardFlags hazards) {
        // Check for hazards
        if (hazards != null && hazards.hasNearHazard()) {
            if (hazards.isDogNear()) {
                switch (direction) {
                    case LEFT:
                        return getString(R.string.dog_ahead_move_left);
                    case RIGHT:
                        return getString(R.string.dog_ahead_move_right);
                    default:
                        return getString(R.string.dog_ahead_be_cautious);
                }
            } else {
                String vehicleType = hazards.getNearVehicleType();
                String hazardType = vehicleType != null ? 
                    vehicleType.substring(0, 1).toUpperCase() + vehicleType.substring(1) : getString(R.string.vehicle);
                switch (direction) {
                    case LEFT:
                        return getString(R.string.vehicle_ahead_move_left, hazardType);
                    case RIGHT:
                        return getString(R.string.vehicle_ahead_move_right, hazardType);
                    default:
                        return getString(R.string.vehicle_ahead_be_cautious, hazardType);
                }
            }
        }
        
        // Standard direction change messages
        switch (direction) {
            case LEFT:
                return getString(R.string.move_left);
            case RIGHT:
                return getString(R.string.move_right);
            case NONE:
                return getString(R.string.slow_down);
            default:
                return getString(R.string.adjust_direction);
        }
    }
    
    /**
     * Get reminder message while obstacle persists
     * Phase 3: Enhanced with hazard information
     */
    private String getObstacleReminderMessage(Direction direction, HazardFlags hazards) {
        // Check for persistent hazards
        if (hazards != null && hazards.hasAnyHazard()) {
            String hazardType;
            if (hazards.isDogNear() || hazards.isDogFar()) {
                hazardType = getString(R.string.dog);
            } else {
                String vehicleType = hazards.getNearVehicleType();
                if (vehicleType == null) {
                    vehicleType = hazards.getFarVehicleType();
                }
                hazardType = vehicleType != null ? 
                    vehicleType.substring(0, 1).toUpperCase() + vehicleType.substring(1) : getString(R.string.vehicle);
            }
            return getString(R.string.hazard_still_ahead, hazardType);
        }
        
        // Standard reminder messages
        switch (direction) {
            case LEFT:
                return getString(R.string.continue_left);
            case RIGHT:
                return getString(R.string.continue_right);
            case NONE:
                return getString(R.string.still_blocked);
            default:
                return getString(R.string.navigate_carefully);
        }
    }
    
    /**
     * Trigger appropriate vibration pattern based on navigation direction
     */
    private void triggerNavigationVibration(Direction direction) {
        if (vibrationUtils == null) return;
        
        switch (direction) {
            case CENTER:
                // Single short vibration for "keep straight"
                vibrationUtils.vibrate(100);
                break;
                
            case LEFT:
                // Double vibration for "move left"
                vibrationUtils.vibrate(new long[]{0, 150, 100, 150});
                break;
                
            case RIGHT:
                // Triple vibration for "move right"
                vibrationUtils.vibrate(new long[]{0, 150, 100, 150, 100, 150});
                break;
                
            case NONE:
                // Long vibration for blocked/slow down
                vibrationUtils.vibrate(new long[]{0, 500, 200, 500});
                break;
        }
    }

    private void bindCameraPreview() {
        if (cameraProvider == null) {
            Log.w(TAG, "Cannot bind camera preview - camera provider is null");
            return;
        }

        if (!PermissionUtils.isCameraPermissionGranted(this)) {
            Log.w(TAG, "Cannot bind camera preview - camera permission not granted");
            return;
        }

        try {
            cameraProvider.unbindAll();

            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;

            if (!cameraProvider.hasCamera(cameraSelector)) {
                Log.e(TAG, "Back camera not available");
                handleCameraError("Back camera not available on this device");
                return;
            }

            preview = new Preview.Builder()
                    .setTargetResolution(new Size(640, 480))
                    .build();

            if (cameraPreview != null) {
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());
            } else {
                Log.e(TAG, "Camera preview view is null");
                handleCameraError("Camera preview view not available");
                return;
            }

            imageAnalysis = new ImageAnalysis.Builder()
                    .setTargetResolution(new Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build();

            if (cameraExecutor != null && !cameraExecutor.isShutdown()) {
                // 🔍 NEW: simple analyzer that always forwards frames to TFLite
                imageAnalysis.setAnalyzer(cameraExecutor, image -> {
                    try {
                        Log.d("CameraX", "Analyzer fired – forwarding frame to TFLite");

                        if (tfliteProcessor != null && tfliteProcessor.isReady()) {
                            // 🔴 call QPULM directly – THIS triggers the 5-frame save logic
                            tfliteProcessor.processImage(
                                    image,
                                    new TensorFlowLiteProcessor.InferenceCallback() {
                                        @Override
                                        public void onInferenceResult(
                                                TensorFlowLiteProcessor.InferenceResult result) {

                                            // Optional: update overlay / text here if you want
                                            runOnUiThread(() -> {
                                                if (result != null && result.getOverlayBitmap() != null) {
                                                    // You can plug in your overlay handling if needed:
                                                     handleObstacleDetection(result);
                                                }
                                            });
                                            // NOTE: image is closed inside processImage()'s finally{} block
                                        }

                                        @Override
                                        public void onInferenceError(String error) {
                                            Log.e("CameraX", "QPULM error: " + error);
                                            // image is also closed in processImage()
                                        }
                                    }
                            );
                        } else {
                            image.close(); // if model not ready, just drop frame
                        }

                    } catch (Exception e) {
                        Log.e("CameraX", "Error in analyzer", e);
                        image.close();
                    }
                });
            } else {
                Log.e(TAG, "Camera executor not available");
                handleCameraError("Camera processing not available");
                return;
            }

            // 🔗 IMPORTANT: bind both preview AND analysis so analyzer actually runs
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
            );

            isCameraActive = true;
            Log.d(TAG, "Camera preview bound successfully (with analysis)");

        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid camera configuration", e);
            handleCameraError("Invalid camera configuration");
        } catch (IllegalStateException e) {
            Log.e(TAG, "Camera in invalid state", e);
            handleCameraError("Camera in invalid state");
        } catch (Exception e) {
            Log.e(TAG, "Unexpected error binding camera preview", e);
            handleCameraError("Failed to start camera");
        }
    }

    // 🔇 Voice-related helpers now guarded by USE_VOICE_COMMANDS

    private void startVoiceRecognitionWithTTS() {
        if (!USE_VOICE_COMMANDS) return;

        if (textToSpeechService != null && textToSpeechService.isInitialized()) {
            textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                @Override
                public void onSpeechStarted() {
                    Log.d(TAG, "TTS started - stopping any ongoing voice recognition");
                    if (voiceCommandService != null) {
                        voiceCommandService.stopListening();
                    }
                }

                @Override
                public void onSpeechCompleted() {
                    Log.d(TAG, "TTS completed - starting voice recognition");
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }

                @Override
                public void onSpeechError() {
                    Log.e(TAG, "TTS error - starting voice recognition as fallback");
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }
            });
            textToSpeechService.speak(getString(R.string.main_welcome));
        } else {
            Log.w(TAG, "TTS not available - starting voice recognition directly");
            if (voiceCommandService != null) {
                voiceCommandService.startListening();
            }
        }
    }

    private void startVoiceRecognitionSafely() {
        if (!USE_VOICE_COMMANDS) return;

        if (!isTTSSpeaking() && voiceCommandService != null) {
            Log.d(TAG, "Starting voice recognition - TTS not active");
            voiceCommandService.startListening();
        } else {
            Log.d(TAG, "Delaying voice recognition - TTS is currently speaking");
        }
    }

    private boolean isTTSSpeaking() {
        return textToSpeechService != null && textToSpeechService.isSpeaking();
    }

    @Override
    public void onCommandRecognized(String command) {
        if (!USE_VOICE_COMMANDS) {
            // Ignore all voice commands for now
            return;
        }

        Log.d(TAG, "Command recognized: " + command);

        String lowerCommand = command.toLowerCase().trim();

        if (lowerCommand.contains("start guide") || lowerCommand.contains("start") ||
                lowerCommand.contains("ගයිඩ් ආරම්භ කරන්න") || lowerCommand.contains("ආරම්භ")) {
            if (!isNavigationActive) {
                startNavigation();
            } else {
                runOnUiThread(() -> {
                    if (textToSpeechService != null) {
                        textToSpeechService.speak(getString(R.string.navigation_already_active));
                    }
                });
            }

        } else if (lowerCommand.contains("stop guide") || lowerCommand.contains("stop") ||
                lowerCommand.contains("ගයිඩ් නවත්වන්න") || lowerCommand.contains("නවත්වන්න")) {
            if (isNavigationActive) {
                stopNavigation();
            } else {
                runOnUiThread(() -> {
                    if (textToSpeechService != null) {
                        textToSpeechService.speak(getString(R.string.navigation_not_active));
                    }
                });
            }

        } else {
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        @Override
                        public void onSpeechStarted() {
                            if (voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }

                        @Override
                        public void onSpeechCompleted() {
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                            textToSpeechService.setTTSListener(null);
                        }

                        @Override
                        public void onSpeechError() {
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                            textToSpeechService.setTTSListener(null);
                        }
                    });
                    textToSpeechService.speak(getString(R.string.command_not_recognized));
                } else {
                    new android.os.Handler(getMainLooper()).postDelayed(() -> {
                        if (voiceCommandService != null) {
                            voiceCommandService.startListening();
                        }
                    }, 2000);
                }
                vibrationUtils.vibrateForError();
            });
        }
    }

    private void startNavigation() {
        Log.d(TAG, "Starting navigation");

        try {
            if (!PermissionUtils.isCameraPermissionGranted(this)) {
                Log.w(TAG, "Camera permission required for navigation");
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.camera_permission_denied));
                }
                PermissionUtils.requestCameraPermission(this);
                return;
            }

            if (cameraProvider == null) {
                Log.d(TAG, "Setting up camera before starting navigation");
                setupCamera();
                new android.os.Handler(getMainLooper()).postDelayed(this::continueStartNavigation, 1000);
                return;
            }

            continueStartNavigation();

        } catch (Exception e) {
            Log.e(TAG, "Error starting navigation", e);
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.error_starting_navigation));
                }
                if (vibrationUtils != null) {
                    vibrationUtils.vibrateForError();
                }
            });
        }
    }

    private void continueStartNavigation() {
        try {
            // Reset navigation state
            if (segmentationNavigator != null) {
                segmentationNavigator.reset();
            }
            lastGuidanceMessage = "";
            lastGuidanceTime = 0;
            
            // Reset enhanced guidance state tracking
            lastAnnouncedDirection = Direction.CENTER;
            lastAnnouncedPathState = PathState.CLEAR;
            lastKeepStraightTime = 0;
            consecutiveCenterFrames = 0;
            consecutiveObstacleFrames = 0;
            
            if (isCameraActive && tfliteProcessor != null && tfliteProcessor.isReady()) {
                startCameraAnalysis();
                Log.d(TAG, "Camera analysis started for navigation with TensorFlow Lite");
            } else if (isCameraActive) {
                Log.d(TAG, "Camera active but TensorFlow Lite not ready - starting without ML processing");
                if (cameraProvider != null && imageAnalysis != null) {
                    startCameraAnalysis();
                }
            }

            if (navigationService != null) {
                navigationService.startNavigation();
            }

            runOnUiThread(() -> {
                try {
                    isNavigationActive = true;
                    if (tvStatus != null) {
                        tvStatus.setText(getString(R.string.say_stop_guide));
                    }
                    if (tvNavigationStatus != null) {
                        tvNavigationStatus.setText(getString(R.string.navigation_active));
                        tvNavigationStatus.setTextColor(getResources().getColor(android.R.color.black, null));
                        tvNavigationStatus.setVisibility(View.VISIBLE);
                    }

                    if (cameraPreview != null) {
                        cameraPreview.setVisibility(View.VISIBLE);
                    }

                    if (textToSpeechService != null) {
                        textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                            @Override
                            public void onSpeechStarted() {
                                if (USE_VOICE_COMMANDS && voiceCommandService != null) {
                                    voiceCommandService.stopListening();
                                }
                            }

                            @Override
                            public void onSpeechCompleted() {
                                if (USE_VOICE_COMMANDS) {
                                    new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                        if (voiceCommandService != null && isNavigationActive) {
                                            voiceCommandService.startListening();
                                        }
                                    }, 500);
                                }
                                textToSpeechService.setTTSListener(null);
                            }

                            @Override
                            public void onSpeechError() {
                                if (USE_VOICE_COMMANDS) {
                                    new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                        if (voiceCommandService != null && isNavigationActive) {
                                            voiceCommandService.startListening();
                                        }
                                    }, 500);
                                }
                                textToSpeechService.setTTSListener(null);
                            }
                        });
                        textToSpeechService.speakNavigationStarted();
                    } else {
                        Log.w(TAG, "TTS service not available");
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error updating UI for navigation start", e);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Error in continueStartNavigation", e);
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.navigation_setup_error));
                }
            });
        }
    }

    private void stopNavigation() {
        Log.d(TAG, "Stopping navigation");

        if (isCameraActive) {
            stopCameraAnalysis();
            Log.d(TAG, "Camera analysis stopped");
        }

        if (navigationService != null) {
            navigationService.stopNavigation();
        }

        runOnUiThread(() -> {
            isNavigationActive = false;
            tvStatus.setText(getString(R.string.say_start_guide));
            tvNavigationStatus.setVisibility(View.GONE);

            cameraPreview.setVisibility(View.GONE);
            if (ivSegmentationOverlay != null) {
                ivSegmentationOverlay.setVisibility(View.GONE);
            }

            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {
                        if (USE_VOICE_COMMANDS && voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        if (USE_VOICE_COMMANDS) {
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                        }
                        textToSpeechService.setTTSListener(null);
                    }

                    @Override
                    public void onSpeechError() {
                        if (USE_VOICE_COMMANDS) {
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                        }
                        textToSpeechService.setTTSListener(null);
                    }
                });
                textToSpeechService.speakNavigationStopped();
            }
        });
    }

    // NavigationService.NavigationServiceListener implementation
    @Override
    public void onNavigationStateChanged(NavigationState.State state) {
        Log.d(TAG, "Navigation state changed: " + state);

        runOnUiThread(() -> {
            switch (state) {
                case ACTIVE:
                    isNavigationActive = true;
                    tvNavigationStatus.setText(getString(R.string.navigation_active));
                    tvNavigationStatus.setVisibility(View.VISIBLE);
                    break;

                case IDLE:
                    isNavigationActive = false;
                    tvNavigationStatus.setVisibility(View.GONE);
                    break;

                case ERROR:
                    if (textToSpeechService != null) {
                        textToSpeechService.speak(getString(R.string.navigation_error_occurred));
                    }
                    vibrationUtils.vibrateForError();
                    break;
            }
        });
    }

    @Override
    public void onObstacleDetected(ObstacleDetectionResult result) {
        Log.d(TAG, "Obstacle detected: " + result.getObstacleType());
    }

    @Override
    public void onGuidanceMessageGenerated(String message) {
        Log.d(TAG, "Guidance message: " + message);
    }

    // VoiceCommandService.VoiceCommandListener implementation
    @Override
    public void onListeningStarted() {
        runOnUiThread(() -> tvListeningIndicator.setVisibility(View.VISIBLE));
    }

    @Override
    public void onListeningStopped() {
        runOnUiThread(() -> tvListeningIndicator.setVisibility(View.GONE));
    }

    @Override
    public void onError(String error) {
        Log.e(TAG, "Voice recognition error: " + error);

        if (!USE_VOICE_COMMANDS) return;

        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
            vibrationUtils.vibrateForError();

            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                if (voiceCommandService != null) {
                    startVoiceRecognitionSafely();
                }
            }, 2000);
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PermissionUtils.REQUEST_ALL_PERMISSIONS) {
            if (PermissionUtils.areAllPermissionsGranted(grantResults)) {
                setupCamera();
                // Auto-start navigation once permissions are granted
                startNavigation();

                if (USE_VOICE_COMMANDS) {
                    startVoiceRecognitionWithTTS();
                }
            } else {
                if (textToSpeechService != null) {
                    StringBuilder permissionMessage = new StringBuilder();
                    if (!PermissionUtils.isCameraPermissionGranted(this)) {
                        permissionMessage.append(getString(R.string.camera_permission_denied));
                    }
                    if (!PermissionUtils.isMicrophonePermissionGranted(this)) {
                        if (permissionMessage.length() > 0) {
                            permissionMessage.append(". ");
                        }
                        permissionMessage.append(getString(R.string.microphone_permission_denied));
                    }
                    if (permissionMessage.length() > 0) {
                        textToSpeechService.speak(permissionMessage.toString());
                    }
                }

                new android.os.Handler(getMainLooper()).postDelayed(this::finish, 3000);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (USE_VOICE_COMMANDS && voiceCommandService != null &&
                PermissionUtils.areAllPermissionsGranted(this)) {

            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                if (!voiceCommandService.isListening()) {
                    startVoiceRecognitionSafely();
                }
            }, 1000);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();

        if (voiceCommandService != null) {
            voiceCommandService.stopListening();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (isNavigationActive && navigationService != null) {
            navigationService.stopNavigation();
        }

        if (isServiceBound) {
            unbindService(serviceConnection);
            isServiceBound = false;
        }

        if (voiceCommandService != null) {
            voiceCommandService.destroy();
        }

        if (textToSpeechService != null) {
            textToSpeechService.destroy();
        }

        try {
            if (cameraProvider != null) {
                cameraProvider.unbindAll();
                cameraProvider = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error unbinding camera", e);
        }

        try {
            if (cameraExecutor != null && !cameraExecutor.isShutdown()) {
                cameraExecutor.shutdown();
                cameraExecutor = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error shutting down camera executor", e);
        }
        
        // ========== PHASE 2: Cleanup YOLO resources ==========
        try {
            if (yoloExecutor != null && !yoloExecutor.isShutdown()) {
                yoloExecutor.shutdown();
                yoloExecutor = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error shutting down YOLO executor", e);
        }
        
        if (yoloHazardDetector != null) {
            yoloHazardDetector.close();
            yoloHazardDetector = null;
        }
        
        if (lastFrameBitmap != null) {
            lastFrameBitmap.recycle();
            lastFrameBitmap = null;
        }

        if (tfliteProcessor != null) {
            tfliteProcessor.cleanup();
            tfliteProcessor = null;
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        PreferenceManager prefManager = new PreferenceManager(newBase);
        LanguagePreference.Language selectedLanguage = prefManager.getSelectedLanguage();
        if (selectedLanguage != null) {
            super.attachBaseContext(LocaleUtils.updateLocale(newBase, selectedLanguage));
        } else {
            super.attachBaseContext(newBase);
        }
    }

    private void applyLanguageChange(LanguagePreference.Language language) {
        android.content.res.Configuration config = new android.content.res.Configuration();
        java.util.Locale locale;

        if (language == LanguagePreference.Language.SINHALA) {
            locale = new java.util.Locale("si", "LK");
        } else {
            locale = java.util.Locale.ENGLISH;
        }

        config.setLocale(locale);
        getBaseContext().getResources().updateConfiguration(config,
                getBaseContext().getResources().getDisplayMetrics());
    }
    
    /**
     * Phase 2: Helper method to deep copy segmentation mask for YOLO processing
     */
    private float[][][] copyMask(float[][][] original) {
        if (original == null) return null;
        
        int height = original.length;
        int width = original[0].length;
        int depth = original[0][0].length;
        
        float[][][] copy = new float[height][width][depth];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                System.arraycopy(original[y][x], 0, copy[y][x], 0, depth);
            }
        }
        return copy;
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            // Only handle first key down, ignore repeats
            if (event.getRepeatCount() == 0) {
                volumeUpPressed = true;
                volumeUpLongPressTriggered = false;
                
                // Start long press detection
                volumeLongPressRunnable = new Runnable() {
                    @Override
                    public void run() {
                        if (volumeUpPressed && !volumeUpLongPressTriggered) {
                            volumeUpLongPressTriggered = true;
                            
                            // Provide haptic feedback for long press
                            if (vibrationUtils != null) {
                                vibrationUtils.vibrateForCommandRecognized();
                            }
                            
                            // Toggle navigation
                            if (isNavigationActive) {
                                stopNavigationByButton();
                            } else {
                                startNavigationByButton();
                            }
                        }
                    }
                };
                volumeButtonHandler.postDelayed(volumeLongPressRunnable, LONG_PRESS_DURATION);
            }
            
            // Allow normal volume control
            return super.onKeyDown(keyCode, event);
        }
        
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            volumeUpPressed = false;
            
            // Cancel long press detection if button released early
            if (volumeLongPressRunnable != null) {
                volumeButtonHandler.removeCallbacks(volumeLongPressRunnable);
            }
            
            // If long press was triggered, consume the key up to prevent volume change
            if (volumeUpLongPressTriggered) {
                return true;
            }
        }
        
        return super.onKeyUp(keyCode, event);
    }

    /**
     * Start navigation via volume button press
     */
    private void startNavigationByButton() {
        Log.d(TAG, "Navigation start requested via volume button");
        
        // Provide haptic feedback
        if (vibrationUtils != null) {
            vibrationUtils.vibrateForNavigationStart();
        }
        
        // Start navigation
        startNavigation();
        
        // Announce via TTS
        runOnUiThread(() -> {
            if (textToSpeechService != null) {
                textToSpeechService.speak(getString(R.string.navigation_started_by_button));
            }
        });
    }

    /**
     * Stop navigation via volume button press
     */
    private void stopNavigationByButton() {
        Log.d(TAG, "Navigation stop requested via volume button");
        
        // Provide haptic feedback
        if (vibrationUtils != null) {
            vibrationUtils.vibrateForNavigationStop();
        }
        
        // Stop navigation
        stopNavigation();
        
        // Announce via TTS and then close the app
        runOnUiThread(() -> {
            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {
                        // Stop voice recognition during announcement
                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        // Close the app after announcement
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            finish();
                        }, 500);
                        textToSpeechService.setTTSListener(null);
                    }

                    @Override
                    public void onSpeechError() {
                        // Close the app even if TTS fails
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            finish();
                        }, 500);
                        textToSpeechService.setTTSListener(null);
                    }
                });
                
                textToSpeechService.speak(getString(R.string.navigation_stopped_by_button));
            } else {
                // If no TTS, just close the app
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    finish();
                }, 500);
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (isNavigationActive) {
            if (textToSpeechService != null) {
                textToSpeechService.speak(getString(R.string.stop_navigation_before_closing));
            }
            return;
        }

        super.onBackPressed();
    }
}
