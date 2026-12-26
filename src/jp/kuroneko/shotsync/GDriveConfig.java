package jp.kuroneko.shotsync;

import android.content.SharedPreferences;

/**
 * Google Drive direct-connection configuration (v0.7).
 *
 * Flow: OAuth 2.0 Device Code Flow for "TVs and Limited Input devices"
 * clients. Google's official allowed-scopes list for the device flow
 * includes https://www.googleapis.com/auth/drive.file, so this flow can
 * authorize Drive uploads without the Google Drive app, Google Play
 * Services, or any external SDK.
 * Doc: https://developers.google.com/identity/protocols/oauth2/limited-input-device
 *
 * The built-in client ID / secret below are the app registration made once
 * by the distributor in Google Cloud Console (client type: "TVs and
 * Limited Input devices"). For that client type Google issues a client
 * secret and the token endpoint expects it in device-flow polling and
 * refresh requests; it only identifies the app registration (every user
 * still signs in with their own Google account and uploads go to their
 * own Drive). Values the user saves in the advanced settings take
 * priority, mirroring the OneDrive client ID handling.
 *
 * In this public source tree the defaults below are EMPTY: register your
 * own app in Google Cloud Console (client type "TVs and Limited Input
 * devices"), then fill in the client ID and client secret here before
 * building — or enter them later in the app's advanced settings
 * (詳細設定), which take priority over these defaults.
 */
public class GDriveConfig {
    public static final String DEFAULT_CLIENT_ID = "";
    public static final String DEFAULT_CLIENT_SECRET = "";

    public static final String SCOPE = "https://www.googleapis.com/auth/drive.file";

    public static final String DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code";
    public static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    public static final String REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    public static final String API = "https://www.googleapis.com/drive/v3";
    public static final String UPLOAD_API = "https://www.googleapis.com/upload/drive/v3";

    public static final String DEFAULT_FOLDER = "BOOX Screenshots";

    /** Saved client ID if present, otherwise the built-in default (may be empty). */
    public static String effectiveClientId(SharedPreferences p) {
        String saved = p.getString("gd_client_id", "");
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        return DEFAULT_CLIENT_ID;
    }

    /** Saved client secret if present, otherwise the built-in default (may be empty). */
    public static String effectiveClientSecret(SharedPreferences p) {
        String saved = p.getString("gd_client_secret", "");
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        return DEFAULT_CLIENT_SECRET;
    }

    /** True once a client ID is available (built-in or user-saved). */
    public static boolean isConfigured(SharedPreferences p) {
        String id = effectiveClientId(p);
        return id != null && !id.isEmpty();
    }
}
