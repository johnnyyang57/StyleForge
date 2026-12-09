package com.example.christmassuit.renderer;

import org.bukkit.Material;

public record ModelNode(
    Kind kind,
    Material material,
    double x, double y, double z,
    double sx, double sy, double sz,
    double rx, double ry, double rz
) {
    public enum Kind { BLOCK, ITEM }
}
