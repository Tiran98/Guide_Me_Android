package com.guideme.navigation.utils;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;

/**
 * Utility class for providing audio feedback
 */
public class AudioFeedbackUtils {
    private static final int BEEP_DURATION_MS = 200;
    
    private final Context context;
    private ToneGenerator toneGenerator;

    public AudioFeedbackUtils(Context context) {
        this.context = context;
        initializeToneGenerator();
    }

    private void initializeToneGenerator() {
        try {

            toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
        } catch (Exception e) {
        }
    }

    /**
     * Play a beep sound to indicate the app is listening
     */
    public void playListeningBeep() {
        if (toneGenerator != null) {
            try {

                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_DURATION_MS);
            } catch (Exception e) {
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
