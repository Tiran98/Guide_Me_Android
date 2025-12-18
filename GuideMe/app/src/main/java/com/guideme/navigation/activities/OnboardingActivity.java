package com.guideme.navigation.activities;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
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

    private static final boolean USE_VOICE_ONBOARDING = true;

    private TextView tvOnboardingStep;
    private TextView tvStepCounter;
    private TextView tvNextInstruction;
    private TextView tvListeningIndicator;
    private TextView tvSkipButton;
    private TextView tvSkipInstruction;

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
        tvSkipButton = findViewById(R.id.tvSkipButton);
        tvSkipInstruction = findViewById(R.id.tvSkipInstruction);

        tvOnboardingStep.requestFocus();

        tvNextInstruction.setOnClickListener(v -> {
            vibrationUtils.vibrateForCommandRecognized();
            goToNextStep();
        });

        tvSkipButton.setOnClickListener(v -> {
            vibrationUtils.vibrateForCommandRecognized();
            skipOnboarding();
        });
    }

    private void initializeServices() {
        preferenceManager = new PreferenceManager(this);
        vibrationUtils = new VibrationUtils(this);
        textToSpeechService = new TextToSpeechService(this);
        voiceCommandService = new VoiceCommandService(this);
        voiceCommandService.setCommandListener(this);

        initializeOnboardingSteps();
    }

    private void startOnboarding() {

        new Handler(Looper.getMainLooper()).postDelayed(this::showCurrentStep, 1000);
    }

    private void showCurrentStep() {
        if (currentStep >= totalSteps) {
            completeOnboarding();
            return;
        }

        if (onboardingSteps == null) {
            initializeOnboardingSteps();
            if (onboardingSteps == null) {
                return;
            }
        }

        String stepText = onboardingSteps[currentStep];
        String counterText = "Step " + (currentStep + 1) + " of " + totalSteps;

        runOnUiThread(() -> {
            tvOnboardingStep.setText(stepText);
            tvStepCounter.setText(counterText);

            if (currentStep == 0) {
                tvSkipButton.setVisibility(View.VISIBLE);
                tvSkipInstruction.setVisibility(View.VISIBLE);
            } else {
                tvSkipButton.setVisibility(View.GONE);
                tvSkipInstruction.setVisibility(View.GONE);
            }

            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    private int messageCount = 0;

                    @Override
                    public void onSpeechStarted() {

                        if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        messageCount++;
                        if (currentStep == 0 && messageCount == 1) {

                            textToSpeechService.speak(getString(R.string.skip_instruction));
                        } else if (currentStep == 0 && messageCount == 2) {

                            textToSpeechService.speak(getString(R.string.say_next_to_continue));
                        } else if (currentStep == 0 && messageCount >= 3) {

                            waitingForNext = USE_VOICE_ONBOARDING;
                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                            textToSpeechService.setTTSListener(null);
                        } else if (currentStep > 0 && messageCount == 1) {

                            textToSpeechService.speak(getString(R.string.say_next_to_continue));
                        } else if (currentStep > 0 && messageCount >= 2) {

                            waitingForNext = USE_VOICE_ONBOARDING;
                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.startListening();
                            }
                            textToSpeechService.setTTSListener(null);
                        }
                    }

                    @Override
                    public void onSpeechError() {

                        if (messageCount == 0 && currentStep == 0) {
                            messageCount = 1;
                            textToSpeechService.speak(getString(R.string.skip_instruction));
                        } else if (messageCount == 1 && currentStep == 0) {
                            messageCount = 2;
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

            return;
        }

        if (currentStep == 0 && (command.toLowerCase().contains("skip") ||
                command.toLowerCase().contains("මකහරින්න"))) {
            runOnUiThread(() -> {
                vibrationUtils.vibrateForCommandRecognized();
                skipOnboarding();
            });
            return;
        }

        if (waitingForNext && (command.toLowerCase().contains("next") ||
                command.toLowerCase().contains("ඊළඟ"))) {
            waitingForNext = false;

            runOnUiThread(() -> {
                vibrationUtils.vibrateForCommandRecognized();

                currentStep++;

                new Handler(Looper.getMainLooper()).postDelayed(this::showCurrentStep, 1000);
            });

        } else if (waitingForNext) {

            runOnUiThread(() -> {
                if (textToSpeechService != null) {
                    textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                        private int messageCount = 0;

                        @Override
                        public void onSpeechStarted() {

                            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                                voiceCommandService.stopListening();
                            }
                        }

                        @Override
                        public void onSpeechCompleted() {
                            messageCount++;
                            if (messageCount == 2) {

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

                            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                if (USE_VOICE_ONBOARDING && voiceCommandService != null && waitingForNext) {
                                    voiceCommandService.startListening();
                                }
                            }, 500);
                            textToSpeechService.setTTSListener(null);
                        }
                    });

                    textToSpeechService.speak(getString(R.string.next_not_recognized), TextToSpeech.QUEUE_FLUSH);
                    textToSpeechService.speak(getString(R.string.say_next_to_continue), TextToSpeech.QUEUE_ADD);
                }

                vibrationUtils.vibrateForError();
            });
        }
    }

    private void skipOnboarding() {

        runOnUiThread(() -> {

            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                voiceCommandService.stopListening();
            }

            if (textToSpeechService != null) {
                textToSpeechService.stop();
            }

            preferenceManager.setOnboardingCompleted(true);
            preferenceManager.setFirstTime(false);

            vibrationUtils.vibrateForNavigationStart();

            Intent intent = new Intent(OnboardingActivity.this, MainActivity.class);
            startActivity(intent);
            finish();
        });
    }

    private void completeOnboarding() {

        runOnUiThread(() -> {

            tvOnboardingStep.setText(getString(R.string.onboarding_complete));
            tvStepCounter.setText(getString(R.string.ready_to_navigate));
            tvNextInstruction.setText(getString(R.string.proceeding_to_main));
            tvListeningIndicator.setVisibility(View.GONE);

            if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                voiceCommandService.stopListening();
            }

            if (textToSpeechService != null) {
                textToSpeechService.setTTSListener(new TextToSpeechService.TTSListener() {
                    @Override
                    public void onSpeechStarted() {

                        if (USE_VOICE_ONBOARDING && voiceCommandService != null) {
                            voiceCommandService.stopListening();
                        }
                    }

                    @Override
                    public void onSpeechCompleted() {
                        vibrationUtils.vibrateForNavigationStart();

                        preferenceManager.setOnboardingCompleted(true);
                        preferenceManager.setFirstTime(false);

                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            Intent intent = new Intent(OnboardingActivity.this, MainActivity.class);
                            startActivity(intent);
                            finish();
                        }, 1000);
                        textToSpeechService.setTTSListener(null);
                    }

                    @Override
                    public void onSpeechError() {
                        onSpeechCompleted();
                    }
                });

                textToSpeechService.speak(getString(R.string.welcome_to_guideme));
            } else {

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

            if (waitingForNext && USE_VOICE_ONBOARDING && voiceCommandService != null) {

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

        if (textToSpeechService != null) {
            textToSpeechService.speak(getString(R.string.complete_onboarding_first));
        }

    }

}
