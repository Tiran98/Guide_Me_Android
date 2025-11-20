package com.guideme.navigation.models;

/**
 * Model class representing navigation session state
 */
public class NavigationState {
    public enum State {
        IDLE,
        STARTING,
        ACTIVE,
        STOPPING,
        ERROR
    }

    private State currentState;
    private long sessionStartTime;
    private boolean cameraActive;
    private boolean obstacleDetectionActive;
    private String lastGuidanceMessage;
    private long lastObstacleDetectionTime;

    public NavigationState() {
        this.currentState = State.IDLE;
        this.cameraActive = false;
        this.obstacleDetectionActive = false;
    }

    // Getters and setters
    public State getCurrentState() {
        return currentState;
    }

    public void setCurrentState(State currentState) {
        this.currentState = currentState;
        if (currentState == State.ACTIVE && sessionStartTime == 0) {
            sessionStartTime = System.currentTimeMillis();
        } else if (currentState == State.IDLE) {
            sessionStartTime = 0;
        }
    }

    public long getSessionStartTime() {
        return sessionStartTime;
    }

    public void setSessionStartTime(long sessionStartTime) {
        this.sessionStartTime = sessionStartTime;
    }

    public boolean isCameraActive() {
        return cameraActive;
    }

    public void setCameraActive(boolean cameraActive) {
        this.cameraActive = cameraActive;
    }

    public boolean isObstacleDetectionActive() {
        return obstacleDetectionActive;
    }

    public void setObstacleDetectionActive(boolean obstacleDetectionActive) {
        this.obstacleDetectionActive = obstacleDetectionActive;
    }

    public String getLastGuidanceMessage() {
        return lastGuidanceMessage;
    }

    public void setLastGuidanceMessage(String lastGuidanceMessage) {
        this.lastGuidanceMessage = lastGuidanceMessage;
    }

    public long getLastObstacleDetectionTime() {
        return lastObstacleDetectionTime;
    }

    public void setLastObstacleDetectionTime(long lastObstacleDetectionTime) {
        this.lastObstacleDetectionTime = lastObstacleDetectionTime;
    }

    public boolean isNavigationActive() {
        return currentState == State.ACTIVE;
    }

    public long getSessionDuration() {
        if (sessionStartTime > 0) {
            return System.currentTimeMillis() - sessionStartTime;
        }
        return 0;
    }
}