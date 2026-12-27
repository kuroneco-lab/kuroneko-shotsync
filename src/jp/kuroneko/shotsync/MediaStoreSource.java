package jp.kuroneko.shotsync;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;

/**
 * v0.3 fixed screenshot source.
 * BOOX always saves screenshots into the internal "Screenshots" folder and the
 * device offers no way to change that, so monitoring is fixed to images whose
 * MediaStore RELATIVE_PATH contains "Screenshots" (or whose bucket is named
 * "Screenshots"). No folder picking is involved.
 */
public class MediaStoreSource {

    public static class Shot {
        public long id;
        public Uri uri;
        public String name;
        public String mime;
        public long modifiedSec; // MediaStore DATE_MODIFIED (seconds)
        public long size;
        public long dateAddedSec;
    }

    /** Name of the folder to watch (setting; default "Screenshots"). */
    public static String folderName(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences("shotsync", Context.MODE_PRIVATE);
            String f = p.getString("ms_folder", "Screenshots");
            if (f != null) f = f.trim();
            return (f == null || f.isEmpty()) ? "Screenshots" : f;
        } catch (Exception e) {
            return "Screenshots";
        }
    }

    /** Runtime permission needed to read images via MediaStore on this API level. */
    public static String permissionName() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    public static boolean hasPermission(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return c.checkSelfPermission(permissionName()) == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    private static int col(Cursor cur, String name) {
        try { return cur.getColumnIndex(name); } catch (Exception e) { return -1; }
    }

    private static boolean isScreenshot(Cursor cur, int iRel, int iBucket, int iData, String folder) {
        boolean anyHint = false;
        if (iRel >= 0 && !cur.isNull(iRel)) {
            anyHint = true;
            String rel = cur.getString(iRel);
            if (rel != null && rel.contains(folder)) return true;
        }
        if (iBucket >= 0 && !cur.isNull(iBucket)) {
            anyHint = true;
            String bucket = cur.getString(iBucket);
            if (bucket != null && bucket.equals(folder)) return true;
        }
        if (iData >= 0 && !cur.isNull(iData)) {
            anyHint = true;
            String data = cur.getString(iData);
            if (data != null && data.contains("/" + folder + "/")) return true;
        }
        // No location hints at all on this device/provider: accept the row rather
        // than silently never syncing (caller filters by image type already).
        return !anyHint;
    }

    /**
     * Query screenshot images, newest first (capped). Returns null when the query
     * itself failed (permission revoked mid-flight, provider error), and an
     * empty list when it succeeded but there are no screenshots yet.
     */
    public static List<Shot> queryScreenshots(Context c) {
        String folder = folderName(c);
        List<Shot> out = new ArrayList<Shot>();
        String[] proj = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
                // RELATIVE_PATH / BUCKET_DISPLAY_NAME exist on all supported
                // API levels as constants; the columns may still be absent on
                // unusual providers, so indices are checked at runtime.
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATA};
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    proj, null, null,
                    MediaStore.Images.Media.DATE_ADDED + " DESC");
            if (cur == null) return null;
            int iId = col(cur, MediaStore.Images.Media._ID);
            int iName = col(cur, MediaStore.Images.Media.DISPLAY_NAME);
            int iMime = col(cur, MediaStore.Images.Media.MIME_TYPE);
            int iMod = col(cur, MediaStore.Images.Media.DATE_MODIFIED);
            int iSize = col(cur, MediaStore.Images.Media.SIZE);
            int iAdded = col(cur, MediaStore.Images.Media.DATE_ADDED);
            int iRel = col(cur, MediaStore.Images.Media.RELATIVE_PATH);
            int iBucket = col(cur, MediaStore.Images.Media.BUCKET_DISPLAY_NAME);
            int iData = col(cur, MediaStore.Images.Media.DATA);
            if (iId < 0) return null;
            while (cur.moveToNext() && out.size() < 1000) {
                if (!isScreenshot(cur, iRel, iBucket, iData, folder)) continue;
                Shot s = new Shot();
                s.id = cur.getLong(iId);
                s.uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, s.id);
                s.name = iName >= 0 && !cur.isNull(iName) ? cur.getString(iName) : ("screenshot_" + s.id + ".png");
                s.mime = iMime >= 0 && !cur.isNull(iMime) ? cur.getString(iMime) : "image/png";
                s.modifiedSec = iMod >= 0 && !cur.isNull(iMod) ? cur.getLong(iMod) : 0;
                s.size = iSize >= 0 && !cur.isNull(iSize) ? cur.getLong(iSize) : -1;
                s.dateAddedSec = iAdded >= 0 && !cur.isNull(iAdded) ? cur.getLong(iAdded) : 0;
                out.add(s);
            }
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (cur != null) try { cur.close(); } catch (Exception ignored) {}
        }
    }
}
