package com.example.christmassuit.shop;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public record CratePrize(
    String id,
    Type type,
    String displayName,
    Material icon,
    double probability,
    String accessoryId,
    double amount,
    double duplicateRefund,
    ItemStack rewardItem
) {
    public enum Type { ACCESSORY, ITEM, MONEY, NOTHING }
}
