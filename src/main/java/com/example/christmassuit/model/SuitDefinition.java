package com.example.christmassuit.model;

import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.util.List;

public record SuitDefinition(
    String id,
    String displayName,
    String description,
    String crateId,
    File folder,
    FileConfiguration model,
    FileConfiguration particles,
    List<AccessoryDefinition> accessories
) { }
