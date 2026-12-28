package dev.spotmusic.companion;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;

public final class MainActivity extends Activity {
    private static final int DARK = Color.rgb(18, 17, 26);
    private static final int CARD = Color.rgb(32, 30, 45);
    private static final int FIELD = Color.rgb(47, 44, 65);
    private static final int ACCENT = Color.rgb(125, 94, 229);
    private static final int MUTED = Color.rgb(187, 180, 203);
    private static final String DEFAULT = "서버 기본 모델";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText server, code, secret;
    private TextView connected, playing, aiMode, response;
    private Spinner engines, models;
    private Button shortLink, link, unlink, setEngine, loadModels, setModel, test, save, erase;
    private String previousEngine = "", previousSelection = "", previousCatalog = "", previousStatus = "";
    private final Runnable repaint = new Runnable() {
        @Override public void run() { render(); ui.postDelayed(this, 350); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(DARK);
        getWindow().setNavigationBarColor(DARK);
        var scroll = new ScrollView(this);
        scroll.setBackgroundColor(DARK);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        var page = column();
        page.setPadding(dp(20), dp(20), dp(20), dp(24));
        scroll.addView(page);
        setContentView(scroll);
        page.addView(label("SpotMusic", 30, true));

        var connection = card(page, "서버 연결");
        connection.addView(label("Bedrock에서 바로 연결하려면 도우미에서 먼저 숫자 코드를 받으세요.", 14, false));
        server = text("HTTPS 주소 또는 Android 공유 링크", false);
        server.setText(getSharedPreferences("settings", 0).getString("server", ""));
        connection.addView(server);
        shortLink = button("숫자 코드 받기", true);
        unlink = button("연결 끊기", false);
        row(connection, shortLink, unlink);
        connection.addView(label("Minecraft에서 /lyrics link를 실행했다면 코드를 여기에 붙여 넣으세요.", 13, false));
        code = text("HTTPS 연결 코드", true);
        connection.addView(code);
        var paste = button("붙여넣기", false);
        link = button("연결", true);
        row(connection, paste, link);
        connected = label("연결 대기 중", 14, true);
        connection.addView(connected);
        paste.setOnClickListener(v -> {
            var clipboard = getSystemService(ClipboardManager.class);
            if (clipboard.hasPrimaryClip() && clipboard.getPrimaryClip() != null)
                code.setText(clipboard.getPrimaryClip().getItemAt(0).coerceToText(this));
        });
        shortLink.setOnClickListener(v -> connect(true));
        link.setOnClickListener(v -> connect(false));
        unlink.setOnClickListener(v -> startService(new Intent(this, BridgeService.class).setAction("disconnect")));

        var media = card(page, "현재 재생");
        playing = label("감지된 음악이 없습니다.", 16, true);
        media.addView(playing);
        var filter = text("음악 앱 필터 · 비워 두면 자동 감지", false);
        var preferences = getSharedPreferences("settings", 0);
        filter.setText(preferences.getString("source", ""));
        filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { preferences.edit().putString("source", s.toString().trim()).apply(); }
            public void afterTextChanged(Editable text) {}
        });
        media.addView(filter);
        var permission = button("음악 감지를 위한 알림 접근 설정", false);
        media.addView(permission);
        permission.setOnClickListener(v -> showMediaDisclosure());
        var privacy = button("개인정보 처리방침", false);
        media.addView(privacy);
        privacy.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
            "https://github.com/KRsan0412/SpotMusic/blob/main/android/PRIVACY.md"))));

        var ai = card(page, "AI 설정");
        aiMode = label("서버에 연결하면 AI 설정을 불러옵니다.", 14, false);
        ai.addView(aiMode);
        engines = spinner(new String[] { "OpenAI", "Gemini" });
        ai.addView(engines);
        setEngine = button("제공자 적용", false);
        loadModels = button("모델 불러오기", false);
        row(ai, setEngine, loadModels);
        models = spinner(new String[] { DEFAULT });
        ai.addView(models);
        setModel = button("모델 적용", false);
        test = button("AI 연결 테스트", false);
        row(ai, setModel, test);
        ai.addView(label("개인 API 키", 15, true));
        secret = text("이 휴대전화에 저장할 API 키", true);
        ai.addView(secret);
        save = button("키 저장", true);
        erase = button("키 삭제", false);
        row(ai, save, erase);
        response = label("", 14, false);
        ai.addView(response);
        setEngine.setOnClickListener(v -> send("select", ""));
        loadModels.setOnClickListener(v -> {
            response.setText("모델 목록을 요청했습니다.");
            send("models", "");
        });
        setModel.setOnClickListener(v -> {
            String model = (String) models.getSelectedItem();
            if (model != null) send("select", model.equals(DEFAULT) ? "default" : model);
        });
        test.setOnClickListener(v -> send("test", ""));
        save.setOnClickListener(v -> store(false));
        erase.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("이 휴대전화에 저장한 키를 삭제할까요?")
            .setNegativeButton("취소", null).setPositiveButton("삭제", (dialog, which) -> store(true)).show());
        render();
        readServerLink(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readServerLink(intent);
    }

    private void readServerLink(Intent intent) {
        var link = intent == null ? null : intent.getData();
        if (link == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || !link.isHierarchical()
            || !"spotmusic".equals(link.getScheme()) || !"server".equals(link.getAuthority())) return;
        if (BridgeService.snapshot.running) {
            new AlertDialog.Builder(this).setMessage("다른 서버에 연결하려면 현재 연결을 먼저 끊으세요.")
                .setPositiveButton("확인", null).show();
            return;
        }
        try {
            String address = link.getQueryParameter("origin");
            if (address == null || address.length() > 500) throw new IllegalArgumentException();
            server.setText(Transport.origin(address).toString());
        } catch (IllegalArgumentException error) {
            new AlertDialog.Builder(this).setMessage("SpotMusic 서버 주소를 확인할 수 없습니다.")
                .setPositiveButton("확인", null).show();
        }
    }

    @Override protected void onStart() { super.onStart(); ui.post(repaint); }
    @Override protected void onStop() { ui.removeCallbacks(repaint); super.onStop(); }

    private void showMediaDisclosure() {
        new AlertDialog.Builder(this).setTitle("음악 감지에 사용하는 정보")
            .setMessage("SpotMusic은 알림 접근 권한으로 Android의 활성 미디어 세션을 찾습니다. 음악 알림 본문이나 다른 알림은 읽지 않습니다.\n\n"
                + "연결 중에는 곡 제목, 가수, 앨범, 길이, 재생 상태와 위치를 선택한 Minecraft 서버에 HTTPS로 보냅니다. "
                + "음악 감지는 선택 사항이며, 앱에서 연결을 끊거나 Android 설정에서 알림 접근을 언제든 해제할 수 있습니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("동의하고 설정 열기", (dialog, which) -> {
                getSharedPreferences("settings", 0).edit().putBoolean("media-disclosure", true).apply();
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }).show();
    }

    private void connect(boolean shortPair) {
        String value = (shortPair ? server : code).getText().toString().trim();
        try {
            String address = value;
            if (!shortPair) {
                String[] fields = value.split("\\|", -1);
                if (fields.length != 2 || !fields[1].matches("[A-Za-z0-9_-]{32}")) throw new IllegalArgumentException();
                address = fields[0];
            }
            var origin = shortPair ? Transport.sharedOrigin(address) : Transport.origin(address);
            getSharedPreferences("settings", 0).edit().putString("server", origin.toString()).apply();
            server.setText(origin.toString());
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 1);
            startForegroundService(new Intent(this, BridgeService.class).setAction(shortPair ? "short-pair" : "link").putExtra("invitation", value));
            if (!shortPair) code.setText("");
            connected.setText("서버에 연결하는 중입니다.");
            link.setEnabled(false);
            shortLink.setEnabled(false);
        } catch (IllegalArgumentException error) { connected.setText(shortPair ? "서버의 HTTPS 주소를 입력하세요." : "Minecraft에서 발급한 HTTPS 연결 코드를 입력하세요."); }
        catch (IllegalStateException error) { connected.setText("앱을 화면에 열어 둔 상태에서 다시 연결하세요."); }
    }

    private void render() {
        var snapshot = BridgeService.snapshot;
        connected.setText(snapshot.status);
        playing.setText(snapshot.song.isEmpty() ? "감지된 음악이 없습니다." : snapshot.song);
        link.setEnabled(!snapshot.running);
        shortLink.setEnabled(!snapshot.running);
        unlink.setEnabled(snapshot.running);
        code.setEnabled(!snapshot.running);
        server.setEnabled(!snapshot.running);
        var settings = snapshot.settings;
        String engine = settings.optString("engine");
        String model = settings.optString("model");
        boolean ready = snapshot.origin != null && !engine.isEmpty();
        boolean privateMode = ready && "personal".equals(settings.optString("mode"));
        aiMode.setText(!ready ? "서버에 연결하면 AI 설정을 불러옵니다." :
            (privateMode ? "플레이어별 AI · 이 휴대전화의 키 사용" : "공용 AI · 서버 운영자 키 사용") + " · " + model);
        if (!previousEngine.equals(engine)) {
            previousEngine = engine;
            engines.setSelection("gemini".equals(engine) ? 1 : 0);
        }
        var ids = settings.optJSONArray("models");
        String catalogEngine = settings.optString("modelsEngine");
        boolean aligned = catalogEngine.equals(engine());
        String signature = ready && ids != null && aligned ? catalogEngine + ids : "";
        if (!previousCatalog.equals(signature) || !previousSelection.equals(model)) {
            previousCatalog = signature;
            previousSelection = model;
            var labels = new ArrayList<String>();
            labels.add(DEFAULT);
            if (aligned && ids != null) for (int i = 0; i < ids.length(); i++) labels.add(ids.optString(i));
            models.setAdapter(adapter(labels.toArray(new String[0])));
            models.setSelection(Math.max(0, labels.indexOf(model)));
        }
        String status = settings.optString("status");
        if (!previousStatus.equals(status)) { previousStatus = status; response.setText(status); }
        engines.setEnabled(ready);
        for (View view : new View[] {models, setEngine, loadModels, setModel, test}) view.setEnabled(ready);
        secret.setEnabled(privateMode);
        save.setEnabled(privateMode);
        erase.setEnabled(privateMode && LocalKeys.has(this, snapshot.origin, engine()));
    }

    private String engine() { return engines.getSelectedItemPosition() == 1 ? "gemini" : "openai"; }

    private void send(String action, String model) {
        try { BridgeService.enqueue(PersonalAiClient.object("action", action, "engine", engine(), "model", model)); }
        catch (org.json.JSONException ignored) {}
    }

    private void store(boolean remove) {
        var snapshot = BridgeService.snapshot;
        if (snapshot.origin == null || !save.isEnabled()) return;
        try {
            LocalKeys.save(this, snapshot.origin, engine(), remove ? null : secret.getText().toString().trim());
            secret.setText("");
            response.setText(remove ? "개인 키를 삭제했습니다." : "개인 키를 이 휴대전화에 암호화해 저장했습니다.");
        } catch (IllegalArgumentException error) { response.setText(error.getMessage()); }
        catch (Exception error) { response.setText("Android 키 저장소에 키를 저장하지 못했습니다."); }
    }

    private LinearLayout card(LinearLayout page, String heading) {
        var card = column();
        card.setBackground(shape(CARD, 15));
        card.setPadding(dp(14), dp(11), dp(14), dp(12));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(12);
        page.addView(card, layout);
        card.addView(label(heading, 19, true));
        return card;
    }

    private LinearLayout column() {
        var view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private TextView label(String text, float size, boolean strong) {
        var label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(strong ? Color.WHITE : MUTED);
        label.setPadding(0, dp(4), 0, dp(4));
        if (strong) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private EditText text(String hint, boolean masked) {
        var field = new EditText(this);
        field.setHintTextColor(MUTED);
        field.setTextColor(Color.WHITE);
        field.setHint(hint);
        field.setSingleLine();
        field.setTextSize(14);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (masked ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setBackground(shape(FIELD, 8));
        field.setPadding(dp(10), dp(8), dp(10), dp(8));
        return field;
    }

    private Button button(String title, boolean primary) {
        var button = new Button(this);
        button.setText(title);
        button.setTextColor(Color.WHITE);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary ? ACCENT : FIELD));
        return button;
    }

    private void row(LinearLayout parent, Button... buttons) {
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (Button button : buttons) row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row);
    }

    private Spinner spinner(String[] values) {
        var spinner = new Spinner(this);
        spinner.setAdapter(adapter(values));
        spinner.setMinimumHeight(dp(44));
        return spinner;
    }

    private ArrayAdapter<String> adapter(String[] choices) {
        var adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private GradientDrawable shape(int color, int radius) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
