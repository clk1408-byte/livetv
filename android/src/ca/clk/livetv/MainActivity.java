package ca.clk.livetv;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * Live TV for Android TV: a full-screen web view of the Live TV web app in TV mode.
 * The app itself (channel list, player, remote handling) lives in index.html on GitHub Pages,
 * so changes to the web app show up here without reinstalling.
 */
public class MainActivity extends Activity {
    static final String URL = "https://clk1408-byte.github.io/livetv/?tv=1";
    private WebView web;
    private boolean started = false;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                    // favourites, settings, sync token
        s.setMediaPlaybackRequiresUserGesture(false);    // start the last channel without a click
        s.setUserAgentString(s.getUserAgentString() + " LiveTVApp/1");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;                            // keep every page inside the app
            }
        });
        setContentView(web);
        web.requestFocus();
        web.loadUrl(URL);
    }

    @Override
    public void onBackPressed() {
        // Let the page close the guide or a menu first; leave the app only when nothing is open.
        web.evaluateJavascript("window.tvBack ? tvBack() : false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) finish();
            }
        });
    }

    @Override
    protected void onPause() {
        // Stop streaming when you leave the app, so it doesn't use data in the background.
        web.evaluateJavascript("window.tvPause && tvPause()", null);
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        if (started) web.evaluateJavascript("window.tvResume && tvResume()", null);
        started = true;
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
