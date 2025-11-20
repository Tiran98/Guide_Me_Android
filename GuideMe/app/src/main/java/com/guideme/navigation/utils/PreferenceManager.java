package com.guideme.navigation.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.guideme.navigation.models.LanguagePreference;

/**
 * Utility class for managing shared preferences and app settings
 */
public class PreferenceManager {
    private static final String PREF_NAME = "GuideMe_Preferences";
    private static final String KEY_SELECTED_LANGUAGE = "selected_language";
    private static final String KEY_IS_FIRST_TIME = "is_first_time";
    private static final String KEY_ONBOARDING_COMPLETED = "onboarding_completed";
    private static final String KEY_VOICE_GUIDANCE_ENABLED = "voice_guidance_enabled";
    private static final String KEY_VIBRATION_ENABLED = "vibration_enabled";
    private static final String KEY_CAMERA_PERMISSION_GRANTED = "camera_permission_granted";
    private static final String KEY_MICROPHONE_PERMISSION_GRANTED = "microphone_permission_granted";

    private final SharedPreferences preferences;
    private final SharedPreferences.Editor editor;

    public PreferenceManager(Context context) {
        preferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        editor = preferences.edit();
    }

    // Language preferences
    public void setSelectedLanguage(LanguagePreference.Language language) {
        editor.putString(KEY_SELECTED_LANGUAGE, language.getCode());
        editor.apply();
    }

    public LanguagePreference.Language getSelectedLanguage() {
        String languageCode = preferences.getString(KEY_SELECTED_LANGUAGE, null);
        if (languageCode != null) {
            for (LanguagePreference.Language lang : LanguagePreference.Language.values()) {
                if (lang.getCode().equals(languageCode)) {
                    return lang;
                }
            }
        }
        return null;
    }

    // First time user
    public void setFirstTime(boolean isFirstTime) {
        editor.putBoolean(KEY_IS_FIRST_TIME, isFirstTime);
        editor.apply();
    }

    public boolean isFirstTime() {
        return preferences.getBoolean(KEY_IS_FIRST_TIME, true);
    }

    // Onboarding completion
    public void setOnboardingCompleted(boolean completed) {
        editor.putBoolean(KEY_ONBOARDING_COMPLETED, completed);
        editor.apply();
    }

    public boolean isOnboardingCompleted() {
        return preferences.getBoolean(KEY_ONBOARDING_COMPLETED, false);
    }

    // Voice guidance settings
    public void setVoiceGuidanceEnabled(boolean enabled) {
        editor.putBoolean(KEY_VOICE_GUIDANCE_ENABLED, enabled);
        editor.apply();
    }

    public boolean isVoiceGuidanceEnabled() {
        return preferences.getBoolean(KEY_VOICE_GUIDANCE_ENABLED, true);
    }

    // Vibration settings
    public void setVibrationEnabled(boolean enabled) {
        editor.putBoolean(KEY_VIBRATION_ENABLED, enabled);
        editor.apply();
    }

    public boolean isVibrationEnabled() {
        return preferences.getBoolean(KEY_VIBRATION_ENABLED, true);
    }

    // Permission tracking
    public void setCameraPermissionGranted(boolean granted) {
        editor.putBoolean(KEY_CAMERA_PERMISSION_GRANTED, granted);
        editor.apply();
    }

    public boolean isCameraPermissionGranted() {
        return preferences.getBoolean(KEY_CAMERA_PERMISSION_GRANTED, false);
    }

    public void setMicrophonePermissionGranted(boolean granted) {
        editor.putBoolean(KEY_MICROPHONE_PERMISSION_GRANTED, granted);
        editor.apply();
    }

    public boolean isMicrophonePermissionGranted() {
        return preferences.getBoolean(KEY_MICROPHONE_PERMISSION_GRANTED, false);
    }

    // Clear all preferences
    public void clearAllPreferences() {
        editor.clear();
        editor.apply();
    }
}