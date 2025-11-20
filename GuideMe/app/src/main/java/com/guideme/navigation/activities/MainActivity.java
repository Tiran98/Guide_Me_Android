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

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main activity for navigation guidance
 */
public class MainActivity extends AppCompatActivity 
        implements VoiceCommandService.VoiceCommandListener, NavigationService.NavigationServiceListener {
    
    private static final String TAG = "MainActivity";
    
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
    private ImageAnalysis imageAnalysis;
    private Preview preview;
    
    private boolean isNavigationActive = false;
    private boolean isServiceBound = false;
    private boolean isCameraActive = false;
    private static final String MODEL_PATH = "qpulm_256_fp32.tflite"; // Add your model file to assets
    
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
            // Voice recognition will start when TTS completes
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
        tvWelcomeMessage.requestFocus();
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
        voiceCommandService = new VoiceCommandService(this);
        voiceCommandService.setCommandListener(this);
        
        cameraExecutor = Executors.newSingleThreadExecutor();
        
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
                            } else {
                                Log.e(TAG, "Failed to load TensorFlow Lite model: " + MODEL_PATH);
                                tfliteProcessor = null; // Disable TensorFlow Lite
                                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                    textToSpeechService.speak("Camera mode without AI processing");
                                }
                            }
                        });
                    } catch (Exception e) {
                        Log.e(TAG, "Error loading model in background", e);
                        runOnUiThread(() -> {
                            tfliteProcessor = null;
                            if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                                textToSpeechService.speak("Camera mode without AI processing");
                            }
                        });
                    }
                }).start();
                
            } catch (java.io.IOException e) {
                Log.e(TAG, "Model file not found: " + MODEL_PATH + ". App will run without TensorFlow Lite.", e);
                tfliteProcessor = null;
                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                    textToSpeechService.speak("Camera mode without AI processing");
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error initializing TensorFlow Lite processor", e);
            tfliteProcessor = null;
        }
        
        // Bind to navigation service
        Intent serviceIntent = new Intent(this, NavigationService.class);
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
        
        // Start voice recognition after TTS initialization
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            startVoiceRecognitionWithTTS();
        }, 1000);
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
        try {
            runOnUiThread(() -> {
                try {
                    // Display the overlay mask following the exact specification:
                    // 1. Get the 256x256 mask bitmap from TensorFlow Lite output
                    // 2. Scale this mask bitmap to the screen/preview size
                    // 3. Set it as the image of the overlay ImageView
                    if (result.getOverlayBitmap() != null && ivSegmentationOverlay != null && cameraPreview != null) {
                        // Only scale overlay if preview has valid dimensions
                        if (cameraPreview.getWidth() > 0 && cameraPreview.getHeight() > 0) {
                            // Scale the 256x256 mask bitmap to the screen/preview size
                            Bitmap scaledOverlay = Bitmap.createScaledBitmap(
                                result.getOverlayBitmap(), // 256x256 source bitmap
                                cameraPreview.getWidth(),  // Scale to preview width
                                cameraPreview.getHeight(), // Scale to preview height
                                true // Use bilinear filtering for smooth scaling
                            );
                            
                            // Set it as the image of the overlay ImageView
                            // This makes the green sidewalk region appear on top of the live camera feed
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
                    
                    // Provide sidewalk guidance based on segmentation
                    if (textToSpeechService != null && isNavigationActive) {
                        float sidewalkPercentage = result.getSidewalkPercentage();
                        
                        if (sidewalkPercentage > 0.7f) {
                            // Good sidewalk coverage
                            if (Math.random() < 0.1) { // Occasionally announce good path
                                textToSpeechService.speak("Clear sidewalk ahead");
                            }
                        } else if (sidewalkPercentage > 0.3f) {
                            // Partial sidewalk
                            textToSpeechService.speak("Partial sidewalk detected");
                        } else {
                            // Little to no sidewalk
                            textToSpeechService.speak("Caution: Limited sidewalk area");
                        }
                    }
                    
                    // Vibration feedback based on sidewalk quality
                    if (vibrationUtils != null && result.getSidewalkPercentage() < 0.3f) {
                        vibrationUtils.vibrateForObstacleDetected();
                    }
                    
                    // Update UI with segmentation stats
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
            // Unbind all use cases before rebinding
            cameraProvider.unbindAll();
            
            // Camera selector - use back camera
            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            
            // Check if back camera is available
            if (!cameraProvider.hasCamera(cameraSelector)) {
                Log.e(TAG, "Back camera not available");
                handleCameraError("Back camera not available on this device");
                return;
            }
            
            // Preview use case - optimized for QPULM TensorFlow Lite input (256x256)
            preview = new Preview.Builder()
                .setTargetResolution(new Size(640, 480)) // Keep camera at reasonable resolution
                .build();
            
            // Set surface provider safely
            if (cameraPreview != null) {
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());
            } else {
                Log.e(TAG, "Camera preview view is null");
                handleCameraError("Camera preview view not available");
                return;
            }
            
            // Image analysis for QPULM TensorFlow Lite inference (will be resized to 256x256)
            imageAnalysis = new ImageAnalysis.Builder()
                .setTargetResolution(new Size(640, 480)) // Camera resolution
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build();
                
            // Set analyzer with TensorFlow Lite processing
            if (cameraExecutor != null && !cameraExecutor.isShutdown()) {
                imageAnalysis.setAnalyzer(cameraExecutor, image -> {
                    try {
                        // Only process images when navigation is active
                        if (isNavigationActive && tfliteProcessor != null && tfliteProcessor.isReady()) {
                            processCameraImage(image);
                        } else {
                            // Just close the image if not processing
                            image.close();
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error in image analysis", e);
                        image.close();
                    }
                });
            } else {
                Log.e(TAG, "Camera executor not available");
                handleCameraError("Camera processing not available");
                return;
            }
            
            // Initially bind only preview (analysis will be added when navigation starts)
            cameraProvider.bindToLifecycle(
                this,
                cameraSelector,
                preview
            );
            
            isCameraActive = true;
            Log.d(TAG, "Camera preview bound successfully");
            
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

    private void startVoiceRecognitionWithTTS() {
        if (textToSpeechService != null && textToSpeechService.isInitialized()) {
            textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                @Override
                public void onSpeechStarted() {
                    Log.d(TAG, "TTS started - stopping any ongoing voice recognition");
                    // Stop any ongoing voice recognition during TTS
                    if (voiceCommandService != null) {
                        voiceCommandService.stopListening();
                    }
                }
                
                @Override
                public void onSpeechCompleted() {
                    Log.d(TAG, "TTS completed - starting voice recognition");
                    // Start voice recognition only after TTS finishes
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }
                
                @Override
                public void onSpeechError() {
                    Log.e(TAG, "TTS error - starting voice recognition as fallback");
                    // Start voice recognition even if TTS fails
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                    textToSpeechService.setTTSListener(null);
                }
            });
            textToSpeechService.speak(getString(R.string.main_welcome));
        } else {
            // Fallback if TTS is not available
            Log.w(TAG, "TTS not available - starting voice recognition directly");
            if (voiceCommandService != null) {
                voiceCommandService.startListening();
            }
        }
    }
    
    private void startVoiceRecognitionSafely() {
        // Only start voice recognition if TTS is not currently speaking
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
        Log.d(TAG, "Command recognized: " + command);
        
        String lowerCommand = command.toLowerCase().trim();
        
        // Check for start commands in English and Sinhala
        if (lowerCommand.contains("start guide") || lowerCommand.contains("start") ||
            lowerCommand.contains("ගයිඩ් ආරම්භ කරන්න") || lowerCommand.contains("ආරම්භ")) {
            if (!isNavigationActive) {
                startNavigation();
            } else {
                runOnUiThread(() -> {
                    if (textToSpeechService != null) {
                        textToSpeechService.speak("Navigation is already active");
                    }
                });
            }
            
        // Check for stop commands in English and Sinhala
        } else if (lowerCommand.contains("stop guide") || lowerCommand.contains("stop") ||
                   lowerCommand.contains("ගයිඩ් නවත්වන්න") || lowerCommand.contains("නවත්වන්න")) {
            if (isNavigationActive) {
                stopNavigation();
            } else {
                runOnUiThread(() -> {
                    if (textToSpeechService != null) {
                        textToSpeechService.speak("Navigation is not active");
                    }
                });
            }
            
        } else {
            // Command not recognized
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    // Use TTS callback to restart voice recognition after speech
                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        @Override
                        public void onSpeechStarted() {
                            // Stop voice recognition during TTS
                            if (voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }
                        
                        @Override
                        public void onSpeechCompleted() {
                            // Restart voice recognition after TTS completes
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                            textToSpeechService.setTTSListener(null);
                        }
                        
                        @Override
                        public void onSpeechError() {
                            // Restart voice recognition even if TTS fails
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
                    // No TTS available, restart voice recognition directly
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
            // Check camera permission before starting navigation
            if (!PermissionUtils.isCameraPermissionGranted(this)) {
                Log.w(TAG, "Camera permission required for navigation");
                if (textToSpeechService != null) {
                    textToSpeechService.speak(getString(R.string.camera_permission_denied));
                }
                PermissionUtils.requestCameraPermission(this);
                return;
            }
            
            // Ensure camera is set up before navigation
            if (cameraProvider == null) {
                Log.d(TAG, "Setting up camera before starting navigation");
                setupCamera();
                // Give camera a moment to initialize
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    continueStartNavigation();
                }, 1000);
                return;
            }
            
            continueStartNavigation();
            
        } catch (Exception e) {
            Log.e(TAG, "Error starting navigation", e);
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.speak("Error starting navigation");
                }
                if (vibrationUtils != null) {
                    vibrationUtils.vibrateForError();
                }
            });
        }
    }
    
    private void continueStartNavigation() {
        try {
            // Start camera analysis for real-time obstacle detection (only if TensorFlow Lite is ready)
            if (isCameraActive && tfliteProcessor != null && tfliteProcessor.isReady()) {
                startCameraAnalysis();
                Log.d(TAG, "Camera analysis started for navigation with TensorFlow Lite");
            } else if (isCameraActive) {
                Log.d(TAG, "Camera active but TensorFlow Lite not ready - starting without ML processing");
                // Start camera analysis even without TensorFlow Lite for basic camera preview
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
                        tvNavigationStatus.setText("Navigation Active");
                        tvNavigationStatus.setTextColor(getResources().getColor(R.color.success_green, null));
                        tvNavigationStatus.setVisibility(View.VISIBLE);
                    }
                    
                    // Show camera preview
                    if (cameraPreview != null) {
                        cameraPreview.setVisibility(View.VISIBLE);
                    }
                    
                    // Provide TTS feedback with proper voice recognition coordination
                    if (textToSpeechService != null) {
                        textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                            @Override
                            public void onSpeechStarted() {
                                // Stop voice recognition during navigation started message
                                if (voiceCommandService != null) {
                                    voiceCommandService.stopListening();
                                }
                            }
                            
                            @Override
                            public void onSpeechCompleted() {
                                // Restart voice recognition after TTS completes
                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    if (voiceCommandService != null && isNavigationActive) {
                                        voiceCommandService.startListening();
                                    }
                                }, 500);
                                textToSpeechService.setTTSListener(null);
                            }
                            
                            @Override
                            public void onSpeechError() {
                                // Restart voice recognition even if TTS fails
                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    if (voiceCommandService != null && isNavigationActive) {
                                        voiceCommandService.startListening();
                                    }
                                }, 500);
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
                    textToSpeechService.speak("Navigation setup error");
                }
            });
        }
    }

    private void stopNavigation() {
        Log.d(TAG, "Stopping navigation");
        
        // Stop camera analysis to save battery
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
            
            // Hide camera preview and overlay
            cameraPreview.setVisibility(View.GONE);
            if (ivSegmentationOverlay != null) {
                ivSegmentationOverlay.setVisibility(View.GONE);
            }
            
            // Provide TTS feedback with proper voice recognition coordination
            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {
                        // Stop voice recognition during navigation stopped message
                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }
                    
                    @Override
                    public void onSpeechCompleted() {
                        // Restart voice recognition after TTS completes
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            if (voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                        }, 500);
                        textToSpeechService.setTTSListener(null);
                    }
                    
                    @Override
                    public void onSpeechError() {
                        // Restart voice recognition even if TTS fails
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            if (voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                        }, 500);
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
                    tvNavigationStatus.setText("Navigation Active");
                    tvNavigationStatus.setVisibility(View.VISIBLE);
                    break;
                    
                case IDLE:
                    isNavigationActive = false;
                    tvNavigationStatus.setVisibility(View.GONE);
                    break;
                    
                case ERROR:
                    if (textToSpeechService != null) {
                        textToSpeechService.speak("Navigation error occurred");
                    }
                    vibrationUtils.vibrateForError();
                    break;
            }
        });
    }

    @Override
    public void onObstacleDetected(ObstacleDetectionResult result) {
        Log.d(TAG, "Obstacle detected: " + result.getObstacleType());
        // Feedback is handled by NavigationService
    }

    @Override
    public void onGuidanceMessageGenerated(String message) {
        Log.d(TAG, "Guidance message: " + message);
        // Additional processing if needed
    }

    // VoiceCommandService.VoiceCommandListener implementation
    @Override
    public void onListeningStarted() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.VISIBLE);
        });
    }

    @Override
    public void onListeningStopped() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
        });
    }

    @Override
    public void onError(String error) {
        Log.e(TAG, "Voice recognition error: " + error);
        
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
            vibrationUtils.vibrateForError();
            
            // Restart voice recognition after delay (safely)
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
                startVoiceRecognitionWithTTS();
            } else {
                // Handle permission denial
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
                
                // Close app or request again
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    finish();
                }, 3000);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        
        // Resume voice recognition safely (only if TTS is not speaking)
        if (voiceCommandService != null && 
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
        
        // Stop navigation if active
        if (isNavigationActive && navigationService != null) {
            navigationService.stopNavigation();
        }
        
        // Unbind service
        if (isServiceBound) {
            unbindService(serviceConnection);
            isServiceBound = false;
        }
        
        // Cleanup services
        if (voiceCommandService != null) {
            voiceCommandService.destroy();
        }
        
        if (textToSpeechService != null) {
            textToSpeechService.destroy();
        }
        
        // Cleanup camera safely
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
        
        // Cleanup TensorFlow Lite processor
        if (tfliteProcessor != null) {
            tfliteProcessor.cleanup();
            tfliteProcessor = null;
        }
    }

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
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
        getBaseContext().getResources().updateConfiguration(config, getBaseContext().getResources().getDisplayMetrics());
    }

    @Override
    public void onBackPressed() {
        // Stop navigation before closing
        if (isNavigationActive) {
            if (textToSpeechService != null) {
                textToSpeechService.speak(getString(R.string.stop_navigation_before_closing));
            }
            return;
        }
        
        super.onBackPressed();
    }
}