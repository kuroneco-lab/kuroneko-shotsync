package jp.kuroneko.shotsync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        SharedPreferences p = SyncService.prefs(context);
        boolean auto = p.getBoolean("auto_on", false);
        // v1.21: also restore the resident-OFF state after a reboot
        // when the "stay resident while OFF" setting is on and the
        // service was resident before the shutdown.
        boolean residentOff = !auto && p.getBoolean("off_resident", true)
                && p.getBoolean("was_resident", false);
        if (!auto && !residentOff) return;
        Intent svc = new Intent(context, SyncService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svc);
            else context.startService(svc);
        } catch (Exception ignored) {}
    }
}
