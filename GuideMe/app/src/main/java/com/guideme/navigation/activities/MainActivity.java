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

    private YoloHazardDetector yoloHazardDetector;
    private static final String YOLO_MODEL_PATH = "yolov8n_float32.tflite";
    private Bitmap lastFrameBitmap;
    private float[][][] lastSegmentationMask;
    private long lastYoloRunTime = 0;
    private static final long YOLO_INTERVAL_MS = 900;
    private ExecutorService yoloExecutor;
    
    private HazardFlags latestHazardFlags = HazardFlags.empty();
    private final Object hazardFlagsLock = new Object();
    
    private boolean isNavigationActive = false;
    
    private String lastGuidanceMessage = "";
    private long lastGuidanceTime = 0;
    private static final long MIN_GUIDANCE_INTERVAL_MS = 3000;
    private boolean isServiceBound = false;
    private boolean isCameraActive = false;
    private static final String MODEL_PATH = "qpulm_refined_256_fp32.tflite";
    
    private Direction lastAnnouncedDirection = Direction.CENTER;
    private PathState lastAnnouncedPathState = PathState.CLEAR;
    private long lastKeepStraightTime = 0;
    private static final long KEEP_STRAIGHT_INTERVAL_MS = 10000;
    private static final long OBSTACLE_REMINDER_INTERVAL_MS = 5000;
    private int consecutiveCenterFrames = 0;
    private int consecutiveObstacleFrames = 0;
    private static final int CONFIRMATION_FRAMES = 3;

    private boolean volumeUpPressed = false;
    private boolean volumeUpLongPressTriggered = false;
    private static final long LONG_PRESS_DURATION = 800;
    private android.os.Handler volumeButtonHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable volumeLongPressRunnable;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            NavigationService.NavigationBinder binder = (NavigationService.NavigationBinder) service;
            navigationService = binder.getService();
            navigationService.setServiceListener(MainActivity.this);
            isServiceBound = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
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

            if (cameraExecutor == null || cameraExecutor.isShutdown()) {
                cameraExecutor = Executors.newSingleThreadExecutor();
            }
            setupCamera();

            startNavigation();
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

        tvWelcomeMessage.setVisibility(View.GONE);
        tvStatus.setVisibility(View.VISIBLE);
        tvNavigationStatus.setVisibility(View.GONE);
        tvListeningIndicator.setVisibility(View.GONE);
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);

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
        yoloExecutor = Executors.newSingleThreadExecutor();

        segmentationNavigator = new SegmentationNavigator(this);
        
        try {
            yoloHazardDetector = new YoloHazardDetector(this);
            
            new Thread(() -> {
                try {
                    boolean yoloLoaded = yoloHazardDetector.loadModel(YOLO_MODEL_PATH);
                    runOnUiThread(() -> {
                        if (yoloLoaded) {
                        } else {
                            yoloHazardDetector = null;
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> yoloHazardDetector = null);
                }
            }).start();
        } catch (Exception e) {
            yoloHazardDetector = null;
        }

        try {
            tfliteProcessor = new TensorFlowLiteProcessor(this);

            try {
                java.io.InputStream modelStream = getAssets().open(MODEL_PATH);
                modelStream.close();

                new Thread(() -> {
                    try {
                        boolean modelLoaded = tfliteProcessor.loadModel(MODEL_PATH);
                        runOnUiThread(() -> {
                            if (modelLoaded) {

                            } else {
                                tfliteProcessor = null;
                                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                    textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                                }
                            }
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> {
                            tfliteProcessor = null;
                            if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                            }
                        });
                    }
                }).start();

            } catch (java.io.IOException e) {
                tfliteProcessor = null;
                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                    textToSpeechService.speak(getString(R.string.camera_mode_without_ai));
                }
            }
        } catch (Exception e) {
            tfliteProcessor = null;
        }

        Intent serviceIntent = new Intent(this, NavigationService.class);
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);

        if (USE_VOICE_COMMANDS) {
            new android.os.Handler(getMainLooper()).postDelayed(this::startVoiceRecognitionWithTTS, 1000);
        }
    }

    private void setupCamera() {
        if (!PermissionUtils.isCameraPermissionGranted(this)) {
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
                    } else {
                        handleCameraError("Camera provider initialization failed");
                    }
                } catch (ExecutionException | InterruptedException e) {
                    handleCameraError("Camera setup failed: " + e.getMessage());
                } catch (Exception e) {
                    handleCameraError("Unexpected camera error occurred");
                }
            }, ContextCompat.getMainExecutor(this));
        } catch (Exception e) {
            handleCameraError("Failed to get camera provider");
        }
    }

    private void handleCameraError(String errorMessage) {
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
            return;
        }

        try {

            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
            );

        } catch (Exception e) {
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

            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview
            );

        } catch (Exception e) {
        }
    }

    /**
     * Process camera image with TensorFlow Lite
     */
    private void processCameraImage(ImageProxy imageProxy) {
        try {
            if (tfliteProcessor == null || !tfliteProcessor.isReady()) {
                imageProxy.close();
                return;
            }

            tfliteProcessor.processImage(imageProxy, new TensorFlowLiteProcessor.InferenceCallback() {
                @Override
                public void onInferenceResult(TensorFlowLiteProcessor.InferenceResult result) {
                    try {

                        if (result != null && result.hasSidewalk()) {
                            handleObstacleDetection(result);
                        }
                    } catch (Exception e) {
                    } finally {
                        imageProxy.close();
                    }
                }

                @Override
                public void onInferenceError(String error) {
                    imageProxy.close();
                }
            });
        } catch (Exception e) {
            imageProxy.close();
        }
    }

    /**
     * Handle segmentation results from QPULM TensorFlow Lite
     */
    private void handleObstacleDetection(TensorFlowLiteProcessor.InferenceResult result) {
        try {

            float[][][] mask = result.getSegmentationMask();
            if (mask != null && segmentationNavigator != null) {
                GuidanceResult guidance = segmentationNavigator.computeGuidanceFromMask(mask);
                
                processNavigationGuidance(guidance);
            }
            
            if (result.getProcessedBitmap() != null && mask != null) {

                if (lastFrameBitmap != null) {
                    lastFrameBitmap.recycle();
                }

                lastFrameBitmap = result.getProcessedBitmap().copy(
                        result.getProcessedBitmap().getConfig(), false);
                lastSegmentationMask = mask;
                
                long currentTime = System.currentTimeMillis();
                if (yoloHazardDetector != null && yoloHazardDetector.isReady() &&
                    (currentTime - lastYoloRunTime) >= YOLO_INTERVAL_MS) {
                    
                    lastYoloRunTime = currentTime;
                    
                    final Bitmap frameCopy = lastFrameBitmap.copy(lastFrameBitmap.getConfig(), false);
                    final float[][][] maskCopy = copyMask(lastSegmentationMask);
                    
                    yoloExecutor.execute(() -> {
                        try {
                            HazardFlags hazards = yoloHazardDetector.detectHazards(frameCopy, maskCopy);
                            
                            synchronized (hazardFlagsLock) {
                                latestHazardFlags = hazards;
                            }
                            
                            if (hazards.hasAnyHazard()) {
                            } else {
                            }
                            
                        } catch (Exception e) {
                        } finally {
                            frameCopy.recycle();
                        }
                    });
                }
            }
            
            runOnUiThread(() -> {
                try {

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
                        }
                    }

                    if (tvStatus != null) {
                        tvStatus.setText(String.format("Sidewalk: %.1f%%",
                                result.getSidewalkPercentage() * 100));
                    }
                } catch (Exception e) {
                }
            });
        } catch (Exception e) {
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
        
        HazardFlags currentHazards;
        synchronized (hazardFlagsLock) {
            currentHazards = latestHazardFlags;
        }
        
        String fusedMessage = GuidanceFusion.fuse(guidance, currentHazards);
        
        if (currentHazards.hasAnyHazard()) {
        }
        
        if (currentDirection == Direction.CENTER && currentPathState == PathState.CLEAR) {
            consecutiveCenterFrames++;
            consecutiveObstacleFrames = 0;
        } else {
            consecutiveObstacleFrames++;
            consecutiveCenterFrames = 0;
        }
        
        boolean shouldSpeak = false;
        String announcementMessage = fusedMessage;
        
        if (currentPathState == PathState.BLOCKED_NEAR || 
            (currentDirection != Direction.CENTER && currentPathState != PathState.CLEAR)) {
            
            if (lastAnnouncedPathState == PathState.CLEAR && consecutiveObstacleFrames >= CONFIRMATION_FRAMES) {

                shouldSpeak = true;
                announcementMessage = getObstacleMessage(currentDirection, guidance, currentHazards);
                consecutiveObstacleFrames = 0;
                
            } else if (lastAnnouncedPathState != PathState.CLEAR && 
                       currentDirection != lastAnnouncedDirection &&
                       consecutiveObstacleFrames >= CONFIRMATION_FRAMES) {

                shouldSpeak = true;
                announcementMessage = getDirectionChangeMessage(currentDirection, currentHazards);
                consecutiveObstacleFrames = 0;
                
            } else if (currentTime - lastGuidanceTime >= OBSTACLE_REMINDER_INTERVAL_MS) {

                shouldSpeak = true;
                announcementMessage = getObstacleReminderMessage(currentDirection, currentHazards);
            }
            
        } else if (currentDirection == Direction.LEFT || currentDirection == Direction.RIGHT) {
            
            if (currentDirection != lastAnnouncedDirection || 
                currentTime - lastGuidanceTime >= OBSTACLE_REMINDER_INTERVAL_MS) {

                shouldSpeak = true;

                if (currentDirection == Direction.LEFT) {
                    announcementMessage = getString(R.string.near_right_edge);
                } else {
                    announcementMessage = getString(R.string.near_left_edge);
                }
                
                if (vibrationUtils != null) {
                    vibrationUtils.vibrateForSidewalkDeviation();
                }
            }
            
        } else if (currentDirection == Direction.CENTER && currentPathState == PathState.CLEAR) {
            
            if (lastAnnouncedPathState != PathState.CLEAR && consecutiveCenterFrames >= CONFIRMATION_FRAMES) {

                shouldSpeak = true;
                announcementMessage = getString(R.string.path_clear_continue_straight);
                consecutiveCenterFrames = 0;
                
            } else if (currentTime - lastKeepStraightTime >= KEEP_STRAIGHT_INTERVAL_MS) {

                shouldSpeak = true;
                announcementMessage = getString(R.string.on_track);
                lastKeepStraightTime = currentTime;
            }

        }
        
        if (shouldSpeak && isNavigationActive) {

            final String finalAnnouncementMessage = announcementMessage;
            
            if (textToSpeechService != null) {
                textToSpeechService.speak(finalAnnouncementMessage);
            }
            
            if (vibrationUtils != null) {
                triggerNavigationVibration(currentDirection);
            }
            
            lastAnnouncedDirection = currentDirection;
            lastAnnouncedPathState = currentPathState;
            lastGuidanceTime = currentTime;
            lastGuidanceMessage = finalAnnouncementMessage;
            
            runOnUiThread(() -> {
                if (tvNavigationStatus != null) {
                    tvNavigationStatus.setText(finalAnnouncementMessage);
                    tvNavigationStatus.setVisibility(View.VISIBLE);
                }
            });
            
        } else {
        }
    }
    
    /**
     * Get appropriate message for new obstacle detection
     * Phase 3: Enhanced with hazard information
     */
    private String getObstacleMessage(Direction direction, GuidanceResult guidance, HazardFlags hazards) {

        if (hazards != null && hazards.hasAnyHazard()) {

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
        
        switch (direction) {
            case LEFT:
                return getString(R.string.obstacle_detected_move_left);
            case RIGHT:
                return getString(R.string.obstacle_detected_move_right);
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

                vibrationUtils.vibrate(100);
                break;
                
            case LEFT:

                vibrationUtils.vibrate(new long[]{0, 150, 100, 150});
                break;
                
            case RIGHT:

                vibrationUtils.vibrate(new long[]{0, 150, 100, 150, 100, 150});
                break;
                
            case NONE:

                vibrationUtils.vibrate(new long[]{0, 500, 200, 500});
                break;
        }
    }

    private void bindCameraPreview() {
        if (cameraProvider == null) {
            return;
        }

        if (!PermissionUtils.isCameraPermissionGranted(this)) {
            return;
        }

        try {
            cameraProvider.unbindAll();

            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;

            if (!cameraProvider.hasCamera(cameraSelector)) {
                handleCameraError("Back camera not available on this device");
                return;
            }

            preview = new Preview.Builder()
                    .setTargetResolution(new Size(640, 480))
                    .build();

            if (cameraPreview != null) {
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());
            } else {
                handleCameraError("Camera preview view not available");
                return;
            }

            imageAnalysis = new ImageAnalysis.Builder()
                    .setTargetResolution(new Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build();

            if (cameraExecutor != null && !cameraExecutor.isShutdown()) {

                imageAnalysis.setAnalyzer(cameraExecutor, image -> {
                    try {

                        if (tfliteProcessor != null && tfliteProcessor.isReady()) {

                            tfliteProcessor.processImage(
                                    image,
                                    new TensorFlowLiteProcessor.InferenceCallback() {
                                        @Override
                                        public void onInferenceResult(
                                                TensorFlowLiteProcessor.InferenceResult result) {

                                            runOnUiThread(() -> {
                                                if (result != null && result.getOverlayBitmap() != null) {

                                                     handleObstacleDetection(result);
                                                }
                                            });

                                        }

                                        @Override
                                        public void onInferenceError(String error) {

                                        }
                                    }
                            );
                        } else {
                            image.close();
                        }

                    } catch (Exception e) {
                        image.close();
                    }
                });
            } else {
                handleCameraError("Camera processing not available");
                return;
            }

            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
            );

            isCameraActive = true;

        } catch (IllegalArgumentException e) {
            handleCameraError("Invalid camera configuration");
        } catch (IllegalStateException e) {
            handleCameraError("Camera in invalid state");
        } catch (Exception e) {
            handleCameraError("Failed to start camera");
        }
    }

    private void startVoiceRecognitionWithTTS() {
        if (!USE_VOICE_COMMANDS) return;

        if (textToSpeechService != null && textToSpeechService.isInitialized()) {
            textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                @Override
                public void onSpeechStarted() {
                    if (voiceCommandService != null) {
                        voiceCommandService.stopListening();
                    }
                }

                @Override
                public void onSpeechCompleted() {
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }

                @Override
                public void onSpeechError() {
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }
            });
            textToSpeechService.speak(getString(R.string.main_welcome));
        } else {
            if (voiceCommandService != null) {
                voiceCommandService.startListening();
            }
        }
    }

    private void startVoiceRecognitionSafely() {
        if (!USE_VOICE_COMMANDS) return;

        if (!isTTSSpeaking() && voiceCommandService != null) {
            voiceCommandService.startListening();
        } else {
        }
    }

    private boolean isTTSSpeaking() {
        return textToSpeechService != null && textToSpeechService.isSpeaking();
    }

    @Override
    public void onCommandRecognized(String command) {
        if (!USE_VOICE_COMMANDS) {

            return;
        }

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

        try {
            if (!PermissionUtils.isCameraPermissionGranted(this)) {
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.camera_permission_denied));
                }
                PermissionUtils.requestCameraPermission(this);
                return;
            }

            if (cameraProvider == null) {
                setupCamera();
                new android.os.Handler(getMainLooper()).postDelayed(this::continueStartNavigation, 1000);
                return;
            }

            continueStartNavigation();

        } catch (Exception e) {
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

            if (segmentationNavigator != null) {
                segmentationNavigator.reset();
            }
            lastGuidanceMessage = "";
            lastGuidanceTime = 0;
            
            lastAnnouncedDirection = Direction.CENTER;
            lastAnnouncedPathState = PathState.CLEAR;
            lastKeepStraightTime = 0;
            consecutiveCenterFrames = 0;
            consecutiveObstacleFrames = 0;
            
            if (isCameraActive && tfliteProcessor != null && tfliteProcessor.isReady()) {
                startCameraAnalysis();
            } else if (isCameraActive) {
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
                    }
                } catch (Exception e) {
                }
            });
        } catch (Exception e) {
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.navigation_setup_error));
                }
            });
        }
    }

    private void stopNavigation() {

        if (isCameraActive) {
            stopCameraAnalysis();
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

    @Override
    public void onNavigationStateChanged(NavigationState.State state) {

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
    }

    @Override
    public void onGuidanceMessageGenerated(String message) {
    }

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
        }

        try {
            if (cameraExecutor != null && !cameraExecutor.isShutdown()) {
                cameraExecutor.shutdown();
                cameraExecutor = null;
            }
        } catch (Exception e) {
        }
        
        try {
            if (yoloExecutor != null && !yoloExecutor.isShutdown()) {
                yoloExecutor.shutdown();
                yoloExecutor = null;
            }
        } catch (Exception e) {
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

            if (event.getRepeatCount() == 0) {
                volumeUpPressed = true;
                volumeUpLongPressTriggered = false;
                
                volumeLongPressRunnable = new Runnable() {
                    @Override
                    public void run() {
                        if (volumeUpPressed && !volumeUpLongPressTriggered) {
                            volumeUpLongPressTriggered = true;
                            
                            if (vibrationUtils != null) {
                                vibrationUtils.vibrateForCommandRecognized();
                            }
                            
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
            
            return super.onKeyDown(keyCode, event);
        }
        
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            volumeUpPressed = false;
            
            if (volumeLongPressRunnable != null) {
                volumeButtonHandler.removeCallbacks(volumeLongPressRunnable);
            }
            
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
        
        if (vibrationUtils != null) {
            vibrationUtils.vibrateForNavigationStart();
        }
        
        startNavigation();
        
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
        
        if (vibrationUtils != null) {
            vibrationUtils.vibrateForNavigationStop();
        }
        
        stopNavigation();
        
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
                            finish();
                        }, 500);
                        textToSpeechService.setTTSListener(null);
                    }

                    @Override
                    public void onSpeechError() {

                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            finish();
                        }, 500);
                        textToSpeechService.setTTSListener(null);
                    }
                });
                
                textToSpeechService.speak(getString(R.string.navigation_stopped_by_button));
            } else {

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
