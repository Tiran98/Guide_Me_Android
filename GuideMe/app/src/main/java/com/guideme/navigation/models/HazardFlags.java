package com.guideme.navigation.models;

/**
 * Phase 2: Hazard detection flags from YOLO
 * 
 * Represents detected hazards (dogs, vehicles) in different zones:
 * - NEAR zone: Bottom section of frame (close to user)
 * - FAR zone: Mid section of frame (further away)
 * 
 * Vehicle types: Car, Bicycle, Motorcycle
 */
public class HazardFlags {
    private final boolean dogNear;
    private final boolean dogFar;
    
    private final boolean carNear;
    private final boolean carFar;
    private final boolean bicycleNear;
    private final boolean bicycleFar;
    private final boolean motorcycleNear;
    private final boolean motorcycleFar;

    public HazardFlags(boolean dogNear, boolean dogFar,
                      boolean carNear, boolean carFar,
                      boolean bicycleNear, boolean bicycleFar,
                      boolean motorcycleNear, boolean motorcycleFar) {
        this.dogNear = dogNear;
        this.dogFar = dogFar;
        this.carNear = carNear;
        this.carFar = carFar;
        this.bicycleNear = bicycleNear;
        this.bicycleFar = bicycleFar;
        this.motorcycleNear = motorcycleNear;
        this.motorcycleFar = motorcycleFar;
    }

    public boolean isDogNear() {
        return dogNear;
    }

    public boolean isDogFar() {
        return dogFar;
    }

    public boolean isCarNear() {
        return carNear;
    }

    public boolean isCarFar() {
        return carFar;
    }

    public boolean isBicycleNear() {
        return bicycleNear;
    }

    public boolean isBicycleFar() {
        return bicycleFar;
    }

    public boolean isMotorcycleNear() {
        return motorcycleNear;
    }

    public boolean isMotorcycleFar() {
        return motorcycleFar;
    }

    public boolean hasAnyVehicleNear() {
        return carNear || bicycleNear || motorcycleNear;
    }

    public boolean hasAnyVehicleFar() {
        return carFar || bicycleFar || motorcycleFar;
    }
    
    public boolean isVehicleNear() {
        return hasAnyVehicleNear();
    }
    
    public boolean isVehicleFar() {
        return hasAnyVehicleFar();
    }

    public boolean hasAnyHazard() {
        return dogNear || dogFar || hasAnyVehicleNear() || hasAnyVehicleFar();
    }

    public boolean hasNearHazard() {
        return dogNear || hasAnyVehicleNear();
    }

    public boolean hasFarHazard() {
        return dogFar || hasAnyVehicleFar();
    }

    /**
     * Get the specific vehicle type name for near hazards
     * Returns null if no vehicle near
     */
    public String getNearVehicleType() {
        if (carNear) return "car";
        if (bicycleNear) return "bicycle";
        if (motorcycleNear) return "motorcycle";
        return null;
    }

    /**
     * Get the specific vehicle type name for far hazards
     * Returns null if no vehicle far
     */
    public String getFarVehicleType() {
        if (carFar) return "car";
        if (bicycleFar) return "bicycle";
        if (motorcycleFar) return "motorcycle";
        return null;
    }

    @Override
    public String toString() {
        return String.format("HazardFlags{dogNear=%s, dogFar=%s, carNear=%s, carFar=%s, " +
                        "bicycleNear=%s, bicycleFar=%s, motorcycleNear=%s, motorcycleFar=%s}",
                dogNear, dogFar, carNear, carFar, bicycleNear, bicycleFar, 
                motorcycleNear, motorcycleFar);
    }

    /**
     * Create empty hazard flags (no hazards detected)
     */
    public static HazardFlags empty() {
        return new HazardFlags(false, false, false, false, 
                              false, false, false, false);
    }
}
