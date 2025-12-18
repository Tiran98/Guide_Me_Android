package com.guideme.navigation.services;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import com.guideme.navigation.R;
import com.guideme.navigation.models.LanguagePreference;
import com.guideme.navigation.utils.PreferenceManager;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Service for handling text-to-speech functionality
 */
public class TextToSpeechService {
    private static final String TAG = "TextToSpeechService";
    
    private TextToSpeech textToSpeech;
    private boolean isInitialized = false;
    private PreferenceManager preferenceManager;
    private TTSListener ttsListener;
    private Context context;

    public interface TTSListener {
        void onSpeechStarted();
        void onSpeechCompleted();
        void onSpeechError();
    }

    public TextToSpeechService(Context context) {
        this.context = context;
        this.preferenceManager = new PreferenceManager(context);
        initializeTextToSpeech();
    }

    private void initializeTextToSpeech() {
        textToSpeech = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                if (status == TextToSpeech.SUCCESS) {
                    setupTTS();
                } else {
                    Log.e(TAG, "Text-to-speech initialization failed");
                    isInitialized = false;
                }
            }
        });
    }

    private void setupTTS() {
        try {
            // Set language based on user preference
            LanguagePreference.Language selectedLanguage = preferenceManager.getSelectedLanguage();
            Locale locale = Locale.ENGLISH; // Default to English
            
            if (selectedLanguage == LanguagePreference.Language.SINHALA) {
                // Try to set Sinhala locale
                locale = new Locale("si", "LK");
                int result = textToSpeech.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Log.w(TAG, "Sinhala language not supported, falling back to English");
                    locale = Locale.ENGLISH;
                    result = textToSpeech.setLanguage(locale);
                    if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                        Log.e(TAG, "English language also not supported");
                        isInitialized = false;
                        return;
                    }
                }
            } else {
                int result = textToSpeech.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Log.e(TAG, "English language not supported");
                    isInitialized = false;
                    return;
                }
            }

            // Set speech rate and pitch for better accessibility
            textToSpeech.setSpeechRate(0.8f); // Slightly slower for clarity
            textToSpeech.setPitch(1.0f);

            // Set utterance progress listener
            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    Log.d(TAG, "Speech started: " + utteranceId);
                    if (ttsListener != null) {
                        ttsListener.onSpeechStarted();
                    }
                }

                @Override
                public void onDone(String utteranceId) {
                    Log.d(TAG, "Speech completed: " + utteranceId);
                    if (ttsListener != null) {
                        ttsListener.onSpeechCompleted();
                    }
                }

                @Override
                public void onError(String utteranceId) {
                    Log.e(TAG, "Speech error: " + utteranceId);
                    if (ttsListener != null) {
                        ttsListener.onSpeechError();
                    }
                }
            });

            isInitialized = true;
            Log.d(TAG, "Text-to-speech initialized successfully");
        } catch (Exception e) {
            Log.e(TAG, "Error setting up TTS", e);
            isInitialized = false;
        }
    }

    public void setTTSListener(TTSListener listener) {
        this.ttsListener = listener;
    }

    public void speak(String text) {
        speak(text, TextToSpeech.QUEUE_FLUSH);
    }

    public void speak(String text, int queueMode) {
        if (!preferenceManager.isVoiceGuidanceEnabled()) {
            Log.d(TAG, "Voice guidance disabled");
            return;
        }

        if (isInitialized && textToSpeech != null && text != null && !text.trim().isEmpty()) {
            try {
                HashMap<String, String> params = new HashMap<>();
                params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, 
                          "utterance_" + System.currentTimeMillis());
                
                int result = textToSpeech.speak(text, queueMode, params);
                if (result == TextToSpeech.ERROR) {
                    Log.e(TAG, "Error in speaking text: " + text);
                } else {
                    Log.d(TAG, "Speaking: " + text);
                }
            } catch (Exception e) {
                Log.e(TAG, "Exception while speaking", e);
            }
        } else {
            Log.w(TAG, "TTS not initialized or text is empty");
        }
    }

    public void speakWithDelay(String text, long delayMillis) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
            () -> speak(text), delayMillis);
    }

    public void stop() {
        if (textToSpeech != null) {
            textToSpeech.stop();
        }
    }

    public boolean isSpeaking() {
        return textToSpeech != null && textToSpeech.isSpeaking();
    }

    public boolean isInitialized() {
        return isInitialized;
    }

    public void updateLanguage() {
        if (textToSpeech != null) {
            setupTTS(); // Re-setup with new language preference\n        }\n    }\n\n    public void reinitializeWithLanguage() {\n        destroy();\n        initializeTextToSpeech();\n    }
        }
    }

    public void reinitializeWithLanguage() {
        destroy();
        initializeTextToSpeech();
    }

    public void destroy() {
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        isInitialized = false;
    }

    // Predefined speech methods for common guidance messages
    public void speakWelcome() {
        speak(context.getString(R.string.main_welcome));
    }

    public void speakObstacleDetected() {
        speak(context.getString(R.string.obstacle_detected));
    }

    public void speakSidewalkDeviation() {
        speak(context.getString(R.string.sidewalk_deviation));
    }

    public void speakSidewalkDeviation(String direction) {
        if (direction != null && !direction.isEmpty()) {
            speak(direction);
        } else {
            speakSidewalkDeviation();
        }
    }

    public void speakPathClear() {
        speak(context.getString(R.string.path_clear));
    }

    public void speakNavigationStarted() {
        speak(context.getString(R.string.navigation_started));
    }

    public void speakNavigationStopped() {
        speak(context.getString(R.string.navigation_stopped));
    }

    public void speakLanguageSelected(String language) {
        speak(context.getString(R.string.language_selected, language));
    }
}