package jp.kuroneko.shotsync;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** v1.3: transfer history list (replaces the per-file done notifications). */
public class HistoryActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.addView(Ui.headerBand(this, "転送履歴",
                "送れたもの・失敗したものの記録です（新しい順・最新200件）"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(28, 8, 28, 28);
        root.addView(body);

        body.addView(Ui.smallButton(this, "← 戻る", new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }));

        JSONArray arr = SyncService.readHistory(this);
        if (arr.length() == 0) {
            body.addView(Ui.line(this, "履歴はまだありません。"));
        }
        SimpleDateFormat df = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            boolean ok = e.optBoolean("ok", false);
            long t = e.optLong("t", 0);
            String name = e.optString("name", "");
            String dest = e.optString("dest", "");
            String when = t > 0 ? df.format(new Date(t)) : "";
            body.addView(Ui.line(this, (ok ? "☑ " : "✕ ") + when));
            TextView nameView = Ui.line(this, "　" + name);
            body.addView(nameView);
            body.addView(Ui.caption(this, "　→ " + dest + (ok ? "" : "（失敗）")));
            body.addView(Ui.divider(this));
        }

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.addView(root);
        setContentView(sv);
    }
}
