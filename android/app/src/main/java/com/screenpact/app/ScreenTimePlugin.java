package com.screenpact.app;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

import androidx.annotation.NonNull;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONException;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@CapacitorPlugin(name = "ScreenTime")
public class ScreenTimePlugin extends Plugin {

    private static final String PREFS_NAME = "screenpact_collector";
    private static final String KEY_API_BASE_URL = "api_base_url";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_DEVICE_TOKEN = "device_token";
    private static final String KEY_PENDING_SYNC = "pending_sync";
    private static final String KEY_PENDING_SYNC_ATTEMPTS = "pending_sync_attempts";
    private static final String KEY_PENDING_SYNC_RETRY_AT = "pending_sync_retry_at";
    private static final String EMULATOR_API_BASE_URL = "http://10.0.2.2:8787";
    private static final String USB_API_BASE_URL = "http://127.0.0.1:8787";

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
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

    private String apiBaseUrl() {
        String value = prefs().getString(KEY_API_BASE_URL, defaultApiBaseUrl());
        if (value == null || value.trim().isEmpty()) return defaultApiBaseUrl();
        return value.trim();
    }

    private SecureDeviceStore secureDeviceStore() {
        return new SecureDeviceStore(getContext());
    }

    private String getDeviceId() {
        return secureDeviceStore().getDeviceId();
    }

    private String getDeviceToken() {
        return secureDeviceStore().getDeviceToken();
    }

    private void setApiBaseUrlInternal(@NonNull String apiBaseUrl) {
        prefs().edit().putString(KEY_API_BASE_URL, apiBaseUrl).apply();
    }

    private void setPairingInternal(@NonNull String deviceId, @NonNull String deviceToken) {
        secureDeviceStore().setPairing(deviceId, deviceToken);
    }

    private void clearPairingInternal() {
        secureDeviceStore().clearPairing();
    }

    private void clearPendingSync() {
        prefs().edit()
            .remove(KEY_PENDING_SYNC)
            .remove(KEY_PENDING_SYNC_ATTEMPTS)
            .remove(KEY_PENDING_SYNC_RETRY_AT)
            .apply();
    }

    private long retryDelayMs(int attempts) {
        long delay = 60_000L * (1L << Math.min(attempts, 5));
        return Math.min(delay, 60L * 60L * 1000L);
    }

    private boolean isRetryableSyncFailure(Exception error) {
        if (error instanceof IOException) return true;
        String message = error.getMessage();
        if (message == null) return false;
        return message.contains("(408)")
            || message.contains("(429)")
            || message.contains("(500)")
            || message.contains("(502)")
            || message.contains("(503)")
            || message.contains("(504)");
    }

    private long queuePendingSync(JSONObject payload, int attempts) {
        long retryAt = System.currentTimeMillis() + retryDelayMs(attempts);
        prefs().edit()
            .putString(KEY_PENDING_SYNC, payload.toString())
            .putInt(KEY_PENDING_SYNC_ATTEMPTS, attempts)
            .putLong(KEY_PENDING_SYNC_RETRY_AT, retryAt)
            .apply();
        return retryAt;
    }

    private boolean hasUsageStatsPermission() {
        Context context = getContext();
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;

        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        }

        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private JSONObject doRequest(String method, String path, JSONObject body, boolean useDeviceToken) throws Exception {
        URL url = new URL(apiBaseUrl() + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");

        if (useDeviceToken) {
            String token = getDeviceToken();
            if (token == null || token.isEmpty()) {
                throw new IllegalStateException("Device token is missing. Pair this device first.");
            }
            connection.setRequestProperty("X-Device-Token", token);
        }

        if (body != null) {
            connection.setDoOutput(true);
            try (OutputStream os = connection.getOutputStream();
                 BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8))) {
                writer.write(body.toString());
                writer.flush();
            }
        }

        int status = connection.getResponseCode();
        InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
        StringBuilder text = new StringBuilder();

        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    text.append(line);
                }
            }
        }

        JSONObject response = text.length() > 0 ? new JSONObject(text.toString()) : new JSONObject();
        response.put("httpStatus", status);

        if (status < 200 || status >= 300) {
            String error = response.optString("error", "Request failed");
            throw new IllegalStateException(error + " (" + status + ")");
        }

        return response;
    }

    private long startOfTodayMillis() {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTimeInMillis(System.currentTimeMillis());
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
        calendar.set(java.util.Calendar.MINUTE, 0);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private JSONObject buildTodayUsagePayload() throws JSONException {
        long startOfDay = startOfTodayMillis();
        long now = System.currentTimeMillis();
        ScreenTimeUsageCalculator.UsageSummary usage = ScreenTimeUsageCalculator.getTodayForegroundUsage(getContext(), startOfDay, now);
        Map<String, Long> appMs = usage.foregroundMsByPackage;

        List<Map.Entry<String, Long>> sorted = new ArrayList<>(appMs.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, Long>>() {
            @Override
            public int compare(Map.Entry<String, Long> e1, Map.Entry<String, Long> e2) {
                return e2.getValue().compareTo(e1.getValue());
            }
        });

        JSONArray apps = new JSONArray();
        int limit = Math.min(8, sorted.size());

        for (int i = 0; i < limit; i++) {
            Map.Entry<String, Long> entry = sorted.get(i);
            int minutes = (int) Math.round(entry.getValue() / 60000.0);
            if (minutes <= 0) continue;
            JSONObject row = new JSONObject();
            row.put("name", entry.getKey());
            row.put("icon", "📱");
            row.put("minutes", minutes);
            apps.put(row);
        }

        int totalMinutes = Math.min((int) Math.round(usage.totalForegroundMs / 60000.0), 1440);

        JSONObject topApp = new JSONObject();
        if (apps.length() > 0) {
            JSONObject first = apps.getJSONObject(0);
            topApp.put("name", first.optString("name", "Unknown"));
            topApp.put("icon", first.optString("icon", "📱"));
            topApp.put("minutes", first.optInt("minutes", 0));
        } else {
            topApp.put("name", "Unknown");
            topApp.put("icon", "📱");
            topApp.put("minutes", 0);
        }

        JSONObject payload = new JSONObject();
        payload.put("totalMinutes", totalMinutes);
        payload.put("topApp", topApp);
        payload.put("apps", apps);
        return payload;
    }

    @PluginMethod
    public void setApiBaseUrl(PluginCall call) {
        String apiBaseUrl = call.getString("apiBaseUrl");
        if (apiBaseUrl == null || apiBaseUrl.trim().isEmpty()) {
            call.reject("apiBaseUrl is required");
            return;
        }

        setApiBaseUrlInternal(apiBaseUrl.trim());

        JSObject result = new JSObject();
        result.put("apiBaseUrl", apiBaseUrl.trim());
        call.resolve(result);
    }

    @PluginMethod
    public void getCollectorState(PluginCall call) {
        JSObject result = new JSObject();
        result.put("apiBaseUrl", apiBaseUrl());
        result.put("deviceId", getDeviceId());
        result.put("isPaired", getDeviceToken() != null);
        result.put("hasUsageAccess", hasUsageStatsPermission());
        result.put("hasPendingSync", prefs().contains(KEY_PENDING_SYNC));
        result.put("pendingSyncRetryAt", prefs().getLong(KEY_PENDING_SYNC_RETRY_AT, 0L));
        call.resolve(result);
    }

    @PluginMethod
    public void clearPairing(PluginCall call) {
        clearPairingInternal();
        JSObject result = new JSObject();
        result.put("ok", true);
        call.resolve(result);
    }

    @PluginMethod
    public void storePairingCredentials(PluginCall call) {
        String deviceId = call.getString("deviceId", "").trim();
        String deviceToken = call.getString("deviceToken", "").trim();
        if (deviceId.isEmpty() || deviceToken.isEmpty()) {
            call.reject("deviceId and deviceToken are required");
            return;
        }

        setPairingInternal(deviceId, deviceToken);
        ScreenTimeSyncWorker.schedule(getContext());
        JSObject result = new JSObject();
        result.put("paired", true);
        call.resolve(result);
    }

    @PluginMethod
    public void checkUsageAccess(PluginCall call) {
        JSObject result = new JSObject();
        result.put("granted", hasUsageStatsPermission());
        call.resolve(result);
    }

    @PluginMethod
    public void openUsageAccessSettings(PluginCall call) {
        Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(intent);

        JSObject result = new JSObject();
        result.put("opened", true);
        call.resolve(result);
    }

    @PluginMethod
    public void consumePairingCode(PluginCall call) {
        String code = call.getString("code", "").trim();
        String name = call.getString("name", Build.MODEL != null ? Build.MODEL : "Android device");
        String platform = call.getString("platform", "android");

        if (code.isEmpty()) {
            call.reject("code is required");
            return;
        }

        try {
            JSONObject body = new JSONObject();
            body.put("code", code.toUpperCase(Locale.US));
            body.put("name", name);
            body.put("platform", platform);

            JSONObject response = doRequest("POST", "/api/devices/pairing/consume", body, false);
            JSONObject device = response.optJSONObject("device");
            String token = response.optString("deviceToken", "");
            String deviceId = device != null ? String.valueOf(device.opt("id")) : null;

            if (token.isEmpty() || deviceId == null) {
                call.reject("Pairing response missing device token or device id");
                return;
            }

            setPairingInternal(deviceId, token);
            ScreenTimeSyncWorker.schedule(getContext());

            JSObject result = new JSObject();
            result.put("deviceId", deviceId);
            result.put("paired", true);
            call.resolve(result);
        } catch (Exception ex) {
            call.reject(ex.getMessage());
        }
    }

    @PluginMethod
    public void updatePermissionStatus(PluginCall call) {
        String status = call.getString("status", "").trim().toLowerCase(Locale.US);
        String deviceId = getDeviceId();

        if (deviceId == null || deviceId.isEmpty()) {
            call.reject("Device is not paired");
            return;
        }

        if (!(status.equals("unknown") || status.equals("requested") || status.equals("granted") || status.equals("denied") || status.equals("restricted"))) {
            call.reject("Invalid status");
            return;
        }

        try {
            JSONObject body = new JSONObject();
            body.put("status", status);
            doRequest("POST", "/api/devices/" + deviceId + "/permission", body, true);

            JSObject result = new JSObject();
            result.put("ok", true);
            result.put("status", status);
            call.resolve(result);
        } catch (Exception ex) {
            call.reject(ex.getMessage());
        }
    }

    @PluginMethod
    public void sendSyncHeartbeat(PluginCall call) {
        String deviceId = getDeviceId();

        if (deviceId == null || deviceId.isEmpty()) {
            call.reject("Device is not paired");
            return;
        }

        try {
            JSONObject response = doRequest("POST", "/api/devices/" + deviceId + "/sync-heartbeat", new JSONObject(), true);
            JSObject result = new JSObject();
            result.put("ok", true);
            result.put("lastSyncedAt", response.optString("lastSyncedAt", null));
            call.resolve(result);
        } catch (Exception ex) {
            call.reject(ex.getMessage());
        }
    }

    @PluginMethod
    public void retryPendingSync(PluginCall call) {
        String pending = prefs().getString(KEY_PENDING_SYNC, null);
        if (pending == null || pending.isEmpty()) {
            JSObject result = new JSObject();
            result.put("ok", true);
            result.put("pending", false);
            call.resolve(result);
            return;
        }

        long retryAt = prefs().getLong(KEY_PENDING_SYNC_RETRY_AT, 0L);
        if (retryAt > System.currentTimeMillis()) {
            call.reject("Retry is scheduled for a later time");
            return;
        }

        try {
            JSONObject response = doRequest("POST", "/api/usage/sync", new JSONObject(pending), true);
            clearPendingSync();

            JSObject result = new JSObject();
            result.put("ok", true);
            result.put("pending", false);
            result.put("date", response.optString("date", null));
            call.resolve(result);
        } catch (Exception ex) {
            int attempts = prefs().getInt(KEY_PENDING_SYNC_ATTEMPTS, 0) + 1;
            if (isRetryableSyncFailure(ex)) {
                JSONObject pendingPayload;
                try {
                    pendingPayload = new JSONObject(pending);
                } catch (JSONException parseError) {
                    clearPendingSync();
                    call.reject(parseError.getMessage());
                    return;
                }
                long nextRetryAt = queuePendingSync(pendingPayload, attempts);
                call.reject(ex.getMessage() + "; next retry at " + nextRetryAt);
                return;
            }
            clearPendingSync();
            call.reject(ex.getMessage());
        }
    }

    @PluginMethod
    public void syncTodayUsage(PluginCall call) {
        if (!hasUsageStatsPermission()) {
            call.reject("Usage access is not granted");
            return;
        }

        try {
            JSONObject payload = buildTodayUsagePayload();
            payload.put("date", new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date()));
            JSONObject response = doRequest("POST", "/api/usage/sync", payload, true);
            try {
                doRequest("POST", "/api/devices/" + getDeviceId() + "/sync-heartbeat", new JSONObject(), true);
            } catch (Exception ignored) {
            }

            JSObject result = new JSObject();
            result.put("ok", true);
            result.put("synced", response.optBoolean("synced", false));
            result.put("date", response.optString("date", null));
            result.put("stored", response.optJSONObject("stored"));
            call.resolve(result);
        } catch (Exception ex) {
            if (isRetryableSyncFailure(ex)) {
                try {
                    JSONObject payload = buildTodayUsagePayload();
                    payload.put("date", new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date()));
                    long retryAt = queuePendingSync(payload, 0);
                    JSObject result = new JSObject();
                    result.put("ok", false);
                    result.put("queued", true);
                    result.put("retryAt", retryAt);
                    call.resolve(result);
                    return;
                } catch (Exception queueError) {
                    call.reject(queueError.getMessage());
                    return;
                }
            }
            call.reject(ex.getMessage());
        }
    }
}
