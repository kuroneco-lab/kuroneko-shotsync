package jp.kuroneko.shotsync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.app.RecoverableSecurityException;
import android.os.IBinder;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class SyncService extends Service {
    public static final String ACTION_SCAN_NOW = "jp.kuroneko.shotsync.SCAN_NOW";
    public static final String ACTION_MONITOR_OFF = "jp.kuroneko.shotsync.MONITOR_OFF";
    public static final String ACTION_MONITOR_ON = "jp.kuroneko.shotsync.MONITOR_ON";
    public static final String ACTION_STATUS = "jp.kuroneko.shotsync.STATUS";
    public static final String PREFS = "shotsync";
    public static final String CH_RUNNING = "running";
    public static final String CH_DONE = "done";
    public static final String KIND_GDRIVE = "gdrive";
    public static final String KIND_ONEDRIVE = "onedrive";

    /**
     * Built-in OneDrive client ID. In this public source tree it is EMPTY:
     * register your own app in Microsoft Entra (a client ID is a public
     * identifier, not a secret, and the device-code flow uses a public
     * client with no client secret), then fill in the client ID here
     * before building — or enter it later in the app's advanced settings
     * (詳細設定), which take priority over this default.
     */
    public static final String DEFAULT_CLIENT_ID = "";

    private static final long POLL_MS = 20000L;

    private volatile boolean running = false;
    private Thread worker;

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Saved client ID if present, otherwise the built-in default. */
    public static String effectiveClientId(SharedPreferences p) {
        String saved = p.getString("od_client_id", "");
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        return DEFAULT_CLIENT_ID;
    }

    /** One-time migration of the v0.1 destination slot 1 into the v0.2 Google Drive section. */
    public static void migrate(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("migrated_v02", false)) return;
        SharedPreferences.Editor ed = p.edit();
        if (!p.contains("gdrive_uri") && p.contains("dst1_uri")) {
            ed.putString("gdrive_uri", p.getString("dst1_uri", null));
            ed.putString("gdrive_name", p.getString("dst1_name", "未設定"));
            ed.putBoolean("gdrive_enabled", p.getBoolean("dst1_enabled", true));
        }
        ed.putBoolean("migrated_v02", true);
        ed.apply();
    }

    public static boolean oneDriveConnected(Context c) {
        SharedPreferences p = prefs(c);
        String enc = p.getString("od_rt_enc", null);
        return enc != null && !enc.isEmpty();
    }

    /** v0.7: Google Drive direct connection state (encrypted refresh token present). */
    public static boolean gDriveConnected(Context c) {
        SharedPreferences p = prefs(c);
        String enc = p.getString("gd_rt_enc", null);
        return enc != null && !enc.isEmpty();
    }

    public static void createChannels(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(new NotificationChannel(CH_RUNNING, "自動転送（実行中）", NotificationManager.IMPORTANCE_LOW));
                nm.createNotificationChannel(new NotificationChannel(CH_DONE, "転送完了", NotificationManager.IMPORTANCE_DEFAULT));
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels(this);
        prefs(this).edit().putBoolean("was_resident", true).apply();
        startForeground(1, currentNotification());
    }

    /** Foreground notification matching the current monitor state. */
    private Notification currentNotification() {
        if (prefs(this).getBoolean("auto_on", false)) {
            return buildRunningNotification("スクリーンショットを監視しています");
        }
        return buildOffNotification();
    }

    private PendingIntent serviceActionPi(int requestCode, String action) {
        Intent i = new Intent(this, SyncService.class);
        i.setAction(action);
        return Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(this, requestCode, i,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.getService(this, requestCode, i,
                        PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_MONITOR_OFF.equals(action)) {
            prefs(this).edit().putBoolean("auto_on", false).apply();
            if (prefs(this).getBoolean("off_resident", true)) {
                // v1.21: stay resident with the OFF notification; the
                // poll loop below keeps running but skips scans.
                prefs(this).edit().putBoolean("was_resident", true).apply();
                startForeground(1, buildOffNotification());
                broadcastStatus(this);
            } else {
                prefs(this).edit().putBoolean("was_resident", false).apply();
                running = false;
                if (worker != null) worker.interrupt();
                broadcastStatus(this);
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
        } else if (ACTION_MONITOR_ON.equals(action)) {
            prefs(this).edit().putBoolean("auto_on", true).putBoolean("was_resident", true).apply();
            startForeground(1, buildRunningNotification("スクリーンショットを監視しています"));
            broadcastStatus(this);
        } else if (action == null) {
            // Plain (re)start, e.g. from the app or after boot: show
            // the notification that matches the saved state.
            startForeground(1, currentNotification());
        }
        if (intent != null && ACTION_SCAN_NOW.equals(intent.getAction())) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try { scan(SyncService.this); } catch (Exception ignored) {}
                }
            }, "shotsync-manual").start();
        }
        if (!running) {
            running = true;
            worker = new Thread(new Runnable() {
                @Override public void run() {
                    while (running) {
                        if (prefs(SyncService.this).getBoolean("auto_on", false)) {
                            try { scan(SyncService.this); } catch (Exception ignored) {}
                        }
                        try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { break; }
                    }
                }
            }, "shotsync-poll");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private Notification buildRunningNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_RUNNING)
                : new Notification.Builder(this);
        Intent scanIntent = new Intent(this, SyncService.class);
        scanIntent.setAction(ACTION_SCAN_NOW);
        PendingIntent scanPi = Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(this, 1, scanIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.getService(this, 1, scanIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT);
        Intent offIntent = new Intent(this, SyncService.class);
        offIntent.setAction(ACTION_MONITOR_OFF);
        PendingIntent offPi = Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(this, 3, offIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.getService(this, 3, offIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT);
        return b.setContentTitle("黒猫スクショ転送：監視中")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_popup_sync, "今すぐ同期", scanPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "監視OFF", offPi)
                .setOngoing(true)
                .build();
    }

    /** v1.21: notification shown while monitoring is OFF but the service stays resident. */
    private Notification buildOffNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_RUNNING)
                : new Notification.Builder(this);
        return b.setContentTitle("黒猫スクショ転送：監視OFF中")
                .setContentText("自動転送は止まっています（常駐中）")
                // v1.22: static (no-animation) icon while monitoring is off
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_popup_sync, "今すぐ同期", serviceActionPi(1, ACTION_SCAN_NOW))
                .addAction(android.R.drawable.ic_media_play, "監視ON", serviceActionPi(4, ACTION_MONITOR_ON))
                .setOngoing(true)
                .build();
    }

    static void notifyDone(Context c, String fileName, String destLabel) {
        createChannels(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(c, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(c, 2, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CH_DONE)
                : new Notification.Builder(c);
        String when = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN).format(new Date());
        Notification n = b.setContentTitle(fileName)
                .setContentText(when + " → " + destLabel)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify((int) (System.currentTimeMillis() % 100000), n);
    }

    public static boolean isNetworkOk(Context c, boolean wifiOnly) {
        if (!wifiOnly) return true;
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return false;
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isImage(String name, String mime) {
        if (mime != null && mime.startsWith("image/")) return true;
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp");
    }

    /** Holds the OneDrive access token for one scan pass. */
    private static class OdSession {
        String accessToken;
        boolean failed;
    }

    private static OdSession getOdSession(Context c, SharedPreferences p, OdSession session) {
        if (session.accessToken != null || session.failed) return session;
        try {
            String clientId = effectiveClientId(p);
            String enc = p.getString("od_rt_enc", null);
            if (enc == null || enc.isEmpty()) {
                session.failed = true;
                return session;
            }
            String refreshToken = TokenStore.decrypt(enc);
            JSONObject j = OneDriveClient.refreshAccessToken(clientId, refreshToken);
            session.accessToken = j.getString("access_token");
            String newRt = j.optString("refresh_token", "");
            if (!newRt.isEmpty() && !newRt.equals(refreshToken)) {
                p.edit().putString("od_rt_enc", TokenStore.encrypt(newRt)).apply();
            }
        } catch (Exception e) {
            session.failed = true;
        }
        return session;
    }

    /** Holds the Google Drive access token + resolved folder ID for one scan pass. */
    private static class GdSession {
        String accessToken;
        String folderId;
        boolean failed;
    }

    private static GdSession getGdSession(Context c, SharedPreferences p, GdSession session) {
        if (session.accessToken != null || session.failed) return session;
        try {
            String enc = p.getString("gd_rt_enc", null);
            if (enc == null || enc.isEmpty()) {
                session.failed = true;
                return session;
            }
            String refreshToken = TokenStore.decryptGd(enc);
            JSONObject j = GDriveClient.refreshAccessToken(
                    GDriveConfig.effectiveClientId(p),
                    GDriveConfig.effectiveClientSecret(p),
                    refreshToken);
            session.accessToken = j.getString("access_token");
            String newRt = j.optString("refresh_token", "");
            if (!newRt.isEmpty() && !newRt.equals(refreshToken)) {
                p.edit().putString("gd_rt_enc", TokenStore.encryptGd(newRt)).apply();
            }
        } catch (Exception e) {
            session.failed = true;
        }
        return session;
    }

    /**
     * Resolve the destination folder ID for this scan: reuse the cached ID
     * when the folder name is unchanged, otherwise find-or-create the
     * app-owned folder via the Drive API.
     */
    private static String gdFolderId(SharedPreferences p, GdSession session, String folderName) throws Exception {
        if (session.folderId != null) return session.folderId;
        String cachedId = p.getString("gd_folder_id", null);
        String cachedName = p.getString("gd_folder_id_name", null);
        if (cachedId != null && !cachedId.isEmpty() && folderName.equals(cachedName)) {
            session.folderId = cachedId;
            return session.folderId;
        }
        String id = GDriveClient.ensureFolder(session.accessToken, folderName);
        p.edit().putString("gd_folder_id", id).putString("gd_folder_id_name", folderName).apply();
        session.folderId = id;
        return id;
    }

    /** A source file, from either MediaStore (v0.3 fixed source) or the legacy SAF folder. */
    private static class SrcFile {
        String keyId;      // unique per source: "ms<id>" for MediaStore, SAF documentId otherwise
        String name;
        String mime;
        long modified;     // ms-like value used only inside the sent-tracking key
        long size;
        Uri contentUri;    // MediaStore: the item URI. SAF: null (use tree+docId)
        Uri srcTree;
        String srcDocId;

        InputStream open(Context c) throws Exception {
            if (contentUri != null) return c.getContentResolver().openInputStream(contentUri);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(srcTree, srcDocId);
            return c.getContentResolver().openInputStream(doc);
        }

        byte[] readBytes(Context c) throws Exception {
            InputStream in = open(c);
            if (in == null) throw new Exception("cannot open source");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                return bos.toByteArray();
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** One scan pass. Returns number of files still pending. Safe to call from any thread. */
    public static int scan(Context ctx) {
        Context c = ctx.getApplicationContext();
        migrate(c);
        SharedPreferences p = prefs(c);
        String now = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN).format(new Date());
        boolean wifiOnly = p.getBoolean("wifi_only", true);
        boolean deleteAfter = p.getBoolean("delete_after", false);
        boolean netOk = isNetworkOk(c, wifiOnly);

        // Destinations (explicit kinds, unchanged from v0.2)
        // v0.7: Google Drive is a direct API connection (device code flow).
        // The old SAF destination settings (gdrive_uri / gdrive_name from
        // v0.2-v0.6) are simply ignored if still present.
        boolean gdOn = p.getBoolean("gdrive_enabled", true) && gDriveConnected(c);
        String gdFolder = p.getString("gd_folder", GDriveConfig.DEFAULT_FOLDER);
        GdSession gdSession = new GdSession();
        boolean odOn = p.getBoolean("onedrive_enabled", true) && oneDriveConnected(c);
        String odFolder = p.getString("od_folder", "BOOX Screenshots");
        OdSession odSession = new OdSession();

        // ---- Source selection (v0.3) ----
        // Primary: MediaStore "Screenshots" (fixed). Fallback: the SAF folder
        // configured under v0.2, used only when MediaStore is unavailable
        // (permission denied or query failed/empty) so an existing working
        // setup is never broken by the upgrade.
        String srcStr = p.getString("src_uri", null);
        List<MediaStoreSource.Shot> msItems = null;
        boolean msOk = false;
        if (MediaStoreSource.hasPermission(c)) {
            msItems = MediaStoreSource.queryScreenshots(c);
            msOk = msItems != null;
        }

        // If the watched folder name changed, redo the baseline for the new
        // folder so its existing images are not all uploaded at once.
        String msFolder = MediaStoreSource.folderName(c);
        if (!msFolder.equals(p.getString("ms_baseline_folder", null))) {
            p.edit().putBoolean("ms_baseline_done", false)
                    .putString("ms_baseline_folder", msFolder).apply();
        }

        // Anti-flood baseline: the first successful MediaStore scan records all
        // currently existing screenshots as already-seen, so the history is
        // never uploaded. Only images added afterwards become candidates.
        Set<String> baselineIds = new HashSet<String>();
        if (msOk) {
            if (!p.getBoolean("ms_baseline_done", false)) {
                Set<String> ids = new HashSet<String>();
                for (MediaStoreSource.Shot s : msItems) ids.add(String.valueOf(s.id));
                p.edit()
                        .putStringSet("ms_baseline_ids", ids)
                        .putLong("ms_baseline_time", System.currentTimeMillis() / 1000L)
                        .putBoolean("ms_baseline_done", true)
                        .apply();
                baselineIds = ids;
            } else {
                Set<String> saved = p.getStringSet("ms_baseline_ids", null);
                if (saved != null) baselineIds = new HashSet<String>(saved);
            }
        }

        boolean useMs = msOk && (!msItems.isEmpty() || srcStr == null);
        boolean useSaf = !useMs && srcStr != null;
        p.edit().putString("src_active",
                useMs ? "mediastore" : (useSaf ? "saf" : "none")).apply();

        List<SrcFile> files = new ArrayList<SrcFile>();
        if (useMs) {
            for (MediaStoreSource.Shot s : msItems) {
                if (baselineIds.contains(String.valueOf(s.id))) continue;
                if (!isImage(s.name, s.mime)) continue;
                SrcFile f = new SrcFile();
                f.keyId = "ms" + s.id;
                f.name = s.name;
                f.mime = s.mime;
                f.modified = s.modifiedSec;
                f.size = s.size;
                f.contentUri = s.uri;
                files.add(f);
            }
        } else if (useSaf) {
            try {
                Uri srcTree = Uri.parse(srcStr);
                String srcTreeDocId = DocumentsContract.getTreeDocumentId(srcTree);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(srcTree, srcTreeDocId);
                String[] cols = new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                        DocumentsContract.Document.COLUMN_SIZE};
                Cursor cur = c.getContentResolver().query(children, cols, null, null, null);
                if (cur != null) {
                    try {
                        while (cur.moveToNext()) {
                            String docId = cur.getString(0);
                            String name = cur.getString(1);
                            String mime = cur.getString(2);
                            long modified = cur.isNull(3) ? 0 : cur.getLong(3);
                            long size = cur.isNull(4) ? -1 : cur.getLong(4);
                            if (docId == null || DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                            if (!isImage(name, mime)) continue;
                            SrcFile f = new SrcFile();
                            f.keyId = docId;
                            f.name = name;
                            f.mime = mime;
                            f.modified = modified;
                            f.size = size;
                            f.srcTree = srcTree;
                            f.srcDocId = docId;
                            files.add(f);
                        }
                    } finally {
                        cur.close();
                    }
                }
            } catch (Exception e) {
                // source unreadable (permission lost etc.) — keep status, retry later
            }
        }

        int pendingFiles = 0;
        List<Uri> consentUris = new ArrayList<Uri>();
        String lastUploaded = p.getString("last_uploaded", "");
        for (SrcFile f : files) {
            // --- Google Drive (direct, Drive API) ---
            if (gdOn) {
                String key = "done_" + KIND_GDRIVE + "_" + f.keyId + "_" + f.modified + "_" + f.size;
                if (!p.getBoolean(key, false) && netOk) {
                    try {
                        getGdSession(c, p, gdSession);
                        if (gdSession.accessToken != null) {
                            String folderId = gdFolderId(p, gdSession, gdFolder);
                            byte[] data = f.readBytes(c);
                            int code = GDriveClient.uploadBytes(
                                    gdSession.accessToken, folderId, f.name, data, f.mime);
                            if (code == 401) {
                                // Refresh once and retry.
                                gdSession.accessToken = null;
                                gdSession.failed = false;
                                getGdSession(c, p, gdSession);
                                if (gdSession.accessToken != null) {
                                    code = GDriveClient.uploadBytes(
                                            gdSession.accessToken, folderId, f.name, data, f.mime);
                                }
                            } else if (code == 404) {
                                // Cached folder was deleted on the Drive side:
                                // re-resolve (find-or-create) once and retry.
                                p.edit().remove("gd_folder_id").remove("gd_folder_id_name").apply();
                                gdSession.folderId = null;
                                String freshId = gdFolderId(p, gdSession, gdFolder);
                                code = GDriveClient.uploadBytes(
                                        gdSession.accessToken, freshId, f.name, data, f.mime);
                            }
                            if (code == 200 || code == 201) {
                                p.edit().putBoolean(key, true).apply();
                                lastUploaded = f.name + " → Google Drive";
                                notifyDone(c, f.name, "Google Drive");
                            }
                        }
                    } catch (Exception ignored) {}
                }
            }

            // --- OneDrive (direct, Microsoft Graph) ---
            if (odOn) {
                String key = "done_" + KIND_ONEDRIVE + "_" + f.keyId + "_" + f.modified + "_" + f.size;
                if (!p.getBoolean(key, false) && netOk) {
                    try {
                        getOdSession(c, p, odSession);
                        if (odSession.accessToken != null) {
                            boolean done;
                            if (OneDriveClient.exists(odSession.accessToken, odFolder, f.name)) {
                                done = true;
                            } else {
                                byte[] data = f.readBytes(c);
                                int code = OneDriveClient.uploadBytes(
                                        odSession.accessToken, odFolder, f.name, data, f.mime);
                                if (code == 401) {
                                    // Refresh once and retry.
                                    odSession.accessToken = null;
                                    odSession.failed = false;
                                    getOdSession(c, p, odSession);
                                    if (odSession.accessToken != null) {
                                        code = OneDriveClient.uploadBytes(
                                                odSession.accessToken, odFolder, f.name, data, f.mime);
                                    }
                                }
                                done = code == 200 || code == 201;
                            }
                            if (done) {
                                p.edit().putBoolean(key, true).apply();
                                lastUploaded = f.name + " → OneDrive";
                                notifyDone(c, f.name, "OneDrive");
                            }
                        }
                    } catch (Exception ignored) {}
                }
            }

            boolean filePending = false;
            if (gdOn && !p.getBoolean("done_" + KIND_GDRIVE + "_" + f.keyId + "_" + f.modified + "_" + f.size, false)) filePending = true;
            if (odOn && !p.getBoolean("done_" + KIND_ONEDRIVE + "_" + f.keyId + "_" + f.modified + "_" + f.size, false)) filePending = true;
            if (filePending) pendingFiles++;

            // v1.2: delete-after-send. Only files that reached every
            // enabled destination, and only once per file: the
            // del_tried key keeps a declined/ignored attempt from
            // being retried on every poll.
            if (deleteAfter && !filePending && (gdOn || odOn)) {
                String delKey = "del_tried_" + f.keyId + "_" + f.modified + "_" + f.size;
                if (!p.getBoolean(delKey, false)) {
                    p.edit().putBoolean(delKey, true).apply();
                    if (!tryDeleteFile(c, f) && f.contentUri != null) consentUris.add(f.contentUri);
                }
            }
        }

        if (!consentUris.isEmpty()) requestDeleteConsent(c, consentUris);

        p.edit()
                .putString("last_check", now)
                .putInt("pending", pendingFiles)
                .putString("last_uploaded", lastUploaded == null ? "" : lastUploaded)
                .putBoolean("net_blocked", !netOk)
                .apply();
        broadcastStatus(c);
        return pendingFiles;
    }

    /**
     * v1.2: delete one uploaded source file from the device.
     * Returns false only when Android demands user consent first
     * (RecoverableSecurityException, for media owned by the system);
     * the caller then batches those URIs into one consent request.
     */
    private static boolean tryDeleteFile(Context c, SrcFile f) {
        try {
            if (f.contentUri != null) {
                c.getContentResolver().delete(f.contentUri, null, null);
                return true;
            }
            if (f.srcTree != null && f.srcDocId != null) {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(f.srcTree, f.srcDocId);
                DocumentsContract.deleteDocument(c.getContentResolver(), doc);
                return true;
            }
        } catch (RecoverableSecurityException rse) {
            return false;
        } catch (Exception ignored) {}
        return true;
    }

    /** v1.2: one notification whose tap opens the system delete-consent dialog for the batch. */
    private static void requestDeleteConsent(Context c, List<Uri> uris) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            PendingIntent pi = MediaStore.createDeleteRequest(c.getContentResolver(), uris);
            createChannels(c);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b = new Notification.Builder(c, CH_DONE);
            Notification n = b.setContentTitle("送信済みスクショの削除確認")
                    .setContentText("タップして、削除の確認画面を開いてください（" + uris.size() + "件）")
                    .setSmallIcon(android.R.drawable.ic_delete)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(9001, n);
        } catch (Exception ignored) {}
    }

    private static void broadcastStatus(Context c) {
        try { c.sendBroadcast(new Intent(ACTION_STATUS).setPackage(c.getPackageName())); } catch (Exception ignored) {}
    }
}
