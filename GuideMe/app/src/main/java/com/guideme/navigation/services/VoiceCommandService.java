package com.guideme.navigation.services;

import android.content.Context;
import android.content.Intent;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import com.guideme.navigation.models.LanguagePreference;
import com.guideme.navigation.utils.AudioFeedbackUtils;
import com.guideme.navigation.utils.PreferenceManager;
import com.guideme.navigation.utils.VibrationUtils;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Service for handling voice command recognition
 */
public class VoiceCommandService {
    private static final String TAG = "VoiceCommandService";
    
    private final Context context;
    private SpeechRecognizer speechRecognizer;
    private VoiceCommandListener commandListener;
    private PreferenceManager preferenceManager;
    private VibrationUtils vibrationUtils;
    private AudioFeedbackUtils audioFeedbackUtils;
    private boolean isListening = false;

    public interface VoiceCommandListener {
        void onCommandRecognized(String command);
        void onListeningStarted();
        void onListeningStopped();
        void onError(String error);
    }

    public VoiceCommandService(Context context) {
        this.context = context;
        this.preferenceManager = new PreferenceManager(context);
        this.vibrationUtils = new VibrationUtils(context);
        this.audioFeedbackUtils = new AudioFeedbackUtils(context);
        initializeSpeechRecognizer();
    }

    private void initializeSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    Log.d(TAG, "Ready for speech");
                    isListening = true;
                    if (commandListener != null) {
                        commandListener.onListeningStarted();
                    }
                }

                @Override
                public void onBeginningOfSpeech() {
                    Log.d(TAG, "Beginning of speech");
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                    // RMS value changed - can be used for voice level indication
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                    // Audio buffer received
                }

                @Override
                public void onEndOfSpeech() {
                    Log.d(TAG, "End of speech");
                    isListening = false;
                    if (commandListener != null) {
                        commandListener.onListeningStopped();
                    }
                }

                @Override
                public void onError(int error) {
                    Log.e(TAG, "Speech recognition error: " + error);
                    isListening = false;
                    if (commandListener != null) {
                        commandListener.onListeningStopped();
                        commandListener.onError(getErrorMessage(error));
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    Log.d(TAG, "Speech recognition results received");
                    isListening = false;
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        String recognizedText = matches.get(0).toLowerCase().trim();
                        Log.d(TAG, "Recognized text: " + recognizedText);
                        
                        vibrationUtils.vibrateForCommandRecognized();
                        
                        if (commandListener != null) {
                            commandListener.onCommandRecognized(recognizedText);
                            commandListener.onListeningStopped();
                        }
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    // Partial results received
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                    // Speech recognition event
                }
            });
        }
    }

    public void setCommandListener(VoiceCommandListener listener) {
        this.commandListener = listener;
    }

    public void startListening() {
        if (speechRecognizer == null) {
            initializeSpeechRecognizer();
        }
        
        if (!isListening && speechRecognizer != null) {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            
            // Set language based on user preference
            LanguagePreference.Language selectedLanguage = preferenceManager.getSelectedLanguage();
            if (selectedLanguage != null) {
                if (selectedLanguage == LanguagePreference.Language.SINHALA) {
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "si-LK");
                } else {
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.ENGLISH.toString());
                }
            } else {
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString());
            }
            
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
            
            // Use microphone audio source explicitly to avoid picking up system audio
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, MediaRecorder.AudioSource.MIC);

            try {
                // Play beep to indicate listening has started
                if (audioFeedbackUtils != null) {
                    audioFeedbackUtils.playListeningBeep();
                }
                
                speechRecognizer.startListening(intent);
                Log.d(TAG, "Started listening for voice commands");
            } catch (Exception e) {
                Log.e(TAG, "Error starting speech recognition", e);
                if (commandListener != null) {
                    commandListener.onError("Failed to start voice recognition");
                }
            }
        }
    }

    public void stopListening() {
        if (speechRecognizer != null && isListening) {
            speechRecognizer.stopListening();
            isListening = false;
            Log.d(TAG, "Stopped listening for voice commands");
        }
    }

    public boolean isListening() {
        return isListening;
    }

    public void destroy() {
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
        
        if (audioFeedbackUtils != null) {
            audioFeedbackUtils.release();
            audioFeedbackUtils = null;
        }
    }

    private String getErrorMessage(int errorCode) {
        switch (errorCode) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "Audio recording error";
            case SpeechRecognizer.ERROR_CLIENT:
                return "Client side error";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Insufficient permissions";
            case SpeechRecognizer.ERROR_NETWORK:
                return "Network error";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "Network timeout";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "No speech input matched";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Recognition service busy";
            case SpeechRecognizer.ERROR_SERVER:
                return "Server error";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "No speech input";
            default:
                return "Unknown error occurred";
        }
    }
}