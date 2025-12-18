package com.guideme.navigation.activities;

import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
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
        
        btnEnglish.setOnClickListener(v -> selectLanguage(LanguagePreference.Language.ENGLISH));
        btnSinhala.setOnClickListener(v -> selectLanguage(LanguagePreference.Language.SINHALA));
        
        tvWelcomeMessage.requestFocus();
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);
        vibrationUtils = new VibrationUtils(this);
        
        LanguagePreference.Language savedLanguage = preferenceManager.getSelectedLanguage();
        if (savedLanguage != null) {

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

        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            startLanguageSelectionWithTTS();
        }, 1000);
    }
    
    private void startLanguageSelectionWithTTS() {

        if (textToSpeechService != null && textToSpeechService.isInitialized()) {
            startLanguageSelectionSequence();
        } else {
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                if (textToSpeechService != null && textToSpeechService.isInitialized()) {
                    startLanguageSelectionSequence();
                } else {
                    if (voiceCommandService != null && !isLanguageSelected) {
                        voiceCommandService.startListening();
                    }
                }
            }, 500);
        }
    }
    
    private void startLanguageSelectionSequence() {

        if (textToSpeechService != null) {
            textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    private int speechCount = 0;

                    @Override
                    public void onSpeechStarted() {

                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        speechCount++;

                        if (speechCount == 1) {

                            textToSpeechService.speak(getString(R.string.say_english_or_sinhala));
                        } else {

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
            if (voiceCommandService != null && !isLanguageSelected) {
                voiceCommandService.startListening();
            }
        }
    }
    
    private boolean isTTSSpeaking() {
        return textToSpeechService != null && textToSpeechService.isSpeaking();
    }
    
    private void startVoiceRecognitionSafely() {
        if (!isTTSSpeaking() && voiceCommandService != null && !isLanguageSelected && !isFinishing()) {
            voiceCommandService.startListening();
        }
    }

    @Override
    public void onCommandRecognized(String command) {
        
        LanguagePreference.Language selectedLanguage = LanguagePreference.Language.fromString(command);
        
        if (selectedLanguage != null) {
            selectLanguage(selectedLanguage);
        } else {

            runOnUiThread(() -> {
                tvStatus.setText(getString(R.string.language_not_recognized));
                tvStatus.setVisibility(View.VISIBLE);
                
                if (textToSpeechService != null) {

                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        private int messageCount = 0;
                        
                        @Override
                        public void onSpeechStarted() {

                            if (voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }
                        
                        @Override
                        public void onSpeechCompleted() {
                            messageCount++;
                            if (messageCount == 2) {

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

            String statusText = getString(R.string.language_selected, language.getDisplayName());
            tvStatus.setText(statusText);
            tvStatus.setTextColor(getResources().getColor(R.color.success_green, null));
            tvStatus.setVisibility(View.VISIBLE);
            
            tvListeningIndicator.setVisibility(View.GONE);
            
            if (voiceCommandService != null) {
                voiceCommandService.stopListening();
            }
            
            preferenceManager.setSelectedLanguage(language);
            
            LocaleUtils.updateLocale(this, language);
            
            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {

                        if (voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }
                    
                    @Override
                    public void onSpeechCompleted() {

                        textToSpeechService.updateLanguage();
                        
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            proceedToNextScreen(language);
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }
                    
                    @Override
                    public void onSpeechError() {

                        textToSpeechService.updateLanguage();
                        
                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            proceedToNextScreen(language);
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }
                });
                textToSpeechService.speakLanguageSelected(language.getDisplayName());
            } else {

                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    proceedToNextScreen(language);
                }, 2000);
            }
            vibrationUtils.vibrateForCommandRecognized();
        });
        
    }

    private void proceedToNextScreen(LanguagePreference.Language language) {
        Intent intent;
        
        if (preferenceManager.isFirstTime() || !preferenceManager.isOnboardingCompleted()) {

            intent = new Intent(this, OnboardingActivity.class);
        } else {

            intent = new Intent(this, MainActivity.class);
        }
        
        startActivity(intent);
        finish();
    }

    @Override
    public void onListeningStarted() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.VISIBLE);
        });
    }

    @Override
    public void onListeningStopped() {
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
        });
    }

    @Override
    public void onError(String error) {
        
        runOnUiThread(() -> {
            tvListeningIndicator.setVisibility(View.GONE);
            vibrationUtils.vibrateForError();
            
            if (!isLanguageSelected) {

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

                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    startLanguageSelection();
                }, 500);
            } else {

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

                                if (voiceCommandService != null) {
                                    voiceCommandService.stopListening();
                                }
                            }
                            
                            @Override
                            public void onSpeechCompleted() {

                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    checkPermissionsAndStart();
                                }, 1000);
                                textToSpeechService.setTTSListener(null);
                            }
                            
                            @Override
                            public void onSpeechError() {

                                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                                    checkPermissionsAndStart();
                                }, 1000);
                                textToSpeechService.setTTSListener(null);
                            }
                        });
                        textToSpeechService.speak(permissionMessage.toString());
                    } else {

                        new android.os.Handler(getMainLooper()).postDelayed(() -> {
                            checkPermissionsAndStart();
                        }, 1000);
                    }
                } else {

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
        
        if (voiceCommandService != null && !isLanguageSelected && 
            PermissionUtils.areAllPermissionsGranted(this)) {
            
            new android.os.Handler(getMainLooper()).postDelayed(() -> {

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