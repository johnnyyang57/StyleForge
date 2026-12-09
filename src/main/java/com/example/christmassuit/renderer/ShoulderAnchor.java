package com.example.christmassuit.renderer;

import org.bukkit.configuration.file.FileConfiguration;
import org.joml.Vector3f;

/**
 * Fixed shoulder-local origin for the snowman accessory.
 *
 * Coordinates are relative to the existing player Passenger anchor and rotate
 * with the player's body yaw. This borrows the stable, body-local placement
 * concept of the vanilla parrot shoulder renderer without using the deprecated
 * shoulder-entity API (which only renders parrots on the client).
 */
public record ShoulderAnchor(double x, double y, double z) {
    public static final double DEFAULT_X = -0.43;
    public static final double DEFAULT_Y = -0.39;
    public static final double DEFAULT_Z = 0.13;

    public static ShoulderAnchor fromConfig(FileConfiguration config) {
        String path = "models.shoulder.anchor.position.";
        return new ShoulderAnchor(
            config.getDouble(path + "x", DEFAULT_X),
            config.getDouble(path + "y", DEFAULT_Y),
            config.getDouble(path + "z", DEFAULT_Z)
        );
    }

    public void addTo(Vector3f target) {
        target.add((float) x, (float) y, (float) z);
    }
}
