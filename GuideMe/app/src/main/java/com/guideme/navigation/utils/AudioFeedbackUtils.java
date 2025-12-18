package com.guideme.navigation.utils;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.util.Log;

/**
 * Utility class for providing audio feedback
 */
public class AudioFeedbackUtils {
    private static final String TAG = "AudioFeedbackUtils";
    private static final int BEEP_DURATION_MS = 200;
    
    private final Context context;
    private ToneGenerator toneGenerator;

    public AudioFeedbackUtils(Context context) {
        this.context = context;
        initializeToneGenerator();
    }

    private void initializeToneGenerator() {
        try {
            // Create tone generator with music stream at 80% volume
            toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize ToneGenerator", e);
        }
    }

    /**
     * Play a beep sound to indicate the app is listening
     */
    public void playListeningBeep() {
        if (toneGenerator != null) {
            try {
                // Play a pleasant double beep (DTMF tone)
                // First beep
                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_DURATION_MS);
            } catch (Exception e) {
                Log.e(TAG, "Error playing listening beep", e);
            }
        }
    }

    /**
     * Play a success beep
     */
    public void playSuccessBeep() {
        if (toneGenerator != null) {
            try {
                toneGenerator.startTone(ToneGenerator.TONE_PROP_ACK, 150);
            } catch (Exception e) {
                Log.e(TAG, "Error playing success beep", e);
            }
        }
    }

    /**
     * Release resources
     */
    public void release() {
        if (toneGenerator != null) {
            toneGenerator.release();
            toneGenerator = null;
        }
    }
}
