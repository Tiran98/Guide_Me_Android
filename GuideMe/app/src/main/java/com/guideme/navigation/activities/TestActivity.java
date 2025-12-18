package com.guideme.navigation.activities;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.guideme.navigation.R;
import com.guideme.navigation.ml.GuidanceFusion;
import com.guideme.navigation.ml.SegmentationNavigator;
import com.guideme.navigation.ml.TensorFlowLiteProcessor;
import com.guideme.navigation.ml.YoloHazardDetector;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.HazardFlags;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * Test Activity for local testing without camera
 * 
 * Features:
 * - Load test images from assets folder
 * - Run segmentation + YOLO detection
 * - Display results with TTS
 * - Show detection overlay
 */
public class TestActivity extends AppCompatActivity {
    private static final String TAG = "TestActivity";
    
    // UI Components
    private ImageView ivTestImage;
    private ImageView ivSegmentationOverlay;
    private TextView tvResults;
    private Button btnTestImage1;
    private Button btnTestImage2;
    private Button btnRunTest;
    private Button btnBack;
    private Button btnTestEdgeLeft;
    private Button btnTestEdgeRight;
    private Button btnTestCentered;
    
    // ML Components
    private TensorFlowLiteProcessor segmentationProcessor;
    private YoloHazardDetector yoloDetector;
    private SegmentationNavigator navigator;
    private TextToSpeech tts;
    
    // Test data
    private Bitmap testImage;
    private float[][][] segmentationMask;
    private String currentImageName = "";
    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_test);
        
        initializeUI();
        initializeML();
        initializeTTS();
    }
    
    private void initializeUI() {
        ivTestImage = findViewById(R.id.ivTestImage);
        ivSegmentationOverlay = findViewById(R.id.ivSegmentationOverlay);
        tvResults = findViewById(R.id.tvResults);
        btnTestImage1 = findViewById(R.id.btnTestImage1);
        btnTestImage2 = findViewById(R.id.btnTestImage2);
        btnRunTest = findViewById(R.id.btnRunTest);
        btnBack = findViewById(R.id.btnBack);
        btnTestEdgeLeft = findViewById(R.id.btnTestEdgeLeft);
        btnTestEdgeRight = findViewById(R.id.btnTestEdgeRight);
        btnTestCentered = findViewById(R.id.btnTestCentered);
        
        btnTestImage1.setOnClickListener(v -> loadImageFromAssets("dogo01.jpeg"));
        btnTestImage2.setOnClickListener(v -> loadImageFromAssets("dogo02.jpeg"));
        btnTestEdgeLeft.setOnClickListener(v -> loadImageFromAssets("edge_left.jpeg"));
        btnTestEdgeRight.setOnClickListener(v -> loadImageFromAssets("edge_right.jpeg"));
        btnTestCentered.setOnClickListener(v -> loadImageFromAssets("centered.jpeg"));
        btnRunTest.setOnClickListener(v -> runTest());
        btnBack.setOnClickListener(v -> finish());
        
        btnRunTest.setEnabled(false);
    }
    
    private void initializeML() {
        tvResults.append("\n🔄 Loading models...\n");
        
        // Initialize segmentation processor
        segmentationProcessor = new TensorFlowLiteProcessor(this);
        boolean segLoaded = segmentationProcessor.loadModel("qpulm_refined_256_fp32.tflite");
        
        // Initialize YOLO detector
        yoloDetector = new YoloHazardDetector(this);
        boolean yoloLoaded = yoloDetector.loadModel("yolov8n_float32.tflite");
        
        // Initialize navigator
        navigator = new SegmentationNavigator(this);
        
        if (segLoaded && yoloLoaded) {
            Log.d(TAG, "✅ All models loaded successfully");
            tvResults.append("✅ Segmentation model loaded\n");
            tvResults.append("✅ YOLO model loaded\n");
            tvResults.append("\nReady! Select a test image.\n");
            Toast.makeText(this, "Models loaded successfully", Toast.LENGTH_SHORT).show();
        } else {
            Log.e(TAG, "❌ Failed to load models");
            tvResults.append("❌ Failed to load models\n");
            if (!segLoaded) tvResults.append("  • Segmentation model failed\n");
            if (!yoloLoaded) tvResults.append("  • YOLO model failed\n");
            Toast.makeText(this, "Failed to load models", Toast.LENGTH_LONG).show();
        }
    }
    
    private void initializeTTS() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(new Locale("si", "LK")); // Sinhala
                if (result == TextToSpeech.LANG_MISSING_DATA || 
                    result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    // Fallback to English
                    tts.setLanguage(Locale.US);
                    Log.w(TAG, "Sinhala not available, using English");
                }
            }
        });
    }
    
    /**
     * Load image from assets folder
     */
    private void loadImageFromAssets(String filename) {
        try {
            InputStream is = getAssets().open(filename);
            testImage = BitmapFactory.decodeStream(is);
            is.close();
            
            // Display image
            ivTestImage.setImageBitmap(testImage);
            ivSegmentationOverlay.setImageBitmap(null); // Clear previous overlay
            
            btnRunTest.setEnabled(true);
            currentImageName = filename;
            
            tvResults.setText("📷 Loaded: " + filename + "\n");
            tvResults.append("Image size: " + testImage.getWidth() + "×" + testImage.getHeight() + "\n");
            tvResults.append("\nPress 'Run' to analyze.\n");
            
            Log.d(TAG, "Image loaded: " + filename + " (" + testImage.getWidth() + "x" + testImage.getHeight() + ")");
            
        } catch (IOException e) {
            Log.e(TAG, "Error loading image from assets: " + filename, e);
            Toast.makeText(this, "Failed to load image: " + filename, Toast.LENGTH_SHORT).show();
            tvResults.append("❌ Error loading: " + filename + "\n");
        }
    }
    
    /**
     * Run complete test: Segmentation + YOLO + Fusion
     */
    private void runTest() {
        if (testImage == null) {
            Toast.makeText(this, "Please load an image first", Toast.LENGTH_SHORT).show();
            return;
        }
        
        tvResults.setText("🔬 Analyzing: " + currentImageName + "\n\n");
        
        new Thread(() -> {
            try {
                // ========== STEP 1: Run Segmentation ==========
                Log.d(TAG, "========== STEP 1: SEGMENTATION ==========");
                appendResults("📍 STEP 1: SEGMENTATION");
                
                // Resize to 256x256 for segmentation
                Bitmap resized256 = Bitmap.createScaledBitmap(testImage, 256, 256, true);
                
                // Create container for results
                final float[][][][] resultMask = new float[1][][][];
                final Bitmap[] resultOverlay = new Bitmap[1];
                final boolean[] callbackComplete = new boolean[1];
                
                // Process image using the new direct bitmap method
                segmentationProcessor.processBitmapDirect(resized256, new TensorFlowLiteProcessor.InferenceCallback() {
                    @Override
                    public void onInferenceResult(TensorFlowLiteProcessor.InferenceResult result) {
                        resultMask[0] = result.getSegmentationMask();
                        resultOverlay[0] = result.getOverlayBitmap();
                        
                        appendResults("  ✓ Segmentation complete (" + result.getInferenceTime() + "ms)");
                        appendResults("  • Sidewalk: " + String.format("%.1f%%", result.getSidewalkPercentage() * 100));
                        
                        callbackComplete[0] = true;
                    }
                    
                    @Override
                    public void onInferenceError(String error) {
                        appendResults("  ❌ Segmentation error: " + error);
                        callbackComplete[0] = true;
                    }
                });
                
                // Wait for callback (max 5 seconds)
                int waitCount = 0;
                while (!callbackComplete[0] && waitCount < 50) {
                    Thread.sleep(100);
                    waitCount++;
                }
                
                if (resultMask[0] == null) {
                    appendResults("❌ Segmentation failed\n");
                    return;
                }
                
                segmentationMask = resultMask[0];
                
                // Show overlay on UI thread
                if (resultOverlay[0] != null) {
                    final Bitmap overlay = resultOverlay[0];
                    runOnUiThread(() -> ivSegmentationOverlay.setImageBitmap(overlay));
                }
                
                appendResults("");
                
                // ========== STEP 2: Run Navigation ==========
                Log.d(TAG, "========== STEP 2: NAVIGATION ==========");
                appendResults("🧭 STEP 2: NAVIGATION ANALYSIS");
                
                GuidanceResult guidance = navigator.computeGuidanceFromMask(segmentationMask);
                
                appendResults("  • Path State: " + guidance.getPathState());
                appendResults("  • Direction: " + guidance.getDirection());
                appendResults("  • Distances: L=" + guidance.getLeftClearDistance() + 
                            " C=" + guidance.getCenterClearDistance() + 
                            " R=" + guidance.getRightClearDistance());
                appendResults("  • Base Message: \"" + guidance.getBaseMessage() + "\"");
                appendResults("");
                
                // ========== STEP 3: Run YOLO ==========
                Log.d(TAG, "========== STEP 3: YOLO DETECTION ==========");
                appendResults("🔍 STEP 3: YOLO HAZARD DETECTION");
                
                HazardFlags hazards = yoloDetector.detectHazards(resized256, segmentationMask);
                
                if (hazards.hasAnyHazard()) {
                    appendResults("  🚨 HAZARDS DETECTED:");
                    if (hazards.isDogNear()) appendResults("    → Dog NEAR (bottom of frame)");
                    if (hazards.isDogFar()) appendResults("    → Dog FAR (middle of frame)");
                    if (hazards.isCarNear()) appendResults("    → Car NEAR");
                    if (hazards.isCarFar()) appendResults("    → Car FAR");
                    if (hazards.isBicycleNear()) appendResults("    → Bicycle NEAR");
                    if (hazards.isBicycleFar()) appendResults("    → Bicycle FAR");
                    if (hazards.isMotorcycleNear()) appendResults("    → Motorcycle NEAR");
                    if (hazards.isMotorcycleFar()) appendResults("    → Motorcycle FAR");
                } else {
                    appendResults("  ✅ No hazards detected on sidewalk");
                }
                appendResults("");
                
                // ========== STEP 4: Fusion ==========
                Log.d(TAG, "========== STEP 4: FUSION ==========");
                appendResults("🔄 STEP 4: GUIDANCE FUSION");
                
                String fusedMessage = GuidanceFusion.fuse(guidance, hazards);
                String debugInfo = GuidanceFusion.getFusionDebugInfo(guidance, hazards);
                
                appendResults("  • Final Message: \"" + fusedMessage + "\"");
                appendResults("");
                
                Log.d(TAG, debugInfo);
                
                // ========== STEP 5: Speak Result ==========
                appendResults("═══════════════════════════════════");
                appendResults("🔊 FINAL OUTPUT: \"" + fusedMessage + "\"");
                appendResults("═══════════════════════════════════");
                
                speak(fusedMessage);
                
                // Cleanup
                resized256.recycle();
                
            } catch (Exception e) {
                Log.e(TAG, "Error during test", e);
                appendResults("\n❌ Error: " + e.getMessage());
                e.printStackTrace();
            }
        }).start();
    }
    
    private void appendResults(String text) {
        runOnUiThread(() -> tvResults.append(text + "\n"));
    }
    
    private void speak(String text) {
        runOnUiThread(() -> {
            if (tts != null) {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null);
            }
        });
    }
    
    @Override
    protected void onDestroy() {
        super.onDestroy();
        
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        
        if (segmentationProcessor != null) {
            segmentationProcessor.cleanup();
        }
        
        if (yoloDetector != null) {
            yoloDetector.close();
        }
        
        if (testImage != null) {
            testImage.recycle();
        }
    }
}
