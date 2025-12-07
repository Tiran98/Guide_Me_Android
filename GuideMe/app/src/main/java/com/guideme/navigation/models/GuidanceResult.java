package com.guideme.navigation.models;

/**
 * Result of segmentation-based navigation guidance
 */
public class GuidanceResult {
    private final PathState pathState;
    private final Direction direction;
    private final String baseMessage;
    private final int leftClearDistance;
    private final int centerClearDistance;
    private final int rightClearDistance;

    public GuidanceResult(PathState pathState, Direction direction, String baseMessage,
                          int leftClearDistance, int centerClearDistance, int rightClearDistance) {
        this.pathState = pathState;
        this.direction = direction;
        this.baseMessage = baseMessage;
        this.leftClearDistance = leftClearDistance;
        this.centerClearDistance = centerClearDistance;
        this.rightClearDistance = rightClearDistance;
    }

    public PathState getPathState() {
        return pathState;
    }

    public Direction getDirection() {
        return direction;
    }

    public String getBaseMessage() {
        return baseMessage;
    }

    public int getLeftClearDistance() {
        return leftClearDistance;
    }

    public int getCenterClearDistance() {
        return centerClearDistance;
    }

    public int getRightClearDistance() {
        return rightClearDistance;
    }

    @Override
    public String toString() {
        return String.format("GuidanceResult{state=%s, dir=%s, msg='%s', L=%d, C=%d, R=%d}",
                pathState, direction, baseMessage, leftClearDistance, centerClearDistance, rightClearDistance);
    }
}
