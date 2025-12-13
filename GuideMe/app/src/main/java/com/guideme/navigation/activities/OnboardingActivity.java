package com.guideme.navigation.activities;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.guideme.navigation.R;
import com.guideme.navigation.models.LanguagePreference;
import com.guideme.navigation.services.TextToSpeechService;
import com.guideme.navigation.services.VoiceCommandService;
import com.guideme.navigation.utils.LocaleUtils;
import com.guideme.navigation.utils.PreferenceManager;
import com.guideme.navigation.utils.VibrationUtils;

/**
 * Activity for onboarding new users with voice instructions
 */
public class OnboardingActivity extends AppCompatActivity
        implements VoiceCommandService.VoiceCommandListener {

    private static final String TAG = "OnboardingActivity";
    // Turn this to true later if you want voice-based "next"
    private static final boolean USE_VOICE_ONBOARDING = false;

    private TextView tvOnboardingStep;
    private TextView tvStepCounter;
    private TextView tvNextInstruction;
    private TextView tvListeningIndicator;

    private VoiceCommandService voiceCommandService;
    private TextToSpeechService textToSpeechService;
    private PreferenceManager preferenceManager;
    private VibrationUtils vibrationUtils;

    private int currentStep = 0;
    private final int totalSteps = 4;
    private boolean waitingForNext = false;

    private String[] onboardingSteps;

    private void initializeOnboardingSteps() {
        onboardingSteps = new String[]{
                getString(R.string.onboarding_welcome),
                getString(R.string.onboarding_voice_commands),
                getString(R.string.onboarding_guidance),
                getString(R.string.onboarding_phone_position)
        };
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);

        initializeViews();
        initializeServices();
        startOnboarding();
    }

    private void initializeViews() {
        tvOnboardingStep = findViewById(R.id.tvOnboardingStep);
        tvStepCounter = findViewById(R.id.tvStepCounter);
        tvNextInstruction = findViewById(R.id.tvNextInstruction);
        tvListeningIndicator = findViewById(R.id.tvListeningIndicator);

        // Set focus for accessibility
        tvOnboardingStep.requestFocus();

        // Tap to go to next step (for demo, no voice needed)
        tvNextInstruction.setOnClickListener(v -> {
            vibrationUtils.vibrateForCommandRecognized();
            goToNextStep();
        });
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);
        vibrationUtils = new VibrationUtils(this);
        textToSpeechService = new TextToSpeechService(this);
        voiceCommandService = new VoiceCommandService(this);
        voiceCommandService.setCommandListener(this);

        // Initialize onboarding steps
        initializeOnboardingSteps();
    }

    private void startOnboarding() {
        // Delay to ensure TTS is initialized
        new Handler(Looper.getMainLooper()).postDelayed(this::showCurrentStep, 1000);
    }

    private void showCurrentStep() {
        if (currentStep >= totalSteps) {
            completeOnboarding();
            return;
        }

        // Ensure onboarding steps are initialized
        if (onboardingSteps == null) {
            Log.e(TAG, "Onboarding steps not initialized, initializing now");
            initializeOnboardingSteps();
            if (onboardingSteps == null) {
                Log.e(TAG, "Failed to initialize onboarding steps");
                return;
            }
        }

        String stepText = onboardingSteps[currentStep];
        String counterText = "Step " + (currentStep + 1) + " of " + totalSteps;

        runOnUiThread(() -> {
            tvOnboardingStep.setText(stepText);
            tvStepCounter.setText(counterText);

            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    private boolean hasSpokenStep = false;

                    @Override
                    public void onSpeechStarted() {
                        // Stop any ongoing voice recognition during TTS
                        if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        if (!hasSpokenStep) {
                            hasSpokenStep = true;
                            // For now it still says "say next", but user can tap instead
                            textToSpeechService.speak(getString(R.string.say_next_to_continue));
                        } else {
                            waitingForNext = USE_VOICE_ONBOARDING;
                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                            textToSpeechService.setTTSListener(null);
                        }
                    }

                    @Override
                    public void onSpeechError() {
                        Log.e(TAG, "TTS error in step " + (currentStep + 1));
                        // Continue to next instruction even on error
                        if (!hasSpokenStep) {
                            hasSpokenStep = true;
                            textToSpeechService.speak(getString(R.string.say_next_to_continue));
                        } else {
                            waitingForNext = USE_VOICE_ONBOARDING;
                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                            textToSpeechService.setTTSListener(null);
                        }
                    }
                });

                textToSpeechService.speak(stepText);
            }
        });

        Log.d(TAG, "Showing step " + (currentStep + 1) + ": " + stepText);
    }

    private void goToNextStep() {
        if (currentStep < totalSteps - 1) {
            currentStep++;
            showCurrentStep();
        } else {
            completeOnboarding();
        }
    }

    @Override
    public void onCommandRecognized(String command) {
        if (!USE_VOICE_ONBOARDING) {
            // Ignore voice commands during onboarding for now
            return;
        }

        Log.d(TAG, "Command recognized: " + command);

        if (waitingForNext && (command.toLowerCase().contains("next") ||
                command.toLowerCase().contains("ඊළඟ"))) {
            waitingForNext = false;

            runOnUiThread(() -> {
                vibrationUtils.vibrateForCommandRecognized();

                // Move to next step
                currentStep++;

                // Short delay before next step
                new Handler(Looper.getMainLooper()).postDelayed(this::showCurrentStep, 1000);
            });

        } else if (waitingForNext) {
            // Command not recognized
            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        private int messageCount = 0;

                        @Override
                        public void onSpeechStarted() {
                            // Stop voice recognition during error messages
                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }

                        @Override
                        public void onSpeechCompleted() {
                            messageCount++;
                            if (messageCount == 2) {
                                // Both error messages completed, restart voice recognition
                                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                    if (USE_VOICE_ONBOARDING && voiceCommandService != null && waitingForNext) {
                                        voiceCommandService.startListening();
                                    }
                                }, 500);
                                textToSpeechService.setTTSListener(null);
                            }
                        }

                        @Override
                        public void onSpeechError() {
                            // Restart voice recognition even if TTS fails
                            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                if (USE_VOICE_ONBOARDING && voiceCommandService != null && waitingForNext) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                            textToSpeechService.setTTSListener(null);
                        }
                    });

                    // Use queue mode to speak both messages in sequence
                    textToSpeechService.speak(getString(R.string.next_not_recognized), TextToSpeech.QUEUE_FLUSH);
                    textToSpeechService.speak(getString(R.string.say_next_to_continue), TextToSpeech.QUEUE_ADD);
                }

                vibrationUtils.vibrateForError();
            });
        }
    }

    private void completeOnboarding() {
        Log.d(TAG, "Onboarding completed");

        runOnUiThread(() -> {
            // Update UI
            tvOnboardingStep.setText("Onboarding Complete!");
            tvStepCounter.setText("Ready to Navigate");
            tvNextInstruction.setText("Proceeding to main screen...");
            tvListeningIndicator.setVisibility(View.GONE);

            // Stop voice recognition
            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                voiceCommandService.stopListening();
            }

            // Provide completion feedback with proper sequencing
            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {
                        // Stop any voice recognition during completion message
                        if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        vibrationUtils.vibrateForNavigationStart();

                        // Save onboarding completion
                        preferenceManager.setOnboardingCompleted(true);
                        preferenceManager.setFirstTime(false);

                        // Proceed to main activity
                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            Intent intent = new Intent(OnboardingActivity.this, MainActivity.class);
                            startActivity(intent);
                            finish();
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }

                    @Override
                    public void onSpeechError() {
                        onSpeechCompleted(); // Proceed anyway
                    }
                });

                textToSpeechService.speak("Onboarding complete. Welcome to GuideMe Navigation!");
            } else {
                // Fallback if TTS is not available
                proceedToMain();
            }
        });
    }

    private void proceedToMain() {
        vibrationUtils.vibrateForNavigationStart();
        preferenceManager.setOnboardingCompleted(true);
        preferenceManager.setFirstTime(false);

        Intent intent = new Intent(this, MainActivity.class);
        startActivity(intent);
        finish();
    }

    // VoiceCommandService.VoiceCommandListener implementation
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

            if (waitingForNext && USE_VOICE_ONBOARDING && voiceCommandService != null) {
                // Retry after a delay
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (voiceCommandService != null) {
                        voiceCommandService.startListening();
                    }
                }, 2000);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Resume voice recognition if waiting for next (only when voice onboarding is enabled)
        if (USE_VOICE_ONBOARDING && voiceCommandService != null && waitingForNext) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (!voiceCommandService.isListening()) {
                    voiceCommandService.startListening();
                }
            }, 1000);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();

        if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
            voiceCommandService.stopListening();
        }

        // Stop any ongoing TTS to prevent conflicts
        if (textToSpeechService != null) {
            textToSpeechService.stop();
            textToSpeechService.setTTSListener(null);
        }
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

    @Override
    protected void attachBaseContext(Context newBase) {
        PreferenceManager prefManager = new PreferenceManager(newBase);
        LanguagePreference.Language selectedLanguage = prefManager.getSelectedLanguage();
        if (selectedLanguage != null) {
            super.attachBaseContext(LocaleUtils.updateLocale(newBase, selectedLanguage));
        } else {
            super.attachBaseContext(newBase);
        }
    }


    @Override
    public void onBackPressed() {
        // Do NOT call super, we want to block back navigation
        if (textToSpeechService != null) {
            textToSpeechService.speak(getString(R.string.complete_onboarding_first));
        }
        // Simply return — this blocks exiting onboarding
    }

}
