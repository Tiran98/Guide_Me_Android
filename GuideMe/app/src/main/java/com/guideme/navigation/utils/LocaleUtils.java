package com.guideme.navigation.utils;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;

import com.guideme.navigation.models.LanguagePreference;

import java.util.Locale;

/**
 * Utility class for handling locale and language changes
 */
public class LocaleUtils {
    
    /**
     * Updates the app locale based on the selected language
     * @param context Application context
     * @param language Selected language preference
     * @return Updated context with new locale
     */
    public static Context updateLocale(Context context, LanguagePreference.Language language) {
        if (language == null) {
            return context;
        }
        
        Locale locale = getLocaleFromLanguage(language);
        return updateLocale(context, locale);
    }
    
    /**
     * Updates the app locale
     * @param context Application context
     * @param locale Target locale
     * @return Updated context with new locale
     */
    public static Context updateLocale(Context context, Locale locale) {
        if (locale == null) {
            return context;
        }
        
        Locale.setDefault(locale);
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return updateResourcesLegacy(context, locale);
        } else {
            return updateResourcesLegacy(context, locale);
        }
    }
    
    private static Context updateResourcesLegacy(Context context, Locale locale) {
        Resources resources = context.getResources();
        Configuration configuration = resources.getConfiguration();
        configuration.locale = locale;
        resources.updateConfiguration(configuration, resources.getDisplayMetrics());
        return context;
    }
    
    /**
     * Gets locale from LanguagePreference.Language enum
     * @param language Language preference
     * @return Corresponding Locale object
     */
    public static Locale getLocaleFromLanguage(LanguagePreference.Language language) {
        if (language == null) {
            return Locale.ENGLISH; // Default to English
        }
        
        switch (language) {
            case SINHALA:
                return new Locale("si", "LK");
            case ENGLISH:
            default:
                return Locale.ENGLISH;
        }
    }
    
    /**
     * Checks if the current locale matches the selected language
     * @param context Application context
     * @param language Selected language
     * @return true if locales match
     */
    public static boolean isCurrentLocale(Context context, LanguagePreference.Language language) {
        Locale currentLocale = getCurrentLocale(context);
        Locale targetLocale = getLocaleFromLanguage(language);
        
        return currentLocale.getLanguage().equals(targetLocale.getLanguage());
    }
    
    /**
     * Gets the current locale from context
     * @param context Application context
     * @return Current locale
     */
    public static Locale getCurrentLocale(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return context.getResources().getConfiguration().getLocales().get(0);
        } else {
            return context.getResources().getConfiguration().locale;
        }
    }
}