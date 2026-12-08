package com.screenpact.app;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class ScreenTimeUsageCalculator {
    static final class UsageSummary {
        final Map<String, Long> foregroundMsByPackage;
        final long totalForegroundMs;

        UsageSummary(Map<String, Long> foregroundMsByPackage, long totalForegroundMs) {
            this.foregroundMsByPackage = foregroundMsByPackage;
            this.totalForegroundMs = totalForegroundMs;
        }
    }

    private ScreenTimeUsageCalculator() {}

    static UsageSummary getTodayForegroundUsage(Context context, long startOfDay, long now) {
        UsageStatsManager manager = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        Map<String, Long> usageByPackage = new HashMap<>();
        if (manager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return new UsageSummary(usageByPackage, 0L);

        String launcherPackage = getLauncherPackageName(context);
        UsageEvents events = manager.queryEvents(Math.max(0L, startOfDay - 24L * 60L * 60L * 1000L), now);
        if (events == null) return new UsageSummary(usageByPackage, 0L);

        Map<String, Set<String>> activeActivitiesByPackage = new HashMap<>();
        Map<String, Long> packageStarts = new HashMap<>();
        UsageEvents.Event event = new UsageEvents.Event();
        long totalForegroundMs = 0L;
        long unionStart = startOfDay;
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            int eventType = event.getEventType();
            String packageName = event.getPackageName();
            if (packageName == null || packageName.trim().isEmpty()) continue;

            boolean resumed = eventType == UsageEvents.Event.ACTIVITY_RESUMED
                || eventType == UsageEvents.Event.MOVE_TO_FOREGROUND;
            boolean paused = eventType == UsageEvents.Event.ACTIVITY_PAUSED
                || eventType == UsageEvents.Event.MOVE_TO_BACKGROUND;
            if (!resumed && !paused) continue;

            String className = event.getClassName();
            String activityKey = packageName + ":" + (className == null ? "" : className);
            long eventTime = event.getTimeStamp();

            if (resumed) {
                if (!packageName.equals(launcherPackage)) {
                    Set<String> activeKeys = activeActivitiesByPackage.get(packageName);
                    if (activeKeys == null) {
                        activeKeys = new HashSet<>();
                        activeActivitiesByPackage.put(packageName, activeKeys);
                    }
                    boolean wasPackageInactive = activeKeys.isEmpty();
                    if (activeKeys.add(activityKey) && wasPackageInactive) {
                        packageStarts.put(packageName, Math.max(eventTime, startOfDay));
                        if (activeActivitiesByPackage.size() == 1) unionStart = Math.max(eventTime, startOfDay);
                    }
                }
                continue;
            }

            Set<String> activeKeys = activeActivitiesByPackage.get(packageName);
            if (activeKeys != null && !activeKeys.isEmpty()) {
                if (!activeKeys.remove(activityKey)) activeKeys.remove(activeKeys.iterator().next());
                if (activeKeys.isEmpty()) {
                    activeActivitiesByPackage.remove(packageName);
                    Long packageStart = packageStarts.remove(packageName);
                    if (packageStart != null && eventTime > packageStart) {
                        usageByPackage.put(packageName, usageByPackage.getOrDefault(packageName, 0L) + eventTime - packageStart);
                    }
                }

                if (activeActivitiesByPackage.isEmpty() && eventTime > unionStart) totalForegroundMs += eventTime - unionStart;
            }
        }

        for (Map.Entry<String, Long> packageStart : packageStarts.entrySet()) {
            if (now > packageStart.getValue()) {
                usageByPackage.put(packageStart.getKey(), usageByPackage.getOrDefault(packageStart.getKey(), 0L) + now - packageStart.getValue());
            }
        }
        if (!activeActivitiesByPackage.isEmpty() && now > unionStart) totalForegroundMs += now - unionStart;

        return new UsageSummary(usageByPackage, totalForegroundMs);
    }

    static String getLauncherPackageName(Context context) {
        Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolved = context.getPackageManager().resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
        return resolved != null && resolved.activityInfo != null ? resolved.activityInfo.packageName : null;
    }
}