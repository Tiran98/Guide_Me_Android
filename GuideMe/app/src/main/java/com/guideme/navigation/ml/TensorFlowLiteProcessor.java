package com.guideme.navigation.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.util.Log;

import androidx.camera.core.ImageProxy;

import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.support.image.TensorImage;
import org.tensorflow.lite.support.image.ImageProcessor;
import org.tensorflow.lite.support.image.ops.ResizeOp;
import org.tensorflow.lite.support.image.ops.Rot90Op;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

/**
 * TensorFlow Lite processor for real-time image analysis
 * Handles image preprocessing and model inference for obstacle detection
 */
public class TensorFlowLiteProcessor {
    private static final String TAG = "TFLiteProcessor";
    
    // QPULM Model configuration
    private static final int INPUT_WIDTH = 256;
    private static final int INPUT_HEIGHT = 256;
    private static final int INPUT_CHANNELS = 3;
    private static final int NUM_THREADS = 4;
    
    private final Context context;
    private Interpreter interpreter;
    private ImageProcessor imageProcessor;
    private TensorImage inputImage;
    private ByteBuffer inputBuffer;
    private float[][][][] outputBuffer; // Segmentation output [1, 256, 256, 1]
    
    // Segmentation configuration
    private static final float SIDEWALK_THRESHOLD = 0.5f;
    
    /**
     * Interface for receiving inference results
     */
    public interface InferenceCallback {
        void onInferenceResult(InferenceResult result);
        void onInferenceError(String error);
    }
    
    /**
     * Data class for QPULM segmentation results
     */
    public static class InferenceResult {
        private final float[][][] segmentationMask; // [256, 256, 1]
        private final long inferenceTime;
        private final float sidewalkPercentage;
        private final Bitmap overlayBitmap;
        
        public InferenceResult(float[][][] segmentationMask, long inferenceTime, float sidewalkPercentage, Bitmap overlayBitmap) {
            this.segmentationMask = segmentationMask;
            this.inferenceTime = inferenceTime;
            this.sidewalkPercentage = sidewalkPercentage;
            this.overlayBitmap = overlayBitmap;
        }
        
        public float[][][] getSegmentationMask() { return segmentationMask; }
        public long getInferenceTime() { return inferenceTime; }
        public float getSidewalkPercentage() { return sidewalkPercentage; }
        public Bitmap getOverlayBitmap() { return overlayBitmap; }
        public boolean hasSidewalk() { return sidewalkPercentage > 0.1f; } // At least 10% sidewalk
    }
    
    public TensorFlowLiteProcessor(Context context) {
        this.context = context;
        initializeProcessor();
    }
    
    private void initializeProcessor() {
        // Initialize image processor for QPULM preprocessing
        imageProcessor = new ImageProcessor.Builder()
                .add(new ResizeOp(INPUT_HEIGHT, INPUT_WIDTH, ResizeOp.ResizeMethod.BILINEAR))
                .add(new Rot90Op(0)) // Adjust rotation as needed
                .build();
        
        // Initialize input tensor image
        inputImage = new TensorImage();
        
        // Initialize input buffer for float32 [1, 256, 256, 3]
        inputBuffer = ByteBuffer.allocateDirect(INPUT_WIDTH * INPUT_HEIGHT * INPUT_CHANNELS * 4);
        inputBuffer.order(ByteOrder.nativeOrder());
        
        // Initialize output buffer for segmentation [1, 256, 256, 1]
        outputBuffer = new float[1][INPUT_HEIGHT][INPUT_WIDTH][1];
        
        Log.d(TAG, "QPULM TensorFlow Lite processor initialized (256x256)");
    }
    
    /**
     * Load TensorFlow Lite model from assets
     * @param modelPath Path to the .tflite model file in assets
     * @return true if model loaded successfully
     */
    public boolean loadModel(String modelPath) {
        try {
            // Check if model file exists first
            try {
                context.getAssets().open(modelPath).close();
                Log.d(TAG, "Model file found in assets: " + modelPath);
            } catch (IOException e) {
                Log.e(TAG, "Model file not found in assets: " + modelPath);
                return false;
            }
            
            // Load model file
            MappedByteBuffer modelBuffer = loadModelFile(modelPath);
            if (modelBuffer == null) {
                Log.e(TAG, "Failed to load model buffer");
                return false;
            }
            
            // Configure interpreter options (removed XNNPACK - not available in all versions)
            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(NUM_THREADS);
            // Enable GPU acceleration if available
            try {
                options.setUseNNAPI(true);
                Log.d(TAG, "GPU acceleration enabled");
            } catch (Exception e) {
                Log.w(TAG, "GPU acceleration not available, using CPU");
            }
            
            // Create interpreter
            interpreter = new Interpreter(modelBuffer, options);
            
            Log.d(TAG, "Model loaded successfully: " + modelPath);
            return true;
            
        } catch (Exception e) {
            Log.e(TAG, "Error loading model: " + modelPath, e);
            return false;
        }
    }
    
    /**
     * Load model file from assets
     */
    private MappedByteBuffer loadModelFile(String modelPath) throws IOException {
        android.content.res.AssetFileDescriptor fileDescriptor = null;
        FileInputStream fileInputStream = null;
        FileChannel fileChannel = null;
        
        try {
            fileDescriptor = context.getAssets().openFd(modelPath);
            if (fileDescriptor == null) {
                throw new IOException("Failed to open asset file descriptor for: " + modelPath);
            }
            
            fileInputStream = new FileInputStream(fileDescriptor.getFileDescriptor());
            fileChannel = fileInputStream.getChannel();
            
            long startOffset = fileDescriptor.getStartOffset();
            long declaredLength = fileDescriptor.getDeclaredLength();
            
            if (declaredLength <= 0) {
                throw new IOException("Invalid file length for model: " + modelPath);
            }
            
            return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength);
            
        } finally {
            // Note: Don't close fileDescriptor as it's needed for the mapped buffer
            // The mapped buffer will keep a reference to the underlying file
        }
    }
    
    /**
     * Process camera image for inference
     * @param imageProxy CameraX ImageProxy from camera
     * @param callback Callback for receiving results
     */
    public void processImage(ImageProxy imageProxy, InferenceCallback callback) {
        if (interpreter == null) {
            callback.onInferenceError("TensorFlow Lite interpreter not ready");
            return;
        }
        
        if (imageProxy == null) {
            callback.onInferenceError("ImageProxy is null");
            return;
        }
        
        if (callback == null) {
            Log.e(TAG, "Callback is null, cannot return results");
            return;
        }
        
        Bitmap bitmap = null;
        try {
            long startTime = System.currentTimeMillis();
            
            // Convert ImageProxy to Bitmap with error handling
            bitmap = imageProxyToBitmap(imageProxy);
            if (bitmap == null) {
                callback.onInferenceError("Failed to convert camera image to bitmap");
                return;
            }
            
            // Check bitmap dimensions and format
            if (bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
                callback.onInferenceError("Invalid bitmap dimensions");
                return;
            }
            
            // Ensure bitmap is in correct format for TensorFlow Lite
            if (bitmap.getConfig() != Bitmap.Config.ARGB_8888) {
                Log.e(TAG, "Bitmap not in ARGB_8888 format: " + bitmap.getConfig());
                callback.onInferenceError("Bitmap format not supported: " + bitmap.getConfig());
                return;
            }
            
            // Preprocess image with error handling
            try {
                inputImage.load(bitmap);
                TensorImage processedImage = imageProcessor.process(inputImage);
                
                // Verify processed image
                if (processedImage == null || processedImage.getBuffer() == null) {
                    callback.onInferenceError("Image preprocessing failed");
                    return;
                }
                
                // Prepare input buffer
                inputBuffer.rewind();
                inputBuffer.put(processedImage.getBuffer());
                
            } catch (Exception e) {
                Log.e(TAG, "Error in image preprocessing", e);
                callback.onInferenceError("Image preprocessing failed: " + e.getMessage());
                return;
            }
            
            // Run inference with error handling
            try {
                interpreter.run(inputBuffer, outputBuffer);
            } catch (Exception e) {
                Log.e(TAG, "TensorFlow Lite inference failed", e);
                callback.onInferenceError("Model inference failed: " + e.getMessage());
                return;
            }
            
            long inferenceTime = System.currentTimeMillis() - startTime;
            
            // Process results
            try {
                InferenceResult result = processOutput(outputBuffer, inferenceTime);
                if (result != null) {
                    callback.onInferenceResult(result);
                } else {
                    callback.onInferenceError("Failed to process model output");
                }
            } catch (Exception e) {
                Log.e(TAG, "Error processing model output", e);
                callback.onInferenceError("Output processing failed: " + e.getMessage());
            }
            
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "Out of memory during image processing", e);
            callback.onInferenceError("Out of memory during processing");
            System.gc(); // Suggest garbage collection
        } catch (Exception e) {
            Log.e(TAG, "Unexpected error processing image", e);
            callback.onInferenceError("Unexpected processing error: " + e.getMessage());
        } finally {
            // Clean up bitmap safely
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }
    
    /**
     * Convert CameraX ImageProxy to Bitmap with improved error handling
     */
    private Bitmap imageProxyToBitmap(ImageProxy imageProxy) {
        if (imageProxy == null) {
            Log.e(TAG, "ImageProxy is null");
            return null;
        }
        
        try {
            // Check image format
            if (imageProxy.getFormat() != ImageFormat.YUV_420_888) {
                Log.w(TAG, "Unexpected image format: " + imageProxy.getFormat());
                // Try to continue anyway
            }
            
            // Get image buffer with null checks
            ImageProxy.PlaneProxy[] planes = imageProxy.getPlanes();
            if (planes == null || planes.length < 3) {
                Log.e(TAG, "Invalid image planes");
                return null;
            }
            
            ByteBuffer yBuffer = planes[0].getBuffer();
            ByteBuffer uBuffer = planes[1].getBuffer();
            ByteBuffer vBuffer = planes[2].getBuffer();
            
            if (yBuffer == null || uBuffer == null || vBuffer == null) {
                Log.e(TAG, "One or more image buffers are null");
                return null;
            }
            
            int ySize = yBuffer.remaining();
            int uSize = uBuffer.remaining();
            int vSize = vBuffer.remaining();
            
            if (ySize <= 0 || uSize <= 0 || vSize <= 0) {
                Log.e(TAG, "Invalid buffer sizes: Y=" + ySize + ", U=" + uSize + ", V=" + vSize);
                return null;
            }
            
            // Create byte array for YUV data
            byte[] nv21 = new byte[ySize + uSize + vSize];
            
            // Copy Y, U, V data safely
            yBuffer.get(nv21, 0, ySize);
            vBuffer.get(nv21, ySize, vSize);
            uBuffer.get(nv21, ySize + vSize, uSize);
            
            // Convert to YuvImage
            YuvImage yuvImage = new YuvImage(nv21, ImageFormat.NV21, 
                    imageProxy.getWidth(), imageProxy.getHeight(), null);
            
            // Convert to Bitmap with memory management
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            try {
                boolean compressed = yuvImage.compressToJpeg(
                    new Rect(0, 0, imageProxy.getWidth(), imageProxy.getHeight()), 
                    70, outputStream);
                
                if (!compressed) {
                    Log.e(TAG, "Failed to compress YUV to JPEG");
                    return null;
                }
                
                byte[] imageBytes = outputStream.toByteArray();
                if (imageBytes == null || imageBytes.length == 0) {
                    Log.e(TAG, "Empty image data after compression");
                    return null;
                }
                
                // Decode with options to prevent OOM - MUST use ARGB_8888 for TensorFlow Lite
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.ARGB_8888; // Required for TensorFlow Lite support library
                options.inSampleSize = 1; // No downsampling initially
                
                Bitmap bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length, options);
                if (bitmap == null) {
                    Log.e(TAG, "Failed to decode bitmap from JPEG data");
                    return null;
                }
                
                // Ensure bitmap is in ARGB_8888 format for TensorFlow Lite
                if (bitmap.getConfig() != Bitmap.Config.ARGB_8888) {
                    Log.d(TAG, "Converting bitmap from " + bitmap.getConfig() + " to ARGB_8888");
                    Bitmap argbBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                    bitmap.recycle(); // Recycle original bitmap
                    bitmap = argbBitmap;
                    
                    if (bitmap == null) {
                        Log.e(TAG, "Failed to convert bitmap to ARGB_8888");
                        return null;
                    }
                }
                
                return bitmap;
                
            } finally {
                try {
                    outputStream.close();
                } catch (IOException e) {
                    Log.w(TAG, "Error closing output stream", e);
                }
            }
            
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "Out of memory converting ImageProxy to Bitmap", e);
            System.gc(); // Suggest garbage collection
            return null;
        } catch (Exception e) {
            Log.e(TAG, "Error converting ImageProxy to Bitmap", e);
            return null;
        }
    }
    
    /**
     * Process QPULM segmentation output to extract sidewalk mask and create overlay
     */
    private InferenceResult processOutput(float[][][][] output, long inferenceTime) {
        // Extract segmentation mask [256, 256, 1]
        float[][][] segmentationMask = output[0]; // Remove batch dimension
        
        // Calculate sidewalk percentage
        int totalPixels = INPUT_HEIGHT * INPUT_WIDTH;
        int sidewalkPixels = 0;
        
        for (int h = 0; h < INPUT_HEIGHT; h++) {
            for (int w = 0; w < INPUT_WIDTH; w++) {
                float probability = segmentationMask[h][w][0];
                if (probability > SIDEWALK_THRESHOLD) {
                    sidewalkPixels++;
                }
            }
        }
        
        float sidewalkPercentage = (float) sidewalkPixels / totalPixels;
        
        // Create overlay bitmap for visualization
        Bitmap overlayBitmap = createOverlayBitmap(segmentationMask);
        
        Log.d(TAG, String.format("QPULM: %.1f%% sidewalk detected, time=%dms", 
                sidewalkPercentage * 100, inferenceTime));
        
        return new InferenceResult(segmentationMask, inferenceTime, sidewalkPercentage, overlayBitmap);
    }
    
    /**
     * Create semi-transparent green overlay bitmap for sidewalk visualization
     * Creates a 256x256 bitmap following the exact specification:
     * - Apply threshold (> 0.5 = sidewalk)
     * - If mask > 0.5 → set pixel to semi-transparent green
     * - Else → transparent
     */
    private Bitmap createOverlayBitmap(float[][][] segmentationMask) {
        // Create 256x256 bitmap as specified
        Bitmap overlayBitmap = Bitmap.createBitmap(INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888);
        
        int sidewalkPixels = 0;
        final float THRESHOLD = 0.5f; // Apply threshold as specified
        
        // Process each pixel in the 256x256 mask
        for (int h = 0; h < INPUT_HEIGHT; h++) {
            for (int w = 0; w < INPUT_WIDTH; w++) {
                float probability = segmentationMask[h][w][0];
                
                // Apply threshold: if mask > 0.5 = sidewalk
                if (probability > THRESHOLD) {
                    // Set pixel to semi-transparent green
                    int alpha = 120; // Semi-transparent (0-255 range)
                    int color = (alpha << 24) | (0 << 16) | (255 << 8) | (0); // ARGB format: semi-transparent green
                    overlayBitmap.setPixel(w, h, color);
                    sidewalkPixels++;
                } else {
                    // Else → transparent
                    overlayBitmap.setPixel(w, h, 0x00000000); // Fully transparent
                }
            }
        }
        
        Log.d(TAG, String.format("256x256 overlay mask created: %d sidewalk pixels (%.1f%%)", 
            sidewalkPixels, (sidewalkPixels * 100.0f) / (INPUT_WIDTH * INPUT_HEIGHT)));
        
        return overlayBitmap;
    }
    
    /**
     * Check if processor is ready for inference
     */
    public boolean isReady() {
        return interpreter != null;
    }
    
    /**
     * Get input image dimensions for QPULM model
     */
    public int getInputWidth() {
        return INPUT_WIDTH; // 256
    }
    
    public int getInputHeight() {
        return INPUT_HEIGHT; // 256
    }
    
    /**
     * Clean up resources
     */
    public void cleanup() {
        if (interpreter != null) {
            interpreter.close();
            interpreter = null;
        }
        Log.d(TAG, "TensorFlow Lite processor cleaned up");
    }
}