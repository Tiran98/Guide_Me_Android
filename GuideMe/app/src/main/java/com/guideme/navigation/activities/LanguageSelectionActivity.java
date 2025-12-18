package com.guideme.navigation.activities;

import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.guideme.navigation.R;
import com.guideme.navigation.models.LanguagePreference;
import com.guideme.navigation.services.TextToSpeechService;
import com.guideme.navigation.services.VoiceCommandService;
import com.guideme.navigation.utils.LocaleUtils;
import com.guideme.navigation.utils.PermissionUtils;
import com.guideme.navigation.utils.PreferenceManager;
import com.guideme.navigation.utils.VibrationUtils;

/**
 * Activity for language selection using voice commands
 */
public class LanguageSelectionActivity extends AppCompatActivity 
        implements VoiceCommandService.VoiceCommandListener {
    
    private static final String TAG = "LanguageSelectionActivity";
    
    private TextView tvWelcomeMessage;
    private TextView tvLanguageInstruction;
    private TextView tvStatus;
    private TextView tvListeningIndicator;
    private Button btnEnglish;
    private Button btnSinhala;
    
    private VoiceCommandService voiceCommandService;
    private TextToSpeechService textToSpeechService;
    private PreferenceManager preferenceManager;
    private VibrationUtils vibrationUtils;
    
    private boolean isLanguageSelected = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_language_selection);
        
        initializeViews();
        initializeServices();
        checkPermissionsAndStart();
    }

    private void initializeViews() {
        tvWelcomeMessage = findViewById(R.id.tvWelcomeMessage);
        tvLanguageInstruction = findViewById(R.id.tvLanguageInstruction);
        tvStatus = findViewById(R.id.tvStatus);
        tvListeningIndicator = findViewById(R.id.tvListeningIndicator);
        btnEnglish = findViewById(R.id.btnEnglish);
        btnSinhala = findViewById(R.id.btnSinhala);
        
        // Set up button click listeners for accessibility
        btnEnglish.setOnClickListener(v -> selectLanguage(LanguagePreference.Language.ENGLISH));
        btnSinhala.setOnClickListener(v -> selectLanguage(LanguagePreference.Language.SINHALA));
        
        // Test mode button (for testing without camera)
        // Long press on English button to launch test mode
        btnEnglish.setOnLongClickListener(v -> {
            Intent intent = new Intent(LanguageSelectionActivity.this, TestActivity.class);
            startActivity(intent);
            return true;
        });
        
        // Set focus for accessibility
        tvWelcomeMessage.requestFocus();
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);
        vibrationUtils = new VibrationUtils(this);
        
        // Check if language is already selected
        LanguagePreference.Language savedLanguage = preferenceManager.getSelectedLanguage();
        if (savedLanguage != null) {
            // Language already selected, proceed based on onboarding status
            proceedToNextScreen(savedLanguage);
            return;
        }
        
        textToSpeechService = new TextToSpeechService(this);
        voiceCommandService = new VoiceCommandService(this);
        voiceCommandService.setCommandListener(this);
    }

    private void checkPermissionsAndStart() {
        if (!PermissionUtils.areAllPermissionsGranted(this)) {
            PermissionUtils.requestAllPermissions(this);
        } else {
            startLanguageSelection();
        }
    }

    private void startLanguageSelection() {
        // Add delay to ensure TTS is fully initialized
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            startLanguageSelectionWithTTS();
        }, 1000);
    }
    
    private void startLanguageSelectionWithTTS() {
        // Check if TTS is initialized, retry if needed
        if (textToSpeechService != null && textToSpeechService.isInitialized()) {
            Log.d(TAG, "TTS is ready, starting language selection sequence");
            startLanguageSelectionSequence();
        } else {
            Log.d(TAG, "TTS not ready, retrying in 500ms");
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                    startLanguageSelectionSequence();
                } else {
                    Log.w(TAG, "TTS still not ready, starting voice recognition directly");
                    if (voiceCommandService != null && !isLanguageSelected) {
                        voiceCommandService.startListening();
                    }
                }
            }, 500);
        }
    }
    
    private void startLanguageSelectionSequence() {
        // Use TTSListener to start listening only after TTS finishes
        if (textToSpeechService != null) {
            textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    private int speechCount = 0;

                    @Override
                    public void onSpeechStarted() {
                        Log.d(TAG, "TTS speech started");
                        // Stop any ongoing voice recognition
                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        speechCount++;
                        Log.d(TAG, "TTS speech completed, count: " + speechCount);

                        if (speechCount == 1) {
                            // First message completed, speak the instruction
                            textToSpeechService.speak(getString(R.string.say_english_or_sinhala));
                        } else {
                            // All messages completed, now start listening after a delay
                            Log.d(TAG, "All TTS completed - starting voice recognition after delay");
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null && !isLanguageSelected && !isTTSSpeaking()) {
                                    voiceCommandService.startListening();
                                }
                            }, 800); // Wait 800ms to ensure audio system has released
                            textToSpeechService.setTTSListener(null); // Remove listener
                        }
                    }

                    @Override
                    public void onSpeechError() {
                        Log.e(TAG, "TTS error occurred");
                        // Start voice recognition even if TTS fails, but with delay
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            if (voiceCommandService != null && !isLanguageSelected && !isTTSSpeaking()) {
                                voiceCommandService.startListening();
                            }
                        }, 800);
                        textToSpeechService.setTTSListener(null);
                    }
                });
                textToSpeechService.speak(getString(R.string.welcome_message));
        } else {
            Log.w(TAG, "TTS service not available, starting voice recognition directly");
            if (voiceCommandService != null && !isLanguageSelected) {
                voiceCommandService.startListening();
            }
        }
    }
    
    private boolean isTTSSpeaking() {
        return textToSpeechService != null && textToSpeechService.isSpeaking();
    }
    
    private void startVoiceRecognitionSafely() {
        // Only start voice recognition if TTS is not currently speaking and we're not destroyed
        if (!isTTSSpeaking() && voiceCommandService != null && !isLanguageSelected && !isFinishing()) {
            Log.d(TAG, "Starting voice recognition - TTS not active");
            voiceCommandService.startListening();
        } else {
            Log.d(TAG, "Delaying voice recognition - TTS speaking: " + isTTSSpeaking() + 
                       ", language selected: " + isLanguageSelected + ", finishing: " + isFinishing());
        }
    }

    @Override
    public void onCommandRecognized(String command) {
        Log.d(TAG, "Command recognized: '" + command + "'");
        
        LanguagePreference.Language selectedLanguage = LanguagePreference.Language.fromString(command);
        
        if (selectedLanguage != null) {
            Log.d(TAG, "Language matched: " + selectedLanguage.getDisplayName());
            selectLanguage(selectedLanguage);
        } else {
            // Command not recognized
            Log.w(TAG, "Language not recognized from command: '" + command + "'");
            runOnUiThread(() -> {
                tvStatus.setText(getString(R.string.language_not_recognized));
                tvStatus.setVisibility(View.VISIBLE);
                
                if (textToSpeechService != null) {
                    // Use TTS callback to restart voice recognition after both messages
                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        private int messageCount = 0;
                        
                        @Override
                        public void onSpeechStarted() {
                            // Stop voice recognition during TTS
                            if (voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }
                        
                        @Override
                        public void onSpeechCompleted() {
                            messageCount++;
                            if (messageCount == 2) {
                                // Both messages completed, restart voice recognition after delay
                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    if (voiceCommandService != null && !isLanguageSelected && !isTTSSpeaking()) {
                                        voiceCommandService.startListening();
                                    }
                                }, 800);
                                textToSpeechService.setTTSListener(null);
                            }
                        }
                        
                        @Override
                        public void onSpeechError() {
                            // Restart voice recognition even if TTS fails
                            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                if (voiceCommandService != null && !isLanguageSelected && !isTTSSpeaking()) {
                                    voiceCommandService.startListening();
                                }
                            }, 800);
                            textToSpeechService.setTTSListener(null);
                        }
                    });
                    textToSpeechService.speak(getString(R.string.language_not_recognized), TextToSpeech.QUEUE_FLUSH);
                    textToSpeechService.speak(getString(R.string.say_english_or_sinhala), TextToSpeech.QUEUE_ADD);
                } else {
                    // No TTS, restart directly with delay
                    new android.os.Handler(getMainLooper()).postDelayed(() -> {
                        if (voiceCommandService != null && !isLanguageSelected) {
                            voiceCommandService.startListening();
                        }
                    }, 3000);
                }
                
                vibrationUtils.vibrateForError();
            });
        }
    }

    private void selectLanguage(LanguagePreference.Language language) {
        if (isLanguageSelected) return;
        
        isLanguageSelected = true;
        
        runOnUiThread(() -> {
            // Update UI
            String statusText = getString(R.string.language_selected, language.getDisplayName());
            tvStatus.setText(statusText);
            tvStatus.setTextColor(getResources().getColor(R.color.success_green, null));
            tvStatus.setVisibility(View.VISIBLE);
            
            // Hide listening indicator
            tvListeningIndicator.setVisibility(View.GONE);
            
            // Stop voice recognition
            if (voiceCommandService != null) {
                voiceCommandService.stopListening();
            }
            
            // Save preference
            preferenceManager.setSelectedLanguage(language);
            
            // Update app locale
            LocaleUtils.updateLocale(this, language);
            
            // Provide feedback with proper TTS coordination
            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {
                        // Stop any voice recognition during language selection feedback
                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }
                    
                    @Override
                    public void onSpeechCompleted() {
                        // Update TTS language after speech completion
                        textToSpeechService.updateLanguage();
                        
                        // Proceed to next screen after TTS completes
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            proceedToNextScreen(language);
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }
                    
                    @Override
                    public void onSpeechError() {
                        // Update TTS language even if speech fails
                        textToSpeechService.updateLanguage();
                        
                        // Proceed to next screen even on error
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            proceedToNextScreen(language);
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }
                });
                textToSpeechService.speakLanguageSelected(language.getDisplayName());
            } else {
                // No TTS available, proceed directly
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    proceedToNextScreen(language);
                }, 2000);
            }
            vibrationUtils.vibrateForCommandRecognized();
        });
        
        Log.d(TAG, "Language selected: " + language.getDisplayName());
    }

    private void proceedToNextScreen(LanguagePreference.Language language) {
        Intent intent;
        
        if (preferenceManager.isFirstTime() || !preferenceManager.isOnboardingCompleted()) {
            // First time user - go to onboarding
            intent = new Intent(this, OnboardingActivity.class);
        } else {
            // Returning user - go directly to main activity
            intent = new Intent(this, MainActivity.class);
        }
        
        startActivity(intent);
        finish();
    }

    @Override
    public void onListeningStarted() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.VISIBLE);
            Log.d(TAG, "Voice recognition started");
        });
    }

    @Override
    public void onListeningStopped() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
            Log.d(TAG, "Voice recognition stopped");
        });
    }

    @Override
    public void onError(String error) {
        Log.e(TAG, "Voice recognition error: " + error);
        
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
            vibrationUtils.vibrateForError();
            
            if (!isLanguageSelected) {
                // Retry after a delay using safe method
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    startVoiceRecognitionSafely();
                }, 2000);
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, 
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        
        if (requestCode == PermissionUtils.REQUEST_ALL_PERMISSIONS) {
            if (PermissionUtils.areAllPermissionsGranted(grantResults)) {
                preferenceManager.setCameraPermissionGranted(true);
                preferenceManager.setMicrophonePermissionGranted(true);
                // Add delay to ensure proper coordination
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    startLanguageSelection();
                }, 500);
            } else {
                // Handle permission denial with proper TTS coordination
                if (textToSpeechService != null) {
                    StringBuilder permissionMessage = new StringBuilder();
                    if (!PermissionUtils.isCameraPermissionGranted(this)) {
                        permissionMessage.append(getString(R.string.camera_permission_denied));
                    }
                    if (!PermissionUtils.isMicrophonePermissionGranted(this)) {
                        if (permissionMessage.length() > 0) {
                            permissionMessage.append(". ");
                        }
                        permissionMessage.append(getString(R.string.microphone_permission_denied));
                    }
                    if (permissionMessage.length() > 0) {
                        textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                            @Override
                            public void onSpeechStarted() {
                                // Stop any voice recognition during permission message
                                if (voiceCommandService != null) {
                                    voiceCommandService.stopListening();
                                }
                            }
                            
                            @Override
                            public void onSpeechCompleted() {
                                // Request permissions again after message completes
                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    checkPermissionsAndStart();
                                }, 1000);
                                textToSpeechService.setTTSListener(null);
                            }
                            
                            @Override
                            public void onSpeechError() {
                                // Request permissions again even if TTS fails
                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    checkPermissionsAndStart();
                                }, 1000);
                                textToSpeechService.setTTSListener(null);
                            }
                        });
                        textToSpeechService.speak(permissionMessage.toString());
                    } else {
                        // No message to speak, request permissions directly
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            checkPermissionsAndStart();
                        }, 1000);
                    }
                } else {
                    // No TTS available, request permissions directly
                    new android.os.Handler(getMainLooper()).postDelayed(() -> {
                        checkPermissionsAndStart();
                    }, 3000);
                }
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        
        // Resume voice recognition if not completed (safely)
        if (voiceCommandService != null && !isLanguageSelected && 
            PermissionUtils.areAllPermissionsGranted(this)) {
            
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                // Only start if not already listening AND TTS is not speaking
                if (!voiceCommandService.isListening() && !isTTSSpeaking()) {
                    startVoiceRecognitionSafely();
                }
            }, 1000);
        }
    }

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        PreferenceManager prefManager = new PreferenceManager(newBase);
        LanguagePreference.Language selectedLanguage = prefManager.getSelectedLanguage();
        if (selectedLanguage != null) {
            super.attachBaseContext(LocaleUtils.updateLocale(newBase, selectedLanguage));
        } else {
            super.attachBaseContext(newBase);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        
        if (voiceCommandService != null) {
            voiceCommandService.stopListening();
        }
        
        // Stop any ongoing TTS to prevent conflicts
        if (textToSpeechService != null) {
            textToSpeechService.stop();
            textToSpeechService.setTTSListener(null);
        }
    }

    private void applyLanguageChange(LanguagePreference.Language language) {
        android.content.res.Configuration config = new android.content.res.Configuration();
        java.util.Locale locale;
        
        if (language == LanguagePreference.Language.SINHALA) {
            locale = new java.util.Locale("si", "LK");
        } else {
            locale = java.util.Locale.ENGLISH;
        }
        
        config.setLocale(locale);
        getBaseContext().getResources().updateConfiguration(config, getBaseContext().getResources().getDisplayMetrics());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        
        if (voiceCommandService != null) {
            voiceCommandService.destroy();
        }
        
        if (textToSpeechService != null) {
            textToSpeechService.destroy();
        }
    }
}