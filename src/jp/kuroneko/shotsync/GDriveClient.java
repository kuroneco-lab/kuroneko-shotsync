package jp.kuroneko.shotsync;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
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
 * Minimal Google OAuth 2.0 + Drive API v3 client using only
 * HttpURLConnection (no Play Services, no external SDK).
 *
 * Auth: Device Code Flow for "TVs and Limited Input devices" clients.
 * Google's allowed-scopes list for this flow includes drive.file.
 * https://developers.google.com/identity/protocols/oauth2/limited-input-device
 *
 * Drive: with the drive.file scope the app can only see and manage files
 * and folders it created itself, which is exactly what this app needs:
 * it creates one folder (default "BOOX Screenshots") and uploads
 * screenshots into it via multipart upload.
 * https://developers.google.com/workspace/drive/api/guides/manage-uploads
 */
public class GDriveClient {
    public static class GdException extends Exception {
        public final String error;
        public GdException(String error, String message) {
            super(message);
            this.error = error;
        }
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String readBody(HttpURLConnection con) throws Exception {
        int code = con.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? con.getInputStream() : con.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
        }
        return sb.toString();
    }

    private static JSONObject readJson(HttpURLConnection con) throws Exception {
        String body = readBody(con);
        if (body == null || body.trim().isEmpty()) return new JSONObject();
        return new JSONObject(body);
    }

    private static JSONObject postForm(String urlStr, Map<String, String> params) throws Exception {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null) continue;
            if (body.length() > 0) body.append('&');
            body.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        HttpURLConnection con = (HttpURLConnection) new URL(urlStr).openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(30000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        OutputStream out = con.getOutputStream();
        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
        out.close();
        return readJson(con);
    }

    private static String errorOf(JSONObject j, String fallback) {
        // Token endpoints return {"error":"...","error_description":"..."}.
        // Drive API errors are nested: {"error":{"code":..,"message":".."}}.
        Object e = j.opt("error");
        if (e instanceof String) return (String) e;
        if (e instanceof JSONObject) return "http_error";
        return fallback;
    }

    private static String errorMessageOf(JSONObject j, String fallback) {
        Object e = j.opt("error");
        if (e instanceof JSONObject) {
            String m = ((JSONObject) e).optString("message", "");
            if (!m.isEmpty()) return m;
        }
        String d = j.optString("error_description", "");
        return d.isEmpty() ? fallback : d;
    }

    // ---------- OAuth 2.0 Device Code Flow ----------

    /** Step 1 of the device flow. Returns device_code, user_code, verification_url, interval, expires_in. */
    public static JSONObject requestDeviceCode(String clientId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("client_id", clientId);
        p.put("scope", GDriveConfig.SCOPE);
        JSONObject j = postForm(GDriveConfig.DEVICE_CODE_URL, p);
        if (!j.has("device_code")) {
            throw new GdException(errorOf(j, "unknown_error"),
                    errorMessageOf(j, "デバイスコードを取得できませんでした"));
        }
        return j;
    }

    /**
     * One token-poll attempt. On success returns JSON with
     * access_token/refresh_token. On failure throws GdException whose error
     * is authorization_pending, slow_down, access_denied, expired_token, ...
     */
    public static JSONObject pollTokenOnce(String clientId, String clientSecret, String deviceCode) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isEmpty()) p.put("client_secret", clientSecret);
        p.put("device_code", deviceCode);
        p.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        JSONObject j = postForm(GDriveConfig.TOKEN_URL, p);
        if (j.has("access_token")) return j;
        throw new GdException(errorOf(j, "unknown_error"),
                errorMessageOf(j, "トークンを取得できませんでした"));
    }

    /** Exchange a refresh token for a fresh access token. */
    public static JSONObject refreshAccessToken(String clientId, String clientSecret, String refreshToken) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isEmpty()) p.put("client_secret", clientSecret);
        p.put("refresh_token", refreshToken);
        p.put("grant_type", "refresh_token");
        JSONObject j = postForm(GDriveConfig.TOKEN_URL, p);
        if (j.has("access_token")) return j;
        throw new GdException(errorOf(j, "unknown_error"),
                errorMessageOf(j, "アクセストークンを更新できませんでした"));
    }

    /** Best-effort programmatic revocation (used on disconnect). */
    public static void revokeToken(String token) {
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("token", token);
            postForm(GDriveConfig.REVOKE_URL, p);
        } catch (Exception ignored) {}
    }

    // ---------- Drive API ----------

    private static HttpURLConnection authedGet(String accessToken, String urlStr) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(urlStr).openConnection();
        con.setRequestMethod("GET");
        con.setConnectTimeout(30000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Authorization", "Bearer " + accessToken);
        return con;
    }

    /**
     * Account label source: GET /drive/v3/about?fields=user.
     * about.get accepts the drive.file scope and returns
     * user{displayName, emailAddress}.
     */
    public static JSONObject getAboutUser(String accessToken) throws Exception {
        HttpURLConnection con = authedGet(accessToken,
                GDriveConfig.API + "/about?fields=user");
        int code = con.getResponseCode();
        JSONObject j = readJson(con);
        if (code < 200 || code >= 300) {
            throw new GdException(errorOf(j, "http_" + code),
                    errorMessageOf(j, "アカウント情報を取得できませんでした（HTTP " + code + "）"));
        }
        return j.optJSONObject("user");
    }

    private static String escapeQueryValue(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    /**
     * Find the app-owned folder with this name (drive.file only ever sees
     * files this app created). Returns the folder ID or null.
     */
    public static String findFolder(String accessToken, String folderName) throws Exception {
        String q = "name = '" + escapeQueryValue(folderName) + "'"
                + " and mimeType = 'application/vnd.google-apps.folder'"
                + " and trashed = false";
        String urlStr = GDriveConfig.API + "/files?q=" + enc(q)
                + "&spaces=drive&fields=" + enc("files(id,name)");
        HttpURLConnection con = authedGet(accessToken, urlStr);
        int code = con.getResponseCode();
        JSONObject j = readJson(con);
        if (code < 200 || code >= 300) {
            throw new GdException(errorOf(j, "http_" + code),
                    errorMessageOf(j, "フォルダを検索できませんでした（HTTP " + code + "）"));
        }
        JSONArray files = j.optJSONArray("files");
        if (files != null && files.length() > 0) {
            String id = files.getJSONObject(0).optString("id", "");
            if (!id.isEmpty()) return id;
        }
        return null;
    }

    /** Create a folder in the Drive root. Returns the new folder ID. */
    public static String createFolder(String accessToken, String folderName) throws Exception {
        JSONObject meta = new JSONObject();
        meta.put("name", folderName);
        meta.put("mimeType", "application/vnd.google-apps.folder");
        HttpURLConnection con = (HttpURLConnection) new URL(
                GDriveConfig.API + "/files?fields=id").openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(30000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Authorization", "Bearer " + accessToken);
        con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        OutputStream out = con.getOutputStream();
        out.write(meta.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
        out.close();
        int code = con.getResponseCode();
        JSONObject j = readJson(con);
        if (code < 200 || code >= 300) {
            throw new GdException(errorOf(j, "http_" + code),
                    errorMessageOf(j, "フォルダを作成できませんでした（HTTP " + code + "）"));
        }
        String id = j.optString("id", "");
        if (id.isEmpty()) throw new GdException("no_id", "フォルダのIDを取得できませんでした");
        return id;
    }

    /** Find the destination folder, creating it if needed. Returns its ID. */
    public static String ensureFolder(String accessToken, String folderName) throws Exception {
        String id = findFolder(accessToken, folderName);
        if (id != null) return id;
        return createFolder(accessToken, folderName);
    }

    /**
     * Multipart upload (metadata + media in one request) of a new file
     * into the given folder. Drive allows duplicate names, so an existing
     * same-name file simply coexists. Returns the HTTP status code
     * (200 on success, 401 when the token expired, 404 if the folder is
     * gone).
     */
    public static int uploadBytes(String accessToken, String folderId, String filename,
                                  byte[] data, String mime) throws Exception {
        String boundary = "shotsync_" + System.currentTimeMillis();
        JSONObject meta = new JSONObject();
        meta.put("name", filename);
        if (folderId != null && !folderId.isEmpty()) {
            JSONArray parents = new JSONArray();
            parents.put(folderId);
            meta.put("parents", parents);
        }
        String useMime = (mime == null || mime.isEmpty()) ? "application/octet-stream" : mime;
        meta.put("mimeType", useMime);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String head = "--" + boundary + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + meta.toString() + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: " + useMime + "\r\n\r\n";
        body.write(head.getBytes(StandardCharsets.UTF_8));
        body.write(data);
        body.write(("\r\n--" + boundary + "--").getBytes(StandardCharsets.UTF_8));

        HttpURLConnection con = (HttpURLConnection) new URL(
                GDriveConfig.UPLOAD_API + "/files?uploadType=multipart&fields=id").openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(60000);
        con.setReadTimeout(120000);
        con.setRequestProperty("Authorization", "Bearer " + accessToken);
        con.setRequestProperty("Content-Type", "multipart/related; boundary=" + boundary);
        OutputStream out = con.getOutputStream();
        out.write(body.toByteArray());
        out.flush();
        out.close();
        int code = con.getResponseCode();
        // Drain the response so the connection can close cleanly.
        try { readBody(con); } catch (Exception ignored) {}
        return code;
    }
}
