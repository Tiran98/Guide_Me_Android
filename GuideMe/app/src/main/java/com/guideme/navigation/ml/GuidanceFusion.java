package com.guideme.navigation.ml;

import com.guideme.navigation.models.Direction;
import com.guideme.navigation.models.GuidanceResult;
import com.guideme.navigation.models.HazardFlags;
import com.guideme.navigation.models.PathState;

/**
 * Phase 3: Fusion of segmentation-based navigation with YOLO hazard detection
 * 
 * Combines GuidanceResult (from segmentation) and HazardFlags (from YOLO)
 * to produce enhanced guidance messages that include hazard information.
 * 
 * Rules:
 * 1. If path is BLOCKED_NEAR with direction (LEFT/RIGHT):
 *    - Hazard present → "Dog/Vehicle ahead, move slightly left/right"
 *    - No hazard → use base navigation message
 * 
 * 2. If path is BLOCKED_NEAR with no direction (NONE):
 *    - Hazard present → "Dog/Vehicle ahead on the path, slow down"
 *    - No hazard → "Sidewalk blocked ahead, slow down"
 * 
 * 3. If path is CLEAR:
 *    - Hazard present → "Dog/Vehicle ahead, be cautious"
 *    - No hazard → use base navigation message (usually "Keep straight")
 */
public class GuidanceFusion {
    
    /**
     * Fuse navigation guidance with hazard detection
     * 
     * @param navigation GuidanceResult from segmentation navigator
     * @param hazards HazardFlags from YOLO detector
     * @return Enhanced guidance message combining both inputs
     */
    public static String fuse(GuidanceResult navigation, HazardFlags hazards) {
        if (navigation == null) {
            return "Navigation unavailable";
        }
        
        // If no hazard detector or no hazards, use base message
        if (hazards == null || !hazards.hasAnyHazard()) {
            return navigation.getBaseMessage();
        }
        
        PathState pathState = navigation.getPathState();
        Direction direction = navigation.getDirection();
        
        // Get specific hazard description
        String hazardType = getHazardDescription(hazards);
        if (hazardType == null) {
            return navigation.getBaseMessage();
        }
        
        boolean hasNearHazard = hazards.hasNearHazard();
        boolean hasDog = hazards.isDogNear() || hazards.isDogFar();
        boolean hasVehicle = hazards.hasAnyVehicleNear() || hazards.hasAnyVehicleFar();
        
        // ========== CASE 1: PATH BLOCKED NEAR ==========
        if (pathState == PathState.BLOCKED_NEAR) {
            
            // Sub-case 1A: Blocked with directional guidance (LEFT/RIGHT)
            if (direction == Direction.LEFT || direction == Direction.RIGHT) {
                if (hasNearHazard) {
                    // Hazard present + direction available
                    String directionText = direction == Direction.LEFT ? "left" : "right";
                    return String.format("%s ahead, move slightly %s", hazardType, directionText);
                } else {
                    // No near hazard, use base navigation
                    return navigation.getBaseMessage();
                }
            }
            
            // Sub-case 1B: Blocked with no direction (NONE/CENTER)
            else {
                if (hasDog || hasVehicle) {
                    // Hazard on blocked path
                    return String.format("%s ahead on the path, slow down", hazardType);
                } else {
                    // No hazard, just blocked
                    return "Sidewalk blocked ahead, slow down";
                }
            }
        }
        
        // ========== CASE 2: PATH CLEAR ==========
        else if (pathState == PathState.CLEAR) {
            if (hasDog || hasVehicle) {
                // Hazard detected but path is clear
                return String.format("%s ahead, be cautious", hazardType);
            } else {
                // No hazard, path clear
                return navigation.getBaseMessage();
            }
        }
        
        // ========== DEFAULT: Use base message ==========
        return navigation.getBaseMessage();
    }
    
    /**
     * Get specific hazard description based on detected hazards
     * Prioritizes multiple hazards, then specific vehicle types
     */
    private static String getHazardDescription(HazardFlags hazards) {
        boolean hasDog = hazards.isDogNear() || hazards.isDogFar();
        boolean hasVehicle = hazards.hasAnyVehicleNear() || hazards.hasAnyVehicleFar();
        
        // Multiple hazard types
        if (hasDog && hasVehicle) {
            String vehicleType = getVehicleType(hazards);
            return String.format("Dog and %s", vehicleType);
        }
        
        // Single hazard type
        if (hasDog) {
            return "Dog";
        }
        
        if (hasVehicle) {
            return getVehicleType(hazards);
        }
        
        return null;
    }
    
    /**
     * Get specific vehicle type description
     * Checks near zone first, then far zone
     */
    private static String getVehicleType(HazardFlags hazards) {
        // Check near zone first
        String nearType = hazards.getNearVehicleType();
        if (nearType != null) {
            return capitalize(nearType);
        }
        
        // Check far zone
        String farType = hazards.getFarVehicleType();
        if (farType != null) {
            return capitalize(farType);
        }
        
        return "Vehicle"; // Fallback
    }
    
    /**
     * Capitalize first letter of string
     */
    private static String capitalize(String str) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        return str.substring(0, 1).toUpperCase() + str.substring(1);
    }
    
    /**
     * Get a detailed debug string showing the fusion decision
     * Useful for logging and debugging
     */
    public static String getFusionDebugInfo(GuidanceResult navigation, HazardFlags hazards) {
        if (navigation == null) {
            return "Navigation: null";
        }
        
        StringBuilder sb = new StringBuilder();
        sb.append("=== FUSION DEBUG ===\n");
        sb.append(String.format("Path: %s, Direction: %s\n", 
            navigation.getPathState(), navigation.getDirection()));
        sb.append(String.format("Base message: %s\n", navigation.getBaseMessage()));
        
        if (hazards != null) {
            sb.append(String.format("Hazards: %s\n", hazards.toString()));
            sb.append(String.format("Has hazard: %s\n", hazards.hasAnyHazard()));
            
            String hazardDesc = getHazardDescription(hazards);
            if (hazardDesc != null) {
                sb.append(String.format("Hazard type: %s\n", hazardDesc));
            }
        } else {
            sb.append("Hazards: null\n");
        }
        
        String fusedMessage = fuse(navigation, hazards);
        sb.append(String.format("Fused message: %s\n", fusedMessage));
        sb.append("===================");
        
        return sb.toString();
    }
}
