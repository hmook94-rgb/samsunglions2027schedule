package kr.samsung2027.schedule;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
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
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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

    private class Bridge {
        @JavascriptInterface
        public String gamesJson() {
            String json = GamesWidget.cached(MainActivity.this);
            return json == null ? "" : json;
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
