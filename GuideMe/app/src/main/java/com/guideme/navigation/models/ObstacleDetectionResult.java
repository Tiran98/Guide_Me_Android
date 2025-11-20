package com.guideme.navigation.models;

/**
 * Model class representing obstacle detection results
 */
public class ObstacleDetectionResult {
    private boolean hasObstacle;
    private String obstacleType;
    private float confidence;
    private BoundingBox boundingBox;
    private long timestamp;

    public ObstacleDetectionResult() {
        this.timestamp = System.currentTimeMillis();
    }

    public ObstacleDetectionResult(boolean hasObstacle, String obstacleType, float confidence) {
        this.hasObstacle = hasObstacle;
        this.obstacleType = obstacleType;
        this.confidence = confidence;
        this.timestamp = System.currentTimeMillis();
    }

    // Getters and setters
    public boolean hasObstacle() {
        return hasObstacle;
    }

    public void setHasObstacle(boolean hasObstacle) {
        this.hasObstacle = hasObstacle;
    }

    public String getObstacleType() {
        return obstacleType;
    }

    public void setObstacleType(String obstacleType) {
        this.obstacleType = obstacleType;
    }

    public float getConfidence() {
        return confidence;
    }

    public void setConfidence(float confidence) {
        this.confidence = confidence;
    }

    public BoundingBox getBoundingBox() {
        return boundingBox;
    }

    public void setBoundingBox(BoundingBox boundingBox) {
        this.boundingBox = boundingBox;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    /**
     * Inner class representing bounding box coordinates for obstacles
     */
    public static class BoundingBox {
        private float left;
        private float top;
        private float right;
        private float bottom;

        public BoundingBox(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        // Getters and setters
        public float getLeft() { return left; }
        public void setLeft(float left) { this.left = left; }

        public float getTop() { return top; }
        public void setTop(float top) { this.top = top; }

        public float getRight() { return right; }
        public void setRight(float right) { this.right = right; }

        public float getBottom() { return bottom; }
        public void setBottom(float bottom) { this.bottom = bottom; }
    }
}