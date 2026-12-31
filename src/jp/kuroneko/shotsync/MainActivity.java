package jp.kuroneko.shotsync;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PERM_IMAGES = 8;

    private TextView valMonitor;
    private TextView valSource;
    private TextView valLastCheck;
    private TextView valPending;
    private TextView valLastUploaded;
    private TextView valNetNote;
    private LinearLayout permCard;
    private LinearLayout guideCard;
    private Button guideShowBtn;
    private Button battBtn;
    private TextView gdStatus;
    private TextView gdFolder;
    private TextView odStatus;
    private TextView odFolder;
    private Button monitorBtn;
    private CheckBox residentBox;
    private Button delSentBtn;
    private Button delAllBtn;
    private volatile boolean countingDeletes = false;
    private RadioButton wifiOnlyBtn;
    private RadioButton alwaysBtn;
    private boolean building = false;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    private SharedPreferences prefs() { return SyncService.prefs(this); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SyncService.createChannels(this);
        SyncService.migrate(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        buildUi();
        refresh();
        if (prefs().getBoolean("auto_on", false)) startSyncService();
        else if (prefs().getBoolean("off_resident", true) && prefs().getBoolean("was_resident", false)) startSyncService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            IntentFilter f = new IntentFilter(SyncService.ACTION_STATUS);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(statusReceiver, f);
        } catch (Exception ignored) {}
        refresh();
    }

    @Override
    protected void onPause() {
        try { unregisterReceiver(statusReceiver); } catch (Exception ignored) {}
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_IMAGES) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Toast.makeText(this, granted
                    ? "画像へのアクセスが許可されました"
                    : "許可されなかったため、スクリーンショットを監視できません", Toast.LENGTH_LONG).show();
            refresh();
        }
    }

    private void buildUi() {
        building = true;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        root.addView(Ui.headerBand(this, "黒猫スクショ転送",
                "BOOXのスクリーンショットを Drive / OneDrive へ自動転送"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(28, 8, 28, 28);
        root.addView(body);

        // ---- Sync now + monitor toggle (top row, v1.2) ----
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        Button syncBtn = Ui.primaryButton(this, "未送信を今すぐ送る", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(MainActivity.this, "確認しています…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override public void run() {
                        SyncService.scan(MainActivity.this);
                        runOnUiThread(new Runnable() { @Override public void run() { refresh(); } });
                    }
                }).start();
            }
        });
        LinearLayout.LayoutParams syncLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f);
        syncLp.setMargins(0, 8, 10, 8);
        syncBtn.setLayoutParams(syncLp);
        topRow.addView(syncBtn);
        monitorBtn = new Button(this);
        monitorBtn.setTextSize(20);
        monitorBtn.setAllCaps(false);
        monitorBtn.setPadding(8, 22, 8, 22);
        LinearLayout.LayoutParams monLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        monLp.setMargins(0, 8, 0, 8);
        monitorBtn.setLayoutParams(monLp);
        monitorBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !prefs().getBoolean("auto_on", false);
                prefs().edit().putBoolean("auto_on", on).apply();
                if (on) startSyncService();
                else if (prefs().getBoolean("off_resident", true)) sendMonitorOff();
                else {
                    prefs().edit().putBoolean("was_resident", false).apply();
                    stopSyncService();
                }
                refresh();
            }
        });
        topRow.addView(monitorBtn);
        body.addView(topRow);

        // ---- Manual delete buttons (v1.3) ----
        delSentBtn = Ui.bigButton(this, "送信済みスクショを削除", new View.OnClickListener() {
            @Override public void onClick(View v) { doDelete(false); }
        });
        body.addView(delSentBtn);
        delAllBtn = Ui.bigButton(this, "フォルダ内の全ファイルを削除", new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDeleteAll(); }
        });
        body.addView(delAllBtn);

        // ---- Permission card (only visible while image access is missing) ----
        permCard = Ui.card(this);
        permCard.addView(Ui.cardTitle(this, "画像へのアクセスが必要です"));
        permCard.addView(Ui.line(this,
                "スクリーンショットを自動で見つけるため、画像へのアクセス許可が1回だけ必要です。許可すると「Screenshots」フォルダを自動で監視します。"));
        permCard.addView(Ui.primaryButton(this, "画像へのアクセスを許可する", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestPermissions(new String[]{MediaStoreSource.permissionName()}, REQ_PERM_IMAGES);
            }
        }));
        body.addView(permCard);

        // ---- Status card ----
        body.addView(Ui.sectionBar(this, "状態"));
        LinearLayout statusCard = Ui.card(this);
        valMonitor = Ui.addRow(this, statusCard, "監視：");
        valSource = Ui.addRow(this, statusCard, "監視フォルダ：");
        statusCard.addView(Ui.divider(this));
        valLastCheck = Ui.addRow(this, statusCard, "最終確認：");
        valPending = Ui.addRow(this, statusCard, "未送信：");
        valLastUploaded = Ui.addRow(this, statusCard, "最後に送ったもの：");
        valNetNote = Ui.line(this, "");
        valNetNote.setVisibility(View.GONE);
        statusCard.addView(valNetNote);
        body.addView(statusCard);

        // ---- BOOX guide card (dismissible) ----
        body.addView(Ui.sectionBar(this, "BOOXでの準備"));
        guideCard = Ui.card(this);
        guideCard.addView(Ui.cardTitle(this, "最初に1回だけの設定（BOOX）"));
        guideCard.addView(Ui.line(this,
                "BOOXは初期設定のままだと、画面を閉じたり再起動したりすると監視が止まってしまいます。次の2つを設定してください（アプリからは変更できないため、手動でお願いします）。"));
        guideCard.addView(Ui.line(this,
                "【1】フリーズの解除：アプリ一覧の雪のマーク（フリーズ設定）を開き、「黒猫スクショ転送」のスイッチをOFFにします。"));
        guideCard.addView(Ui.line(this,
                "【2】バックグラウンド動作：このアプリのアイコンを長押し→「自分用に設定」→「他」タブで、「バックグラウンドで動作を続ける」を一番長いものにします。"));
        guideCard.addView(Ui.line(this,
                "【3】電池の最適化（Android標準）：下のボタンから、このアプリを電池の最適化の対象外にします。"));
        battBtn = Ui.bigButton(this, "電池の最適化を無効にする", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception ignored) {
                        Toast.makeText(MainActivity.this, "設定画面を開けませんでした", Toast.LENGTH_LONG).show();
                    }
                }
            }
        });
        guideCard.addView(battBtn);
        guideCard.addView(Ui.bigButton(this, "確認しました（この案内を閉じる）", new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("boox_guide_done", true).apply();
                refresh();
            }
        }));
        body.addView(guideCard);
        guideShowBtn = Ui.bigButton(this, "BOOX設定の案内を表示する", new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("boox_guide_done", false).apply();
                refresh();
            }
        });
        body.addView(guideShowBtn);

        // ---- Destination cards ----
        body.addView(Ui.sectionBar(this, "送り先"));
        LinearLayout gdCard = Ui.card(this);
        gdCard.addView(Ui.cardTitle(this, "Google Drive"));
        gdStatus = Ui.line(this, "");
        gdCard.addView(gdStatus);
        gdFolder = Ui.line(this, "");
        gdCard.addView(gdFolder);
        body.addView(gdCard);

        LinearLayout odCard = Ui.card(this);
        odCard.addView(Ui.cardTitle(this, "OneDrive"));
        odStatus = Ui.line(this, "");
        odCard.addView(odStatus);
        odFolder = Ui.line(this, "");
        odCard.addView(odFolder);
        body.addView(odCard);

        // ---- Send conditions card ----
        body.addView(Ui.sectionBar(this, "送信の設定"));
        LinearLayout condCard = Ui.card(this);
        condCard.addView(Ui.cardTitle(this, "送るタイミング"));
        RadioGroup rg = new RadioGroup(this);
        wifiOnlyBtn = new RadioButton(this);
        wifiOnlyBtn.setText("Wi-Fiのときだけ送る");
        wifiOnlyBtn.setTextSize(20);
        wifiOnlyBtn.setTextColor(Color.BLACK);
        wifiOnlyBtn.setPadding(0, 10, 0, 10);
        alwaysBtn = new RadioButton(this);
        alwaysBtn.setText("いつでも送る");
        alwaysBtn.setTextSize(20);
        alwaysBtn.setTextColor(Color.BLACK);
        alwaysBtn.setPadding(0, 10, 0, 10);
        rg.addView(wifiOnlyBtn);
        rg.addView(alwaysBtn);
        boolean wifiOnly = prefs().getBoolean("wifi_only", true);
        (wifiOnly ? wifiOnlyBtn : alwaysBtn).setChecked(true);
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                prefs().edit().putBoolean("wifi_only", wifiOnlyBtn.isChecked()).apply();
                refresh();
            }
        });
        condCard.addView(rg);
        condCard.addView(Ui.divider(this));
        residentBox = Ui.bigCheck(this, "監視OFFのときも常駐する", prefs().getBoolean("off_resident", true), new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean res = residentBox.isChecked();
                prefs().edit().putBoolean("off_resident", res).apply();
                if (!prefs().getBoolean("auto_on", false)) {
                    if (res) startSyncService();
                    else {
                        prefs().edit().putBoolean("was_resident", false).apply();
                        stopSyncService();
                    }
                }
                refresh();
            }
        });
        condCard.addView(residentBox);
        condCard.addView(Ui.line(this, "送信済みの削除は自動では行いません。画面上の「送信済みスクショを削除」ボタンから、手動で削除できます。"));
        body.addView(condCard);

        // ---- Actions ----
        body.addView(Ui.bigButton(this, "接続設定", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        }));

        body.addView(Ui.footer(this, "ShotSync v1.3"));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.addView(root);
        setContentView(sv);
        building = false;
    }

    private void refresh() {
        if (building || valMonitor == null) return;
        SharedPreferences p = prefs();

        permCard.setVisibility(MediaStoreSource.hasPermission(this) ? View.GONE : View.VISIBLE);

        boolean guideDone = p.getBoolean("boox_guide_done", false);
        if (guideCard != null) guideCard.setVisibility(guideDone ? View.GONE : View.VISIBLE);
        if (guideShowBtn != null) guideShowBtn.setVisibility(guideDone ? View.VISIBLE : View.GONE);
        if (battBtn != null) {
            boolean exempt = false;
            try {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                exempt = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            } catch (Exception ignored) {}
            battBtn.setText(exempt ? "電池の最適化：対象外になっています（OK）" : "電池の最適化を無効にする");
            battBtn.setEnabled(!exempt);
        }

        boolean monOn = p.getBoolean("auto_on", false);
        valMonitor.setText(monOn ? "ON（監視中）" : (p.getBoolean("off_resident", true) ? "OFF（常駐中）" : "OFF"));
        if (monitorBtn != null) {
            monitorBtn.setText(monOn ? "監視 ON" : "監視 OFF");
            GradientDrawable mbg = new GradientDrawable();
            mbg.setColor(monOn ? Color.BLACK : Color.WHITE);
            mbg.setStroke(4, Color.BLACK);
            mbg.setCornerRadius(10);
            monitorBtn.setBackground(mbg);
            monitorBtn.setTextColor(monOn ? Color.WHITE : Color.BLACK);
        }
        String active = p.getString("src_active", "");
        if ("saf".equals(active)) {
            valSource.setText("以前に選んだフォルダ（予備）");
        } else {
            valSource.setText(MediaStoreSource.folderName(this));
        }
        valLastCheck.setText(p.getString("last_check", "まだ確認していません"));
        valPending.setText(p.getInt("pending", 0) + " 件");
        String last = p.getString("last_uploaded", "");
        valLastUploaded.setText(last == null || last.isEmpty() ? "なし" : last);
        if (p.getBoolean("net_blocked", false)) {
            valNetNote.setText("※ Wi-Fi接続待ちです（Wi-Fiのときだけ送る設定）");
            valNetNote.setVisibility(View.VISIBLE);
        } else {
            valNetNote.setVisibility(View.GONE);
        }

        boolean gdOn = p.getBoolean("gdrive_enabled", true);
        String gdAccount = p.getString("gd_account", "");
        boolean gdConn = SyncService.gDriveConnected(this);
        if (!gdOn) {
            gdStatus.setText("○ 無効（送りません）");
        } else if (gdConn) {
            gdStatus.setText("● 接続済み" + (gdAccount != null && !gdAccount.isEmpty() ? "（" + gdAccount + "）" : ""));
        } else {
            gdStatus.setText("○ 未接続（接続設定から接続してください）");
        }
        gdFolder.setText("フォルダ：" + p.getString("gd_folder", GDriveConfig.DEFAULT_FOLDER));

        boolean odOn = p.getBoolean("onedrive_enabled", true);
        String odAccount = p.getString("od_account", "");
        boolean odConn = SyncService.oneDriveConnected(this);
        if (!odOn) {
            odStatus.setText("○ 無効（送りません）");
        } else if (odConn) {
            odStatus.setText("● 接続済み" + (odAccount != null && !odAccount.isEmpty() ? "（" + odAccount + "）" : ""));
        } else {
            odStatus.setText("○ 未接続（接続設定から接続してください）");
        }
        String odFolderName = p.getString("od_folder", "BOOX Screenshots");
        odFolder.setText("フォルダ：" + odFolderName);
        updateDeleteCounts();
    }

    private static final int REQ_DELETE_CONSENT = 9;

    private void updateDeleteCounts() {
        if (delSentBtn == null || countingDeletes) return;
        countingDeletes = true;
        new Thread(new Runnable() {
            @Override public void run() {
                int sent = 0, all = 0;
                try {
                    sent = SyncService.sentFiles(MainActivity.this).size();
                    all = SyncService.allFiles(MainActivity.this).size();
                } catch (Exception ignored) {}
                final int fs = sent, fa = all;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        countingDeletes = false;
                        if (delSentBtn != null) delSentBtn.setText("送信済みスクショを削除（" + fs + "件）");
                        if (delAllBtn != null) delAllBtn.setText("フォルダ内の全ファイルを削除（" + fa + "件）");
                    }
                });
            }
        }).start();
    }

    private void confirmDeleteAll() {
        new Thread(new Runnable() {
            @Override public void run() {
                final int n = SyncService.allFiles(MainActivity.this).size();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (n == 0) {
                            Toast.makeText(MainActivity.this, "フォルダにファイルはありません", Toast.LENGTH_LONG).show();
                            return;
                        }
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("全ファイルを削除しますか？")
                                .setMessage(MediaStoreSource.folderName(MainActivity.this) + " フォルダの全ファイル（" + n + "件）を削除します。未送信のファイルも含まれます。")
                                .setNegativeButton("キャンセル", null)
                                .setPositiveButton("削除する", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) { doDelete(true); }
                                })
                                .show();
                    }
                });
            }
        }).start();
    }

    private void doDelete(final boolean all) {
        Toast.makeText(this, "削除しています…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                List<SyncService.SrcFile> files = all
                        ? SyncService.allFiles(MainActivity.this)
                        : SyncService.sentFiles(MainActivity.this);
                if (files.isEmpty()) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, all ? "フォルダにファイルはありません" : "送信済みのファイルはありません", Toast.LENGTH_LONG).show();
                            refresh();
                        }
                    });
                    return;
                }
                final List<Uri> consent = SyncService.deleteFiles(MainActivity.this, files);
                final int doneCount = files.size() - consent.size();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (consent.isEmpty()) {
                            Toast.makeText(MainActivity.this, "削除しました（" + doneCount + "件）", Toast.LENGTH_LONG).show();
                            refresh();
                        } else {
                            launchDeleteConsent(consent);
                        }
                    }
                });
            }
        }).start();
    }

    private void launchDeleteConsent(List<Uri> uris) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE_CONSENT, null, 0, 0, 0);
                return;
            } catch (Exception ignored) {}
        }
        Toast.makeText(this, "削除の確認画面を開けませんでした", Toast.LENGTH_LONG).show();
        refresh();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE_CONSENT) {
            if (resultCode == RESULT_OK) {
                Toast.makeText(this, "削除しました", Toast.LENGTH_LONG).show();
            }
            refresh();
        }
    }

    private void startSyncService() {
        Intent svc = new Intent(this, SyncService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Exception e) {
            Toast.makeText(this, "自動転送を開始できませんでした", Toast.LENGTH_LONG).show();
        }
    }

    private void sendMonitorOff() {
        Intent svc = new Intent(this, SyncService.class);
        svc.setAction(SyncService.ACTION_MONITOR_OFF);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Exception e) {
            Toast.makeText(this, "監視を止められませんでした", Toast.LENGTH_LONG).show();
        }
    }

    private void stopSyncService() {
        stopService(new Intent(this, SyncService.class));
    }
}
