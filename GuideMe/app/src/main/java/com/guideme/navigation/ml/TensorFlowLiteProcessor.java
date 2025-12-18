package com.guideme.navigation.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.Environment;

import androidx.camera.core.ImageProxy;

import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

public class TensorFlowLiteProcessor {

    private static final int INPUT_WIDTH = 256;
    private static final int INPUT_HEIGHT = 256;
    private static final int INPUT_CHANNELS = 3;
    private static final int NUM_THREADS = 4;

    private static final float SIDEWALK_THRESHOLD = 0.1f;

    private static final boolean DEBUG_SAVE_ENABLED = true;
    private static final int DEBUG_MAX_FRAMES = 5;
    private int debugFrameCount = 0;
    private File debugDir;

    private final Context context;
    private Interpreter interpreter;
    private float[][][][] outputBuffer;

    public interface InferenceCallback {
        void onInferenceResult(InferenceResult result);
        void onInferenceError(String error);
    }

    public static class InferenceResult {
        private final float[][][] segmentationMask;
        private final long inferenceTime;
        private final float sidewalkPercentage;
        private final Bitmap overlayBitmap;
        private final Bitmap processedBitmap;

        public InferenceResult(float[][][] segmentationMask,
                               long inferenceTime,
                               float sidewalkPercentage,
                               Bitmap overlayBitmap,
                               Bitmap processedBitmap) {
            this.segmentationMask = segmentationMask;
            this.inferenceTime = inferenceTime;
            this.sidewalkPercentage = sidewalkPercentage;
            this.overlayBitmap = overlayBitmap;
            this.processedBitmap = processedBitmap;
        }

        public float[][][] getSegmentationMask() { return segmentationMask; }
        public long getInferenceTime() { return inferenceTime; }
        public float getSidewalkPercentage() { return sidewalkPercentage; }
        public Bitmap getOverlayBitmap() { return overlayBitmap; }
        public Bitmap getProcessedBitmap() { return processedBitmap; }
        public boolean hasSidewalk() { return sidewalkPercentage > SIDEWALK_THRESHOLD; }
    }

    public TensorFlowLiteProcessor(Context context) {
        this.context = context;
        outputBuffer = new float[1][INPUT_HEIGHT][INPUT_WIDTH][1];

        if (DEBUG_SAVE_ENABLED) {
            File picturesDir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_PICTURES
            );
            debugDir = new File(picturesDir, "qpulm_debug");
            if (!debugDir.exists()) {
                boolean ok = debugDir.mkdirs();
            }
        }

    }

    public boolean loadModel(String modelPath) {
        try {
            context.getAssets().open(modelPath).close();
        } catch (IOException e) {
            return false;
        }

        try {
            MappedByteBuffer modelBuffer = loadModelFile(modelPath);

            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(NUM_THREADS);

            interpreter = new Interpreter(modelBuffer, options);

            this.testModelOnAssetImage("test/IMG20251111100858.jpg");

            return true;

        } catch (Exception e) {
            return false;
        }
    }

    private MappedByteBuffer loadModelFile(String modelPath) throws IOException {
        android.content.res.AssetFileDescriptor fileDescriptor =
                context.getAssets().openFd(modelPath);

        FileInputStream inputStream = new FileInputStream(fileDescriptor.getFileDescriptor());
        FileChannel fileChannel = inputStream.getChannel();

        return fileChannel.map(FileChannel.MapMode.READ_ONLY,
                fileDescriptor.getStartOffset(),
                fileDescriptor.getDeclaredLength());
    }

    private Bitmap rotateBitmap(Bitmap bitmap, int rotation) {
        if (rotation == 0) return bitmap;

        Matrix matrix = new Matrix();
        matrix.postRotate(rotation);

        return Bitmap.createBitmap(
                bitmap, 0, 0,
                bitmap.getWidth(), bitmap.getHeight(),
                matrix, true
        );
    }

    public void processImage(ImageProxy imageProxy, InferenceCallback callback) {

        Bitmap bitmap = null;
        Bitmap rotated = null;
        Bitmap resized = null;

        try {
            if (interpreter == null) {
                callback.onInferenceError("Interpreter not ready");
                return;
            }

            long start = System.currentTimeMillis();

            bitmap = imageProxyToBitmap(imageProxy);
            if (bitmap == null) {
                callback.onInferenceError("Bitmap conversion failed");
                return;
            }

            int rotation = imageProxy.getImageInfo().getRotationDegrees();
            rotated = rotateBitmap(bitmap, rotation);

            resized = Bitmap.createScaledBitmap(rotated, INPUT_WIDTH, INPUT_HEIGHT, true);

            int[] pixels = new int[INPUT_WIDTH * INPUT_HEIGHT];
            resized.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT);

            ByteBuffer inputBuffer = ByteBuffer.allocateDirect(4 * INPUT_WIDTH * INPUT_HEIGHT * 3);
            inputBuffer.order(ByteOrder.nativeOrder());

            for (int px : pixels) {
                inputBuffer.putFloat(((px >> 16) & 0xFF) / 255f);
                inputBuffer.putFloat(((px >> 8) & 0xFF) / 255f);
                inputBuffer.putFloat((px & 0xFF) / 255f);
            }

            inputBuffer.rewind();

            interpreter.run(inputBuffer, outputBuffer);

            long inferenceTime = System.currentTimeMillis() - start;

            InferenceResult result = processOutput(outputBuffer, inferenceTime, resized);

            callback.onInferenceResult(result);

        } catch (Exception e) {
            callback.onInferenceError("Processing error: " + e.getMessage());
        } finally {
            if (imageProxy != null) imageProxy.close();
            if (bitmap != null) bitmap.recycle();
            if (rotated != null && rotated != bitmap) rotated.recycle();
            if (resized != null && resized != rotated) resized.recycle();
        }
    }

    private InferenceResult processOutput(float[][][][] output,
                                          long inferenceTime,
                                          Bitmap inputBitmap256) {

        float[][][] mask = output[0];

        int total = INPUT_WIDTH * INPUT_HEIGHT;
        int sidewalkPixels = 0;

        Bitmap overlay = Bitmap.createBitmap(INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888);

        for (int y = 0; y < INPUT_HEIGHT; y++) {
            for (int x = 0; x < INPUT_WIDTH; x++) {

                float p = mask[y][x][0];

                if (p > SIDEWALK_THRESHOLD) {
                    sidewalkPixels++;
                    overlay.setPixel(x, y, Color.argb(120, 0, 255, 0));
                } else {
                    overlay.setPixel(x, y, Color.TRANSPARENT);
                }
            }
        }

        float percentage = (float) sidewalkPixels / total;

        if (DEBUG_SAVE_ENABLED && inputBitmap256 != null) {
            debugSaveIfNeeded(inputBitmap256, mask, overlay, percentage);
        }

        Bitmap processedCopy = inputBitmap256.copy(inputBitmap256.getConfig(), false);

        return new InferenceResult(mask, inferenceTime, percentage, overlay, processedCopy);
    }

    private void debugSaveIfNeeded(Bitmap input256,
                                   float[][][] mask,
                                   Bitmap overlay,
                                   float sidewalkPercentage) {

        if (debugDir == null) return;
        if (debugFrameCount >= DEBUG_MAX_FRAMES) return;

        int idx = debugFrameCount++;
        String base = String.format("frame_%03d_", idx);

        saveBitmapToFile(input256, base + "input.jpg", false);

        Bitmap maskBitmap = Bitmap.createBitmap(
                INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888
        );
        for (int y = 0; y < INPUT_HEIGHT; y++) {
            for (int x = 0; x < INPUT_WIDTH; x++) {
                float p = mask[y][x][0];
                int g = (int) (p * 255f);
                maskBitmap.setPixel(x, y, Color.argb(255, g, g, g));
            }
        }
        saveBitmapToFile(maskBitmap, base + "mask.png", true);
        maskBitmap.recycle();

        Bitmap combined = Bitmap.createBitmap(
                INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888
        );
        Canvas canvas = new Canvas(combined);
        canvas.drawBitmap(input256, 0, 0, null);
        canvas.drawBitmap(overlay, 0, 0, null);
        saveBitmapToFile(combined, base + "overlay.png", true);
        combined.recycle();
    }

    private void saveBitmapToFile(Bitmap bitmap,
                                  String filename,
                                  boolean asPng) {
        if (bitmap == null || debugDir == null) return;

        File outFile = new File(debugDir, filename);
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(outFile);
            Bitmap.CompressFormat format =
                    asPng ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG;
            bitmap.compress(format, 95, fos);
            fos.flush();
        } catch (IOException e) {
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException e) {
                }
            }
        }
    }

    private Bitmap imageProxyToBitmap(ImageProxy imageProxy) {
        try {
            ImageProxy.PlaneProxy[] planes = imageProxy.getPlanes();
            ByteBuffer y = planes[0].getBuffer();
            ByteBuffer u = planes[1].getBuffer();
            ByteBuffer v = planes[2].getBuffer();

            int ySize = y.remaining();
            int uSize = u.remaining();
            int vSize = v.remaining();

            byte[] nv21 = new byte[ySize + uSize + vSize];

            y.get(nv21, 0, ySize);
            v.get(nv21, ySize, vSize);
            u.get(nv21, ySize + vSize, uSize);

            YuvImage yuv = new YuvImage(
                    nv21,
                    ImageFormat.NV21,
                    imageProxy.getWidth(),
                    imageProxy.getHeight(),
                    null
            );

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            yuv.compressToJpeg(new Rect(
                            0, 0,
                            imageProxy.getWidth(),
                            imageProxy.getHeight()),
                    70,
                    out
            );

            byte[] bytes = out.toByteArray();

            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);

        } catch (Exception e) {
            return null;
        }
    }

    public void testModelOnAssetImage(String assetPath) {
        try {
            InputStream is = context.getAssets().open(assetPath);
            Bitmap bmp = BitmapFactory.decodeStream(is);
            is.close();

            if (bmp == null) {
                return;
            }

            Bitmap resized = Bitmap.createScaledBitmap(bmp, INPUT_WIDTH, INPUT_HEIGHT, true);

            int[] pixels = new int[INPUT_WIDTH * INPUT_HEIGHT];
            resized.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT);

            ByteBuffer input = ByteBuffer.allocateDirect(4 * INPUT_WIDTH * INPUT_HEIGHT * 3);
            input.order(ByteOrder.nativeOrder());

            for (int px : pixels) {
                input.putFloat(((px >> 16) & 0xFF) / 255f);
                input.putFloat(((px >> 8) & 0xFF) / 255f);
                input.putFloat((px & 0xFF) / 255f);
            }

            input.rewind();

            long start = System.currentTimeMillis();
            interpreter.run(input, outputBuffer);
            long t = System.currentTimeMillis() - start;

            InferenceResult r = processOutput(outputBuffer, t, resized);

            bmp.recycle();

            resized.recycle();

        } catch (IOException e) {
        }
    }

    public boolean isReady() { return interpreter != null; }

    /**
     * Process a Bitmap directly (for testing without camera)
     * Assumes bitmap is already 256x256 or will be resized
     */
    public void processBitmapDirect(Bitmap inputBitmap, InferenceCallback callback) {
        Bitmap resized = null;
        try {
            if (interpreter == null) {
                callback.onInferenceError("Interpreter not ready");
                return;
            }

            long start = System.currentTimeMillis();

            if (inputBitmap.getWidth() != INPUT_WIDTH || inputBitmap.getHeight() != INPUT_HEIGHT) {
                resized = Bitmap.createScaledBitmap(inputBitmap, INPUT_WIDTH, INPUT_HEIGHT, true);
            } else {
                resized = inputBitmap.copy(inputBitmap.getConfig(), false);
            }

            int[] pixels = new int[INPUT_WIDTH * INPUT_HEIGHT];
            resized.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT);

            ByteBuffer inputBuffer = ByteBuffer.allocateDirect(4 * INPUT_WIDTH * INPUT_HEIGHT * 3);
            inputBuffer.order(ByteOrder.nativeOrder());

            for (int px : pixels) {
                inputBuffer.putFloat(((px >> 16) & 0xFF) / 255f);
                inputBuffer.putFloat(((px >> 8) & 0xFF) / 255f);
                inputBuffer.putFloat((px & 0xFF) / 255f);
            }

            inputBuffer.rewind();

            interpreter.run(inputBuffer, outputBuffer);

            long inferenceTime = System.currentTimeMillis() - start;

            InferenceResult result = processOutput(outputBuffer, inferenceTime, resized);

            callback.onInferenceResult(result);

        } catch (Exception e) {
            callback.onInferenceError("Processing error: " + e.getMessage());
        } finally {
            if (resized != null && resized != inputBitmap) {
                resized.recycle();
            }
        }
    }

    public void cleanup() {
        if (interpreter != null) {
            interpreter.close();
            interpreter = null;
        }
    }
}
