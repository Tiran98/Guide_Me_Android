package com.guideme.navigation.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.util.Log;

import com.guideme.navigation.models.HazardFlags;

import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.support.common.FileUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2: YOLO-based hazard detection
 * 
 * Detects dogs and vehicles on/near the sidewalk using YOLOv8n model.
 * - Input: 320x320 RGB image + 256x256 segmentation mask
 * - Output: HazardFlags indicating presence of hazards in NEAR/FAR zones
 * 
 * Model classes of interest:
 * - 1: bicycle
 * - 2: car
 * - 3: motorcycle  
 * - 16: dog
 */
public class YoloHazardDetector {
    private static final String TAG = "YoloHazardDetector";

    // YOLO model constants
    private static final int YOLO_INPUT_SIZE = 320;
    private static final int NUM_CHANNELS = 3;
    
    // YOLOv8 output format: [1, 84, 2100]
    // 84 = 4 (bbox) + 80 (classes)
    // 2100 = number of predictions
    private static final int NUM_DETECTIONS = 2100;
    private static final int NUM_ELEMENTS_PER_DETECTION = 84;
    
    // Detection thresholds
    private static final float CONFIDENCE_THRESHOLD = 0.45f;
    private static final float OVERLAP_THRESHOLD = 0.10f; // 10% overlap with sidewalk
    
    // Target class IDs (COCO dataset)
    // NOTE: These are the actual COCO class IDs (0-79 in the 80-class subset)
    // Class mapping: https://github.com/ultralytics/yolov5/blob/master/data/coco.yaml
    private static final int CLASS_BICYCLE = 1;
    private static final int CLASS_CAR = 2;
    private static final int CLASS_MOTORCYCLE = 3;
    private static final int CLASS_DOG = 16;
    
    // Zone definitions (in 256x256 mask coordinates)
    // NEAR zone: bottom 40% (y >= 153)
    // MID zone: middle section (y >= 100 && y < 153)
    private static final int MASK_SIZE = 256;
    private static final int NEAR_ZONE_START = (int)(MASK_SIZE * 0.6f); // y=153
    private static final int MID_ZONE_START = (int)(MASK_SIZE * 0.4f);  // y=100
    
    private final Context context;
    private Interpreter interpreter;
    private ByteBuffer inputBuffer;
    private float[][][] outputBuffer;
    
    public YoloHazardDetector(Context context) {
        this.context = context;
        allocateBuffers();
    }
    
    /**
     * Load YOLO model from assets
     */
    public boolean loadModel(String modelPath) {
        try {
            ByteBuffer model = FileUtil.loadMappedFile(context, modelPath);
            
            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(4);
            
            interpreter = new Interpreter(model, options);
            
            Log.d(TAG, "YOLO model loaded successfully: " + modelPath);
            return true;
            
        } catch (IOException e) {
            Log.e(TAG, "Failed to load YOLO model: " + modelPath, e);
            return false;
        }
    }
    
    /**
     * Check if detector is ready
     */
    public boolean isReady() {
        return interpreter != null;
    }
    
    /**
     * Detect hazards in the frame
     * 
     * @param originalFrame Camera frame at any size
     * @param mask256 Segmentation mask (256x256)
     * @return HazardFlags indicating detected hazards
     */
    public HazardFlags detectHazards(Bitmap originalFrame, float[][][] mask256) {
        if (!isReady()) {
            Log.w(TAG, "YOLO detector not ready");
            return HazardFlags.empty();
        }
        
        if (originalFrame == null || mask256 == null) {
            Log.w(TAG, "Invalid input: frame or mask is null");
            return HazardFlags.empty();
        }
        
        try {
            // 1. Preprocess: scale frame to 320x320
            Bitmap yoloInput = Bitmap.createScaledBitmap(
                    originalFrame, YOLO_INPUT_SIZE, YOLO_INPUT_SIZE, true);
            
            // 2. Convert to ByteBuffer
            bitmapToInputBuffer(yoloInput);
            
            // 3. Run YOLO inference
            interpreter.run(inputBuffer, outputBuffer);
            
            // 4. Parse detections
            List<Detection> detections = parseYoloOutput();
            
            // 5. Filter and classify hazards
            HazardFlags hazards = classifyHazards(detections, mask256);
            
            // Cleanup
            yoloInput.recycle();
            
            return hazards;
            
        } catch (Exception e) {
            Log.e(TAG, "Error during hazard detection", e);
            return HazardFlags.empty();
        }
    }
    
    /**
     * Convert bitmap to input buffer for YOLO
     */
    private void bitmapToInputBuffer(Bitmap bitmap) {
        inputBuffer.rewind();
        
        int[] pixels = new int[YOLO_INPUT_SIZE * YOLO_INPUT_SIZE];
        bitmap.getPixels(pixels, 0, YOLO_INPUT_SIZE, 0, 0, 
                        YOLO_INPUT_SIZE, YOLO_INPUT_SIZE);
        
        // Normalize to [0, 1] range in HWC format (Height, Width, Channels)
        // Model expects [1, 320, 320, 3] not CHW!
        for (int y = 0; y < YOLO_INPUT_SIZE; y++) {
            for (int x = 0; x < YOLO_INPUT_SIZE; x++) {
                int pixel = pixels[y * YOLO_INPUT_SIZE + x];
                
                // R, G, B in sequence for each pixel
                float r = ((pixel >> 16) & 0xFF) / 255.0f;
                float g = ((pixel >> 8) & 0xFF) / 255.0f;
                float b = (pixel & 0xFF) / 255.0f;
                
                inputBuffer.putFloat(r);
                inputBuffer.putFloat(g);
                inputBuffer.putFloat(b);
            }
        }
    }
    
    /**
     * Parse YOLO output into detections
     */
    private List<Detection> parseYoloOutput() {
        List<Detection> detections = new ArrayList<>();
        
        // YOLOv8 output: [1][84][2100]
        // For each detection: [cx, cy, w, h, class0_conf, class1_conf, ..., class79_conf]
        
        for (int i = 0; i < NUM_DETECTIONS; i++) {
            // Get bbox coordinates (normalized 0-1)
            float cx = outputBuffer[0][0][i];
            float cy = outputBuffer[0][1][i];
            float w = outputBuffer[0][2][i];
            float h = outputBuffer[0][3][i];
            
            // Find best class and confidence
            int bestClass = -1;
            float bestConf = 0;
            
            for (int c = 0; c < 80; c++) {
                float conf = outputBuffer[0][4 + c][i];
                if (conf > bestConf) {
                    bestConf = conf;
                    bestClass = c;
                }
            }
            
            // Filter by confidence and target classes
            if (bestConf >= CONFIDENCE_THRESHOLD && isTargetClass(bestClass)) {
                // Convert to corner coordinates in 320x320 space
                float x1 = (cx - w / 2) * YOLO_INPUT_SIZE;
                float y1 = (cy - h / 2) * YOLO_INPUT_SIZE;
                float x2 = (cx + w / 2) * YOLO_INPUT_SIZE;
                float y2 = (cy + h / 2) * YOLO_INPUT_SIZE;
                
                detections.add(new Detection(bestClass, bestConf, x1, y1, x2, y2));
            }
        }
        
        Log.d(TAG, String.format("Detected %d hazards", detections.size()));
        return detections;
    }
    
    /**
     * Check if class ID is one we care about
     */
    private boolean isTargetClass(int classId) {
        return classId == CLASS_BICYCLE || classId == CLASS_CAR || 
               classId == CLASS_MOTORCYCLE || classId == CLASS_DOG;
    }
    
    /**
     * Classify detections into hazard flags based on zone and sidewalk overlap
     */
    private HazardFlags classifyHazards(List<Detection> detections, float[][][] mask256) {
        boolean dogNear = false;
        boolean dogFar = false;
        boolean carNear = false;
        boolean carFar = false;
        boolean bicycleNear = false;
        boolean bicycleFar = false;
        boolean motorcycleNear = false;
        boolean motorcycleFar = false;
        
        for (Detection det : detections) {
            // Map bbox from 320x320 to 256x256
            float scale = (float) MASK_SIZE / YOLO_INPUT_SIZE;
            RectF bbox256 = new RectF(
                    det.x1 * scale,
                    det.y1 * scale,
                    det.x2 * scale,
                    det.y2 * scale
            );
            
            // Check overlap with sidewalk mask
            float overlapRatio = computeSidewalkOverlap(bbox256, mask256);
            
            if (overlapRatio < OVERLAP_THRESHOLD) {
                // Not on sidewalk, ignore
                continue;
            }
            
            // Determine zone based on bottom of bbox
            boolean isNear = bbox256.bottom >= NEAR_ZONE_START;
            boolean isMid = bbox256.bottom >= MID_ZONE_START && bbox256.bottom < NEAR_ZONE_START;
            
            // Classify by specific object type and zone
            if (isNear) {
                if (det.classId == CLASS_DOG) dogNear = true;
                else if (det.classId == CLASS_CAR) carNear = true;
                else if (det.classId == CLASS_BICYCLE) bicycleNear = true;
                else if (det.classId == CLASS_MOTORCYCLE) motorcycleNear = true;
            } else if (isMid) {
                if (det.classId == CLASS_DOG) dogFar = true;
                else if (det.classId == CLASS_CAR) carFar = true;
                else if (det.classId == CLASS_BICYCLE) bicycleFar = true;
                else if (det.classId == CLASS_MOTORCYCLE) motorcycleFar = true;
            }
            
        }
        
        // Log summary of detected hazards
        int hazardCount = 0;
        if (dogNear || dogFar) hazardCount++;
        if (carNear || carFar) hazardCount++;
        if (bicycleNear || bicycleFar) hazardCount++;
        if (motorcycleNear || motorcycleFar) hazardCount++;
        
        if (hazardCount > 0) {
            Log.d(TAG, String.format("Classified %d hazard types on sidewalk", hazardCount));
        }
        
        return new HazardFlags(dogNear, dogFar, carNear, carFar, 
                              bicycleNear, bicycleFar, motorcycleNear, motorcycleFar);
    }
    
    /**
     * Get human-readable class name (COCO dataset)
     */
    private String getClassName(int classId) {
        // Full COCO 80-class names for debugging
        String[] cocoNames = {
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
            "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
            "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
            "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
            "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
            "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
            "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair",
            "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse",
            "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink", "refrigerator",
            "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush"
        };
        
        if (classId >= 0 && classId < cocoNames.length) {
            return cocoNames[classId];
        }
        return "unknown(" + classId + ")";
    }
    
    /**
     * Compute what fraction of the bbox overlaps with sidewalk pixels
     */
    private float computeSidewalkOverlap(RectF bbox, float[][][] mask) {
        int x1 = Math.max(0, (int) bbox.left);
        int y1 = Math.max(0, (int) bbox.top);
        int x2 = Math.min(MASK_SIZE - 1, (int) bbox.right);
        int y2 = Math.min(MASK_SIZE - 1, (int) bbox.bottom);
        
        if (x2 <= x1 || y2 <= y1) {
            return 0;
        }
        
        int totalPixels = 0;
        int sidewalkPixels = 0;
        
        for (int y = y1; y <= y2; y++) {
            for (int x = x1; x <= x2; x++) {
                totalPixels++;
                if (mask[y][x][0] > 0.5f) { // 1.0 = sidewalk
                    sidewalkPixels++;
                }
            }
        }
        
        return totalPixels > 0 ? (float) sidewalkPixels / totalPixels : 0;
    }
    
    /**
     * Allocate input/output buffers
     */
    private void allocateBuffers() {
        // Input: [1, 320, 320, 3] in float32 (HWC format)
        int inputSize = 1 * YOLO_INPUT_SIZE * YOLO_INPUT_SIZE * NUM_CHANNELS * 4;
        inputBuffer = ByteBuffer.allocateDirect(inputSize);
        inputBuffer.order(ByteOrder.nativeOrder());
        
        // Output: [1, 84, 2100] in float32
        outputBuffer = new float[1][NUM_ELEMENTS_PER_DETECTION][NUM_DETECTIONS];
        
        Log.d(TAG, "Buffers allocated for YOLO");
    }
    
    /**
     * Release resources
     */
    public void close() {
        if (interpreter != null) {
            interpreter.close();
            interpreter = null;
        }
    }
    
    /**
     * Internal class to represent a detection
     */
    private static class Detection {
        final int classId;
        final float confidence;
        final float x1, y1, x2, y2; // bbox in 320x320 coords
        
        Detection(int classId, float confidence, float x1, float y1, float x2, float y2) {
            this.classId = classId;
            this.confidence = confidence;
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }
    }
}
