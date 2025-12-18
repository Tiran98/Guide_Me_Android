package com.guideme.navigation.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.guideme.navigation.R;
import com.guideme.navigation.activities.MainActivity;
import com.guideme.navigation.models.NavigationState;
import com.guideme.navigation.models.ObstacleDetectionResult;
import com.guideme.navigation.utils.VibrationUtils;

/**
 * Foreground service for handling navigation guidance
 */
public class NavigationService extends Service {
    private static final String CHANNEL_ID = "navigation_channel";
    private static final int NOTIFICATION_ID = 1;

    private final IBinder binder = new NavigationBinder();
    private NavigationState navigationState;
    private TextToSpeechService textToSpeechService;
    private VibrationUtils vibrationUtils;
    private NavigationServiceListener serviceListener;

    public interface NavigationServiceListener {
        void onNavigationStateChanged(NavigationState.State state);
        void onObstacleDetected(ObstacleDetectionResult result);
        void onGuidanceMessageGenerated(String message);
    }

    public class NavigationBinder extends Binder {
        public NavigationService getService() {
            return NavigationService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        
        navigationState = new NavigationState();
        textToSpeechService = new TextToSpeechService(this);
        vibrationUtils = new VibrationUtils(this);
        
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public void setServiceListener(NavigationServiceListener listener) {
        this.serviceListener = listener;
    }

    public void startNavigation() {
        if (navigationState.getCurrentState() != NavigationState.State.IDLE) {
            return;
        }

        navigationState.setCurrentState(NavigationState.State.STARTING);
        
        try {

            startForeground(NOTIFICATION_ID, createNotification());
            
            navigationState.setCameraActive(true);
            navigationState.setObstacleDetectionActive(true);
            navigationState.setCurrentState(NavigationState.State.ACTIVE);
            
            textToSpeechService.speakNavigationStarted();
            vibrationUtils.vibrateForNavigationStart();
            
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(navigationState.getCurrentState());
            }
            
        } catch (SecurityException e) {
            
            navigationState.setCurrentState(NavigationState.State.ERROR);
            
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(NavigationState.State.ERROR);
            }
            
            try {
                navigationState.setCameraActive(true);
                navigationState.setObstacleDetectionActive(true);
                navigationState.setCurrentState(NavigationState.State.ACTIVE);
                
                textToSpeechService.speak(getString(R.string.navigation_started_basic_mode));
                
                if (serviceListener != null) {
                    serviceListener.onNavigationStateChanged(NavigationState.State.ACTIVE);
                }
            } catch (Exception fallbackError) {
                navigationState.setCurrentState(NavigationState.State.ERROR);
            }
            
        } catch (Exception e) {
            navigationState.setCurrentState(NavigationState.State.ERROR);
            
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(NavigationState.State.ERROR);
            }
        }
        
    }

    public void stopNavigation() {
        if (navigationState.getCurrentState() == NavigationState.State.IDLE) {
            return;
        }

        navigationState.setCurrentState(NavigationState.State.STOPPING);
        
        navigationState.setCameraActive(false);
        navigationState.setObstacleDetectionActive(false);
        navigationState.setCurrentState(NavigationState.State.IDLE);
        
        textToSpeechService.speakNavigationStopped();
        vibrationUtils.vibrateForNavigationStop();
        
        stopForeground(true);
        
        if (serviceListener != null) {
            serviceListener.onNavigationStateChanged(navigationState.getCurrentState());
        }
        
    }

    private void handleObstacleDetection(ObstacleDetectionResult result) {
        
        navigationState.setLastObstacleDetectionTime(System.currentTimeMillis());
        
        if (serviceListener != null) {
            serviceListener.onObstacleDetected(result);
            serviceListener.onGuidanceMessageGenerated("Obstacle detected ahead");
        }
    }

    public void handleSidewalkDeviation() {
        handleSidewalkDeviation(null);
    }

    public void handleSidewalkDeviation(String directionMessage) {
        
        if (directionMessage != null && !directionMessage.isEmpty()) {
            textToSpeechService.speakSidewalkDeviation(directionMessage);
        } else {
            textToSpeechService.speakSidewalkDeviation();
        }
        vibrationUtils.vibrateForSidewalkDeviation();
        
        if (serviceListener != null) {
            String message = directionMessage != null ? directionMessage : "Moving off sidewalk";
            serviceListener.onGuidanceMessageGenerated(message);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.navigation_channel_name),
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription(getString(R.string.navigation_channel_description));
            channel.setSound(null, null);
            
            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification createNotification() {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
            this, 
            0, 
            notificationIntent, 
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.navigation_notification_title))
                .setContentText(getString(R.string.navigation_notification_text))
                .setSmallIcon(R.drawable.ic_navigation)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    public NavigationState getNavigationState() {
        return navigationState;
    }

    public boolean isNavigationActive() {
        return navigationState.isNavigationActive();
    }

    @Override
    public void onDestroy() {
        
        if (navigationState.isNavigationActive()) {
            stopNavigation();
        }
        
        if (textToSpeechService != null) {
            textToSpeechService.destroy();
        }
        
        super.onDestroy();
    }
}