package com.example.christmassuit.shop;

import java.util.List;

/** Immutable settings and prizes for one suit's crate. */
public record CrateDefinition(
    String suitId,
    String displayName,
    String iconName,
    double price,
    double duplicateRefundDefault,
    int animationDurationTicks,
    int animationIntervalTicks,
    String animationStyle,
    List<Integer> rollingSlots,
    List<CratePrize> prizes,
    boolean scheduleEnabled,
    long startAtMillis,
    long endAtMillis,
    boolean archived,
    long archivedAtMillis,
    boolean animationSoundsEnabled,
    String animationTickSound,
    String animationRewardSound,
    String animationMissSound,
    float animationSoundVolume,
    float animationSoundPitch
) {
    /** End time is exclusive; zero start/end means an open boundary. */
    public boolean isAvailableAt(long nowMillis) {
        if (archived) return false;
        if (!scheduleEnabled) return true;
        return (startAtMillis <= 0 || nowMillis >= startAtMillis)
            && (endAtMillis <= 0 || nowMillis < endAtMillis);
    }

    public boolean hasExpired(long nowMillis) {
        return scheduleEnabled && endAtMillis > 0 && nowMillis >= endAtMillis;
    }
}
