package com.example.christmassuit.renderer;

public record PartAdjustment(
    double x, double y, double z,
    double rx, double ry, double rz,
    double sx, double sy, double sz
) {
    public static PartAdjustment identity() {
        return new PartAdjustment(0, 0, 0, 0, 0, 0, 1, 1, 1);
    }
}
