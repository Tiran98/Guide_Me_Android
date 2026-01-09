package com.guideme.navigation.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;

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

    private static final int YOLO_INPUT_SIZE = 320;
    private static final int NUM_CHANNELS = 3;
    
    private static final int NUM_DETECTIONS = 2100;
    private static final int NUM_ELEMENTS_PER_DETECTION = 84;
    
    private static final float CONFIDENCE_THRESHOLD = 0.25f;
    private static final float OVERLAP_THRESHOLD = 0.05f;
    
    private static final int CLASS_BICYCLE = 1;
    private static final int CLASS_CAR = 2;
    private static final int CLASS_MOTORCYCLE = 3;
    private static final int CLASS_DOG = 16;
    
    private static final int MASK_SIZE = 256;
    private static final int NEAR_ZONE_START = (int)(MASK_SIZE * 0.6f);
    private static final int MID_ZONE_START = (int)(MASK_SIZE * 0.4f);
    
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
            
            return true;
            
        } catch (IOException e) {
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
            return HazardFlags.empty();
        }
        
        if (originalFrame == null || mask256 == null) {
            return HazardFlags.empty();
        }
        
        try {

            Bitmap yoloInput = Bitmap.createScaledBitmap(
                    originalFrame, YOLO_INPUT_SIZE, YOLO_INPUT_SIZE, true);
            
            bitmapToInputBuffer(yoloInput);
            
            interpreter.run(inputBuffer, outputBuffer);
            
            List<Detection> detections = parseYoloOutput();
            
            HazardFlags hazards = classifyHazards(detections, mask256);
            
            yoloInput.recycle();
            
            return hazards;
            
        } catch (Exception e) {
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
        
        for (int y = 0; y < YOLO_INPUT_SIZE; y++) {
            for (int x = 0; x < YOLO_INPUT_SIZE; x++) {
                int pixel = pixels[y * YOLO_INPUT_SIZE + x];
                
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
        
        for (int i = 0; i < NUM_DETECTIONS; i++) {

            float cx = outputBuffer[0][0][i];
            float cy = outputBuffer[0][1][i];
            float w = outputBuffer[0][2][i];
            float h = outputBuffer[0][3][i];
            
            int bestClass = -1;
            float bestConf = 0;
            
            for (int c = 0; c < 80; c++) {
                float conf = outputBuffer[0][4 + c][i];
                if (conf > bestConf) {
                    bestConf = conf;
                    bestClass = c;
                }
            }
            
            if (bestConf >= CONFIDENCE_THRESHOLD && isTargetClass(bestClass)) {

                float x1 = (cx - w / 2) * YOLO_INPUT_SIZE;
                float y1 = (cy - h / 2) * YOLO_INPUT_SIZE;
                float x2 = (cx + w / 2) * YOLO_INPUT_SIZE;
                float y2 = (cy + h / 2) * YOLO_INPUT_SIZE;
                
                detections.add(new Detection(bestClass, bestConf, x1, y1, x2, y2));
            }
        }
        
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

            float scale = (float) MASK_SIZE / YOLO_INPUT_SIZE;
            RectF bbox256 = new RectF(
                    det.x1 * scale,
                    det.y1 * scale,
                    det.x2 * scale,
                    det.y2 * scale
            );
            
            float overlapRatio = computeSidewalkOverlap(bbox256, mask256);
            
            if (overlapRatio < OVERLAP_THRESHOLD) {

                continue;
            }
            
            boolean isNear = bbox256.bottom >= NEAR_ZONE_START;
            boolean isMid = bbox256.bottom >= MID_ZONE_START && bbox256.bottom < NEAR_ZONE_START;
            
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
        
        int hazardCount = 0;
        if (dogNear || dogFar) hazardCount++;
        if (carNear || carFar) hazardCount++;
        if (bicycleNear || bicycleFar) hazardCount++;
        if (motorcycleNear || motorcycleFar) hazardCount++;
        
        if (hazardCount > 0) {
        }
        
        return new HazardFlags(dogNear, dogFar, carNear, carFar, 
                              bicycleNear, bicycleFar, motorcycleNear, motorcycleFar);
    }
    
    /**
     * Get human-readable class name (COCO dataset)
     */
    private String getClassName(int classId) {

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
                if (mask[y][x][0] > 0.5f) {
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

        int inputSize = 1 * YOLO_INPUT_SIZE * YOLO_INPUT_SIZE * NUM_CHANNELS * 4;
        inputBuffer = ByteBuffer.allocateDirect(inputSize);
        inputBuffer.order(ByteOrder.nativeOrder());
        
        outputBuffer = new float[1][NUM_ELEMENTS_PER_DETECTION][NUM_DETECTIONS];
        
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
        final float x1, y1, x2, y2;
        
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
