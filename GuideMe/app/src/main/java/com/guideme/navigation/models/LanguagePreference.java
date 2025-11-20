package com.guideme.navigation.models;

/**
 * Model class representing user language preferences and settings
 */
public class LanguagePreference {
    public enum Language {
        ENGLISH("en", "English"),
        SINHALA("si", "Sinhala");

        private final String code;
        private final String displayName;

        Language(String code, String displayName) {
            this.code = code;
            this.displayName = displayName;
        }

        public String getCode() {
            return code;
        }

        public String getDisplayName() {
            return displayName;
        }

        public static Language fromString(String text) {
            if (text != null) {
                String normalizedText = text.toLowerCase().trim();
                switch (normalizedText) {
                    case "english":
                    case "en":
                        return ENGLISH;
                    case "sinhala":
                    case "සිංහල":
                    case "si":
                        return SINHALA;
                }
            }
            return null;
        }
    }

    private Language selectedLanguage;
    private boolean isFirstTime;

    public LanguagePreference() {
        this.isFirstTime = true;
    }

    public LanguagePreference(Language selectedLanguage, boolean isFirstTime) {
        this.selectedLanguage = selectedLanguage;
        this.isFirstTime = isFirstTime;
    }

    // Getters and setters
    public Language getSelectedLanguage() {
        return selectedLanguage;
    }

    public void setSelectedLanguage(Language selectedLanguage) {
        this.selectedLanguage = selectedLanguage;
    }

    public boolean isFirstTime() {
        return isFirstTime;
    }

    public void setFirstTime(boolean firstTime) {
        this.isFirstTime = firstTime;
    }

    public String getLanguageCode() {
        return selectedLanguage != null ? selectedLanguage.getCode() : null;
    }

    public String getDisplayName() {
        return selectedLanguage != null ? selectedLanguage.getDisplayName() : null;
    }
}