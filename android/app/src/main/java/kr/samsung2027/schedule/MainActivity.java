package kr.samsung2027.schedule;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.net.Uri;
import android.os.Bundle;
import android.view.Window;

import org.json.JSONObject;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 앱 화면: GitHub Pages 에 올린 달력을 그대로 보여줍니다. 열 때마다 위젯도 새로 받아옵니다. */
public class MainActivity extends Activity {
    private static final int PICK_PHOTOS = 1001;
    static final String EXTRA_DATE = "open_date";
    private WebView web;
    private String pendingDate;   // 알림을 눌러 열었을 때 보여줄 경기 날짜
    private boolean pageReady;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pendingDate = getIntent().getStringExtra(EXTRA_DATE);
        Notifier.ensureChannels(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        }
        Window w = getWindow();
        w.setStatusBarColor(0xFF074CA1);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (u.toString().startsWith(BuildConfig.APP_URL)) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u)); // 다른 사이트는 브라우저로
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                openPending();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    view.loadDataWithBaseURL(null,
                            "<html><body style='font-family:sans-serif;padding:32px;color:#0a2c63'>"
                                    + "<h2>인터넷 연결을 확인해 주세요</h2><p>처음 한 번은 인터넷이 필요합니다. 연결한 뒤 앱을 다시 열어 주세요.</p></body></html>",
                            "text/html", "utf-8", null);
                }
            }
        });
        // 직관 기록의 "사진 추가"를 누르면 휴대폰의 사진 고르기 창을 엽니다.
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    Intent pick = params.createIntent();
                    pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                    startActivityForResult(pick, PICK_PHOTOS);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
            }
        });

        // 달력 화면(index.html)이 앱이 받아 둔 최신 결과·순위를 쓸 수 있게 합니다.
        web.addJavascriptInterface(new Bridge(), "SamsungApp");
        setContentView(web);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(BuildConfig.APP_URL);

        GamesWidget.refresh(this, () -> runOnUiThread(this::pushToPage));
    }

    /** 새로 받은 데이터를 열려 있는 달력에 바로 반영합니다. */
    private void pushToPage() {
        String json = GamesWidget.cached(this);
        if (json == null || web == null) return;
        web.evaluateJavascript("window.applyAppGames && window.applyAppGames(" + JSONObject.quote(json) + ")", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String d = intent.getStringExtra(EXTRA_DATE);
        if (d != null) {
            pendingDate = d;
            if (pageReady) openPending();
        }
    }

    /** 알림에서 열었으면 그 경기 창(라인업)을 띄웁니다. 달력이 아직 준비 전이면 index.html 이 기다렸다가 엽니다. */
    private void openPending() {
        if (pendingDate == null || web == null) return;
        web.evaluateJavascript("window.openGameFromApp && window.openGameFromApp(" + JSONObject.quote(pendingDate) + ")", null);
        pendingDate = null;
    }

    private class Bridge {
        @JavascriptInterface
        public String gamesJson() {
            String json = GamesWidget.cached(MainActivity.this);
            return json == null ? "" : json;
        }

        /** 그 날짜에 받아 둔 라인업 (없으면 빈 글자). */
        @JavascriptInterface
        public String lineupJson(String date) {
            String json = Lineup.saved(MainActivity.this, date);
            return json == null ? "" : json;
        }

        /** 맨 아래 "알림 테스트": 지난 시즌 경기 라인업으로 알림을 보내고, 결과를 화면에 알려줍니다. */
        @JavascriptInterface
        public void testNotify() {
            new Thread(() -> {
                String msg = Lineup.test(MainActivity.this);
                runOnUiThread(() -> web.evaluateJavascript("window.onTestDone && window.onTestDone(" + JSONObject.quote(msg) + ")", null));
            }).start();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_PHOTOS || fileCallback == null) return;
        Uri[] picked = null;
        if (resultCode == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                picked = new Uri[clip.getItemCount()];
                for (int i = 0; i < clip.getItemCount(); i++) picked[i] = clip.getItemAt(i).getUri();
            } else if (data.getData() != null) {
                picked = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(picked);
        fileCallback = null;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
