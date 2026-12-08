package com.screenpact.app;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class ScreenTimeSyncWorker extends Worker {
    private static final String WORK_NAME = "screenpact_usage_sync";
    private static final String IMMEDIATE_WORK_NAME = "screenpact_usage_sync_now";
    private static final String PREFS_NAME = "screenpact_collector";
    private static final String API_BASE_URL_KEY = "api_base_url";
    private static final String EMULATOR_API_BASE_URL = "http://10.0.2.2:8787";
    private static final String USB_API_BASE_URL = "http://127.0.0.1:8787";

    public ScreenTimeSyncWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    public static void schedule(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
            ScreenTimeSyncWorker.class,
            6,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        );
    }

    public static void syncNow(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(ScreenTimeSyncWorker.class)
            .setConstraints(constraints)
            .build();
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        );
    }

    @NonNull
    @Override
    public Result doWork() {
        SecureDeviceStore secureStore = new SecureDeviceStore(getApplicationContext());
        String deviceId = secureStore.getDeviceId();
        String deviceToken = secureStore.getDeviceToken();
        if (deviceId == null || deviceToken == null) return Result.success();
        if (!hasUsageStatsPermission()) return Result.success();

        try {
            JSONObject payload = buildTodayUsagePayload();
            payload.put("date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date()));
            request("POST", "/api/usage/sync", payload, deviceToken, deviceId);
            request("POST", "/api/devices/" + deviceId + "/sync-heartbeat", new JSONObject(), deviceToken, deviceId);
            return Result.success();
        } catch (IOException error) {
            return Result.retry();
        } catch (Exception error) {
            return Result.failure();
        }
    }

    private boolean hasUsageStatsPermission() {
        AppOpsManager appOps = (AppOpsManager) getApplicationContext().getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getApplicationContext().getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getApplicationContext().getPackageName());
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private JSONObject buildTodayUsagePayload() throws Exception {
        long now = System.currentTimeMillis();
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(now);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        long startOfDay = calendar.getTimeInMillis();
        ScreenTimeUsageCalculator.UsageSummary usage = ScreenTimeUsageCalculator.getTodayForegroundUsage(getApplicationContext(), startOfDay, now);
        Map<String, Long> appMs = usage.foregroundMsByPackage;

        List<Map.Entry<String, Long>> sorted = new ArrayList<>(appMs.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, Long>>() {
            @Override
            public int compare(Map.Entry<String, Long> e1, Map.Entry<String, Long> e2) {
                return e2.getValue().compareTo(e1.getValue());
            }
        });
        JSONArray apps = new JSONArray();
        for (int index = 0; index < Math.min(8, sorted.size()); index++) {
            Map.Entry<String, Long> entry = sorted.get(index);
            int minutes = (int) Math.round(entry.getValue() / 60000.0);
            if (minutes <= 0) continue;
            JSONObject row = new JSONObject();
            row.put("name", entry.getKey());
            row.put("icon", "📱");
            row.put("minutes", minutes);
            apps.put(row);
        }

        JSONObject topApp = apps.length() > 0 ? apps.getJSONObject(0) : new JSONObject()
            .put("name", "Unknown")
            .put("icon", "📱")
            .put("minutes", 0);
        JSONObject payload = new JSONObject();
        payload.put("totalMinutes", Math.min((int) Math.round(usage.totalForegroundMs / 60000.0), 1440));
        payload.put("topApp", topApp);
        payload.put("apps", apps);
        return payload;
    }

    private JSONObject emptyPayload() throws Exception {
        return new JSONObject()
            .put("totalMinutes", 0)
            .put("topApp", new JSONObject().put("name", "Unknown").put("icon", "📱").put("minutes", 0))
            .put("apps", new JSONArray());
    }

    private JSONObject request(String method, String path, JSONObject body, String token, String deviceId) throws Exception {
        SharedPreferences preferences = getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String configuredUrl = preferences.getString(API_BASE_URL_KEY, null);
        String baseUrl = configuredUrl == null || configuredUrl.trim().isEmpty() ? defaultApiBaseUrl() : configuredUrl.trim();
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("X-Device-Token", token);
        connection.setDoOutput(true);
        try (OutputStream output = connection.getOutputStream(); BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
            writer.write(body.toString());
        }

        int status = connection.getResponseCode();
        InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
        StringBuilder text = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) text.append(line);
            }
        }
        if (status >= 500) throw new IOException("Server returned " + status);
        if (status < 200 || status >= 300) throw new IllegalStateException("Request failed (" + status + ")");
        return text.length() > 0 ? new JSONObject(text.toString()) : new JSONObject();
    }

    private String defaultApiBaseUrl() {
        String fingerprint = Build.FINGERPRINT != null ? Build.FINGERPRINT : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        boolean emulator = fingerprint.startsWith("generic")
            || fingerprint.startsWith("unknown")
            || model.contains("google_sdk")
            || model.contains("Emulator")
            || model.contains("Android SDK built for");
        return emulator ? EMULATOR_API_BASE_URL : USB_API_BASE_URL;
    }
}
