package com.smarthunter.binance;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final String TAG = "SmartHunter";
    private WebView webView;

    private void showStatus(String message) {
        if (webView == null) return;
        String safe = message.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
        webView.evaluateJavascript(
            "(function(){var e=document.getElementById('status');if(e)e.textContent='● '+ '" + safe + "';})()",
            null
        );
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setAllowContentAccess(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(
                    "if(typeof window.scanApp!=='function'){document.getElementById('status').textContent='● تعذر تحميل محرك الفحص؛ راجع سجل أخطاء التطبيق';}",
                    null
                );
                view.evaluateJavascript(
                    "var b=document.getElementById('scan');if(b&&!b.dataset.nativeBound){b.dataset.nativeBound='1';b.addEventListener('click',function(){if(typeof window.scanApp==='function'){window.scanApp();}else{document.getElementById('status').textContent='● محرك الفحص لم يبدأ';}});}",
                    null
                );
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    Log.e(TAG, "Page load error: " + error.getDescription());
                    showStatus("تعذر تحميل صفحة التطبيق: " + error.getDescription());
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.e(TAG, message.message() + " at " + message.sourceId() + ":" + message.lineNumber());
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    showStatus("خطأ JavaScript: " + message.message());
                }
                return true;
            }
        });
        webView.addJavascriptInterface(new BinanceBridge(this, webView), "NativeBinance");
        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
