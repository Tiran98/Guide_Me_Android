package com.guideme.navigation.models;

/**
 * Represents the state of the path ahead based on segmentation analysis
 */
public enum PathState {
    /**
     * Path is clear and safe to walk
     */
    CLEAR,
    
    /**
     * Obstacle or blockage detected nearby
     */
    BLOCKED_NEAR
}
