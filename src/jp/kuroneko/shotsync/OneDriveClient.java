package jp.kuroneko.shotsync;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal Microsoft identity + Graph client using only HttpURLConnection.
 * Implements the OAuth 2.0 Device Code Flow for personal Microsoft accounts
 * and simple (<4MB) uploads to OneDrive via Microsoft Graph.
 */
public class OneDriveClient {
    public static final String DEVICE_CODE_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/devicecode";
    public static final String TOKEN_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/token";
    public static final String GRAPH = "https://graph.microsoft.com/v1.0";
    public static final String SCOPE = "Files.ReadWrite offline_access User.Read";

    public static class OdException extends Exception {
        public final String error;
        public OdException(String error, String message) {
            super(message);
            this.error = error;
        }
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    /** Encode a OneDrive path segment-by-segment (spaces become %20, not +). */
    public static String encodePath(String path) throws Exception {
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(URLEncoder.encode(parts[i], "UTF-8").replace("+", "%20"));
        }
        return sb.toString();
    }

    private static JSONObject readJson(HttpURLConnection con) throws Exception {
        int code = con.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? con.getInputStream() : con.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
        }
        if (sb.length() == 0) return new JSONObject();
        return new JSONObject(sb.toString());
    }

    private static JSONObject postForm(String urlStr, Map<String, String> params) throws Exception {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        HttpURLConnection con = (HttpURLConnection) new URL(urlStr).openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(30000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        OutputStream out = con.getOutputStream();
        out.write(bytes);
        out.flush();
        out.close();
        return readJson(con);
    }

    /** Step 1 of device code flow. Returns device_code, user_code, verification_uri, interval, expires_in. */
    public static JSONObject requestDeviceCode(String clientId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("client_id", clientId);
        p.put("scope", SCOPE);
        JSONObject j = postForm(DEVICE_CODE_URL, p);
        if (!j.has("device_code")) {
            throw new OdException(j.optString("error", "unknown_error"),
                    j.optString("error_description", "デバイスコードを取得できませんでした"));
        }
        return j;
    }

    /**
     * One token-poll attempt. On success returns JSON with access_token/refresh_token.
     * On failure throws OdException whose error is authorization_pending, slow_down,
     * expired_token, access_denied, etc.
     */
    public static JSONObject pollTokenOnce(String clientId, String deviceCode) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        p.put("client_id", clientId);
        p.put("device_code", deviceCode);
        JSONObject j = postForm(TOKEN_URL, p);
        if (j.has("access_token")) return j;
        throw new OdException(j.optString("error", "unknown_error"),
                j.optString("error_description", "トークンを取得できませんでした"));
    }

    /** Exchange a refresh token for a fresh access token. Returns the token JSON (may include a new refresh_token). */
    public static JSONObject refreshAccessToken(String clientId, String refreshToken) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("grant_type", "refresh_token");
        p.put("client_id", clientId);
        p.put("refresh_token", refreshToken);
        p.put("scope", SCOPE);
        JSONObject j = postForm(TOKEN_URL, p);
        if (j.has("access_token")) return j;
        throw new OdException(j.optString("error", "unknown_error"),
                j.optString("error_description", "アクセストークンを更新できませんでした"));
    }

    public static JSONObject getMe(String accessToken) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(GRAPH + "/me").openConnection();
        con.setRequestMethod("GET");
        con.setConnectTimeout(30000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Authorization", "Bearer " + accessToken);
        int code = con.getResponseCode();
        JSONObject j = readJson(con);
        if (code < 200 || code >= 300) {
            throw new OdException("http_" + code, "アカウント情報を取得できませんでした（HTTP " + code + "）");
        }
        return j;
    }

    /** True if an item already exists at root:/folder/filename. */
    public static boolean exists(String accessToken, String folder, String filename) {
        try {
            String path = encodePath(folder == null || folder.isEmpty() ? filename : folder + "/" + filename);
            HttpURLConnection con = (HttpURLConnection) new URL(GRAPH + "/me/drive/root:/" + path).openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(30000);
            con.setReadTimeout(30000);
            con.setRequestProperty("Authorization", "Bearer " + accessToken);
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Simple upload (PUT .../root:/folder/filename:/content). Creates the folder implicitly.
     * Returns the HTTP status code (200/201 on success, 401 when the token expired).
     */
    public static int uploadBytes(String accessToken, String folder, String filename,
                                  byte[] data, String mime) throws Exception {
        String path = encodePath(folder == null || folder.isEmpty() ? filename : folder + "/" + filename);
        String urlStr = GRAPH + "/me/drive/root:/" + path + ":/content"
                + "?%40microsoft.graph.conflictBehavior=rename";
        HttpURLConnection con = (HttpURLConnection) new URL(urlStr).openConnection();
        con.setRequestMethod("PUT");
        con.setDoOutput(true);
        con.setConnectTimeout(60000);
        con.setReadTimeout(120000);
        con.setRequestProperty("Authorization", "Bearer " + accessToken);
        con.setRequestProperty("Content-Type", mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
        OutputStream out = con.getOutputStream();
        out.write(data);
        out.flush();
        out.close();
        int code = con.getResponseCode();
        // Drain the response so the connection can close cleanly.
        try { readJson(con); } catch (Exception ignored) {}
        return code;
    }
}
