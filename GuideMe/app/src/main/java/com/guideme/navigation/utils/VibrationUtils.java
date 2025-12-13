package com.guideme.navigation.utils;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.Build;

/**
 * Utility class for managing device vibrations and haptic feedback
 */
public class VibrationUtils {
    
    // Vibration patterns
    public static final long[] PATTERN_OBSTACLE_DETECTED = {0, 300, 100, 300, 100, 300};
    public static final long[] PATTERN_SIDEWALK_DEVIATION = {0, 500, 200, 500};
    public static final long[] PATTERN_NAVIGATION_START = {0, 100};
    public static final long[] PATTERN_NAVIGATION_STOP = {0, 200, 100, 200};
    public static final long[] PATTERN_COMMAND_RECOGNIZED = {0, 50};
    public static final long[] PATTERN_ERROR = {0, 100, 50, 100, 50, 100};

    private final Vibrator vibrator;
    private final PreferenceManager preferenceManager;

    public VibrationUtils(Context context) {
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        preferenceManager = new PreferenceManager(context);
    }

    /**
     * Vibrate with a simple duration
     */
    public void vibrate(long milliseconds) {
        if (!preferenceManager.isVibrationEnabled() || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(milliseconds, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            vibrator.vibrate(milliseconds);
        }
    }

    /**
     * Vibrate with a pattern
     */
    public void vibrate(long[] pattern) {
        vibrate(pattern, -1); // Don't repeat
    }

    /**
     * Vibrate with a pattern and repeat
     */
    public void vibrate(long[] pattern, int repeat) {
        if (!preferenceManager.isVibrationEnabled() || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, repeat));
        } else {
            vibrator.vibrate(pattern, repeat);
        }
    }

    /**
     * Stop vibration
     */
    public void stopVibration() {
        if (vibrator != null) {
            vibrator.cancel();
        }
    }

    /**
     * Vibrate for obstacle detection
     */
    public void vibrateForObstacle() {
        vibrate(PATTERN_OBSTACLE_DETECTED);
    }

    /**
     * Vibrate for obstacle detected by TensorFlow Lite
     */
    /*
    public void vibrateForObstacleDetected() {
        vibrate(PATTERN_OBSTACLE_DETECTED);
    }
    */

    /**
     * Vibrate for sidewalk deviation warning
     */
    /*
    public void vibrateForSidewalkDeviation() {
        vibrate(PATTERN_SIDEWALK_DEVIATION);
    }
    */

    /**
     * Vibrate when navigation starts
     */
    public void vibrateForNavigationStart() {
        vibrate(PATTERN_NAVIGATION_START);
    }

    /**
     * Vibrate when navigation stops
     */
    public void vibrateForNavigationStop() {
        vibrate(PATTERN_NAVIGATION_STOP);
    }

    /**
     * Vibrate when voice command is recognized
     */
    public void vibrateForCommandRecognized() {
        vibrate(PATTERN_COMMAND_RECOGNIZED);
    }

    /**
     * Vibrate for error conditions
     */
    public void vibrateForError() {
        vibrate(PATTERN_ERROR);
    }

    /**
     * Check if vibration is available on this device
     */
    public boolean isVibrationAvailable() {
        return vibrator != null && vibrator.hasVibrator();
    }

    /**
     * Check if vibration is enabled in settings
     */
    public boolean isVibrationEnabled() {
        return preferenceManager.isVibrationEnabled();
    }
}