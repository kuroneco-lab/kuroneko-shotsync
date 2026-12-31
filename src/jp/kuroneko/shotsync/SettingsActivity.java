package jp.kuroneko.shotsync;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class SettingsActivity extends Activity {
    private static final int REQ_PERM_IMAGES = 3001;

    /** OneDrive's short sign-in URL (opens the device login page). */
    private static final String OD_LINK_URL = "https://microsoft.com/link";

    private TextView srcPermView;
    private TextView srcActiveView;
    private TextView srcSafView;
    private TextView srcFolderView;
    private EditText srcFolderInput;
    private Button permButton;
    private TextView gdStatusView;
    private CheckBox gdOnBox;
    private EditText gdFolderEdit;
    private FlowPanel gdPanel;
    private TextView gdFlowStatusView;
    private LinearLayout gdAdvancedBox;
    private Button gdAdvancedToggle;
    private EditText gdClientIdEdit;
    private EditText gdClientSecretEdit;
    private CheckBox odOnBox;
    private TextView odStatusView;
    private LinearLayout odAdvancedBox;
    private Button odAdvancedToggle;
    private EditText odClientIdEdit;
    private EditText odFolderEdit;
    private FlowPanel odPanel;
    private TextView odFlowStatusView;

    private volatile boolean polling = false;
    private Thread pollThread;
    private volatile boolean gdPolling = false;
    private Thread gdPollThread;

    private final Handler tickHandler = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            if (gdPanel != null) gdPanel.refreshRemain();
            if (odPanel != null) odPanel.refreshRemain();
            tickHandler.postDelayed(this, 1000);
        }
    };

    private SharedPreferences prefs() { return SyncService.prefs(this); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SyncService.migrate(this);
        buildUi();
        refresh();
        restorePendingFlows();
        tickHandler.postDelayed(tickRunnable, 1000);
    }

    @Override
    protected void onDestroy() {
        tickHandler.removeCallbacks(tickRunnable);
        polling = false;
        if (pollThread != null) pollThread.interrupt();
        gdPolling = false;
        if (gdPollThread != null) gdPollThread.interrupt();
        super.onDestroy();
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

    // ---------- Persistent device-code panel (v0.8) ----------

    /**
     * A bordered panel inside a destination card that shows the device
     * code. Unlike the v0.7 plain TextView, this panel:
     *  - stays visible until the flow succeeds, fails, expires, or the
     *    user explicitly closes it (nothing auto-dismisses it),
     *  - shows the remaining validity time of the code,
     *  - has an "入力ページを開く" button that opens the sign-in page
     *    in the browser on the BOOX itself,
     *  - is backed by SharedPreferences, so leaving the screen (BOOX
     *    recreates activities aggressively) does not lose the code:
     *    the flow is restored and polling resumes on return.
     */
    private class FlowPanel {
        static final int IDLE = 0, FETCHING = 1, WAITING = 2, SUCCESS = 3, FAILED = 4, EXPIRED = 5;

        LinearLayout panel;
        TextView titleView;
        TextView codeView;
        TextView hintView;
        TextView remainView;
        TextView statusView;
        Button openButton;
        Button closeButton;
        int state = IDLE;
        String userCode = "";
        String openUrl = null;
        long deadlineMs = 0;
        private String lastRemain = null;

        void showFetching() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    state = FETCHING;
                    userCode = "";
                    openUrl = null;
                    deadlineMs = 0;
                    lastRemain = null;
                    titleView.setText("接続コード");
                    codeView.setVisibility(View.GONE);
                    hintView.setVisibility(View.GONE);
                    remainView.setVisibility(View.GONE);
                    openButton.setVisibility(View.GONE);
                    statusView.setText("コードを取得しています…");
                    panel.setVisibility(View.VISIBLE);
                }
            });
        }

        void showWaiting(final String code, final String url, final long deadline, final String status) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    state = WAITING;
                    userCode = code;
                    openUrl = url;
                    deadlineMs = deadline;
                    lastRemain = null;
                    titleView.setText("接続コード");
                    codeView.setText(code);
                    codeView.setVisibility(View.VISIBLE);
                    hintView.setVisibility(View.VISIBLE);
                    remainView.setVisibility(View.VISIBLE);
                    openButton.setVisibility(View.VISIBLE);
                    statusView.setText(status);
                    panel.setVisibility(View.VISIBLE);
                    refreshRemain();
                }
            });
        }

        void showSuccess(final String status) {
            showEnd(SUCCESS, "接続できました", status);
        }

        void showFailed(final String status) {
            showEnd(FAILED, "接続できませんでした", status);
        }

        void showExpired(final String status) {
            showEnd(EXPIRED, "コードの有効期限が切れました", status);
        }

        private void showEnd(final int endState, final String title, final String status) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    state = endState;
                    deadlineMs = 0;
                    titleView.setText(title);
                    codeView.setVisibility(View.GONE);
                    hintView.setVisibility(View.GONE);
                    remainView.setVisibility(View.GONE);
                    openButton.setVisibility(View.GONE);
                    statusView.setText(status);
                    panel.setVisibility(View.VISIBLE);
                }
            });
        }

        void setStatus(final String status) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (state == WAITING || state == FETCHING) statusView.setText(status);
                }
            });
        }

        void hidePanel() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    state = IDLE;
                    userCode = "";
                    openUrl = null;
                    deadlineMs = 0;
                    panel.setVisibility(View.GONE);
                }
            });
        }

        /** Called once a second from the ticker; updates the countdown text only when it changes (e-ink friendly). */
        void refreshRemain() {
            if (state != WAITING || deadlineMs <= 0) return;
            long remMs = deadlineMs - System.currentTimeMillis();
            String s;
            if (remMs <= 0) {
                s = "有効期限が切れました";
            } else {
                long sec = (remMs + 999) / 1000;
                if (sec >= 60) s = "有効期限まで あと約" + ((sec + 59) / 60) + "分";
                else s = "有効期限まで あと" + sec + "秒";
            }
            if (!s.equals(lastRemain)) {
                lastRemain = s;
                remainView.setText(s);
            }
        }
    }

    /** Copy a device code to the clipboard (long-press on the code; v0.11 removed the copy button). */
    private void copyCodeToClipboard(String code) {
        if (code == null || code.isEmpty()) {
            Toast.makeText(this, "コピーできるコードがありません", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) throw new Exception("no clipboard");
            cm.setPrimaryClip(ClipData.newPlainText("ShotSync", code));
            Toast.makeText(this, "コードをコピーしました", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "コピーできませんでした", Toast.LENGTH_LONG).show();
        }
    }

    private FlowPanel buildFlowPanel(LinearLayout card, View.OnClickListener closeListener) {
        final FlowPanel fp = new FlowPanel();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(20, 16, 20, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(4, Color.BLACK);
        bg.setCornerRadius(10);
        panel.setBackground(bg);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(0, 10, 0, 10);
        panel.setLayoutParams(plp);
        panel.setVisibility(View.GONE);
        fp.panel = panel;

        fp.titleView = Ui.label(this, "接続コード", 22, true);
        panel.addView(fp.titleView);

        fp.codeView = new TextView(this);
        fp.codeView.setTextSize(48);
        fp.codeView.setTextColor(Color.BLACK);
        fp.codeView.setTypeface(Typeface.DEFAULT_BOLD);
        fp.codeView.setGravity(Gravity.CENTER);
        fp.codeView.setLetterSpacing(0.05f);
        fp.codeView.setPadding(0, 14, 0, 6);
        fp.codeView.setTextIsSelectable(true);
        fp.codeView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                copyCodeToClipboard(fp.userCode);
                return true;
            }
        });
        panel.addView(fp.codeView);

        fp.hintView = Ui.caption(this, "コードを長押しするとコピーできます");
        fp.hintView.setGravity(Gravity.CENTER);
        fp.hintView.setVisibility(View.GONE);
        panel.addView(fp.hintView);

        fp.remainView = Ui.line(this, "");
        fp.remainView.setGravity(Gravity.CENTER);
        panel.addView(fp.remainView);

        fp.openButton = Ui.primaryButton(this, "入力ページを開く", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String url = fp.openUrl;
                if (url == null || url.isEmpty()) {
                    Toast.makeText(SettingsActivity.this, "開くページがまだありません", Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(SettingsActivity.this, "ブラウザを開けませんでした", Toast.LENGTH_LONG).show();
                }
            }
        });
        panel.addView(fp.openButton);

        fp.statusView = Ui.line(this, "");
        panel.addView(fp.statusView);

        fp.closeButton = Ui.bigButton(this, "閉じる", closeListener);
        panel.addView(fp.closeButton);

        card.addView(panel);
        return fp;
    }

    // Pending-flow persistence: prefix is "gd" or "od".
    private void savePending(String prefix, String userCode, String encryptedDeviceCode,
                             long deadlineMs, String verifyUrl) {
        prefs().edit()
                .putString(prefix + "_pend_code", userCode)
                .putString(prefix + "_pend_dc", encryptedDeviceCode)
                .putLong(prefix + "_pend_deadline", deadlineMs)
                .putString(prefix + "_pend_url", verifyUrl)
                .apply();
    }

    private void clearPending(String prefix) {
        prefs().edit()
                .remove(prefix + "_pend_code")
                .remove(prefix + "_pend_dc")
                .remove(prefix + "_pend_deadline")
                .remove(prefix + "_pend_url")
                .apply();
    }

    /** Restore an in-progress device flow after the activity was recreated. */
    private void restorePendingFlows() {
        SharedPreferences p = prefs();

        // Google Drive
        String gdCode = p.getString("gd_pend_code", "");
        if (gdCode != null && !gdCode.isEmpty()) {
            if (SyncService.gDriveConnected(this)) {
                clearPending("gd");
            } else {
                long deadline = p.getLong("gd_pend_deadline", 0);
                String enc = p.getString("gd_pend_dc", "");
                String verifyUrl = p.getString("gd_pend_url", "https://www.google.com/device");
                if (deadline > System.currentTimeMillis() && enc != null && !enc.isEmpty()) {
                    try {
                        final String deviceCode = TokenStore.decryptGd(enc);
                        final String clientId = GDriveConfig.effectiveClientId(p);
                        final String clientSecret = GDriveConfig.effectiveClientSecret(p);
                        if (clientId != null && !clientId.isEmpty()) {
                            gdPolling = true;
                            gdPanel.showWaiting(gdCode, gdDeviceUrl(verifyUrl, gdCode), deadline,
                                    gdInstructions(verifyUrl));
                            gdPollThread = new Thread(new Runnable() {
                                @Override public void run() { pollGdLoop(clientId, clientSecret, deviceCode, deadline, 5); }
                            }, "gd-devicecode-resume");
                            gdPollThread.start();
                        } else {
                            clearPending("gd");
                        }
                    } catch (Exception e) {
                        clearPending("gd");
                    }
                } else {
                    clearPending("gd");
                    gdPanel.showExpired("期限切れです。もう一度「Google Driveに接続」を押してください。");
                }
            }
        }

        // OneDrive
        String odCode = p.getString("od_pend_code", "");
        if (odCode != null && !odCode.isEmpty()) {
            if (SyncService.oneDriveConnected(this)) {
                clearPending("od");
            } else {
                long deadline = p.getLong("od_pend_deadline", 0);
                String enc = p.getString("od_pend_dc", "");
                String verifyUri = p.getString("od_pend_url", "https://www.microsoft.com/devicelogin");
                if (deadline > System.currentTimeMillis() && enc != null && !enc.isEmpty()) {
                    try {
                        final String deviceCode = TokenStore.decrypt(enc);
                        final String clientId = SyncService.effectiveClientId(p);
                        if (clientId != null && !clientId.isEmpty()) {
                            polling = true;
                            odPanel.showWaiting(odCode, OD_LINK_URL, deadline, odInstructions(verifyUri));
                            pollThread = new Thread(new Runnable() {
                                @Override public void run() { pollOdLoop(clientId, deviceCode, deadline, 5); }
                            }, "od-devicecode-resume");
                            pollThread.start();
                        } else {
                            clearPending("od");
                        }
                    } catch (Exception e) {
                        clearPending("od");
                    }
                } else {
                    clearPending("od");
                    odPanel.showExpired("期限切れです。もう一度「OneDriveに接続」を押してください。");
                }
            }
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        root.addView(Ui.headerBand(this, "接続設定", "送り先の選択と接続をここで行います"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(28, 8, 28, 28);
        root.addView(body);

        body.addView(Ui.smallButton(this, "← 戻る", new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }));

        // ---- 1. Screenshot source (fixed in v0.3) ----
        body.addView(Ui.sectionBar(this, "1. スクリーンショット"));
        body.addView(Ui.caption(this,
                "スクリーンショットが保存されるフォルダを監視します。BOOXでは「Screenshots」フォルダに自動で保存されるので、通常は変更不要です。一般のAndroidスマホなどで保存先フォルダの名前が違う場合だけ、下のフォルダ名を変更してください。"));
        LinearLayout srcCard = Ui.card(this);
        srcFolderView = Ui.line(this, "");
        srcCard.addView(srcFolderView);
        srcCard.addView(Ui.label(this, "監視するフォルダ名", 20, true));
        LinearLayout srcFolderRow = new LinearLayout(this);
        srcFolderRow.setOrientation(LinearLayout.HORIZONTAL);
        srcFolderInput = Ui.bigEdit(this, "Screenshots", prefs().getString("ms_folder", "Screenshots"));
        srcFolderRow.addView(srcFolderInput,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        srcFolderRow.addView(Ui.smallButton(this, "保存", new View.OnClickListener() {
            @Override public void onClick(View v) { saveSrcFolder(); }
        }));
        srcCard.addView(srcFolderRow);
        srcCard.addView(Ui.caption(this,
                "変更すると、その名前のフォルダだけを監視します。変更した時点でフォルダ内に既にある画像は送信されず、新しく撮ったスクショから対象になります。"));
        srcPermView = Ui.line(this, "");
        srcCard.addView(srcPermView);
        srcActiveView = Ui.line(this, "");
        srcCard.addView(srcActiveView);
        srcSafView = Ui.line(this, "");
        srcCard.addView(srcSafView);
        srcCard.addView(Ui.caption(this,
                "監視には「画像へのアクセス」の許可が1回だけ必要です。許可されていない場合は、下のボタンから許可してください。"));
        permButton = Ui.primaryButton(this, "画像へのアクセスを許可する", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestPermissions(new String[]{MediaStoreSource.permissionName()}, REQ_PERM_IMAGES);
            }
        });
        srcCard.addView(permButton);
        body.addView(srcCard);

        // ---- 2. Google Drive (direct, v0.7) ----
        body.addView(Ui.sectionBar(this, "2. Google Drive"));
        body.addView(Ui.caption(this,
                "Google Driveへ送る場合はこちらです。v0.7からは、Google Driveアプリを使わず、このアプリから直接Google Driveへ送ります（フォルダ選択は不要になりました）。接続は「Google Driveに接続」ボタンを押して、表示されるコードをスマホかパソコンで入力し、自分のGoogleアカウントでサインインするだけです。コードは有効期限まで画面に残り続けます。BOOXのブラウザで開く場合は、コード表示中の「入力ページを開く」ボタンから、コード入りのページを開けます。保存先フォルダはこのアプリがDrive内に自動で作ります。このアプリが触れるのは、自分が作ったフォルダとファイルだけです。"));
        LinearLayout gdCard = Ui.card(this);
        gdStatusView = Ui.line(this, "未接続");
        gdCard.addView(gdStatusView);
        gdOnBox = Ui.bigCheck(this, "Google Driveへ送る", prefs().getBoolean("gdrive_enabled", true), new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("gdrive_enabled", gdOnBox.isChecked()).apply();
                refresh();
            }
        });
        gdCard.addView(gdOnBox);

        gdCard.addView(Ui.label(this, "Google Drive内の保存先フォルダ", 20, true));
        LinearLayout gdFolderRow = new LinearLayout(this);
        gdFolderRow.setOrientation(LinearLayout.HORIZONTAL);
        gdFolderRow.setGravity(Gravity.CENTER_VERTICAL);
        gdFolderEdit = Ui.bigEdit(this, "BOOX Screenshots", prefs().getString("gd_folder", GDriveConfig.DEFAULT_FOLDER));
        LinearLayout.LayoutParams gdEditLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        gdEditLp.setMargins(0, 8, 12, 8);
        gdFolderEdit.setLayoutParams(gdEditLp);
        gdFolderRow.addView(gdFolderEdit);
        gdFolderRow.addView(Ui.smallButton(this, "保存", new View.OnClickListener() {
            @Override public void onClick(View v) { saveGdSettings(); Toast.makeText(SettingsActivity.this, "保存しました", Toast.LENGTH_SHORT).show(); }
        }));
        gdCard.addView(gdFolderRow);

        gdCard.addView(Ui.label(this, "Google Drive 接続", 20, true));
        gdCard.addView(Ui.primaryButton(this, "Google Driveに接続", new View.OnClickListener() {
            @Override public void onClick(View v) { startGdDeviceCodeFlow(); }
        }));

        gdPanel = buildFlowPanel(gdCard, new View.OnClickListener() {
            @Override public void onClick(View v) {
                gdPolling = false;
                if (gdPollThread != null) gdPollThread.interrupt();
                clearPending("gd");
                gdPanel.hidePanel();
            }
        });
        gdCard.addView(Ui.bigButton(this, "接続テスト", new View.OnClickListener() {
            @Override public void onClick(View v) { runGdConnectionTest(); }
        }));
        gdFlowStatusView = Ui.resultArea(this, "接続テストの結果がここに表示されます");
        gdCard.addView(gdFlowStatusView);
        gdCard.addView(Ui.bigButton(this, "接続を解除", new View.OnClickListener() {
            @Override public void onClick(View v) { disconnectGd(); }
        }));

        // Advanced: custom client ID / secret (normally untouched). The app
        // ships with a built-in registration made once by the distributor;
        // saved values take priority, like the OneDrive advanced settings.
        gdAdvancedToggle = Ui.bigButton(this, "詳細設定（通常は変更不要）を開く", null);
        gdAdvancedToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = gdAdvancedBox.getVisibility() != View.VISIBLE;
                gdAdvancedBox.setVisibility(show ? View.VISIBLE : View.GONE);
                gdAdvancedToggle.setText(show ? "詳細設定を閉じる" : "詳細設定（通常は変更不要）を開く");
            }
        });
        gdCard.addView(gdAdvancedToggle);
        gdAdvancedBox = new LinearLayout(this);
        gdAdvancedBox.setOrientation(LinearLayout.VERTICAL);
        gdAdvancedBox.setVisibility(View.GONE);
        gdAdvancedBox.addView(Ui.caption(this,
                "クライアントIDとクライアントシークレットはアプリに組み込み済みなので、通常は変更不要です。自分のGoogle Cloudアプリ登録を使いたい場合だけ、ここに入力してください（フォルダ名の右にある「保存」ボタンで保存されます。空欄に戻すと組み込みの値に戻ります）。"));
        gdClientIdEdit = Ui.bigEdit(this, "クライアントID（空欄のまま＝組み込み）", prefs().getString("gd_client_id", ""));
        gdAdvancedBox.addView(gdClientIdEdit);
        gdClientSecretEdit = Ui.bigEdit(this, "クライアントシークレット（空欄のまま＝組み込み）", prefs().getString("gd_client_secret", ""));
        gdAdvancedBox.addView(gdClientSecretEdit);
        gdCard.addView(gdAdvancedBox);
        body.addView(gdCard);

        // ---- 3. OneDrive (direct) ----
        body.addView(Ui.sectionBar(this, "3. OneDrive"));
        body.addView(Ui.caption(this,
                "OneDriveへ送る場合はこちらです。OneDriveアプリは使わず、このアプリから直接OneDriveへ送ります。接続は「OneDriveに接続」ボタンを押して、表示されるコードをブラウザで入力し、自分のMicrosoftアカウントでサインインするだけです。コードは有効期限まで画面に残り続けます。登録作業は不要です。"));
        LinearLayout odCard = Ui.card(this);
        odStatusView = Ui.line(this, "未接続");
        odCard.addView(odStatusView);
        odOnBox = Ui.bigCheck(this, "OneDriveへ送る", prefs().getBoolean("onedrive_enabled", true), new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("onedrive_enabled", odOnBox.isChecked()).apply();
                refresh();
            }
        });
        odCard.addView(odOnBox);

        odCard.addView(Ui.label(this, "OneDrive内の保存先フォルダ", 20, true));
        LinearLayout odFolderRow = new LinearLayout(this);
        odFolderRow.setOrientation(LinearLayout.HORIZONTAL);
        odFolderRow.setGravity(Gravity.CENTER_VERTICAL);
        odFolderEdit = Ui.bigEdit(this, "BOOX Screenshots", prefs().getString("od_folder", "BOOX Screenshots"));
        LinearLayout.LayoutParams odEditLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        odEditLp.setMargins(0, 8, 12, 8);
        odFolderEdit.setLayoutParams(odEditLp);
        odFolderRow.addView(odFolderEdit);
        odFolderRow.addView(Ui.smallButton(this, "保存", new View.OnClickListener() {
            @Override public void onClick(View v) { saveOdSettings(); Toast.makeText(SettingsActivity.this, "保存しました", Toast.LENGTH_SHORT).show(); }
        }));
        odCard.addView(odFolderRow);

        odCard.addView(Ui.label(this, "OneDrive 接続", 20, true));
        odCard.addView(Ui.primaryButton(this, "OneDriveに接続", new View.OnClickListener() {
            @Override public void onClick(View v) { startDeviceCodeFlow(); }
        }));

        odPanel = buildFlowPanel(odCard, new View.OnClickListener() {
            @Override public void onClick(View v) {
                polling = false;
                if (pollThread != null) pollThread.interrupt();
                clearPending("od");
                odPanel.hidePanel();
            }
        });
        odCard.addView(Ui.bigButton(this, "接続テスト", new View.OnClickListener() {
            @Override public void onClick(View v) { runConnectionTest(); }
        }));
        odFlowStatusView = Ui.resultArea(this, "接続テストの結果がここに表示されます");
        odCard.addView(odFlowStatusView);
        odCard.addView(Ui.bigButton(this, "接続を解除", new View.OnClickListener() {
            @Override public void onClick(View v) {
                polling = false;
                if (pollThread != null) pollThread.interrupt();
                clearPending("od");
                odPanel.hidePanel();
                prefs().edit().remove("od_rt_enc").remove("od_account").apply();
                setFlowStatus("接続を解除しました。");
                refresh();
            }
        }));

        // Advanced: custom client ID (normally untouched). The app ships with a
        // built-in client ID registered once by the distributor, so users do
        // not need to enter anything. A saved value (e.g. from v0.2) wins.
        odAdvancedToggle = Ui.bigButton(this, "詳細設定（通常は変更不要）を開く", null);
        odAdvancedToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = odAdvancedBox.getVisibility() != View.VISIBLE;
                odAdvancedBox.setVisibility(show ? View.VISIBLE : View.GONE);
                odAdvancedToggle.setText(show ? "詳細設定を閉じる" : "詳細設定（通常は変更不要）を開く");
            }
        });
        odCard.addView(odAdvancedToggle);
        odAdvancedBox = new LinearLayout(this);
        odAdvancedBox.setOrientation(LinearLayout.VERTICAL);
        odAdvancedBox.setVisibility(View.GONE);
        odAdvancedBox.addView(Ui.caption(this,
                "クライアントIDはアプリに組み込み済みなので、通常は変更不要です。自分のMicrosoftアプリ登録を使いたい場合だけ、ここに自分のクライアントIDを入力してください（フォルダ名の右にある「保存」ボタンで保存されます。空欄に戻すと組み込みのIDに戻ります）。クライアントIDはパスワードではありません。"));
        odClientIdEdit = Ui.bigEdit(this, "空欄のまま＝組み込みのIDを使います", prefs().getString("od_client_id", ""));
        odAdvancedBox.addView(odClientIdEdit);
        odCard.addView(odAdvancedBox);
        body.addView(odCard);

        body.addView(Ui.sectionBar(this, "4. 転送履歴"));
        body.addView(Ui.bigButton(this, "転送履歴を見る", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, HistoryActivity.class));
            }
        }));

        body.addView(Ui.footer(this, "ShotSync v1.3"));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.addView(root);
        setContentView(sv);
    }

    private void saveSrcFolder() {
        String f = srcFolderInput.getText().toString().trim();
        if (f.isEmpty()) f = "Screenshots";
        prefs().edit().putString("ms_folder", f).apply();
        srcFolderInput.setText(f);
        Toast.makeText(this, "監視フォルダを「" + f + "」にしました", Toast.LENGTH_LONG).show();
        refresh();
    }

    private void refresh() {
        SharedPreferences p = prefs();

        srcFolderView.setText("監視フォルダ：" + MediaStoreSource.folderName(this));
        boolean perm = MediaStoreSource.hasPermission(this);
        srcPermView.setText("画像へのアクセス：" + (perm ? "許可済み" : "未許可（下のボタンから許可してください）"));
        permButton.setVisibility(perm ? View.GONE : View.VISIBLE);
        String active = p.getString("src_active", "");
        if ("saf".equals(active)) {
            srcActiveView.setText("監視の状態：以前に選んだフォルダで監視しています");
        } else if (perm) {
            srcActiveView.setText("監視の状態：" + MediaStoreSource.folderName(this) + " を監視します");
        } else {
            srcActiveView.setText("監視の状態：許可があると監視を始めます");
        }
        String safName = p.getString("src_name", null);
        srcSafView.setText(safName != null
                ? "予備の監視フォルダ（以前の設定）：" + safName
                : "予備の監視フォルダ（以前の設定）：なし");

        String gdAccount = p.getString("gd_account", "");
        gdStatusView.setText("状態：" + (SyncService.gDriveConnected(this)
                ? "接続済み" + (gdAccount != null && !gdAccount.isEmpty() ? "（" + gdAccount + "）" : "")
                : "未接続"));
        String account = p.getString("od_account", "");
        odStatusView.setText("状態：" + (SyncService.oneDriveConnected(this)
                ? "接続済み" + (account != null && !account.isEmpty() ? "（" + account + "）" : "")
                : "未接続"));
    }

    private void saveOdSettings() {
        String clientId = odClientIdEdit.getText().toString().trim();
        String folder = odFolderEdit.getText().toString().trim();
        if (folder.isEmpty()) folder = "BOOX Screenshots";
        // Empty client ID field = use the built-in default (see SyncService.effectiveClientId).
        prefs().edit().putString("od_client_id", clientId).putString("od_folder", folder).apply();
    }

    private void setFlowStatus(final String text) {
        runOnUiThread(new Runnable() { @Override public void run() {
            odFlowStatusView.setTextColor(Color.BLACK);
            odFlowStatusView.setText(text);
        } });
    }

    // ---------- OneDrive device code flow ----------
    private static String odInstructions(String verifyUri) {
        return "スマホかパソコンで " + verifyUri + " を開き、上のコードを入力して、自分のMicrosoftアカウントでサインインしてください。\nBOOXで開く場合は「入力ページを開く」ボタンから開けます。\nコードは長押しするとコピーできます。\nサインインが終わるまで、コードはこの画面に表示され続けます。";
    }

    private void startDeviceCodeFlow() {
        saveOdSettings();
        final String clientId = SyncService.effectiveClientId(prefs());
        if (clientId == null || clientId.isEmpty()) {
            Toast.makeText(this, "クライアントIDが設定されていません", Toast.LENGTH_LONG).show();
            return;
        }
        if (polling) {
            Toast.makeText(this, "すでに接続待ちです", Toast.LENGTH_SHORT).show();
            return;
        }
        polling = true;
        odPanel.showFetching();
        pollThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject dc = OneDriveClient.requestDeviceCode(clientId);
                    final String userCode = dc.optString("user_code", "");
                    final String verifyUri = dc.optString("verification_uri", "https://www.microsoft.com/devicelogin");
                    final String deviceCode = dc.getString("device_code");
                    long interval = Math.max(5, dc.optLong("interval", 5));
                    long expiresIn = dc.optLong("expires_in", 900);
                    final long deadline = System.currentTimeMillis() + expiresIn * 1000L;
                    try {
                        savePending("od", userCode, TokenStore.encrypt(deviceCode), deadline, verifyUri);
                    } catch (Exception ignored) {}
                    odPanel.showWaiting(userCode, OD_LINK_URL, deadline, odInstructions(verifyUri));
                    pollOdLoop(clientId, deviceCode, deadline, interval);
                } catch (Exception e) {
                    if (polling) odPanel.showFailed("接続できませんでした：" + e.getMessage());
                } finally {
                    polling = false;
                }
            }
        }, "od-devicecode");
        pollThread.start();
    }

    /**
     * Polls the token endpoint until the user signs in or the code's
     * deadline passes. Transient errors (network hiccups, unexpected
     * responses) no longer kill the flow: polling keeps retrying until
     * the deadline, so the displayed code never vanishes early (v0.8).
     */
    private void pollOdLoop(String clientId, String deviceCode, long deadlineMs, long intervalSec) {
        long interval = Math.max(5, intervalSec);
        try {
            while (polling) {
                long remainMs = deadlineMs - System.currentTimeMillis();
                if (remainMs <= 0) break;
                try { Thread.sleep(Math.min(interval * 1000L, remainMs)); }
                catch (InterruptedException e) { return; }
                if (!polling) return;
                if (System.currentTimeMillis() >= deadlineMs) break;
                try {
                    JSONObject token = OneDriveClient.pollTokenOnce(clientId, deviceCode);
                    onConnected(token);
                    return;
                } catch (OneDriveClient.OdException e) {
                    if ("authorization_pending".equals(e.error)) {
                        // keep waiting
                    } else if ("slow_down".equals(e.error)) {
                        interval += 5;
                    } else if ("expired_token".equals(e.error) || "invalid_grant".equals(e.error)) {
                        expireOdFlow();
                        return;
                    } else if ("access_denied".equals(e.error) || "authorization_declined".equals(e.error)) {
                        failOdFlow("承認されませんでした。もう一度お試しください。");
                        return;
                    } else {
                        odPanel.setStatus("接続を待っています…（通信エラーのため再試行しています）");
                    }
                } catch (Exception e) {
                    odPanel.setStatus("接続を待っています…（通信エラーのため再試行しています）");
                }
            }
            if (polling) expireOdFlow();
        } finally {
            polling = false;
        }
    }

    private void expireOdFlow() {
        clearPending("od");
        odPanel.showExpired("期限切れです。もう一度「OneDriveに接続」を押してください。");
    }

    private void failOdFlow(String message) {
        clearPending("od");
        odPanel.showFailed(message);
    }

    private void onConnected(JSONObject token) {
        try {
            String refreshToken = token.optString("refresh_token", "");
            String accessToken = token.optString("access_token", "");
            if (refreshToken.isEmpty()) {
                failOdFlow("接続情報（リフレッシュトークン）を取得できませんでした。");
                return;
            }
            prefs().edit().putString("od_rt_enc", TokenStore.encrypt(refreshToken)).apply();
            String account = fetchAccountLabel(accessToken);
            if (account != null) prefs().edit().putString("od_account", account).apply();
            clearPending("od");
            odPanel.showSuccess("接続できました" + (account != null ? "：" + account : "") + "。スクリーンショットは自動でOneDriveへ送られます。");
        } catch (Exception e) {
            failOdFlow("接続情報の保存に失敗しました：" + e.getMessage());
        }
        runOnUiThread(new Runnable() { @Override public void run() { refresh(); } });
    }

    private String fetchAccountLabel(String accessToken) {
        try {
            JSONObject me = OneDriveClient.getMe(accessToken);
            String name = me.optString("displayName", "");
            String mail = me.optString("mail", "");
            if (mail.isEmpty()) mail = me.optString("userPrincipalName", "");
            if (!name.isEmpty() && !mail.isEmpty()) return name + "（" + mail + "）";
            if (!name.isEmpty()) return name;
            if (!mail.isEmpty()) return mail;
        } catch (Exception ignored) {}
        return null;
    }

    private void runConnectionTest() {
        if (!SyncService.oneDriveConnected(this)) {
            Toast.makeText(this, "まだ接続されていません", Toast.LENGTH_LONG).show();
            return;
        }
        setFlowStatus("接続テスト中…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SharedPreferences p = prefs();
                    String clientId = SyncService.effectiveClientId(p);
                    String refreshToken = TokenStore.decrypt(p.getString("od_rt_enc", ""));
                    JSONObject j = OneDriveClient.refreshAccessToken(clientId, refreshToken);
                    String accessToken = j.getString("access_token");
                    String newRt = j.optString("refresh_token", "");
                    if (!newRt.isEmpty()) {
                        p.edit().putString("od_rt_enc", TokenStore.encrypt(newRt)).apply();
                    }
                    String account = fetchAccountLabel(accessToken);
                    if (account != null) p.edit().putString("od_account", account).apply();
                    // Also upload a tiny test file to verify write access.
                    String folder = p.getString("od_folder", "BOOX Screenshots");
                    byte[] data = "ShotSync connection test".getBytes(StandardCharsets.UTF_8);
                    int code = OneDriveClient.uploadBytes(accessToken, folder, "shotsync-test.txt", data, "text/plain");
                    if (code == 200 || code == 201) {
                        setFlowStatus("接続テスト成功：" + (account != null ? account : "") + "\nテストファイルを OneDrive の「" + folder + "」に保存しました。");
                    } else {
                        setFlowStatus("アカウント確認はできましたが、ファイル保存に失敗しました（HTTP " + code + "）。");
                    }
                } catch (Exception e) {
                    setFlowStatus("接続テストに失敗しました：" + e.getMessage());
                }
                runOnUiThread(new Runnable() { @Override public void run() { refresh(); } });
            }
        }, "od-test").start();
    }

    // ---------- Google Drive device code flow (v0.7) ----------
    private void saveGdSettings() {
        String clientId = gdClientIdEdit.getText().toString().trim();
        String clientSecret = gdClientSecretEdit.getText().toString().trim();
        String folder = gdFolderEdit.getText().toString().trim();
        if (folder.isEmpty()) folder = GDriveConfig.DEFAULT_FOLDER;
        // Empty advanced fields = use the built-in defaults
        // (see GDriveConfig.effectiveClientId / effectiveClientSecret).
        // A folder change invalidates the cached folder ID.
        SharedPreferences p = prefs();
        String oldFolder = p.getString("gd_folder", GDriveConfig.DEFAULT_FOLDER);
        SharedPreferences.Editor ed = p.edit()
                .putString("gd_client_id", clientId)
                .putString("gd_client_secret", clientSecret)
                .putString("gd_folder", folder);
        if (!folder.equals(oldFolder)) {
            ed.remove("gd_folder_id").remove("gd_folder_id_name");
        }
        ed.apply();
    }

    private void setGdFlowStatus(final String text) {
        runOnUiThread(new Runnable() { @Override public void run() {
            gdFlowStatusView.setTextColor(Color.BLACK);
            gdFlowStatusView.setText(text);
        } });
    }

    /** Sign-in page URL with the user code prefilled (Google's device page accepts the user_code query parameter). */
    private static String gdDeviceUrl(String verifyUrl, String userCode) {
        String base = (verifyUrl == null || verifyUrl.isEmpty()) ? "https://www.google.com/device" : verifyUrl;
        try {
            return base + "?user_code=" + URLEncoder.encode(userCode, "UTF-8");
        } catch (Exception e) {
            return base;
        }
    }

    private static String gdInstructions(String verifyUrl) {
        return "スマホかパソコンで " + verifyUrl + " を開き、上のコードを入力して、自分のGoogleアカウントでサインインしてください。\nBOOXで開く場合は「入力ページを開く」ボタンから、コード入りのページを開けます。\nコードが自動で入らない場合は、コードを長押ししてコピーし、貼り付けてください。\nサインインが終わるまで、コードはこの画面に表示され続けます。";
    }

    private void startGdDeviceCodeFlow() {
        saveGdSettings();
        final SharedPreferences p = prefs();
        final String clientId = GDriveConfig.effectiveClientId(p);
        final String clientSecret = GDriveConfig.effectiveClientSecret(p);
        if (clientId == null || clientId.isEmpty()) {
            Toast.makeText(this, "Google Drive接続はまだ設定されていません（アプリ登録が未完了です）", Toast.LENGTH_LONG).show();
            setGdFlowStatus("この機能は準備中です。配布者のGoogle Cloud登録が完了すると使えるようになります。");
            return;
        }
        if (gdPolling) {
            Toast.makeText(this, "すでに接続待ちです", Toast.LENGTH_SHORT).show();
            return;
        }
        gdPolling = true;
        gdPanel.showFetching();
        gdPollThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject dc = GDriveClient.requestDeviceCode(clientId);
                    final String userCode = dc.optString("user_code", "");
                    final String verifyUrl = dc.optString("verification_url", "https://www.google.com/device");
                    final String deviceCode = dc.getString("device_code");
                    long interval = Math.max(5, dc.optLong("interval", 5));
                    long expiresIn = dc.optLong("expires_in", 1800);
                    final long deadline = System.currentTimeMillis() + expiresIn * 1000L;
                    try {
                        savePending("gd", userCode, TokenStore.encryptGd(deviceCode), deadline, verifyUrl);
                    } catch (Exception ignored) {}
                    gdPanel.showWaiting(userCode, gdDeviceUrl(verifyUrl, userCode), deadline,
                            gdInstructions(verifyUrl));
                    pollGdLoop(clientId, clientSecret, deviceCode, deadline, interval);
                } catch (Exception e) {
                    if (gdPolling) gdPanel.showFailed("接続できませんでした：" + e.getMessage());
                } finally {
                    gdPolling = false;
                }
            }
        }, "gd-devicecode");
        gdPollThread.start();
    }

    /** Same polling contract as the OneDrive loop: retry transient errors until the deadline. */
    private void pollGdLoop(String clientId, String clientSecret, String deviceCode, long deadlineMs, long intervalSec) {
        long interval = Math.max(5, intervalSec);
        try {
            while (gdPolling) {
                long remainMs = deadlineMs - System.currentTimeMillis();
                if (remainMs <= 0) break;
                try { Thread.sleep(Math.min(interval * 1000L, remainMs)); }
                catch (InterruptedException e) { return; }
                if (!gdPolling) return;
                if (System.currentTimeMillis() >= deadlineMs) break;
                try {
                    JSONObject token = GDriveClient.pollTokenOnce(clientId, clientSecret, deviceCode);
                    onGdConnected(token);
                    return;
                } catch (GDriveClient.GdException e) {
                    if ("authorization_pending".equals(e.error)) {
                        // keep waiting
                    } else if ("slow_down".equals(e.error)) {
                        interval += 5;
                    } else if ("expired_token".equals(e.error) || "invalid_grant".equals(e.error)) {
                        expireGdFlow();
                        return;
                    } else if ("access_denied".equals(e.error) || "authorization_declined".equals(e.error)) {
                        failGdFlow("承認されませんでした。もう一度お試しください。");
                        return;
                    } else {
                        gdPanel.setStatus("接続を待っています…（通信エラーのため再試行しています）");
                    }
                } catch (Exception e) {
                    gdPanel.setStatus("接続を待っています…（通信エラーのため再試行しています）");
                }
            }
            if (gdPolling) expireGdFlow();
        } finally {
            gdPolling = false;
        }
    }

    private void expireGdFlow() {
        clearPending("gd");
        gdPanel.showExpired("期限切れです。もう一度「Google Driveに接続」を押してください。");
    }

    private void failGdFlow(String message) {
        clearPending("gd");
        gdPanel.showFailed(message);
    }

    private void onGdConnected(JSONObject token) {
        try {
            String refreshToken = token.optString("refresh_token", "");
            String accessToken = token.optString("access_token", "");
            if (refreshToken.isEmpty()) {
                failGdFlow("接続情報（リフレッシュトークン）を取得できませんでした。");
                return;
            }
            prefs().edit().putString("gd_rt_enc", TokenStore.encryptGd(refreshToken)).apply();
            String account = fetchGdAccountLabel(accessToken);
            if (account != null) prefs().edit().putString("gd_account", account).apply();
            clearPending("gd");
            gdPanel.showSuccess("接続できました" + (account != null ? "：" + account : "") + "。スクリーンショットは自動でGoogle Driveへ送られます。");
        } catch (Exception e) {
            failGdFlow("接続情報の保存に失敗しました：" + e.getMessage());
        }
        runOnUiThread(new Runnable() { @Override public void run() { refresh(); } });
    }

    private String fetchGdAccountLabel(String accessToken) {
        try {
            JSONObject user = GDriveClient.getAboutUser(accessToken);
            if (user == null) return null;
            String name = user.optString("displayName", "");
            String mail = user.optString("emailAddress", "");
            if (!name.isEmpty() && !mail.isEmpty()) return name + "（" + mail + "）";
            if (!name.isEmpty()) return name;
            if (!mail.isEmpty()) return mail;
        } catch (Exception ignored) {}
        return null;
    }

    private void runGdConnectionTest() {
        if (!SyncService.gDriveConnected(this)) {
            Toast.makeText(this, "まだ接続されていません", Toast.LENGTH_LONG).show();
            return;
        }
        setGdFlowStatus("接続テスト中…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SharedPreferences p = prefs();
                    String refreshToken = TokenStore.decryptGd(p.getString("gd_rt_enc", ""));
                    JSONObject j = GDriveClient.refreshAccessToken(
                            GDriveConfig.effectiveClientId(p),
                            GDriveConfig.effectiveClientSecret(p),
                            refreshToken);
                    String accessToken = j.getString("access_token");
                    String newRt = j.optString("refresh_token", "");
                    if (!newRt.isEmpty()) {
                        p.edit().putString("gd_rt_enc", TokenStore.encryptGd(newRt)).apply();
                    }
                    String account = fetchGdAccountLabel(accessToken);
                    if (account != null) p.edit().putString("gd_account", account).apply();
                    // Verify the destination folder and write access with a tiny test file.
                    String folder = p.getString("gd_folder", GDriveConfig.DEFAULT_FOLDER);
                    String folderId = GDriveClient.ensureFolder(accessToken, folder);
                    p.edit().putString("gd_folder_id", folderId).putString("gd_folder_id_name", folder).apply();
                    byte[] data = "ShotSync connection test".getBytes(StandardCharsets.UTF_8);
                    int code = GDriveClient.uploadBytes(accessToken, folderId, "shotsync-test.txt", data, "text/plain");
                    if (code == 200 || code == 201) {
                        setGdFlowStatus("接続テスト成功：" + (account != null ? account : "") + "\nテストファイルを Google Drive の「" + folder + "」に保存しました。");
                    } else {
                        setGdFlowStatus("アカウント確認はできましたが、ファイル保存に失敗しました（HTTP " + code + "）。");
                    }
                } catch (Exception e) {
                    setGdFlowStatus("接続テストに失敗しました：" + e.getMessage());
                }
                runOnUiThread(new Runnable() { @Override public void run() { refresh(); } });
            }
        }, "gd-test").start();
    }

    private void disconnectGd() {
        final SharedPreferences p = prefs();
        gdPolling = false;
        if (gdPollThread != null) gdPollThread.interrupt();
        clearPending("gd");
        gdPanel.hidePanel();
        final String enc = p.getString("gd_rt_enc", "");
        p.edit().remove("gd_rt_enc").remove("gd_account")
                .remove("gd_folder_id").remove("gd_folder_id_name").apply();
        setGdFlowStatus("接続を解除しました。");
        refresh();
        if (enc != null && !enc.isEmpty()) {
            // Best effort: also revoke the grant on Google's side.
            new Thread(new Runnable() {
                @Override public void run() {
                    try { GDriveClient.revokeToken(TokenStore.decryptGd(enc)); }
                    catch (Exception ignored) {}
                }
            }, "gd-revoke").start();
        }
    }
}
