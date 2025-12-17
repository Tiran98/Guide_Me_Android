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
import android.util.Log;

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
    private static final String TAG = "NavigationService";
    private static final String CHANNEL_ID = "navigation_channel";
    private static final int NOTIFICATION_ID = 1;

    private final IBinder binder = new NavigationBinder();
    private NavigationState navigationState;
    private TextToSpeechService textToSpeechService;
    private VibrationUtils vibrationUtils;
    private NavigationServiceListener serviceListener;

    // Obstacle detection simulation variables
    private android.os.Handler obstacleDetectionHandler;
    private Runnable obstacleDetectionRunnable;
    private static final long OBSTACLE_CHECK_INTERVAL = 2000; // 2 seconds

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
        Log.d(TAG, "NavigationService created");
        
        navigationState = new NavigationState();
        textToSpeechService = new TextToSpeechService(this);
        vibrationUtils = new VibrationUtils(this);
        obstacleDetectionHandler = new android.os.Handler(getMainLooper());
        
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "NavigationService started");
        return START_STICKY; // Restart if killed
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
            Log.w(TAG, "Navigation already active");
            return;
        }

        Log.d(TAG, "Starting navigation");
        navigationState.setCurrentState(NavigationState.State.STARTING);
        
        try {
            // Start foreground service
            startForeground(NOTIFICATION_ID, createNotification());
            Log.d(TAG, "Foreground service started successfully");
            
            // Initialize camera and obstacle detection
            navigationState.setCameraActive(true);
            navigationState.setObstacleDetectionActive(true);
            navigationState.setCurrentState(NavigationState.State.ACTIVE);
            
            // Start obstacle detection simulation
            startObstacleDetection();
            
            // Provide initial guidance
            textToSpeechService.speakNavigationStarted();
            vibrationUtils.vibrateForNavigationStart();
            
            // Notify listener
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(navigationState.getCurrentState());
            }
            
        } catch (SecurityException e) {
            Log.e(TAG, "Security exception starting foreground service - missing FOREGROUND_SERVICE permission", e);
            
            // Set error state
            navigationState.setCurrentState(NavigationState.State.ERROR);
            
            // Notify listener of error
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(NavigationState.State.ERROR);
            }
            
            // Continue without foreground service (basic navigation mode)
            Log.w(TAG, "Continuing navigation without foreground service");
            try {
                navigationState.setCameraActive(true);
                navigationState.setObstacleDetectionActive(true);
                navigationState.setCurrentState(NavigationState.State.ACTIVE);
                
                startObstacleDetection();
                textToSpeechService.speak("Navigation started in basic mode");
                
                if (serviceListener != null) {
                    serviceListener.onNavigationStateChanged(NavigationState.State.ACTIVE);
                }
            } catch (Exception fallbackError) {
                Log.e(TAG, "Failed to start navigation even in basic mode", fallbackError);
                navigationState.setCurrentState(NavigationState.State.ERROR);
            }
            
        } catch (Exception e) {
            Log.e(TAG, "Unexpected error starting navigation", e);
            navigationState.setCurrentState(NavigationState.State.ERROR);
            
            if (serviceListener != null) {
                serviceListener.onNavigationStateChanged(NavigationState.State.ERROR);
            }
        }
        
        Log.d(TAG, "Navigation started successfully");
    }

    public void stopNavigation() {
        if (navigationState.getCurrentState() == NavigationState.State.IDLE) {
            Log.w(TAG, "Navigation not active");
            return;
        }

        Log.d(TAG, "Stopping navigation");
        navigationState.setCurrentState(NavigationState.State.STOPPING);
        
        // Stop obstacle detection
        stopObstacleDetection();
        
        // Stop camera and detection
        navigationState.setCameraActive(false);
        navigationState.setObstacleDetectionActive(false);
        navigationState.setCurrentState(NavigationState.State.IDLE);
        
        // Provide feedback
        textToSpeechService.speakNavigationStopped();
        vibrationUtils.vibrateForNavigationStop();
        
        // Stop foreground service
        stopForeground(true);
        
        // Notify listener
        if (serviceListener != null) {
            serviceListener.onNavigationStateChanged(navigationState.getCurrentState());
        }
        
        Log.d(TAG, "Navigation stopped successfully");
    }

    private void startObstacleDetection() {
        obstacleDetectionRunnable = new Runnable() {
            @Override
            public void run() {
                if (navigationState.isNavigationActive()) {
                    // Simulate obstacle detection (replace with actual ML model integration)
                    simulateObstacleDetection();
                    
                    // Schedule next check
                    obstacleDetectionHandler.postDelayed(this, OBSTACLE_CHECK_INTERVAL);
                }
            }
        };
        
        obstacleDetectionHandler.post(obstacleDetectionRunnable);
    }

    private void stopObstacleDetection() {
        if (obstacleDetectionHandler != null && obstacleDetectionRunnable != null) {
            obstacleDetectionHandler.removeCallbacks(obstacleDetectionRunnable);
        }
    }

    private void simulateObstacleDetection() {
        // This is a simulation - replace with actual ML model integration
        // Random obstacle detection for demonstration
        boolean hasObstacle = Math.random() < 0.3; // 30% chance of obstacle
        
        if (hasObstacle) {
            ObstacleDetectionResult result = new ObstacleDetectionResult(
                true, 
                "General Obstacle", 
                0.85f
            );
            
            handleObstacleDetection(result);
        } else {
            // Random sidewalk deviation detection
            boolean sidewalkDeviation = Math.random() < 0.2; // 20% chance
            if (sidewalkDeviation) {
                handleSidewalkDeviation();
            }
        }
    }

    private void handleObstacleDetection(ObstacleDetectionResult result) {
        Log.d(TAG, "Obstacle detected: " + result.getObstacleType());
        
        // Update navigation state
        navigationState.setLastObstacleDetectionTime(System.currentTimeMillis());
        
        // Provide immediate feedback
        // textToSpeechService.speakObstacleDetected();
        // vibrationUtils.vibrateForObstacle();
        
        // Notify listener
        if (serviceListener != null) {
            serviceListener.onObstacleDetected(result);
            serviceListener.onGuidanceMessageGenerated("Obstacle detected ahead");
        }
    }

    public void handleSidewalkDeviation() {
        handleSidewalkDeviation(null);
    }

    public void handleSidewalkDeviation(String directionMessage) {
        Log.d(TAG, "Sidewalk deviation detected: " + directionMessage);
        
        // Provide guidance with direction
        if (directionMessage != null && !directionMessage.isEmpty()) {
            textToSpeechService.speakSidewalkDeviation(directionMessage);
        } else {
            textToSpeechService.speakSidewalkDeviation();
        }
        vibrationUtils.vibrateForSidewalkDeviation();
        
        // Notify listener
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
            channel.setSound(null, null); // No sound for accessibility
            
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
                .setSmallIcon(R.drawable.ic_navigation) // You'll need to add this icon
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setSilent(true) // No sound for accessibility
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
        Log.d(TAG, "NavigationService destroyed");
        
        if (navigationState.isNavigationActive()) {
            stopNavigation();
        }
        
        if (textToSpeechService != null) {
            textToSpeechService.destroy();
        }
        
        stopObstacleDetection();
        
        super.onDestroy();
    }
}