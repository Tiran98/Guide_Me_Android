package com.guideme.navigation.services;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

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
                    isInitialized = false;
                }
            }
        });
    }

    private void setupTTS() {
        try {

            LanguagePreference.Language selectedLanguage = preferenceManager.getSelectedLanguage();
            Locale locale = Locale.ENGLISH;
            
            if (selectedLanguage == LanguagePreference.Language.SINHALA) {

                locale = new Locale("si", "LK");
                int result = textToSpeech.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    locale = Locale.ENGLISH;
                    result = textToSpeech.setLanguage(locale);
                    if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                        isInitialized = false;
                        return;
                    }
                }
            } else {
                int result = textToSpeech.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    isInitialized = false;
                    return;
                }
            }

            textToSpeech.setSpeechRate(0.8f);
            textToSpeech.setPitch(1.0f);

            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    if (ttsListener != null) {
                        ttsListener.onSpeechStarted();
                    }
                }

                @Override
                public void onDone(String utteranceId) {
                    if (ttsListener != null) {
                        ttsListener.onSpeechCompleted();
                    }
                }

                @Override
                public void onError(String utteranceId) {
                    if (ttsListener != null) {
                        ttsListener.onSpeechError();
                    }
                }
            });

            isInitialized = true;
        } catch (Exception e) {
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
            return;
        }

        if (isInitialized && textToSpeech != null && text != null && !text.trim().isEmpty()) {
            try {
                HashMap<String, String> params = new HashMap<>();
                params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, 
                          "utterance_" + System.currentTimeMillis());
                
                int result = textToSpeech.speak(text, queueMode, params);
                if (result == TextToSpeech.ERROR) {
                } else {
                }
            } catch (Exception e) {
            }
        } else {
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
            setupTTS();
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